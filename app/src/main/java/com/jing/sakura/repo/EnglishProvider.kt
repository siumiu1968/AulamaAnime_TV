package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.data.Resource
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.EnglishStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Keep third-party media off the account and browser sessions. */
internal object EnglishProvider {
    private const val USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MAX_JSON_BYTES = 4L * 1024 * 1024

    val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    private val englishAudio = Regex("""(?:[:,])LANGUAGE="(?:eng|en|en-[a-z]+)"(?:,|$)""", RegexOption.IGNORE_CASE)
    private val englishSubtitle = Regex("""(?:[:,])LANGUAGE="(?:eng|en|en-[a-z]+)"(?:,|$)""", RegexOption.IGNORE_CASE)
    private val englishCaptionLabel = Regex("""^english(?:\s|$|\(|\[|-|:)""", RegexOption.IGNORE_CASE)
    private val nonDialogueCaption = Regex("""\b(?:forced|signs\s*only|signs\s*[&/]\s*songs|songs\s*[&/]\s*signs)\b""", RegexOption.IGNORE_CASE)
    private val imdbPattern = Regex("""^tt\d{5,10}$""")
    private val ipLiteral = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$|^\[.*]$""")

    internal data class DirectStream(
        val url: String,
        val pathKey: String,
        val headers: Map<String, String>
    )

    internal sealed interface SubtitleLookupTarget {
        val imdbId: String
        fun openSubtitlesUrl(): String
        data class Movie(override val imdbId: String) : SubtitleLookupTarget {
            override fun openSubtitlesUrl() = "https://opensubtitles-v3.strem.io/subtitles/movie/$imdbId.json"
        }
        data class Series(override val imdbId: String, val season: Int, val episode: Int) : SubtitleLookupTarget {
            override fun openSubtitlesUrl() = "https://opensubtitles-v3.strem.io/subtitles/series/$imdbId:$season:$episode.json"
        }
    }

    internal fun hasEnglishAudio(manifest: String): Boolean = manifest.startsWith("#EXTM3U") &&
        manifest.lineSequence().any { it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it && englishAudio.containsMatchIn(it) }

    internal fun hasEnglishSubtitles(manifest: String): Boolean = manifest.startsWith("#EXTM3U") &&
        manifest.lineSequence().any {
            it.startsWith("#EXT-X-MEDIA:") && "TYPE=SUBTITLES" in it && englishSubtitle.containsMatchIn(it) &&
                "FORCED=YES" !in it
        }

    private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.intVal(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
    private fun JsonObject.flag(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean == true

    private fun isPublicHttpsUrl(url: HttpUrl): Boolean =
        url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            '.' in url.host && !url.host.equals("localhost", ignoreCase = true) && !ipLiteral.matches(url.host)

    private fun isVipMediaUrl(url: HttpUrl): Boolean =
        url.isHttps && url.host == "vipstreams.pk" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.encodedPath == "/api/media"

    internal fun isSettlarEmbedUrl(url: HttpUrl): Boolean =
        url.isHttps && url.host == "embed.settlar.io" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && !url.queryParameter("t").isNullOrBlank()

    internal fun isSettlarMediaUrl(url: HttpUrl): Boolean =
        url.isHttps && url.host == "media.settlar.io" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty()

    internal fun isOpenSubtitlesUrl(url: HttpUrl): Boolean =
        isPublicHttpsUrl(url) && (url.host == "strem.io" || url.host.endsWith(".strem.io"))

    internal fun directStream(source: JsonObject): DirectStream? {
        val outer = source.text("url")?.toHttpUrlOrNull()?.takeIf(::isVipMediaUrl) ?: return null
        val inner = outer.queryParameter("url")?.toHttpUrlOrNull()
            ?.takeIf { isPublicHttpsUrl(it) && it.encodedPath.endsWith(".m3u8", ignoreCase = true) }
            ?: return null
        val headers = mutableMapOf("User-Agent" to "Mozilla/5.0")
        outer.queryParameter("referer")?.toHttpUrlOrNull()?.takeIf(::isPublicHttpsUrl)?.let { ref ->
            headers["Referer"] = ref.toString()
            headers["Origin"] = "${ref.scheme}://${ref.host}"
        }
        return DirectStream(
            url = inner.toString(),
            pathKey = "${inner.host.lowercase()}${inner.encodedPath}",
            headers = headers
        )
    }

    internal fun segments(source: JsonObject): PlaybackSegments? {
        fun range(key: String): Pair<Long, Long>? {
            val value = source[key]?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val start = value.text("start")?.toDoubleOrNull() ?: return null
            val end = value.text("end")?.toDoubleOrNull() ?: return null
            if (start !in 0.0..86400.0 || end !in 0.0..86400.0 || end <= start) return null
            return (start * 1000).toLong() to (end * 1000).toLong()
        }
        val intro = range("intro")
        val outro = range("outro")
        if (intro == null && outro == null) return null
        return PlaybackSegments(intro?.first, intro?.second, outro?.first, outro?.second)
    }

    internal fun captions(source: JsonObject): String? {
        if (source.text("language") != "sub") return null
        val tracks = source.get("tracks")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (element in tracks) {
            val track = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (track.text("kind") !in setOf("captions", "subtitles")) continue
            val label = track.text("label")?.trim().orEmpty()
            if (!englishCaptionLabel.containsMatchIn(label) || nonDialogueCaption.containsMatchIn(label)) continue
            val url = track.text("file")?.toHttpUrlOrNull()?.takeIf(::isVipMediaUrl) ?: continue
            val innerPath = url.queryParameter("url")?.toHttpUrlOrNull()?.encodedPath?.lowercase().orEmpty()
            // vipstreams.pk/api/media returns HTTP 400 on .ass/.ssa tracks even when format=vtt is requested.
            if (innerPath.endsWith(".ass") || innerPath.endsWith(".ssa")) continue
            var score = 0
            if (innerPath.endsWith(".vtt")) score += 100
            if (label.equals("English", ignoreCase = true)) score += 20
            if (label.contains("full", ignoreCase = true) ||
                label.contains("dialogue", ignoreCase = true) ||
                label.contains("cr english", ignoreCase = true)
            ) score += 10
            if (label.contains("honorifics", ignoreCase = true)) score -= 2
            if (track.flag("default")) score += 1
            if (score > bestScore) {
                bestScore = score
                bestUrl = url.toString()
            }
        }
        return bestUrl
    }

    internal fun settlarCaptions(session: JsonObject): String? {
        val tracks = session.get("subtitles")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (element in tracks) {
            val track = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val srclang = track.text("srclang")?.trim().orEmpty().lowercase()
            val label = track.text("label")?.trim().orEmpty()
            val isEnglish = srclang == "en" || srclang == "eng" || srclang.startsWith("en-") ||
                englishCaptionLabel.containsMatchIn(label)
            if (!isEnglish || nonDialogueCaption.containsMatchIn(label)) continue
            val url = track.text("url")?.toHttpUrlOrNull()?.takeIf(::isSettlarMediaUrl) ?: continue
            val pick = track.text("pick")?.trim()?.lowercase().orEmpty()
            var score = 0
            when (pick) {
                "plain" -> score += 100
                "both" -> score += 90
                "ass" -> score -= 40
            }
            if (track.flag("default")) score += 30
            if (label.equals("English", ignoreCase = true)) score += 25
            if (label.contains("cc", ignoreCase = true) && label.contains("dub", ignoreCase = true)) score -= 20
            if (score > bestScore) {
                bestScore = score
                bestUrl = url.toString()
            }
        }
        return bestUrl
    }

    internal fun parseAniZipTarget(root: JsonObject, aniId: Int, malId: Int, epNumber: Int): SubtitleLookupTarget? {
        val mappings = root.obj("mappings") ?: return null
        val mappedAni = mappings.intVal("anilist_id")
        if (mappedAni != aniId) return null
        val mappedMal = mappings.intVal("mal_id")
        if (mappedMal != null && mappedMal > 0 && mappedMal != malId) return null
        val imdb = mappings.text("imdb_id")?.trim().orEmpty()
        if (!imdbPattern.matches(imdb)) return null
        if (mappings.text("type").equals("MOVIE", ignoreCase = true) && epNumber == 1) {
            return SubtitleLookupTarget.Movie(imdb)
        }
        val ep = root.obj("episodes")?.obj(epNumber.toString()) ?: return null
        val season = ep.intVal("seasonNumber") ?: 1
        val episodeNum = ep.intVal("episodeNumber") ?: epNumber
        if (season !in 1..100 || episodeNum !in 1..9999) return null
        return SubtitleLookupTarget.Series(imdb, season, episodeNum)
    }

    internal fun selectOpenSubtitle(root: JsonObject): String? {
        val rows = root.get("subtitles")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (element in rows) {
            val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val lang = row.text("lang")?.trim()?.lowercase().orEmpty()
            if (lang != "eng" && lang != "en") continue
            val url = row.text("url")?.toHttpUrlOrNull()?.takeIf(::isOpenSubtitlesUrl) ?: continue
            val name = row.text("subtitleFileName")?.lowercase().orEmpty()
            if (nonDialogueCaption.containsMatchIn(name)) continue
            var score = 0
            if (row.text("SubEncoding").equals("UTF-8", ignoreCase = true)) score += 50
            if ("sdh" !in name && ".hi." !in name && "_hi_" !in name) score += 10
            if (name.endsWith(".srt")) score += 5
            if (score > bestScore) {
                bestScore = score
                bestUrl = url.toString()
            }
        }
        return bestUrl
    }

    internal fun verifySettlarBootstrap(
        root: JsonObject,
        aniId: Int,
        malId: Int,
        epNumber: Int,
        dub: Boolean
    ): String? {
        val core = root.obj("core") ?: return null
        val coreAni = core.intVal("anilistId")
        if (coreAni != aniId) return null
        val coreMal = core.intVal("malId")
        if (coreMal != null && coreMal > 0 && coreMal != malId) return null
        val langKey = if (dub) "dub" else "sub"
        val avail = root.obj("availability")
        if (avail != null && !avail.flag(langKey)) return null
        val epPkg = (root.obj("anipmPackages") ?: root.obj("packages"))
            ?.obj("episodes")?.obj(epNumber.toString())
        if (epPkg != null && !epPkg.flag(langKey)) return null
        return root.text("settlarSelection")?.takeIf { it.isNotBlank() }
    }

    private fun fetchJson(url: String, headers: Map<String, String> = emptyMap()): JsonObject? {
        val request = Request.Builder().url(url).apply {
            header("User-Agent", USER_AGENT)
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val source = body.source()
            if (source.request(MAX_JSON_BYTES + 1)) return null
            JsonParser.parseString(source.readUtf8()).takeIf { it.isJsonObject }?.asJsonObject
        }
    }

    private fun resolveOpenSubtitlesSrt(episode: EnglishEpisode): String? {
        val mappings = runCatching { fetchJson(episode.aniZipMappings) }.getOrNull() ?: return null
        val target = parseAniZipTarget(mappings, episode.aniId, episode.malId, episode.number) ?: return null
        val subJson = runCatching { fetchJson(target.openSubtitlesUrl()) }.getOrNull() ?: return null
        return selectOpenSubtitle(subJson)
    }

    private fun resolveSettlar(episode: EnglishEpisode): AnimationSource.VideoUrlResult? {
        val anipmHeaders = mapOf("Accept" to "application/json", "Referer" to "https://anipm.pk/")
        val bootstrap = runCatching { fetchJson(episode.settlarBootstrap(), anipmHeaders) }.getOrNull() ?: return null
        val selection = verifySettlarBootstrap(bootstrap, episode.aniId, episode.malId, episode.number, episode.dub)
            ?: return null
        val lang = if (episode.dub) "dub" else "sub"
        val sessionUrl = HttpUrl.Builder()
            .scheme("https")
            .host("anipm.pk")
            .addPathSegments("api/anime/settlar/session")
            .addQueryParameter("selection", selection)
            .addQueryParameter("provider", "anipm")
            .addQueryParameter("ep", episode.number.toString())
            .addQueryParameter("channel", lang)
            .addQueryParameter("telemetry", "0")
            .build()
            .toString()
        val sessionResp = runCatching { fetchJson(sessionUrl, anipmHeaders) }.getOrNull() ?: return null
        val embedUrl = sessionResp.text("embedUrl")?.toHttpUrlOrNull()?.takeIf(::isSettlarEmbedUrl) ?: return null
        val token = embedUrl.queryParameter("t") ?: return null
        val embedSessionUrl = HttpUrl.Builder()
            .scheme("https")
            .host("embed.settlar.io")
            .addPathSegments("api/embed/session")
            .addQueryParameter("t", token)
            .build()
            .toString()
        val embedHeaders = mapOf(
            "Accept" to "application/json",
            "Referer" to embedUrl.toString(),
            "Origin" to "https://embed.settlar.io"
        )
        val embedData = runCatching { fetchJson(embedSessionUrl, embedHeaders) }.getOrNull() ?: return null
        val mediaUrl = embedData.text("source")?.toHttpUrlOrNull()?.takeIf(::isSettlarMediaUrl) ?: return null
        val audioLang = embedData.text("audioLang")?.trim()?.lowercase().orEmpty()
        if (episode.dub) {
            if (!audioLang.startsWith("en")) return null
        } else {
            if (audioLang.startsWith("en")) return null
        }
        val playbackHeaders = mapOf(
            "User-Agent" to USER_AGENT,
            "Referer" to "https://embed.settlar.io/",
            "Origin" to "https://embed.settlar.io"
        )
        if (episode.dub) {
            return AnimationSource.VideoUrlResult(url = mediaUrl.toString(), headers = playbackHeaders)
        }
        // Prefer Settlar's native embedded HLS English subtitle track for exact MPEG-TS sync.
        val hasEmbeddedSubs = runCatching {
            val req = Request.Builder().url(mediaUrl).apply {
                playbackHeaders.forEach { (k, v) -> header(k, v) }
            }.build()
            client.newCall(req).execute().use { res ->
                res.isSuccessful && hasEnglishSubtitles(res.peekBody(64 * 1024L).string())
            }
        }.getOrDefault(false)
        val captionsUrl = when {
            hasEmbeddedSubs -> EnglishStream.EMBEDDED_CAPTIONS
            else -> settlarCaptions(embedData) ?: resolveOpenSubtitlesSrt(episode)
        } ?: return null
        return AnimationSource.VideoUrlResult(
            url = mediaUrl.toString(),
            headers = playbackHeaders,
            englishCaptions = captionsUrl
        )
    }

    private data class VipSubAttempt(
        val direct: DirectStream?,
        val captions: String?,
        val segments: PlaybackSegments?
    )

    private fun resolveVipStreamsSub(episode: EnglishEpisode): VipSubAttempt? {
        val info = runCatching { fetchJson(episode.hlsInfo("sub")) }.getOrNull() ?: return null
        return VipSubAttempt(
            direct = directStream(info),
            captions = captions(info),
            segments = segments(info)
        )
    }

    private fun resolveVipStreamsDub(episode: EnglishEpisode): AnimationSource.VideoUrlResult? {
        val dubInfo = runCatching { fetchJson(episode.hlsInfo("dub")) }.getOrNull() ?: return null
        val dubStream = dubInfo.takeIf { it.text("language") == "dub" }?.let(::directStream) ?: return null
        // Verify dub is distinct from the sub stream; fail closed if sub cannot be checked.
        val subInfo = runCatching { fetchJson(episode.hlsInfo("sub")) }.getOrNull() ?: return null
        val subStream = directStream(subInfo) ?: return null
        if (dubStream.pathKey == subStream.pathKey) return null
        return AnimationSource.VideoUrlResult(
            url = dubStream.url,
            headers = dubStream.headers,
            englishSegments = segments(dubInfo)
        )
    }

    private fun resolveAniflowDub(episode: EnglishEpisode): AnimationSource.VideoUrlResult? {
        for (server in listOf("yuri", "flow")) {
            val url = episode.manifest(server)
            val verified = try {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    response.isSuccessful && hasEnglishAudio(response.peekBody(64 * 1024L).string())
                }
            } catch (_: IOException) { false }
            if (verified) return AnimationSource.VideoUrlResult(url = url)
        }
        return null
    }

    suspend fun resolve(episode: EnglishEpisode): Resource<AnimationSource.VideoUrlResult> = withContext(Dispatchers.IO) {
        try {
            if (episode.dub) {
                val primary = if (episode.server == 2) resolveSettlar(episode) else resolveVipStreamsDub(episode)
                if (primary != null) return@withContext Resource.Success(primary)
                val backup = if (episode.server == 2) resolveVipStreamsDub(episode) else resolveSettlar(episode)
                if (backup != null) return@withContext Resource.Success(backup)
                resolveAniflowDub(episode)?.let { return@withContext Resource.Success(it) }
                return@withContext Resource.Error("English dub is unavailable for this episode")
            }

            if (episode.server == 2) {
                resolveSettlar(episode)?.let { return@withContext Resource.Success(it) }
                val vip = resolveVipStreamsSub(episode)
                if (vip?.direct != null) {
                    val text = vip.captions ?: resolveOpenSubtitlesSrt(episode)
                    if (text != null) {
                        return@withContext Resource.Success(
                            AnimationSource.VideoUrlResult(
                                url = vip.direct.url,
                                headers = vip.direct.headers,
                                englishCaptions = text,
                                englishSegments = vip.segments
                            )
                        )
                    }
                }
                return@withContext Resource.Error("No English subtitles for this episode")
            }

            // Server 1 (default): prefer watermark-free VipStreams (23.98fps 1080p, 4K SR & skip times).
            // Use native VTT first, then OpenSubtitles UTF-8 SRT for movies/titles without VTT, then Settlar.
            val vip = resolveVipStreamsSub(episode)
            if (vip?.direct != null) {
                val text = vip.captions ?: resolveOpenSubtitlesSrt(episode)
                if (text != null) {
                    return@withContext Resource.Success(
                        AnimationSource.VideoUrlResult(
                            url = vip.direct.url,
                            headers = vip.direct.headers,
                            englishCaptions = text,
                            englishSegments = vip.segments
                        )
                    )
                }
            }
            // Fallback to Settlar (native embedded HLS subtitles) when VipStreams or OpenSubtitles is unavailable.
            resolveSettlar(episode)?.let { return@withContext Resource.Success(it) }
            Resource.Error("No English subtitles for this episode")
        } catch (_: IOException) {
            Resource.Error("Could not load English subtitles")
        } catch (_: com.google.gson.JsonParseException) {
            Resource.Error("English subtitles unavailable")
        }
    }
}
