package com.jing.sakura.auth

import android.os.Build
import com.google.gson.JsonObject
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.jing.sakura.BuildConfig
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimePageData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.detail.DetailPageCache
import com.jing.sakura.extend.executeWithCoroutine
import com.jing.sakura.http.isEditorialPosterUrl
import com.jing.sakura.http.isEnglishCover
import com.jing.sakura.http.posterBackups
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.isSuppressedAnime
import com.jing.sakura.remote.RemoteCommandAckStatus
import com.jing.sakura.remote.RemotePlaybackCommand
import com.jing.sakura.remote.RemotePlaybackCommandParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import com.jing.sakura.SakuraApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal enum class LibraryPage { Home, History, Favorites }

class AulamaAuthRepository(
    initialClient: OkHttpClient,
    private val storage: AulamaAuthStorage,
    private val detailCache: DetailPageCache? = null,
    private val guest: GuestModeStorage? = null
) {
    private data class RegionRouteTransport(
        val client: OkHttpClient,
        val generation: Long
    ) {
        // Disable OkHttp's automatic 408 and zero-delay 503 follow-ups on
        // library and primary catalogue reads only. Other API calls keep the original client.
        val libraryClient by lazy {
            client.newBuilder().retryOnConnectionFailure(false).addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.code == 503 && response.header("Retry-After")?.toLongOrNull() == 0L) {
                    response.newBuilder().removeHeader("Retry-After").build()
                } else response
            }.build()
        }
        // Give a cold Discover page time to finish without resending the same slow query.
        val discoveryClient by lazy {
            libraryClient.newBuilder().readTimeout(22, TimeUnit.SECONDS).callTimeout(24, TimeUnit.SECONDS).build()
        }
    }

    private data class RegionRouteTag(val generation: Long)

    private val _session = MutableStateFlow(
        storage.loadSession()?.takeUnless(AuthSession::isExpired)
    )
    val session: StateFlow<AuthSession?> = _session
    internal val englishAnnouncements = com.jing.sakura.repo.EnglishWebCatalog.Announcements()
    private val _regionBlock = MutableStateFlow<RegionBlockState?>(null)
    val regionBlock: StateFlow<RegionBlockState?> = _regionBlock
    private val regionProbeMutex = Mutex()
    // Only opt the current login into authenticated probes, never persist a local bypass.
    @Volatile private var regionGrant: AuthSession? = null
    @Volatile
    private var regionRouteTransport = RegionRouteTransport(initialClient, generation = 0L)

    suspend fun requestDeviceCode(nowEpochMs: Long = System.currentTimeMillis()): DeviceCodeRequestResult {
        val body = JsonObject().apply {
            addProperty("deviceId", storage.stableDeviceId())
            addProperty("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            addProperty("appVersion", BuildConfig.VERSION_NAME)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        return try {
            execute(
                Request.Builder().url("$API_BASE/device/code").post(body).build()
            ) { code, responseBody, retryAfter ->
                DeviceAuthParser.parseDeviceCode(code, responseBody, retryAfter, nowEpochMs)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            DeviceCodeRequestResult.Failed(NETWORK_ERROR_MESSAGE)
        }
    }

    suspend fun pollToken(
        deviceCode: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): DeviceTokenPollResult {
        val body = JsonObject().apply {
            addProperty("device_code", deviceCode)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        return try {
            execute(
                Request.Builder().url("$API_BASE/device/token").post(body).build()
            ) { code, responseBody, retryAfter ->
                DeviceAuthParser.parseTokenPoll(code, responseBody, retryAfter, nowEpochMs)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            DeviceTokenPollResult.Failed(NETWORK_ERROR_MESSAGE)
        }
    }

    @Synchronized
    fun authorize(result: DeviceTokenPollResult.Authorized, nowEpochMs: Long) {
        val session = AuthSession(
            accessToken = result.accessToken,
            tokenType = result.tokenType,
            expiresAtEpochMs = nowEpochMs + result.expiresInSeconds * 1000L,
            account = result.account
        )
        storage.saveSession(session)
        regionGrant = null
        _session.value = session
    }

    suspend fun validateAccount(session: AuthSession): AccountValidationResult = try {
        val request = authenticatedRequest("$API_BASE/device/me", session).get().build()
        executeResponseOnIo(request) { response, responseBody ->
            when (response.code) {
                200 -> {
                    val account = DeviceAuthParser.parseAccountPayload(responseBody)
                    val updated = session.copy(account = account)
                    synchronized(this) {
                        if (_session.value == session) {
                            storage.saveSession(updated)
                            _session.value = updated
                        }
                    }
                    AccountValidationResult.Valid(account)
                }
                401 -> AccountValidationResult.Unauthorized
                403 -> if (recordRegionBlock(response, responseBody)) {
                    AccountValidationResult.RegionBlocked
                } else {
                    AccountValidationResult.Unauthorized
                }
                else -> AccountValidationResult.Unavailable
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        AccountValidationResult.Unavailable
    }

    private fun currentSession() = _session.value?.takeUnless { it.isExpired() }

    internal fun englishArtworkRequest(): Request {
        val approved = currentSession()?.takeIf { it.accessToken == regionGrant?.accessToken }
        return (approved?.let { authenticatedRequest(ENGLISH_ARTWORK_URL, it) }
            ?: Request.Builder().url(ENGLISH_ARTWORK_URL)).get().build()
    }

    // The identity service recomputes the role and checks the current site policy.
    // A cached role, an avatar badge or a browser cookie is not a TV permission.
    suspend fun canSkipRegion(): Boolean {
        val session = currentSession() ?: return false
        return checkRegionPermission(session) == RegionAccessProbeResult.Allowed
    }

    private suspend fun checkRegionPermission(session: AuthSession): RegionAccessProbeResult {
        if (_regionBlock.value == null) return RegionAccessProbeResult.Blocked
        return try {
            val request = authenticatedRequest("https://aulama.org/hermes-auth/anime-region/status", session)
                .header("Cache-Control", "no-store").get().build()
            executeResponseOnIo(request) { response, body ->
                when {
                    !isCurrentRegionRoute(response) || currentSession()?.accessToken != session.accessToken ->
                        RegionAccessProbeResult.Blocked
                    response.code == 401 || response.code == 403 -> RegionAccessProbeResult.Blocked
                    response.code != 200 -> RegionAccessProbeResult.Unavailable
                    else -> {
                        val flag = JsonParser.parseString(body).asJsonObject.get("can_skip")
                        when {
                            flag == null || !flag.isJsonPrimitive || !flag.asJsonPrimitive.isBoolean ->
                                RegionAccessProbeResult.Unavailable
                            flag.asBoolean -> RegionAccessProbeResult.Allowed
                            else -> RegionAccessProbeResult.Blocked
                        }
                    }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            RegionAccessProbeResult.Unavailable
        }
    }

    suspend fun skipRegionRestriction(): RegionAccessProbeResult = regionProbeMutex.withLock {
        val session = currentSession() ?: return@withLock RegionAccessProbeResult.Blocked
        val permission = checkRegionPermission(session)
        if (permission != RegionAccessProbeResult.Allowed) return@withLock permission
        probeLocked(forceFreshConnection = true, session = session)
    }

    suspend fun probeRegionAccess(
        forceFreshConnection: Boolean = false
    ): RegionAccessProbeResult = regionProbeMutex.withLock {
        val session = currentSession()?.takeIf { it.accessToken == regionGrant?.accessToken }
        probeLocked(forceFreshConnection, session)
    }

    private suspend fun probeLocked(forceFreshConnection: Boolean, session: AuthSession?): RegionAccessProbeResult {
        return try {
            val request = Request.Builder()
                .url("$API_BASE/region-probe")
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .get().build().withAulamaApiSession(session)
            withContext(Dispatchers.IO) {
                val transport = if (forceFreshConnection) replaceRegionRouteTransport() else regionRouteTransport
                transport.client.executeWithCoroutine(request.taggedFor(transport)).use { response ->
                    val body = response.body?.string().orEmpty()
                    val result = classifyRegionAccessProbe(response.code, response.header(REGION_BLOCK_HEADER), body)
                    synchronized(this@AulamaAuthRepository) {
                        if (session != null && currentSession()?.accessToken != session.accessToken) {
                            return@synchronized RegionAccessProbeResult.Blocked
                        }
                        when (result) {
                            RegionAccessProbeResult.Allowed -> regionGrant = session
                            RegionAccessProbeResult.Blocked -> recordRegionBlock(response, body)
                            RegionAccessProbeResult.Unavailable -> Unit
                        }
                        _regionBlock.value = regionBlockAfterProbe(_regionBlock.value, result)
                        result
                    }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            RegionAccessProbeResult.Unavailable
        }
    }

    private val ratingPreferences by lazy {
        SakuraApplication.context.getSharedPreferences("catalog_ratings", android.content.Context.MODE_PRIVATE)
    }

    suspend fun withCatalogRatings(items: List<AnimeData>, refreshPosters: Boolean = false): List<AnimeData> {
        val now = System.currentTimeMillis()
        val guestPosters = refreshPosters && _session.value == null
        // Signed-in English library responses already include their ordered cover list.
        val englishPosters = refreshPosters && items.any { it.sourceId == EnglishSource.ID }
        if (englishPosters && !guestPosters) return items
        // Provider rows and guest libraries may contain an old cover even with a fresh score.
        val ids = if (englishPosters) items.filter { it.sourceId == EnglishSource.ID && EnglishSource.pair(it.id) != null }
            .map { it.id }.distinct()
        else if (refreshPosters) items.map { it.id.removePrefix("cycani:") }
            .filter { it.isNotBlank() && ',' !in it }.distinct()
        else items.filter { it.rating.isBlank() &&
            (ratingPreferences.getString(it.id, "").isNullOrBlank() ||
                now - ratingPreferences.getLong("${it.id}:checked", 0) > 86_400_000L) }
            .map { it.id }.distinct().take(96)
        val posters = ConcurrentHashMap<String, String>()
        val alternatives = ConcurrentHashMap<String, List<String>>()
        val endpoint = if (englishPosters) "$API_BASE/en/catalog-ratings" else "$API_BASE/catalog-ratings"
        val limiter = Semaphore(3)
        // Fetch whole rows together; cards never launch their own score requests.
        withTimeoutOrNull(2_000L) {
            coroutineScope {
                ids.chunked(32).map { batch -> async {
                    try {
                        val url = endpoint.toHttpUrl().newBuilder()
                            .apply { if (englishPosters) addQueryParameter("alternates", "1") }
                            .addQueryParameter("ids", batch.joinToString(",")).build()
                        val body = limiter.withPermit {
                            if (guestPosters) {
                                executeResponseOnIo(Request.Builder().url(url).build()) { response, body ->
                                    body.takeIf { response.isSuccessful }
                                }
                            } else authenticatedBody(url)
                        } ?: return@async
                        val result = JsonParser.parseString(body).asJsonObject
                        if (englishPosters && result.get("ok")?.asBoolean != true) return@async
                        if (refreshPosters) {
                            val overrides = result.getAsJsonObject("posters")
                            batch.forEach { id ->
                                val value = overrides?.get(id)?.takeIf { it.isJsonPrimitive }?.asString ?: return@forEach
                                if (englishPosters) {
                                    val decoded = RecommendationParser.normalizePoster(value)
                                    if (!EnglishCatalog.isAllowedCover(decoded) && !isEnglishCover(decoded)) return@forEach
                                    posters[id] = decoded
                                    result.get("posterAlternates")?.takeIf { it.isJsonObject }?.asJsonObject
                                        ?.get(id)?.takeIf { it.isJsonArray }?.asJsonArray?.take(12)?.let { rows ->
                                            alternatives[id] = rows.filter { it.isJsonPrimitive }
                                                .map { RecommendationParser.normalizePoster(it.asString) }
                                        }
                                } else if (isEditorialPosterUrl(value)) posters[id] = value
                            }
                        }
                        if (guestPosters) return@async
                        val values = result.getAsJsonObject("ratings") ?: return@async
                        val editor = ratingPreferences.edit()
                        batch.forEach { id ->
                            val item = values.getAsJsonObject(id) ?: return@forEach
                            val score = listOf("bangumiRating", "anilistRating").firstNotNullOfOrNull { key ->
                                item.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }
                            }
                            if (score != null) {
                                editor.putString(id, String.format(java.util.Locale.ROOT, "%.1f", score))
                                editor.putLong("$id:checked", now)
                            }
                        }
                        editor.apply()
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* Retain previously cached scores while offline. */ }
                } }.awaitAll()
            }
        }
        if (englishPosters) {
            if (_session.value != null) return items
            return items.map { item ->
                val cover = posters[item.id] ?: return@map item
                if (item.sourceId != EnglishSource.ID) return@map item
                if (cover == item.imageUrl && alternatives[item.id].isNullOrEmpty()) return@map item
                val english = (listOf(item.imageUrl) + item.posterAlternates.orEmpty())
                    .map(RecommendationParser::normalizePoster).filter(::isEnglishCover)
                item.copy(imageUrl = cover, posterAlternates = posterBackups(cover, alternatives[item.id].orEmpty() + english))
            }
        }
        return items.map { item ->
            val id = if (refreshPosters) item.id.removePrefix("cycani:") else item.id
            item.copy(
                imageUrl = posters[id] ?: item.imageUrl,
                rating = if (guestPosters) item.rating else item.rating.ifBlank { ratingPreferences.getString(id, "").orEmpty() }
            )
        }
    }

    suspend fun fetchRecommendations(): List<AnimeData> {
        return fetchTvHome().recommendations
    }

    /** Search the other catalogue by name, then resolve only server-confirmed editions. */
    internal suspend fun translatedSearch(term: String, english: Boolean): List<AnimeData> =
        withTimeoutOrNull(3_500L) {
            val viewer = _session.value
            val search = if (english) "search" else "en/search"
            val url = "$API_BASE/$search".toHttpUrl().newBuilder()
                .addQueryParameter("q", term).addQueryParameter("page", "1").build()
            val body = catalogBody(url) ?: return@withTimeoutOrNull emptyList()
            val hits = runCatching { RecommendationParser.parseSearchPage(body, 1).animeList }.getOrNull().orEmpty()
            val target = if (english) EnglishSource.ID else CycaniSource.SOURCE_ID
            val cards = hits.filter { it.sourceId != target && !isSuppressedAnime(it) }.take(3).map { hit ->
                async {
                    val link = "$API_BASE/en/counterpart".toHttpUrl().newBuilder()
                        .addQueryParameter("animeId", hit.id).build()
                    val mapping = catalogBody(link) ?: return@async null
                    val id = runCatching {
                        JsonParser.parseString(mapping).asJsonObject.takeIf { it["ok"].asBoolean }
                            ?.get("animeId")?.asString
                    }.getOrNull() ?: return@async null
                    if (english && EnglishSource.pair(id) == null) return@async null
                    if (!english && !id.matches(Regex("""(?:(?:cw|xf):|gg:GV)?[0-9]{1,12}"""))) return@async null
                    val path = if (english) "en/preview" else "preview"
                    val preview = catalogBody("$API_BASE/$path".toHttpUrl().newBuilder().addPathSegment(id).build())
                        ?: return@async null
                    runCatching {
                        val data = JsonParser.parseString(preview).asJsonObject
                        if (!data["ok"].asBoolean) return@async null
                        val item = data.getAsJsonObject("item")
                        if (english) EnglishRecommendationParser.card(item) else RecommendationParser.mapItem(item)
                    }.getOrNull()?.takeIf { it.sourceId == target && it.id == id && !isSuppressedAnime(it) }
                }
            }.awaitAll().filterNotNull().distinctBy { it.id }
            if (viewer == _session.value) cards else emptyList()
        }.orEmpty()

    internal suspend fun fetchEnglishSchedule(): UpdateTimeLine? {
        val zone = TimeZone.getDefault()
        val url = "$API_BASE/en/schedule".toHttpUrl().newBuilder()
            .addQueryParameter("tz", zone.id).build()
        val body = catalogBody(url) ?: return null
        if (zone.id != TimeZone.getDefault().id) return null
        return EnglishRecommendationParser.schedule(body, timeZone = zone, onSchedule = englishAnnouncements::recordSchedule)
    }

    internal suspend fun fetchEnglishRecommendations(): List<AnimeData>? =
        catalogBody("$API_BASE/en/recommendations".toHttpUrl())
            ?.let(EnglishRecommendationParser::home)

    internal suspend fun fetchDetailPicks(animeId: String, sourceId: String): List<AnimeData> {
        val path = when {
            sourceId == EnglishSource.ID && EnglishSource.pair(animeId) != null -> "en/recommendations"
            sourceId == CycaniSource.SOURCE_ID && isChineseCatalogId(animeId) -> "recommendations"
            else -> return emptyList()
        }
        val url = "$API_BASE/$path".toHttpUrl().newBuilder().addQueryParameter("exclude", animeId).build()
        val body = catalogBody(url) ?: return emptyList()
        return if (sourceId == EnglishSource.ID) {
            EnglishRecommendationParser.home(body).orEmpty().filterNot { it.id == animeId }
        } else chineseDetailPicks(body, animeId)
    }

    internal suspend fun fetchDetailRelated(animeId: String, sourceId: String): TvAnimeDetailPayload? {
        if (sourceId == EnglishSource.ID) return fetchEnglishRelated(animeId)
        if (sourceId != CycaniSource.SOURCE_ID || !isChineseCatalogId(animeId)) return null
        val url = "$API_BASE/detail".toHttpUrl().newBuilder().addPathSegment(animeId)
            .addQueryParameter("sections", "related").build()
        return catalogBody(url)?.let { chineseDetailRelated(it, animeId) }
    }

    internal suspend fun fetchEnglishRelated(
        animeId: String,
        finalEpisodeId: String? = null
    ): TvAnimeDetailPayload? {
        if (EnglishSource.pair(animeId) == null) return null
        if (finalEpisodeId != null && (currentSession() == null ||
                EnglishStream.decode(finalEpisodeId)?.showId != animeId)) return null
        val url = "$API_BASE/en/detail".toHttpUrl().newBuilder().addPathSegment(animeId)
            .apply { if (finalEpisodeId == null) addQueryParameter("sections", "related") }
            .build()
        val body = catalogBody(url) ?: return null
        return EnglishRecommendationParser.detail(body, animeId, finalEpisodeId)
    }

    internal suspend fun fetchSeriesCompletion(animeId: String): SeriesCompletion? {
        val path = when {
            EnglishSource.pair(animeId) != null -> "en/preview"
            animeId.matches(Regex("""(?:(?:cw|xf):|gg:GV)?[0-9]{1,12}""")) -> "preview"
            else -> return null
        }
        val url = "$API_BASE/$path".toHttpUrl().newBuilder().addPathSegment(animeId).build()
        return catalogBody(url)?.let { TvLibraryParser.previewCompletion(it, animeId) }
    }

    internal suspend fun catalogBody(url: okhttp3.HttpUrl): String? = withTimeoutOrNull(
        if (url.queryParameter("sections") == "related" || url.encodedPath.startsWith("/anime/api/en/detail/"))
            45_000L else 5_000L
    ) {
        val viewer = _session.value
        if (viewer?.isExpired() == true) return@withTimeoutOrNull null
        // Public browsing also works without a TV trial. Discard late responses after re-pairing.
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .get().build().withAulamaApiSession(viewer)
        try {
            // English detail already has a preview fallback. Do not delay it with a second core lookup.
            val retryList = viewer != null && url.encodedPath == "/anime/api/en/list"
            executeViewerRead(request, viewer, retry = retryList) { response, body ->
                if (_session.value != viewer || viewer?.isExpired() == true) return@executeViewerRead null
                if (response.code == 403) recordRegionBlock(response, body)
                body.takeIf { response.isSuccessful }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Failed enrichment must never cancel the parent detail or playback load.
            null
        }
    }

    suspend fun fetchTvHome(): TvHomePayload {
        val body = if (_session.value == null) {
            val request = Request.Builder().url("$API_BASE/home").get().build()
            executeResponseOnIo(request) { response, body ->
                if (response.code == 403) recordRegionBlock(response,body)
                body.takeIf { response.isSuccessful }
            }
        } else authenticatedBody("/home")
        if (body == null) return TvHomePayload()
        val weekday = Calendar.getInstance().run {
            val day = get(Calendar.DAY_OF_WEEK)
            if (day == Calendar.SUNDAY) 7 else day - 1
        }
        return TvLibraryParser.parseHome(body, weekday).let { payload ->
            val rated = withCatalogRatings(payload.recommendations + payload.todayUpdates + payload.theaterItems).associateBy { it.id }
            fun ratedItems(items: List<AnimeData>) = items.filterNot(::isSuppressedAnime).map { it.copy(rating = rated[it.id]?.rating ?: it.rating) }
            payload.copy(
                recommendations = ratedItems(payload.recommendations),
                todayUpdates = ratedItems(payload.todayUpdates),
                theaterItems = ratedItems(payload.theaterItems),
                schedule = payload.schedule?.copy(
                    timeline = payload.schedule.timeline.map { (label, items) ->
                        label to items.filterNot(::isSuppressedAnime)
                    }
                )
            )
        }
    }

    internal suspend fun notices(): List<com.jing.sakura.home.TvNotice> {
        val request = Request.Builder().url("https://aulama.org/anime/tv/announcements.json").get().build()
        return executeResponseOnIo(request) { response, body ->
            if (response.isSuccessful && body.length <= 160000)
                com.jing.sakura.home.readTvNotices(body,System.currentTimeMillis()) else emptyList()
        }
    }

    suspend fun fetchPublicTheaterItems(): List<AnimeData> {
        val request = Request.Builder()
            .url("$API_BASE/catalog/theaters")
            .header("Accept", "application/json")
            .get()
            .build()
        return executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 403 && recordRegionBlock(response, responseBody)) {
                return@executeResponseOnIo emptyList()
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("劇場版目錄請求失敗（${response.code}）")
            }
            TvLibraryParser.parseTheaterItems(responseBody)
                .filterNot(::isSuppressedAnime)
        }
    }

    suspend fun fetchPublicSchedule(): UpdateTimeLine {
        val request = Request.Builder()
            .url("$API_BASE/schedule")
            .header("Accept", "application/json")
            .get()
            .build()
        return executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 403 && recordRegionBlock(response, responseBody)) {
                throw IllegalStateException("目前網絡區域未能使用時間表")
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("時間表請求失敗（${response.code}）")
            }
            val current = Calendar.getInstance().run {
                val dayOfWeek = get(Calendar.DAY_OF_WEEK)
                (dayOfWeek + 5) % 7
            }
            TvLibraryParser.parseSchedule(responseBody, current).let { payload ->
                payload.copy(
                    timeline = payload.timeline.map { (label, items) ->
                        label to items.filterNot(::isSuppressedAnime)
                    }
                )
            }
        }
    }

    // Read the same edition as the website. Keep writes in the native TV store
    // so older clients and queued uploads retain their original episode IDs.
    private suspend fun libraryBody(path: String, sourceId: String): String? {
        val route = if (sourceId == EnglishSource.ID) "/en/$path" else "/$path?edition=zh"
        return authenticatedBody("$API_BASE$route".toHttpUrl(), retryLibraryRead = true)
    }

    /** A detail page only needs history; favorites and catalog scores must not delay it. */
    suspend fun fetchTvHistoryItem(animeId: String): TvHistoryItem? =
        libraryBody("history", if (EnglishSource.pair(animeId) != null) EnglishSource.ID else CycaniSource.SOURCE_ID)
            ?.let { TvLibraryParser.parseHistoryItems(it, includeCalendar = true, includeHidden = true, onlyAnimeId = animeId) }
            ?.firstOrNull()

    internal suspend fun fetchTvLibrary(
        page: LibraryPage = LibraryPage.Home,
        sourceId: String = CycaniSource.SOURCE_ID
    ): TvLibraryPayload = coroutineScope {
        val viewer = currentSession() ?: return@coroutineScope TvLibraryPayload()
        // A failed optional section must not make the other page look empty.
        val saved = async {
            if (page == LibraryPage.History) Result.success(emptyList()) else libraryResult { fetchFavorites(sourceId) }
        }
        val recent = libraryResult {
            val body = if (page == LibraryPage.Favorites) {
                withTimeoutOrNull(3_500L) { libraryBody("history", sourceId) }
            } else libraryBody("history", sourceId)
            body?.let { TvLibraryParser.parseHistoryItems(it, includeCalendar = page == LibraryPage.History,
                includeHidden = page == LibraryPage.Favorites, targetSource = sourceId) }
                ?.filter { it.playbackSourceId == sourceId && !isSuppressedAnime(it.anime) }
                .orEmpty()
        }
        val favorites = saved.await().getOrElse {
            if (page == LibraryPage.Favorites || recent.isFailure) throw it
            emptyList()
        }
        val rawHistoryItems = recent.getOrElse {
            if (page == LibraryPage.History) throw it
            emptyList()
        }
        if (currentSession() != viewer) return@coroutineScope TvLibraryPayload()
        val cards = favorites + rawHistoryItems.map(TvHistoryItem::anime)
        // Shared English cards already carry the English catalogue score.
        val scores = (if (sourceId == EnglishSource.ID) cards else withCatalogRatings(cards)).associateBy { it.id }
        if (currentSession() != viewer) return@coroutineScope TvLibraryPayload()
        val historyItems = rawHistoryItems.map { it.copy(anime = it.anime.copy(rating = scores[it.anime.id]?.rating.orEmpty())) }
        TvLibraryPayload(
            continueWatching = historyItems.filterNot(::isHistorySeriesCompleted).map(TvHistoryItem::anime),
            completedWatching = historyItems.filter(::isHistorySeriesCompleted).map(TvHistoryItem::anime),
            favorites = favorites.map { it.copy(rating = scores[it.id]?.rating.orEmpty()) },
            historyItems = historyItems
        )
    }

    private suspend fun <T> libraryResult(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun fetchTvAnimeDetail(animeId: String, coreOnly: Boolean = false): TvAnimeDetailPayload {
        if (animeId.isBlank()) return TvAnimeDetailPayload()
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("detail")
            .addPathSegment(animeId)
            .apply {
                if (coreOnly) addQueryParameter("stage", "core")
                else addQueryParameter("sections", "related")
            }
            .build()
        suspend fun fetch(): TvAnimeDetailPayload =
            viewingBody(url)?.let { TvLibraryParser.parseAnimeDetail(it, animeId) } ?: TvAnimeDetailPayload()
        val detail = try {
            fetch()
        } catch (error: java.io.IOException) {
            if (coreOnly) throw error
            delay(600)
            fetch()
        }
        return detail.let { payload ->
            payload.copy(
                related = payload.related.filterNot(::isSuppressedAnime),
                recommendations = payload.recommendations.filterNot(::isSuppressedAnime)
            )
        }
    }

    internal suspend fun fetchCatalogCategories(): JsonArray {
        val body = withTimeoutOrNull(15_000L) { viewingBody("$API_BASE/categories".toHttpUrl()) }
            ?: return JsonArray()
        return JsonParser.parseString(body).asJsonObject.getAsJsonArray("categories") ?: JsonArray()
    }

    suspend fun fetchCatalogPage(
        filters: Map<String, String>,
        page: Int,
        limit: Int,
        forDiscovery: Boolean = false
    ): AnimePageData? {
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("list")
            .apply {
                filters.forEach { (key, value) ->
                    if (value.isNotBlank()) addQueryParameter(key, value)
                }
                addQueryParameter("catalog_mode", "current")
                addQueryParameter("page", page.coerceAtLeast(1).toString())
                addQueryParameter("limit", limit.coerceAtLeast(1).toString())
            }
            .build()
        val body = if (forDiscovery) {
            withTimeoutOrNull(25_000L) { viewingBody(url, retryList = true) }
        } else viewingBody(url)
        if (body == null) return null
        val root = JsonParser.parseString(body).asJsonObject
        val total = root.get("total")?.asInt ?: 0
        val items = RecommendationParser.parseItems(
            root.getAsJsonArray("items") ?: JsonArray()
        ).filterNot(::isSuppressedAnime)
        return AnimePageData(
            page = page,
            hasNextPage = total > page * limit,
            animeList = items
        )
    }

    suspend fun fetchAnimeSearchPage(keyword: String, page: Int): AnimePageData? {
        val normalizedKeyword = keyword.trim()
        if (normalizedKeyword.isBlank()) {
            return AnimePageData(page = page.coerceAtLeast(1), hasNextPage = false, animeList = emptyList())
        }
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("search")
            .addQueryParameter("q", normalizedKeyword)
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .build()
        val body = viewingBody(url) ?: return null
        return RecommendationParser.parseSearchPage(body, page).let { result ->
            result.copy(animeList = result.animeList.filterNot(::isSuppressedAnime))
        }
    }

    suspend fun fetchPlaybackSegments(
        animeId: String,
        episodeId: String,
        episodeIndex: Int
    ): PlaybackSegments? {
        if (animeId.isBlank() || episodeId.isBlank() || episodeIndex < 0) return null
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("playback")
            .addPathSegment("segments")
            .addQueryParameter("animeId", animeId)
            .addQueryParameter("episodeId", episodeId)
            .addQueryParameter("episodeIndex", episodeIndex.toString())
            .build()
        return viewingBody(url)?.let { PlaybackSegmentsParser.parse(it, requireCanonical = animeId.startsWith("en:")) }
    }

    internal suspend fun fetchDetailRevision(animeId: String): String? {
        if (animeId.isBlank()) return null
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("detail-revision")
            .addPathSegment(animeId)
            .build()
        val body = viewingBody(url) ?: return null
        return runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            if (root.get("ok")?.asBoolean != true) return null
            root.get("revision")?.takeUnless { it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    internal suspend fun fetchPlaybackProviders(animeId: String): List<AulamaPlaybackProvider>? {
        if (animeId.isBlank()) return null
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("playback")
            .addPathSegment("providers")
            .addQueryParameter("animeId", animeId)
            .build()
        return viewingBody(url)?.let(PlaybackProviderParser::parseProviders)
    }

    internal suspend fun fetchPlaybackProviderSource(
        animeId: String,
        provider: String,
        episodeIndex: Int,
        forceRefresh: Boolean = false
    ): AulamaPlaybackSource? {
        val normalizedProvider = provider.trim().lowercase()
        if (
            animeId.isBlank() ||
            normalizedProvider !in PlaybackProviderParser.EXTERNAL_PROVIDERS ||
            episodeIndex !in 0..4_999
        ) {
            return null
        }
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("playback")
            .addPathSegment("provider")
            .addQueryParameter("animeId", animeId)
            .addQueryParameter("provider", normalizedProvider)
            .addQueryParameter("episodeIndex", episodeIndex.toString())
            .apply {
                if (forceRefresh) addQueryParameter("refresh", "1")
            }
            .build()
        return viewingBody(url)?.let(PlaybackProviderParser::parseSource)
    }

    /**
     * Resolves the playback URL for both signed-in and guest sessions. Video
     * bytes are fetched directly by the TV player from the returned CDN URL.
     */
    suspend fun fetchCycaniPlaybackUrl(sectionId: String, forceRefresh: Boolean = false): CycaniPlaybackUrl? {
        if (!sectionId.matches(Regex("\\d{1,12}"))) return null
        val session = _session.value
        repeat(CycaniPlaybackUrlRetryPolicy.MAX_ATTEMPTS) { attemptIndex ->
            val url = API_BASE.toHttpUrl().newBuilder()
                .addPathSegment("cycani")
                .addPathSegment("sections")
                .addPathSegment(sectionId)
                .addPathSegment("play-url")
                .apply {
                    if (forceRefresh || CycaniPlaybackUrlRetryPolicy.shouldForceRefresh(attemptIndex)) {
                        addQueryParameter("refresh", "1")
                    }
                }
                .build()
            val request = session
                ?.let { authenticatedRequest(url.toString(), it) }
                ?: trialRequest(url) ?: return null
            try {
                return executeResponseOnIo(request.get().build()) { response, responseBody ->
                    if (response.code == 401 && session != null) {
                        clearSessionFor(request.build())
                        return@executeResponseOnIo null
                    }
                    if (response.code == 403 && recordRegionBlock(response, responseBody)) {
                        return@executeResponseOnIo null
                    }
                    if (CycaniPlaybackUrlRetryPolicy.shouldRetryStatus(response.code)) {
                        throw RetryableCycaniPlaybackUrlException(response.code)
                    }
                    if (!response.isSuccessful) {
                        throw IllegalStateException("播放地址請求失敗（${response.code}）")
                    }
                    parseCycaniPlaybackUrlPayload(responseBody)
                }
            } catch (error: RetryableCycaniPlaybackUrlException) {
                val retryDelayMs = CycaniPlaybackUrlRetryPolicy.retryDelayAfter(attemptIndex)
                    ?: throw IllegalStateException("播放地址請求失敗（${error.statusCode}）")
                delay(retryDelayMs)
            }
        }
        return null
    }

    internal fun cycaniManifestBridgeUrl(sectionId: String): String? {
        return buildCycaniManifestBridgeUrl(API_BASE, sectionId)
    }

    internal suspend fun existingFavoriteIds(owner: String): Set<String>? {
        if (_session.value.historyKey != owner) return null
        val body = authenticatedBody("/favorites") ?: return null
        val root = JsonParser.parseString(body).asJsonObject
        if (root.get("ok")?.asBoolean != true || _session.value.historyKey != owner) return null
        return root.getAsJsonArray("items")?.mapNotNullTo(mutableSetOf()) { it.asJsonObject["id"]?.asString }
    }

    suspend fun fetchFavorites(sourceId: String): List<AnimeData> =
        libraryBody("favorites", sourceId)
            ?.let(TvLibraryParser::parseFavorites)
            ?.filter { it.sourceId == sourceId && !isSuppressedAnime(it) }
            .orEmpty()

    suspend fun saveFavorite(
        payload: FavoritePayload,
        expectedOwner: String = _session.value.historyKey,
        requireReceipt: Boolean = false
    ): Boolean {
        val session = _session.value?.takeIf { it.historyKey == expectedOwner } ?: return false
        val body = JsonObject().apply {
            addProperty("id", payload.id)
            addProperty("title", payload.title)
            addProperty("subtitle", payload.subtitle)
            addProperty("poster", payload.poster)
            add("tags", JsonArray().apply { payload.tags.forEach(::add) })
            addProperty("year", payload.year)
            addProperty("summary", payload.summary)
            addProperty("sourceTypeId", payload.sourceTypeId)
            addProperty("hits", payload.hits)
            addProperty("providerRating", payload.providerRating)
            payload.addedAt.takeIf(String::isNotBlank)?.let { addProperty("addedAt", it) }
            payload.updatedAt.takeIf(String::isNotBlank)?.let { addProperty("updatedAt", it) }
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest("$API_BASE/favorites", session).post(body).build()
        return executeAuthenticatedMutation(request, requireReceipt)
    }

    /** The viewer's stars, zero when unrated, or null when signed out/unavailable. */
    suspend fun fetchMyRating(animeId: String, refresh: Boolean = false): Int? {
        val session = _session.value ?: return null
        if (animeId.isBlank()) return null
        val accountEmail = session.account.email
        if (!refresh) withContext(Dispatchers.IO) { detailCache?.rating(accountEmail, animeId) }?.let { return it }
        val url = "$API_BASE/ratings".toHttpUrl().newBuilder().addQueryParameter("animeId", animeId).build()
        val body = authenticatedBody(url) ?: return null
        val score = TvLibraryParser.viewerRating(body, animeId) ?: return null
        if (_session.value?.historyKey != session.historyKey) return null
        withContext(Dispatchers.IO) { detailCache?.putRating(accountEmail, animeId, score) }
        return score
    }

    /** Saves a 1–5 star rating to the same store the web uses, so it feeds recommendations. */
    suspend fun saveRating(payload: AnimeRatingPayload, expectedOwner: String = _session.value.historyKey): Boolean {
        val session = _session.value?.takeIf { it.historyKey == expectedOwner } ?: return false
        val body = JsonObject().apply {
            addProperty("animeId", payload.animeId)
            addProperty("animeTitle", payload.animeTitle)
            addProperty("poster", payload.poster)
            addProperty("rating", payload.rating.coerceIn(1, 5))
            add("tags", JsonArray().apply { payload.tags.forEach(::add) })
            addProperty("year", payload.year)
            addProperty("sourceRating", payload.sourceRating)
            addProperty("sourceTypeId", payload.sourceTypeId)
            addProperty("summary", payload.summary)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest("$API_BASE/ratings", session).post(body).build()
        val saved = executeAuthenticatedMutation(request)
        if (saved) withContext(Dispatchers.IO) {
            detailCache?.putRating(session.account.email, payload.animeId, payload.rating.coerceIn(1, 5))
        }
        return saved
    }

    suspend fun deleteRating(animeId: String, expectedOwner: String): Boolean {
        val session = _session.value?.takeIf { it.historyKey == expectedOwner } ?: return false
        if (animeId.isBlank()) return false
        val url = "$API_BASE/ratings".toHttpUrl().newBuilder().addQueryParameter("animeId", animeId).build()
        val deleted = executeAuthenticatedMutation(authenticatedRequest(url.toString(), session).delete().build())
        if (deleted) withContext(Dispatchers.IO) {
            detailCache?.putRating(session.account.email, animeId, 0)
        }
        return deleted
    }

    suspend fun deleteFavorite(animeId: String, expectedOwner: String = _session.value.historyKey): Boolean {
        val session = _session.value?.takeIf { it.historyKey == expectedOwner } ?: return false
        val english = EnglishSource.pair(animeId) != null
        val url = API_BASE.toHttpUrl().newBuilder()
            .apply { if (english) addPathSegment("en") else addQueryParameter("edition", "zh") }
            .addPathSegment("favorites")
            .addPathSegment(animeId)
            .build()
        val request = authenticatedRequest(url.toString(), session).delete().build()
        return executeAuthenticatedMutation(request)
    }

    suspend fun syncPlaybackHistory(
        payload: PlaybackHistoryPayload,
        expectedEmail: String,
        requireReceipt: Boolean = false
    ): Boolean {
        if (expectedEmail.isBlank()) return false
        val session = _session.value?.takeIf { it.account.email.trim().equals(expectedEmail.trim(), true) } ?: return false
        val route = historyRoute(payload.animeId, payload.episodeId, payload.episodeIndex)
        val body = JsonObject().apply {
            addProperty("animeId", payload.animeId)
            addProperty("animeTitle", payload.animeTitle)
            addProperty("poster", payload.poster)
            route?.let { addProperty("provider", it.provider) }
            addProperty("episodeId", route?.section ?: payload.episodeId)
            addProperty("episodeLabel", payload.episodeLabel)
            addProperty("episodeIndex", payload.episodeIndex)
            addProperty("episodeCount", payload.episodeCount)
            addProperty("currentTime", payload.currentTimeSeconds)
            addProperty("duration", payload.durationSeconds)
            addProperty("completed", payload.completed)
            addProperty("sourceTypeId", payload.sourceTypeId)
            addProperty("playSessionId", payload.playSessionId)
            addProperty("updatedAt", payload.updatedAt)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest("$API_BASE/history", session).post(body).build()
        return executeAuthenticatedMutation(request, requireReceipt)
    }

    suspend fun fetchSearchHistory(): List<SearchHistorySyncItem>? {
        val body = authenticatedBody("/search-history") ?: return null
        return SearchHistorySyncParser.parse(body)
    }

    suspend fun saveSearchHistory(keyword: String, updatedAtEpochMs: Long): List<SearchHistorySyncItem>? {
        val session = _session.value ?: return null
        val body = JsonObject().apply {
            addProperty("keyword", keyword.trim())
            addProperty("updatedAt", CloudTimestamp.formatEpochMs(updatedAtEpochMs))
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest("$API_BASE/search-history", session).post(body).build()
        return executeSearchHistoryMutation(request)
    }

    suspend fun deleteSearchHistory(
        keyword: String,
        updatedAtEpochMs: Long = System.currentTimeMillis()
    ): List<SearchHistorySyncItem>? {
        val session = _session.value ?: return null
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("search-history")
            .addPathSegment(keyword.trim())
            .addQueryParameter("updatedAt", CloudTimestamp.formatEpochMs(updatedAtEpochMs))
            .build()
        val request = authenticatedRequest(url.toString(), session).delete().build()
        return executeSearchHistoryMutation(request)
    }

    suspend fun clearSearchHistory(
        updatedAtEpochMs: Long = System.currentTimeMillis()
    ): List<SearchHistorySyncItem>? {
        val session = _session.value ?: return null
        val url = API_BASE.toHttpUrl().newBuilder()
            .addPathSegment("search-history")
            .addQueryParameter("updatedAt", CloudTimestamp.formatEpochMs(updatedAtEpochMs))
            .build()
        val request = authenticatedRequest(url.toString(), session).delete().build()
        return executeSearchHistoryMutation(request)
    }

    internal suspend fun assistKey(session: AuthSession, challenge: ByteArray): ByteArray {
        require(challenge.size == 32 && currentSession()?.accessToken == session.accessToken)
        val body = JsonObject().apply {
            addProperty("challenge", challenge.joinToString("") { "%02x".format(it.toInt() and 255) })
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest("$API_BASE/device/assist-proof",session).post(body).build()
        return executeResponseOnIo(request) { response, json ->
            if (response.code == 401) clearSessionFor(request)
            if (response.code == 403) recordRegionBlock(response,json)
            check(response.isSuccessful && currentSession()?.accessToken == session.accessToken)
            val result = JsonParser.parseString(json).asJsonObject
            val key = result.get("key").asString
            check(result.get("ok").asBoolean && key.matches(Regex("[0-9a-f]{64}")))
            key.toByteArray(Charsets.US_ASCII)
        }
    }

    suspend fun sendRemoteHeartbeat(): Boolean {
        val session = _session.value ?: return false
        val capabilities = com.google.gson.JsonArray().apply {
            add("remote_playback")
            add("auto_next")
        }
        val body = JsonObject().apply {
            add("capabilities", capabilities)
            addProperty("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            addProperty("appVersion", BuildConfig.VERSION_NAME)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest("$API_BASE/device/heartbeat", session).post(body).build()
        return executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 401) {
                clearSessionFor(request)
                return@executeResponseOnIo false
            }
            if (response.code == 403) recordRegionBlock(response, responseBody)
            response.isSuccessful
        }
    }

    suspend fun fetchNextRemoteCommand(): RemotePlaybackCommand? {
        val session = _session.value ?: return null
        val request = authenticatedRequest("$API_BASE/device/commands/next", session).get().build()
        return executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 401) {
                clearSessionFor(request)
                return@executeResponseOnIo null
            }
            if (response.code == 403) {
                recordRegionBlock(response, responseBody)
                return@executeResponseOnIo null
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("遙控指令請求失敗（${response.code}）")
            }
            RemotePlaybackCommandParser.parse(responseBody)
        }
    }

    suspend fun acknowledgeRemoteCommand(
        commandId: String,
        status: RemoteCommandAckStatus
    ): Boolean {
        val session = _session.value ?: return false
        val body = JsonObject().apply {
            addProperty("status", status.apiValue)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = authenticatedRequest(
            "$API_BASE/device/commands/$commandId/ack",
            session
        ).post(body).build()
        return executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 401) {
                clearSessionFor(request)
                return@executeResponseOnIo false
            }
            if (response.code == 403) recordRegionBlock(response, responseBody)
            response.isSuccessful || response.code == 409
        }
    }

    suspend fun logout() {
        val existing = _session.value ?: return
        val transport = regionRouteTransport
        // End the local session first. An offline TV must not reopen the previous
        // viewer's library while the remote device-session request is in flight.
        withContext(Dispatchers.IO + NonCancellable) {
            synchronized(this@AulamaAuthRepository) {
                if (_session.value?.accessToken == existing.accessToken) clearSession()
            }
        }
        val request = authenticatedRequest("$API_BASE/device/session", existing).delete().build()
        withContext(Dispatchers.IO) {
            runCatching { transport.client.executeWithCoroutine(request.taggedFor(transport)).close() }
        }
    }

    // A late 401 for the previous viewer must not log out a newly paired account.
    @Synchronized
    private fun clearSessionFor(request: Request) {
        val session = _session.value ?: return
        if (request.header("Authorization") == "${session.tokenType} ${session.accessToken}") clearSession()
    }

    @Synchronized
    fun clearSession() {
        storage.clearSession()
        regionGrant = null
        _session.value = null
    }

    private fun authenticatedRequest(url: String, session: AuthSession): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "${session.tokenType} ${session.accessToken}")
            .header("Accept", "application/json")

    internal suspend fun episodeDanmaku(id: String, index: Int, simplified: Boolean,
                                        provider: String = "cycani", sectionId: String? = null,
                                        danmakuTrack: String? = null, durationMs: Long? = null): String? {
        val url = "$API_BASE/community/danmaku".toHttpUrl().newBuilder()
            .addQueryParameter("animeId", id).addQueryParameter("episodeIndex", index.toString())
            .addQueryParameter("provider", provider)
            .addQueryParameter("commentLanguage", if (simplified) "chs" else "cht")
            .apply {
                if (sectionId != null) addQueryParameter("episodeId", sectionId)
                if (danmakuTrack != null) addQueryParameter("danmakuTrack", danmakuTrack)
                if (durationMs != null && durationMs >= 60_000L) {
                    addQueryParameter("duration", String.format(java.util.Locale.US, "%.1f", durationMs / 1000.0))
                }
            }.build()
        return requestEpisodeDanmaku(url)
    }

    internal suspend fun chineseDanmakuForTranslation(
        id: String,
        index: Int,
        provider: String,
        durationMs: Long? = null
    ): String? {
        if (com.jing.sakura.repo.EnglishSource.pair(id) == null || index !in 0..9999 ||
            (provider != "en1" && provider != "en2")) return null
        val url = "$API_BASE/community/danmaku".toHttpUrl().newBuilder()
            .addQueryParameter("animeId", id)
            .addQueryParameter("episodeIndex", index.toString())
            .addQueryParameter("provider", provider)
            .addQueryParameter("translationSource", "zh")
            .apply {
                if (durationMs != null && durationMs >= 60_000L) {
                    addQueryParameter("duration", String.format(java.util.Locale.US, "%.1f", durationMs / 1000.0))
                }
            }
            .build()
        return requestEpisodeDanmaku(url)
    }

    private suspend fun requestEpisodeDanmaku(url: okhttp3.HttpUrl): String? {
        val session = _session.value
        // A single retry for a dropped connection or an unavailable gateway. Never
        // retry an access decision, empty episode, or a request from a previous login.
        repeat(2) { attempt ->
            if (_session.value != session) return null
            val request = session?.let { authenticatedRequest(url.toString(), it) } ?: trialRequest(url) ?: return null
            val result = try {
                executeResponseOnIo(request.get().build()) { response, body ->
                    if (response.code == 403) recordRegionBlock(response, body)
                    response.code to body.takeIf { response.isSuccessful }
                }
            } catch (_: java.io.IOException) { null }
            if (_session.value != session || (session == null && !trialActive)) return null
            if (result != null && result.first !in 500..599) return result.second
            if (attempt == 0) delay(600)
        }
        return null
    }

    internal val trialActive get() = guest?.isEnabled() == true && _session.value == null

    private fun trialRequest(url: okhttp3.HttpUrl): Request.Builder? {
        if (!url.isHttps || url.host != "aulama.org" || !url.encodedPath.startsWith("/anime/api/")) return null
        val header = guest?.trialHeader() ?: return null
        return Request.Builder().url(url).header("Accept", "application/json").header("X-Aulama-TV-Trial",header)
    }

    private suspend fun viewingBody(url: okhttp3.HttpUrl, retryList: Boolean = false): String? {
        if (_session.value != null) return authenticatedBody(url, retryLibraryRead = retryList ||
            (url.encodedPath.startsWith("/anime/api/detail/") && url.queryParameter("stage") == "core"))
        val request = trialRequest(url)?.get()?.build() ?: return null
        return executeViewerRead(request, viewer = null, retry = retryList) { response, body ->
            if (retryList && !trialActive) return@executeViewerRead null
            if (response.code == 403) recordRegionBlock(response, body)
            body.takeIf { response.isSuccessful }
        }
    }

    private suspend fun authenticatedBody(path: String): String? {
        return authenticatedBody("$API_BASE$path".toHttpUrl())
    }

    private suspend fun authenticatedBody(url: okhttp3.HttpUrl, retryLibraryRead: Boolean = false): String? {
        val session = currentSession() ?: return null
        val request = authenticatedRequest(url.toString(), session).get().build()
        return executeViewerRead(request, session, retryLibraryRead) { response, responseBody ->
            if (currentSession() != session) return@executeViewerRead null
            if (response.code == 401) {
                clearSessionFor(request)
                return@executeViewerRead null
            }
            if (response.code == 403 && recordRegionBlock(response, responseBody)) {
                return@executeViewerRead null
            }
            if (!response.isSuccessful) {
                if (response.code == 424 && url.encodedPath.endsWith("/playback/provider")) {
                    throw IllegalStateException("此線路暫時無法播放，請切換其他線路")
                }
                throw IllegalStateException("同步請求失敗（${response.code}）")
            }
            responseBody
        }
    }

    // Only opted-in GETs can retry. Release the response before waiting and never
    // replay a request under a different account or a replacement region route.
    private suspend fun executeViewerRead(
        request: Request, viewer: AuthSession?, retry: Boolean,
        handler: (okhttp3.Response, String) -> String?
    ): String? {
        if (!retry || request.method != "GET") return executeResponseOnIo(request, handler = handler)
        val discovery = request.url.encodedPath == "/anime/api/list"
        if (viewer == null && (!discovery || !trialActive)) return null
        val route = regionRouteTransport
        val start = System.nanoTime()
        var waitMs: Long? = null
        val first = try {
            executeResponseOnIo(request, libraryRead = true) { response, body ->
                if (response.code in 502..504) {
                    val retryAfter = response.header("Retry-After")
                    waitMs = if (retryAfter == null || retryAfter == "0") 600L else {
                        val seconds = DeviceAuthParser.parseRetryAfter(retryAfter, System.currentTimeMillis())
                        seconds.takeIf { it <= 2L }?.times(1_000L)
                    }
                }
                if (waitMs != null) null else handler(response, body)
            }
        } catch (error: IOException) {
            if (!discovery || (error !is SocketTimeoutException && error !is ConnectException)) throw error
            waitMs = 600L
            null
        }
        val pause = waitMs ?: return first
        // A fresh attempt needs time to complete inside the shared 25 s budget.
        if (discovery && System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(15)) return null
        delay(pause)
        if (currentSession() !== viewer || regionRouteTransport !== route || (viewer == null && !trialActive)) return null
        return executeResponseOnIo(request, libraryRead = true, handler = handler)
    }

    private suspend fun executeAuthenticatedMutation(request: Request, requireReceipt: Boolean = false): Boolean =
        executeResponseOnIo(request) { response, responseBody ->
            val viewer = currentSession() ?: return@executeResponseOnIo false
            if (request.header("Authorization") != "${viewer.tokenType} ${viewer.accessToken}") return@executeResponseOnIo false
            if (response.code == 401) {
                clearSessionFor(request)
                return@executeResponseOnIo false
            }
            if (response.code == 403) recordRegionBlock(response, responseBody)
            if (!response.isSuccessful) return@executeResponseOnIo false
            if (!requireReceipt && responseBody.isBlank()) return@executeResponseOnIo true
            runCatching {
                val receipt = JsonParser.parseString(responseBody).asJsonObject
                val accepted = receipt.get("ok")?.asBoolean
                if (requireReceipt) accepted == true && receipt.get("item")?.isJsonObject == true
                else accepted != false
            }.getOrDefault(false)
        }

    private suspend fun executeSearchHistoryMutation(request: Request): List<SearchHistorySyncItem>? =
        executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 401) {
                clearSessionFor(request)
                return@executeResponseOnIo null
            }
            if (response.code == 403 && recordRegionBlock(response, responseBody)) {
                return@executeResponseOnIo null
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("搜尋紀錄同步失敗（${response.code}）")
            }
            SearchHistorySyncParser.parse(responseBody)
        }

    private suspend fun <T> execute(request: Request, parser: (Int, String, String?) -> T): T =
        executeResponseOnIo(request) { response, responseBody ->
            if (response.code == 403) recordRegionBlock(response, responseBody)
            parser(
                response.code,
                responseBody,
                response.header("Retry-After")
            )
        }

    private suspend fun <T> executeResponseOnIo(
        request: Request,
        libraryRead: Boolean = false,
        handler: (okhttp3.Response, String) -> T
    ): T {
        val transport = regionRouteTransport
        return withContext(Dispatchers.IO) {
            val discoverList = libraryRead && request.url.encodedPath == "/anime/api/list"
            val client = when {
                discoverList -> transport.discoveryClient
                libraryRead -> transport.libraryClient
                request.url.queryParameter("sections") == "related" ->
                    transport.client.newBuilder().readTimeout(45, java.util.concurrent.TimeUnit.SECONDS).build()
                else -> transport.client
            }
            val scoped = if (request.header("X-Aulama-TV-Trial") != null) request
                else request.withAulamaApiSession(_session.value)
            val tagged = scoped.taggedFor(transport)
            if (discoverList || request.url.encodedPath == "/anime/api/categories" ||
                request.url.queryParameter("translationSource") == "zh") {
                val (response, body) = client.newCall(tagged).readDiscoveryResponse()
                return@withContext handler(response, body)
            }
            client.executeWithCoroutine(tagged).use { response ->
                handler(response, response.body?.string().orEmpty())
            }
        }
    }

    // Keep cancellation attached until the body is read. Headers alone are not a usable page.
    private suspend fun Call.readDiscoveryResponse(): Pair<Response, String> =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    continuation.resumeWith(Result.failure(e))

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use { it to it.body?.string().orEmpty() }
                    })
                }
            })
        }

    private fun Request.taggedFor(transport: RegionRouteTransport): Request = newBuilder()
        .tag(RegionRouteTag::class.java, RegionRouteTag(transport.generation))
        .build()

    private fun replaceRegionRouteTransport(): RegionRouteTransport {
        val previous = regionRouteTransport
        val replacement = RegionRouteTransport(
            client = freshRegionRouteClient(previous.client),
            generation = previous.generation + 1L
        )
        regionRouteTransport = replacement
        previous.client.dispatcher.cancelAll()
        previous.client.connectionPool.evictAll()
        previous.client.dispatcher.executorService.shutdown()
        return replacement
    }

    private fun isCurrentRegionRoute(response: okhttp3.Response): Boolean {
        val responseGeneration = response.request
            .tag(RegionRouteTag::class.java)
            ?.generation
        return isCurrentRegionRouteGeneration(
            responseGeneration = responseGeneration,
            currentGeneration = regionRouteTransport.generation
        )
    }

    @Synchronized
    private fun recordRegionBlock(
        response: okhttp3.Response,
        responseBody: String
    ): Boolean {
        if (!isCurrentRegionRoute(response)) return false
        val blocked = isRegionBlockedResponse(
            responseCode = response.code,
            markerHeader = response.header(REGION_BLOCK_HEADER),
            responseBody = responseBody
        )
        if (!blocked) return false
        regionGrant = null
        _regionBlock.value = RegionBlockState(
            countryCode = blockedCountryCode(
                headerValue = response.header(REGION_COUNTRY_HEADER),
                responseBody = responseBody
            )
        )
        return true
    }

    companion object {
        internal const val ENGLISH_ARTWORK_URL = "https://aulama.org/anime/tv/artwork/v1.json"
        internal const val API_BASE = "https://aulama.org/anime/api"
        private const val NETWORK_ERROR_MESSAGE = "網絡連線失敗，請稍後再試"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

internal fun freshRegionRouteClient(client: OkHttpClient): OkHttpClient = client.newBuilder()
    .dispatcher(Dispatcher())
    .connectionPool(ConnectionPool())
    .build()

internal fun isCurrentRegionRouteGeneration(
    responseGeneration: Long?,
    currentGeneration: Long
): Boolean = responseGeneration == null || responseGeneration == currentGeneration

data class CycaniPlaybackUrl(
    val url: String,
    val mediaKind: String = ""
)

internal object CycaniPlaybackUrlRetryPolicy {
    const val MAX_ATTEMPTS = 3

    fun shouldRetryStatus(statusCode: Int): Boolean = statusCode in setOf(408, 429, 502, 503, 504)

    fun shouldForceRefresh(attemptIndex: Int): Boolean = attemptIndex >= 1

    fun retryDelayAfter(attemptIndex: Int): Long? = when (attemptIndex) {
        0 -> 180L
        1 -> 450L
        else -> null
    }
}

private class RetryableCycaniPlaybackUrlException(val statusCode: Int) : Exception()

internal fun parseCycaniPlaybackUrlPayload(body: String): CycaniPlaybackUrl? = runCatching {
    val root = JsonParser.parseString(body).asJsonObject
    val data = root.getAsJsonObject("data")
    val url = (data
        ?.get("url")
        ?.takeUnless { it.isJsonNull }
        ?.asString
        ?: root.get("url")?.takeUnless { it.isJsonNull }?.asString).orEmpty()
    val mediaKind = data
        ?.get("mediaKind")
        ?.takeUnless { it.isJsonNull }
        ?.asString
        ?: root.get("mediaKind")?.takeUnless { it.isJsonNull }?.asString
    url.trim().takeIf(String::isNotBlank)?.let { CycaniPlaybackUrl(it, mediaKind.orEmpty().trim()) }
}.getOrNull()

internal fun parseCycaniPlaybackUrl(body: String): String? =
    parseCycaniPlaybackUrlPayload(body)?.url

internal fun buildCycaniManifestBridgeUrl(apiBase: String, sectionId: String): String? {
    if (!sectionId.matches(Regex("\\d{1,12}"))) return null
    return apiBase.toHttpUrl().newBuilder()
        .addPathSegment("cycani")
        .addPathSegment("sections")
        .addPathSegment(sectionId)
        .addPathSegment("manifest.m3u8")
        .build()
        .toString()
}
