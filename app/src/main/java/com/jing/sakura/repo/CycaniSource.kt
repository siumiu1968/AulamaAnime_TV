package com.jing.sakura.repo

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.AulamaPlaybackProvider
import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.auth.buildCycaniManifestBridgeUrl
import com.jing.sakura.auth.parseCycaniPlaybackUrlPayload
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePageData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.SakuraApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.home.withCurrentScheduleStatus
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import com.jing.sakura.data.Resource
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.detail.detailFinished
import com.jing.sakura.detail.isUpcomingStatus
import com.jing.sakura.extend.TraditionalChinese
import com.jing.sakura.extend.getDocument
import com.jing.sakura.extend.getHtml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import java.util.Calendar
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

class CycaniSource(
    private val okHttpClient: OkHttpClient,
    private val authRepository: AulamaAuthRepository? = null
) : AnimationSource, ProgressiveHomePageSource {

    @Volatile private var navCache: List<NavItem>? = null
    private val webPlaybackResolver by lazy { playbackResolver(forceRefresh = false) }

    private fun playbackResolver(forceRefresh: Boolean) =
        CycaniWebPlaybackResolver(
            client = okHttpClient,
            authenticatedPlayUrlResolver = { sectionId ->
                val repository = authRepository
                repository?.fetchCycaniPlaybackUrl(sectionId, forceRefresh)
                    ?: if (shouldUseDirectCycaniPlayUrlFallback(repository != null)) {
                        okHttpClient.getHtml(
                            "https://aulama.org/anime/api/cycani/sections/$sectionId/play-url"
                        ).let(::parseCycaniPlaybackUrlPayload)
                    } else {
                        null
                    }
                    ?: error("Cycani playback URL is unavailable")
            },
            manifestBridgeUrlResolver = { sectionId ->
                authRepository?.cycaniManifestBridgeUrl(sectionId)
                    ?: buildCycaniManifestBridgeUrl(AULAMA_API_BASE_URL, sectionId)
                    ?: ""
            }
        )

    override val sourceId: String
        get() = SOURCE_ID

    override val name: String
        get() = trad("次元城动画")

    override val pageSize: Int
        get() = 20

    override fun supportSearch(): Boolean = true

    override fun supportSearchByCategory(): Boolean = true

    override fun supportTimeline(): Boolean = true

    override suspend fun fetchHomePageData(): HomePageData =
        fetchHomePageDataProgressively { }

    override suspend fun fetchHomePageDataProgressively(
        onPartial: suspend (HomePageData) -> Unit
    ): HomePageData = coroutineScope {
        suspend fun rows(fetch: suspend () -> List<NamedValue<List<AnimeData>>>) = try {
            withTimeoutOrNull(12_000L) { fetch() }.orEmpty()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        val timelineGroups = async {
            rows {
                fetchUpdateTimeline().timeline.mapNotNull { (name, items) ->
                    items.takeIf { it.isNotEmpty() }?.let { NamedValue(name, it) }
                }
            }
        }
        val catalogGroups = async { rows { fetchHomeCatalogGroups() } }
        // A slow schedule, catalogue or ratings request must not hold the other rows hostage.
        val first = select {
            timelineGroups.onAwait { it }
            catalogGroups.onAwait { it }
        }
        if (first.isNotEmpty()) onPartial(HomePageData(sourceId, first))
        val rawScheduleRows = timelineGroups.await()
        val ratedSchedule = authRepository?.withCatalogRatings(rawScheduleRows.flatMap { it.value })
            .orEmpty().associateBy { it.id }
        val scheduleRows = rawScheduleRows.map { row -> row.copy(value = row.value.map { ratedSchedule[it.id] ?: it }) }
        if (scheduleRows.isNotEmpty()) {
            // If the catalogue arrived first, keep it visible while ratings load.
            val visible = if (first === rawScheduleRows) scheduleRows else scheduleRows + first
            onPartial(HomePageData(sourceId = sourceId, seriesList = visible))
        }
        val latestItems = scheduleRows.flatMap { it.value }
        val rawCatalogRows = catalogGroups.await()
        if (first.isEmpty() && scheduleRows.isEmpty() && rawCatalogRows.isNotEmpty()) {
            onPartial(HomePageData(sourceId, rawCatalogRows))
        }
        val ratedCatalog = authRepository?.withCatalogRatings(rawCatalogRows.flatMap { it.value }, refreshPosters = true)
            .orEmpty().associateBy { it.id }
        val homeGroups = scheduleRows + rawCatalogRows.map { row ->
            row.copy(value = row.value.map { ratedCatalog[it.id] ?: it })
        }.map { row ->
            row.copy(value = withCurrentScheduleStatus(row.value, latestItems))
        }

        if (homeGroups.isEmpty()) {
            throw RuntimeException(trad("次元城首页未解析到内容"))
        }

        HomePageData(sourceId = sourceId, seriesList = homeGroups)
    }

    private suspend fun fetchHomeCatalogGroups(): List<NamedValue<List<AnimeData>>> {
        val officialGroups = try {
            fetchOfficialHomeGroups()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        if (officialGroups.isNotEmpty()) return officialGroups

        val navItems = fetchNavItems()
        val preferredItems = navItems.filter { it.typeId in setOf("20", "21") }
            .ifEmpty { navItems.take(2) }
        return preferredItems.mapNotNull { navItem ->
            val page = fetchQueryPage(
                page = 1,
                params = linkedMapOf<String, String>().apply {
                    put("type_id", navItem.typeId)
                    navItem.years.firstOrNull()?.let { put("year", it) }
                }
            )
            if (page.animeList.isEmpty()) {
                null
            } else {
                NamedValue(trad(navItem.typeName), page.animeList)
            }
        }
    }

    override suspend fun fetchDetailPage(animeId: String): AnimeDetailPageData {
        if (usesAuthenticatedAulamaDetail(animeId)) {
            return fetchAulamaCatalogDetailPage(animeId)
        }
        val repository = authRepository
        if (repository != null && (repository.session.value != null || repository.trialActive)) {
            // Related items and older history entries still carry numeric legacy IDs, while
            // pc.cycback.org can return 502. Prefer the backend catalog route that maps them.
            return try {
                fetchAulamaCatalogDetailPage(animeId)
            } catch (error: CancellationException) {
                throw error
            } catch (backendError: Exception) {
                try {
                    fetchWebDetailPage(animeId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    try {
                        fetchLegacyDetailPage(animeId)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        throw backendError
                    }
                }
            }
        }
        return try {
            fetchWebDetailPage(animeId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            fetchLegacyDetailPage(animeId)
        }
    }

    private suspend fun fetchAulamaCatalogDetailPage(animeId: String): AnimeDetailPageData {
        val repository = authRepository
            ?: throw IllegalStateException("暫時未能載入動畫詳情")
        if (repository.session.value == null && !repository.trialActive) {
            throw IllegalStateException("請先登入 Aulama ID 再載入此動畫")
        }
        val detail = repository.fetchTvAnimeDetail(animeId, coreOnly = true)
        val item = detail.catalogItem?.takeIf { it.sourceId == SOURCE_ID && !isSuppressedAnime(it) }
            ?: throw IllegalStateException("暫時未能載入動畫詳情")
        val mainPlayLists = detail.cycaniPlayLists.mapIndexed { index, line ->
            AnimePlayList(
                name = if (index == 0) "cyc線路" else "cyc線路（${localizeText(line.name)}）",
                episodeList = line.episodes.map { episode ->
                    AnimePlayListEpisode(
                        episode = localizeText(episode.label),
                        episodeId = encodeEpisodePayload(
                            EpisodePayload(
                                url = "",
                                needParse = false,
                                webSectionId = episode.sectionId,
                                episodeLabel = episode.label,
                                sourceLine = line.name
                            )
                        )
                    )
                },
                defaultPlayList = index == 0
            )
        }
        val providers = detail.providerEpisodeCounts.map { (providerId, episodeCount) ->
            AulamaPlaybackProvider(
                id = providerId,
                available = episodeCount > 0,
                matchedTitle = item.title,
                episodeCount = episodeCount,
                lineCount = if (episodeCount > 0) 1 else 0,
                reason = ""
            )
        }
        val externalPlayLists = ExternalPlaybackPlaylistPolicy.playlists(
            catalogAnimeId = animeId,
            providers = providers,
            canonicalEpisodeLabels = detail.episodeLabels,
            providerEpisodeLabels = detail.providerEpisodeLabels
        ).mapIndexed { index, spec ->
            AnimePlayList(
                name = spec.displayName,
                episodeList = spec.episodes.map { episode ->
                    AnimePlayListEpisode(
                        episode = localizeText(episode.label),
                        episodeId = encodeEpisodePayload(
                            EpisodePayload(
                                url = "",
                                needParse = false,
                                sourceLine = spec.displayName,
                                externalProvider = spec.providerId,
                                externalAnimeId = episode.catalogAnimeId,
                                externalEpisodeIndex = episode.index
                            )
                        )
                    )
                },
                defaultPlayList = mainPlayLists.isEmpty() && index == 0
            )
        }
        val playLists = if (detail.catalogOnly) emptyList() else mainPlayLists + externalPlayLists
        if (playLists.isEmpty() && !detail.catalogOnly) {
            throw IllegalStateException("此動畫暫時未有可播放線路")
        }
        return AnimeDetailPageData(
            animeId = animeId,
            animeName = localizeText(item.title),
            description = selectNonJapaneseSynopsis(localizeText(item.description)),
            imageUrl = item.imageUrl,
            defaultPlayListIndex = 0,
            playLists = playLists,
            otherAnimeList = detail.related,
            seriesFinished = detail.completion.detailFinished(),
            upcoming = detail.catalogOnly && !detail.completion.finished && isUpcomingStatus(detail.completion.sourceStatus),
            infoList = buildList {
                item.year.takeIf(String::isNotBlank)?.let { add("年份：${localizeText(it)}") }
                item.tags.takeIf(String::isNotBlank)?.let { add("類型：${localizeText(it)}") }
                addAll(detail.infoList.map(::localizeText))
            }
        )
    }

    private suspend fun fetchWebDetailPage(animeId: String): AnimeDetailPageData = coroutineScope {
        val relatedItems = async {
            try {
                apiGetDataArray("$API_BASE_URL/video/prefer", linkedMapOf("vod_id" to animeId))
                    .asJsonObjects().map { parseAnimeItem(it) }
                    .filterNot { it.id == animeId || isSuppressedAnime(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
        }
        val cachedSynopsis = async {
            try {
                withTimeoutOrNull(CACHED_SYNOPSIS_TIMEOUT_MS) {
                    fetchCachedSynopsis(animeId)
                }.orEmpty()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ""
            }
        }
        val legacyDetail = apiGetDataObject("$API_BASE_URL/video/info/$animeId")
        val legacyTitle = legacyDetail.string("vod_name").ifBlank {
            throw RuntimeException(trad("未找到番劇標題"))
        }
        val legacyYear = legacyDetail.string("vod_year").ifBlank {
            throw RuntimeException(trad("未找到番劇年份"))
        }
        val detail = webPlaybackResolver.fetchDetail(
            CycaniWebTitleRequest(legacyTitle, legacyYear)
        )
        val playbackProviders = async {
            try {
                retryPlaybackProvidersOnce(PLAYBACK_PROVIDER_RETRY_DELAY_MS) {
                    authRepository?.fetchPlaybackProviders(animeId).orEmpty()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
        }
        val title = localizeText(detail.title).ifBlank {
            throw RuntimeException(trad("未找到番剧标题"))
        }
        if (isSuppressedAnimeTitle(title)) {
            throw RuntimeException(trad("此作品已下架"))
        }
        val imageUrl = detail.imageUrl.ifBlank {
            throw RuntimeException(trad("未找到番剧封面"))
        }
        val mainPlayList = detail.playLists.first().let { playList ->
            AnimePlayList(
                name = "cyc線路",
                episodeList = playList.sections.map { section ->
                    AnimePlayListEpisode(
                        episode = localizeText(section.title),
                        episodeId = encodeEpisodePayload(
                            EpisodePayload(
                                url = "",
                                needParse = false,
                                webTitle = title,
                                webYear = detail.year,
                                episodeLabel = section.title,
                                sourceLine = playList.source.title,
                                webSectionId = section.id
                            )
                        )
                    )
                },
                defaultPlayList = true
            )
        }
        val canonicalEpisodes = mainPlayList.episodeList
        val externalPlayLists = ExternalPlaybackPlaylistPolicy.playlists(
            catalogAnimeId = animeId,
            providers = playbackProviders.await(),
            canonicalEpisodeLabels = canonicalEpisodes.map(AnimePlayListEpisode::episode)
        ).map { spec ->
                AnimePlayList(
                    name = spec.displayName,
                    episodeList = spec.episodes.map { episode ->
                        AnimePlayListEpisode(
                            episode = episode.label,
                            episodeId = encodeEpisodePayload(
                                EpisodePayload(
                                    url = "",
                                    needParse = false,
                                    sourceLine = spec.displayName,
                                    externalProvider = spec.providerId,
                                    externalAnimeId = episode.catalogAnimeId,
                                    externalEpisodeIndex = episode.index
                                )
                            )
                        )
                    },
                    defaultPlayList = false
                )
            }
        val playLists = listOf(mainPlayList) + externalPlayLists
        val infoList = buildList {
            addInfo("地區", trad(detail.area))
            addInfo("年份", trad(detail.year))
            addInfo("狀態", trad(detail.state))
            addInfo("聲優／演員", detail.actor.joinToString("、").let(::localizeText))
            addInfo("導演", detail.director.joinToString("、").let(::localizeText))
            addInfo("編劇", localizeText(detail.writer))
        }
        val description = selectNonJapaneseSynopsis(
            cachedSynopsis.await(),
            localizeText(detail.description)
        )

        AnimeDetailPageData(
            animeId = animeId,
            animeName = title,
            description = description,
            imageUrl = imageUrl,
            playLists = playLists,
            infoList = infoList,
            seriesFinished = SeriesCompletion(detail.state).detailFinished(),
            otherAnimeList = relatedItems.await()
        )
    }

    private suspend fun fetchLegacyDetailPage(animeId: String): AnimeDetailPageData = coroutineScope {
        val cachedSynopsis = async {
            try {
                withTimeoutOrNull(CACHED_SYNOPSIS_TIMEOUT_MS) {
                    fetchCachedSynopsis(animeId)
                }.orEmpty()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ""
            }
        }
        val detail = apiGetDataObject("$API_BASE_URL/video/info/$animeId")
        val title = localizeText(detail.string("vod_name")).ifBlank {
            throw RuntimeException(trad("未找到番剧标题"))
        }
        if (isSuppressedAnimeTitle(title)) {
            throw RuntimeException(trad("此作品已下架"))
        }
        val originalDescription = detail.string("vod_content")
            .ifBlank { detail.string("vod_blurb") }
            .let { Jsoup.parse(it).text() }
        val imageUrl = detail.string("vod_pic").ifBlank {
            throw RuntimeException(trad("未找到番剧封面"))
        }

        val playFromArray = detail.array("vod_play_from")
        val playLists = mutableListOf<AnimePlayList>()
        for (item in playFromArray.asJsonObjects()) {
            val code = item.string("code")
            val lineName = localizeText(item.string("name"))
                .ifBlank { code }
                .normalizePlayLineName()
            if (code.isBlank()) continue

            val episodesJson = apiGetDataArray(
                "$API_BASE_URL/video/play_url",
                linkedMapOf(
                    "id" to animeId,
                    "from" to code
                )
            )

            val episodes = episodesJson.asJsonObjects().mapIndexedNotNull { index, episode ->
                val episodeName = localizeText(episode.string("name")).ifBlank { "第${index + 1}集" }
                val url = episode.string("url")
                if (url.isBlank() || isRetiredCycaniOldPcUrl(url)) {
                    null
                } else {
                    AnimePlayListEpisode(
                        episode = episodeName,
                        episodeId = encodeEpisodePayload(
                            EpisodePayload(
                                url = url,
                                needParse = episode.boolean("needParse"),
                                webTitle = title,
                                webYear = detail.string("vod_year"),
                                episodeLabel = episodeName,
                                sourceLine = lineName
                            )
                        )
                    )
                }
            }

            if (episodes.isNotEmpty()) {
                playLists += AnimePlayList(
                    name = lineName,
                    episodeList = episodes,
                    defaultPlayList = playLists.isEmpty()
                )
            }
        }

        val upcoming = playLists.isEmpty() && detail.string("vod_isend") != "1" &&
            isUpcomingStatus(detail.string("vod_remarks"))
        if (playLists.isEmpty() && !upcoming) {
            throw RuntimeException(trad("未找到播放列表"))
        }

        val related = try {
            apiGetDataArray("$API_BASE_URL/video/prefer", linkedMapOf("vod_id" to animeId))
                .asJsonObjects().map { parseAnimeItem(it) }.filterNot(::isSuppressedAnime)
        } catch (error: Exception) {
            if (error is CancellationException || !upcoming) throw error
            emptyList()
        }

        val infoList = buildList {
            addInfo("地區", trad(detail.string("vod_area")))
            addInfo("年份", trad(detail.string("vod_year")))
            addInfo("類型", trad(detail.string("vod_class")))
            addInfo("聲優／演員", localizeText(detail.string("vod_actor")))
            addInfo("導演", localizeText(detail.string("vod_director")))
            addInfo("編劇", localizeText(detail.string("vod_writer")))
            detail.string("vod_score").takeIf { it.isNotBlank() }?.let { add("評分：${trad(it)}") }
        }
        val description = selectNonJapaneseSynopsis(
            cachedSynopsis.await(),
            localizeText(originalDescription)
        )

        AnimeDetailPageData(
            animeId = animeId,
            animeName = title,
            description = description,
            imageUrl = imageUrl,
            playLists = playLists,
            otherAnimeList = related.filter { it.id != animeId },
            upcoming = upcoming,
            seriesFinished = SeriesCompletion(detail.string("vod_remarks"), detail.string("vod_isend") == "1")
                .detailFinished(),
            infoList = infoList
        )
    }

    override suspend fun searchAnimation(keyword: String, page: Int): AnimePageData {
        if (page != 1 || keyword.none { it in 'a'..'z' || it in 'A'..'Z' }) return searchPage(keyword, page)
        return coroutineScope {
            // Keep the normal search (including short names like K) and only add Chinese-source results.
            val direct = async { searchPage(keyword, page) }
            val titles = withContext(Dispatchers.IO) {
                val context = SakuraApplication.context
                EnglishSource.artwork.refresh(context.cacheDir, auth = authRepository)
                val local = try {
                    EnglishCatalog.load(context).searchName(keyword)
                } catch (_: java.io.IOException) {
                    keyword
                } catch (_: com.google.gson.JsonParseException) {
                    keyword
                }
                (EnglishSource.artwork.searchTitles(keyword) + local)
                    .filterNot { it.equals(keyword, ignoreCase = true) }.distinct().take(3)
            }
            val original = direct.await()
            fun normalized(value: String) = trad(value).lowercase().filter(Char::isLetterOrDigit)
            val existing = original.animeList.mapTo(mutableSetOf()) { normalized(it.title) }
            val extra = titles.filter { normalized(it) !in existing }.map { title ->
                async {
                    try {
                        searchPage(title, 1).animeList.filter { normalized(it.title) == normalized(title) }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
            original.copy(animeList = (original.animeList + extra).distinctBy { it.id })
        }
    }

    private suspend fun searchPage(query: String, page: Int): AnimePageData {
        val websiteSearch = try {
            authRepository?.fetchAnimeSearchPage(query, page)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (websiteSearch != null) {
            return websiteSearch.copy(
                animeList = webPlaybackResolver.refreshArtwork(
                    websiteSearch.animeList.filterNot(::isSuppressedAnime)
                )
            )
        }

        val root = apiGetRootObject(
            "$API_BASE_URL/video/search",
            linkedMapOf(
                "text" to query,
                "pg" to page.toString(),
                "limit" to pageSize.toString()
            )
        )
        ensureSuccess(root)
        val total = root.int("total")
        val items = root.array("data").asJsonObjects()
            .map { parseAnimeItem(it) }
            .filterNot(::isSuppressedAnime)
        return AnimePageData(
            page = page,
            hasNextPage = total > page * pageSize,
            animeList = webPlaybackResolver.refreshArtwork(items)
        )
    }

    override suspend fun fetchUpdateTimeline(): UpdateTimeLine = coroutineScope {
        authRepository?.let { repository ->
            try {
                repository.fetchPublicSchedule()
                    .takeIf { schedule -> schedule.timeline.any { it.second.isNotEmpty() } }
                    ?.let { return@coroutineScope it }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep the provider API as a resilient fallback for older servers.
            }
        }
        val labels = listOf(
            "週一",
            "週二",
            "週三",
            "週四",
            "週五",
            "週六",
            "週日"
        )
        val requestLimiter = Semaphore(TIMELINE_REQUEST_CONCURRENCY)
        val timeline = (1..7).map { day ->
            async {
                labels[day - 1] to requestLimiter.withPermit {
                    fetchTimelineDay(day)
                }
            }
        }.awaitAll()
        val current = Calendar.getInstance().run {
            val dayOfWeek = get(Calendar.DAY_OF_WEEK)
            (dayOfWeek + 5) % 7
        }
        val refreshed = refreshArtworkTimeline(timeline)
        UpdateTimeLine(
            current = current,
            timeline = refreshed
        )
    }

    suspend fun fetchTimelineSynopsis(animeId: String): String {
        if (animeId.isBlank()) return ""
        return withTimeoutOrNull(TIMELINE_SYNOPSIS_TIMEOUT_MS) {
            fetchCachedSynopsis(animeId)
        }.orEmpty().let(::trad)
    }

    override suspend fun fetchVideoUrl(
        animeId: String,
        episodeId: String
    ): Resource<AnimationSource.VideoUrlResult> = resolveVideoUrl(episodeId, webPlaybackResolver, forceRefresh = false)

    internal suspend fun refreshVideoUrl(episodeId: String) =
        resolveVideoUrl(episodeId, playbackResolver(forceRefresh = true), forceRefresh = true)

    private suspend fun resolveVideoUrl(
        episodeId: String, resolver: CycaniWebPlaybackResolver, forceRefresh: Boolean = false
    ): Resource<AnimationSource.VideoUrlResult> {
        return try {
            val payload = decodeEpisodePayload(episodeId)
            if (payload.externalProvider.isNotBlank()) {
                val externalSource = authRepository?.fetchPlaybackProviderSource(
                    animeId = payload.externalAnimeId,
                    provider = payload.externalProvider,
                    episodeIndex = payload.externalEpisodeIndex,
                    forceRefresh = forceRefresh
                ) ?: throw RuntimeException(trad("此線路暫時未能提供本集"))
                return Resource.Success(
                    AnimationSource.VideoUrlResult(
                        url = externalSource.url,
                        danmakuTrack = externalSource.danmakuTrack,
                        headers = CycaniWebPlaybackPolicy.playbackHeaders(
                            externalSource.url,
                            isCycaniWebSource = false
                        ),
                        fallbackUrls = externalSource.fallbackUrls
                    )
                )
            }
            val webRequest = payload.webRequestOrNull()
            val (resolvedPayload, isCycaniWebSource) = when (
                CycaniPlaybackResolutionPolicy.select(
                    directUrl = payload.url,
                    webSectionId = payload.webSectionId,
                    hasWebRequest = webRequest != null
                )
            ) {
                CycaniPlaybackResolutionPath.WEB_SECTION -> payload.copy(
                    url = resolver.resolveSection(payload.webSectionId),
                    needParse = false
                ) to true
                CycaniPlaybackResolutionPath.WEB_MATCH -> payload.copy(
                    url = resolver.resolve(requireNotNull(webRequest)),
                    needParse = false
                ) to true
                CycaniPlaybackResolutionPath.DIRECT -> payload to false
                CycaniPlaybackResolutionPath.UNAVAILABLE ->
                    throw RuntimeException(trad("此舊播放源已停用，請切換其他線路"))
            }
            if (isRetiredCycaniOldPcUrl(resolvedPayload.url)) {
                throw RuntimeException(trad("此舊播放源已停用，請切換其他線路"))
            }
            val finalUrl = if (resolvedPayload.needParse) {
                val parsed = apiGetRootObject(resolvedPayload.url)
                ensureSuccess(parsed)
                parsed.string("url").ifBlank { throw RuntimeException(trad("获取到的视频链接为空")) }
            } else {
                resolvedPayload.url.ifBlank { throw RuntimeException(trad("获取到的视频链接为空")) }
            }
            if (isRetiredCycaniOldPcUrl(finalUrl)) {
                throw RuntimeException(trad("此舊播放源已停用，請切換其他線路"))
            }

            Resource.Success(
                AnimationSource.VideoUrlResult(
                    url = finalUrl,
                    headers = CycaniWebPlaybackPolicy.playbackHeaders(
                        finalUrl,
                        isCycaniWebSource = isCycaniWebSource
                    )
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Resource.Error(e.message ?: trad("加载视频失败"))
        }
    }

    private fun basicNavigation() = listOf(NavItem("20", "TV番組", emptyList(), emptyList()),
        NavItem("21", "劇場番組", emptyList(), emptyList()))

    // The current catalogue has stable type IDs. Its optional genre and year lists can arrive later.
    internal fun initialDiscoveryGroups(): List<VideoCategoryGroup>? =
        if (authRepository != null && (authRepository.session.value != null || authRepository.trialActive))
            categoryGroups(navCache ?: basicNavigation()) else null

    override suspend fun getVideoCategories() = categoryGroups(fetchNavItems())

    private fun categoryGroups(navItems: List<NavItem>): List<VideoCategoryGroup> {
        if (navItems.isEmpty()) return emptyList()

        val typeCategories = navItems.map {
            VideoCategory(label = it.typeName, value = it.typeId)
        }

        return listOf(
            VideoCategoryGroup.NormalCategoryGroup(
                name = "番劇類型",
                key = "type_id",
                defaultValue = typeCategories.first().value,
                categories = typeCategories
            ),
            VideoCategoryGroup.DynamicCategoryGroup(
                name = "題材",
                key = "class",
                dependsOnKey = listOf("type_id")
            ) { selected ->
                val navItem = navItems.firstOrNull { it.typeId == selected.valueOf("type_id") } ?: navItems.first()
                VideoCategoryGroup.NormalCategoryGroup(
                    name = "題材",
                    key = "class",
                    defaultValue = "",
                    categories = listOf(VideoCategory("全部", "")) +
                        navItem.classes.map { VideoCategory(trad(it), it) }
                )
            },
            VideoCategoryGroup.DynamicCategoryGroup(
                name = "年份",
                key = "year",
                dependsOnKey = listOf("type_id")
            ) { selected ->
                val navItem = navItems.firstOrNull { it.typeId == selected.valueOf("type_id") } ?: navItems.first()
                VideoCategoryGroup.NormalCategoryGroup(
                    name = "年份",
                    key = "year",
                    defaultValue = "",
                    categories = listOf(VideoCategory("全部", "")) +
                        navItem.years.map { VideoCategory(trad(it), it) }
                )
            }
        )
    }

    override suspend fun queryByCategory(
        categories: List<NamedValue<String>>,
        page: Int
    ): AnimePageData {
        val params = linkedMapOf<String, String>()
        categories.forEach { selected ->
            if (selected.value.isNotBlank()) {
                params[selected.name] = selected.value
            }
        }
        if (!params.containsKey("type_id")) {
            fetchNavItems().firstOrNull()?.let { params["type_id"] = it.typeId }
        }
        return fetchQueryPage(page = page, params = params, forDiscovery = true)
    }

    private suspend fun fetchOfficialHomeGroups(): List<NamedValue<List<AnimeData>>> {
        val doc = okHttpClient.getDocument(WEB_BASE_URL) {
            header("User-Agent", DESKTOP_USER_AGENT)
            header("Accept-Language", "zh-CN,zh;q=0.9")
            header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        }
        val preferredSections = linkedMapOf(
            "TV番组" to trad("TV 番組"),
            "剧场番组" to trad("劇場番組")
        )
        return doc.select("h4.title-h").mapNotNull { titleElement ->
            val normalizedTitle = normalizeSectionName(titleElement.text())
            val displayTitle = preferredSections[normalizedTitle] ?: return@mapNotNull null
            val titleRow = titleElement.parents().firstOrNull { "title" in it.classNames() }
                ?: return@mapNotNull null
            var contentRow = titleRow.nextElementSibling()
            while (contentRow != null && "public-r" !in contentRow.classNames()) {
                contentRow = contentRow.nextElementSibling()
            }
            val animeList = contentRow
                ?.select("div.public-list-box.public-pic-b")
                ?.mapNotNull { parseOfficialHomeItem(it, displayTitle) }
                ?.filterNot(::isSuppressedAnime)
                .orEmpty()
            animeList.takeIf { it.isNotEmpty() }?.let {
                NamedValue(displayTitle, it)
            }
        }
    }

    private suspend fun fetchQueryPage(
        page: Int,
        params: LinkedHashMap<String, String>,
        forDiscovery: Boolean = false
    ): AnimePageData {
        if (authRepository != null && (authRepository.session.value != null || authRepository.trialActive)) {
            val syncedPage = authRepository.fetchCatalogPage(params, page, pageSize, forDiscovery)
                ?: throw IllegalStateException("暫時未能載入最新發現頁內容")
            return syncedPage.copy(
                animeList = syncedPage.animeList.filterNot(::isSuppressedAnime)
            )
        }

        val upstreamParams = LinkedHashMap(params)
        upstreamParams.remove("type_id")?.takeIf(String::isNotBlank)?.let {
            upstreamParams["tid"] = it
        }
        val root = apiGetRootObject(
            "$API_BASE_URL/video/query",
            LinkedHashMap<String, String>().apply {
                putAll(upstreamParams)
                put("page", page.toString())
                put("limit", pageSize.toString())
            }
        )
        ensureSuccess(root)
        val total = root.int("total")
        val items = root.array("data").asJsonObjects()
            .map { parseAnimeItem(it) }
            .filterNot(::isSuppressedAnime)
        return AnimePageData(
            page = page,
            hasNextPage = total > page * pageSize,
            animeList = webPlaybackResolver.refreshArtwork(items)
        )
    }

    private suspend fun refreshArtworkTimeline(
        timeline: List<Pair<String, List<AnimeData>>>
    ): List<Pair<String, List<AnimeData>>> {
        if (timeline.isEmpty()) return timeline
        val refreshed = webPlaybackResolver.refreshArtwork(timeline.flatMap { it.second })
        var cursor = 0
        return timeline.map { (label, items) ->
            val next = refreshed.slice(cursor until cursor + items.size)
            cursor += items.size
            label to next
        }
    }

    private suspend fun fetchNavItems(): List<NavItem> {
        navCache?.let { return it }

        if (authRepository != null && (authRepository.session.value != null || authRepository.trialActive)) {
            val categories = try {
                authRepository.fetchCatalogCategories().asJsonObjects().mapNotNull { item ->
                    fun values(key: String) = item.array(key).asJsonObjects().map { it.string("value").trim() }
                        .filter(::isFilterValue).distinct()
                    val id = item.string("id")
                    val name = item.string("name")
                    if (id.isBlank() || name.isBlank()) null
                    else NavItem(id, trad(name), values("classes"), values("years"))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            if (categories.isNotEmpty()) {
                navCache = categories
                return categories
            }
            // A failed filter request must not prevent the list request, or poison the cache.
            return basicNavigation()
        }

        val data = apiGetDataArray("$API_BASE_URL/index/nav")
        val items = data.asJsonObjects().mapNotNull { item ->
            val typeId = item.string("type_id")
            val typeName = item.string("type_name")
            if (typeId.isBlank() || typeName.isBlank()) {
                null
            } else {
                val typeExtend = item.objectOrNull("type_extend")
                NavItem(
                    typeId = typeId,
                    typeName = trad(typeName),
                    classes = splitCsv(typeExtend?.string("class").orEmpty()).map(::trad),
                    years = splitCsv(typeExtend?.string("year").orEmpty()).map(::trad)
                )
            }
        }

        navCache = items
        return items
    }

    private suspend fun fetchTimelineDay(day: Int): List<AnimeData> {
        var lastError: Exception? = null
        repeat(TIMELINE_REQUEST_ATTEMPTS) { attempt ->
            try {
                return apiGetDataArray(
                    "$API_BASE_URL/video/weekday_list",
                    linkedMapOf("day" to day.toString())
                ).asJsonObjects()
                    .map { parseAnimeItem(it) }
                    .filterNot(::isSuppressedAnime)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastError = error
                if (attempt < TIMELINE_REQUEST_ATTEMPTS - 1) {
                    delay(TIMELINE_RETRY_DELAY_MS * (attempt + 1))
                }
            }
        }
        throw lastError ?: RuntimeException(trad("時間表載入失敗"))
    }

    private fun parseAnimeItem(item: JsonObject): AnimeData {
        val animeId = item.string("vod_id")
        val title = trad(item.string("name").ifBlank { item.string("vod_name") })
        return AnimeData(
            id = animeId,
            url = "$API_BASE_URL/video/info/$animeId",
            title = title,
            currentEpisode = trad(item.string("remarks").ifBlank { item.string("vod_remarks") }),
            imageUrl = item.string("pic").ifBlank { item.string("vod_pic") },
            description = trad(item.string("blurb").ifBlank { item.string("vod_content") }),
            tags = trad(item.string("class").ifBlank { item.string("vod_class") }),
            sourceId = sourceId,
            year = trad(item.string("year").ifBlank { item.string("vod_year") })
        )
    }

    private fun parseOfficialHomeItem(card: Element, sectionTitle: String): AnimeData? {
        val link = card.selectFirst("a.public-list-exp") ?: return null
        val href = link.attr("href")
        val animeId = extractAnimeId(href)
        val image = card.selectFirst("img")
        val title = trad(
            link.attr("title")
                .ifBlank { card.selectFirst("a.time-title")?.text().orEmpty() }
        )
        if (animeId.isBlank() || title.isBlank()) return null
        return AnimeData(
            id = animeId,
            url = "$API_BASE_URL/video/info/$animeId",
            title = title,
            currentEpisode = trad(
                card.selectFirst(".public-list-subtitle")?.text().orEmpty()
            ),
            imageUrl = image?.attr("data-src").orEmpty().ifBlank { image?.attr("src").orEmpty() },
            description = "",
            tags = sectionTitle,
            sourceId = sourceId
        )
    }

    private suspend fun apiGetRootObject(
        url: String,
        params: Map<String, String> = emptyMap()
    ): JsonObject {
        val targetUrl = buildUrl(url, params)
        val body = okHttpClient.getHtml(targetUrl) {
            defaultHeaders()
        }
        return JsonParser.parseString(body).asJsonObject
    }

    private suspend fun apiGetDataObject(
        url: String,
        params: Map<String, String> = emptyMap()
    ): JsonObject {
        val root = apiGetRootObject(url, params)
        ensureSuccess(root)
        return root.objectOrNull("data") ?: throw RuntimeException(trad("响应中缺少 data"))
    }

    private suspend fun apiGetDataArray(
        url: String,
        params: Map<String, String> = emptyMap()
    ): JsonArray {
        val root = apiGetRootObject(url, params)
        ensureSuccess(root)
        return root.array("data")
    }

    private fun ensureSuccess(root: JsonObject) {
        if (root.int("code") != 200) {
            throw RuntimeException(trad(root.string("msg").ifBlank { "請求失敗" }))
        }
    }

    private fun buildUrl(url: String, params: Map<String, String>): String {
        if (params.isEmpty()) return url
        val builder = url.toHttpUrl().newBuilder()
        params.forEach { (key, value) ->
            builder.addQueryParameter(key, value)
        }
        return builder.build().toString()
    }

    private fun JsonArray.asJsonObjects(): List<JsonObject> =
        mapNotNull { element ->
            if (element.isJsonObject) element.asJsonObject else null
        }

    private fun JsonObject.string(name: String): String {
        val element = get(name) ?: return ""
        if (element.isJsonNull) return ""
        return element.asString
    }

    private fun JsonObject.int(name: String): Int {
        val element = get(name) ?: return 0
        if (element.isJsonNull) return 0
        return runCatching { element.asInt }
            .getOrElse { element.asString.toIntOrNull() ?: 0 }
    }

    private fun JsonObject.boolean(name: String): Boolean {
        val element = get(name) ?: return false
        if (element.isJsonNull) return false
        return when {
            element.isJsonPrimitive && element.asJsonPrimitive.isBoolean -> element.asBoolean
            else -> element.asString.equals("true", ignoreCase = true)
        }
    }

    private fun JsonObject.array(name: String): JsonArray {
        val element = get(name) ?: return JsonArray()
        if (!element.isJsonArray) return JsonArray()
        return element.asJsonArray
    }

    private fun JsonObject.objectOrNull(name: String): JsonObject? {
        val element = get(name) ?: return null
        return if (element.isJsonObject) element.asJsonObject else null
    }

    private fun splitCsv(raw: String): List<String> =
        raw.split(',')
            .map { it.trim() }
            .filter(::isFilterValue)

    // Both the legacy CSV and the current category API can include this notice as a genre.
    private fun isFilterValue(value: String): Boolean =
        value.isNotBlank() && value != "分类资源不代表全部资源" && value != "分類資源不代表全部資源"

    private fun MutableList<String>.addInfo(label: String, value: String) {
        if (value.isNotBlank()) {
            add("$label：$value")
        }
    }

    private fun List<NamedValue<String>>.valueOf(key: String): String? =
        firstOrNull { it.name == key }?.value

    private fun normalizeSectionName(name: String): String =
        name.replace("\\s+".toRegex(), "")

    private fun extractAnimeId(href: String): String =
        "/bangumi/(\\d+)\\.html".toRegex().find(href)?.groupValues?.getOrNull(1).orEmpty()

    private fun encodeEpisodePayload(payload: EpisodePayload): String {
        val raw = JsonObject().apply {
            addProperty("u", payload.url)
            addProperty("p", payload.needParse)
            addProperty("wt", payload.webTitle)
            addProperty("wy", payload.webYear)
            addProperty("e", payload.episodeLabel)
            addProperty("s", payload.sourceLine)
            addProperty("ws", payload.webSectionId)
            addProperty("xp", payload.externalProvider)
            addProperty("xa", payload.externalAnimeId)
            addProperty("xi", payload.externalEpisodeIndex)
        }.toString()
        return PAYLOAD_PREFIX + raw.encodeUtf8().base64()
    }

    // Only forward the public line and numeric section, never the playback payload or URL.
    internal fun danmakuRoute(episodeId: String): Pair<String, String?> {
        val payload = runCatching { decodeEpisodePayload(episodeId) }.getOrNull()
        val provider = payload?.externalProvider?.takeIf {
            it in com.jing.sakura.auth.PlaybackProviderParser.EXTERNAL_PROVIDERS
        } ?: SOURCE_ID
        return provider to payload?.webSectionId?.takeIf { provider == SOURCE_ID && it.matches(Regex("[0-9]{1,16}")) }
    }

    private fun decodeEpisodePayload(episodeId: String): EpisodePayload {
        if (!episodeId.startsWith(PAYLOAD_PREFIX)) {
            return EpisodePayload(url = episodeId, needParse = false)
        }
        val raw = requireNotNull(episodeId.removePrefix(PAYLOAD_PREFIX).decodeBase64()) {
            "播放集數資料無效"
        }.utf8()
        val json = JsonParser.parseString(raw).asJsonObject
        return EpisodePayload(
            url = json.string("u"),
            needParse = json.boolean("p"),
            webTitle = json.string("wt"),
            webYear = json.string("wy"),
            episodeLabel = json.string("e"),
            sourceLine = json.string("s"),
            webSectionId = json.string("ws"),
            externalProvider = json.string("xp"),
            externalAnimeId = json.string("xa"),
            externalEpisodeIndex = json.int("xi")
        )
    }

    private suspend fun fetchCachedSynopsis(animeId: String): String {
        val url = AULAMA_API_BASE_URL.toHttpUrl()
            .newBuilder()
            .addPathSegment("synopsis")
            .addPathSegment(animeId)
            .build()
            .toString()
        val root = JsonParser.parseString(
            okHttpClient.getHtml(url) {
                header("User-Agent", DESKTOP_USER_AGENT)
                header("Accept-Language", "zh-TW,zh;q=0.9")
                header("Accept", "application/json")
            }
        ).asJsonObject
        return if (root.boolean("ok")) {
            selectNonJapaneseSynopsis(
                root.string("summaryZhHant"),
                root.string("summary"),
                root.string("summaryOriginal")
            )
        } else {
            ""
        }
    }

    private fun localizeText(text: String): String = trad(text.trim())

    private fun String.normalizePlayLineName(): String {
        val value = trim()
        return if (
            value.equals("CYC", ignoreCase = true) ||
            value.startsWith("CYC_", ignoreCase = true) ||
            value.startsWith("CYC-", ignoreCase = true)
        ) {
            "cyc線路"
        } else {
            value
        }
    }

    private data class NavItem(
        val typeId: String,
        val typeName: String,
        val classes: List<String>,
        val years: List<String>
    )

    private data class EpisodePayload(
        val url: String,
        val needParse: Boolean,
        val webTitle: String = "",
        val webYear: String = "",
        val episodeLabel: String = "",
        val sourceLine: String = "",
        val webSectionId: String = "",
        val externalProvider: String = "",
        val externalAnimeId: String = "",
        val externalEpisodeIndex: Int = -1
    ) {
        fun webRequestOrNull(): CycaniWebEpisodeRequest? =
            if (webTitle.isBlank() || webYear.isBlank() || episodeLabel.isBlank()) null
            else CycaniWebEpisodeRequest(webTitle, webYear, episodeLabel, sourceLine)
    }

    private val defaultHeaders: okhttp3.Request.Builder.() -> Unit = {
        header("User-Agent", DESKTOP_USER_AGENT)
        header("Accept-Language", "zh-CN,zh;q=0.9")
        header("Accept", "application/json,text/plain,*/*")
    }

    companion object {
        const val SOURCE_ID = "cycani"
        private const val API_BASE_URL = "https://pc.cycback.org"
        private const val AULAMA_API_BASE_URL = "https://aulama.org/anime/api"
        private const val TIMELINE_REQUEST_CONCURRENCY = 2
        private const val TIMELINE_REQUEST_ATTEMPTS = 2
        private const val TIMELINE_RETRY_DELAY_MS = 320L
        private const val PLAYBACK_PROVIDER_RETRY_DELAY_MS = 300L
        private const val WEB_BASE_URL = "https://www.cycani.org/"
        private const val CACHED_SYNOPSIS_TIMEOUT_MS = 6_000L
        private const val TIMELINE_SYNOPSIS_TIMEOUT_MS = 4_000L
        private const val PAYLOAD_PREFIX = "cycapi:"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) cyc-desktop/1.0.8 Chrome/128.0.6613.36 Electron/32.0.1 Safari/537.36"
    }

    private fun trad(text: String): String = TraditionalChinese.convert(text)
}

internal fun shouldUseDirectCycaniPlayUrlFallback(hasAuthRepository: Boolean): Boolean =
    !hasAuthRepository

internal suspend fun <T> retryPlaybackProvidersOnce(
    retryDelayMs: Long,
    request: suspend () -> T
): T = try {
    request()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    delay(retryDelayMs.coerceAtLeast(0L))
    request()
}

internal fun usesAuthenticatedAulamaDetail(animeId: String): Boolean =
    animeId.isNotBlank() && !animeId.all { it in '0'..'9' }
