package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.SakuraApplication
import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.data.Resource
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.player.ExternalSubtitleTrack
import com.jing.sakura.player.SubtitleLanguageCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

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

    private val englishLanguage = Regex("""(?:en|eng)(?:-[a-z0-9]+)*""", RegexOption.IGNORE_CASE)
    private val hlsAttribute = Regex("""(?:^|,)([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
    private val englishCaptionLabel = Regex("""^english(?:\s|$|\(|\[|-|:)""", RegexOption.IGNORE_CASE)
    private val nonDialogueCaption = Regex(
        """\b(?:forced|signs?\s+only|(?:signs?\s*(?:&|/|and|\+)\s*(?:songs?|lyrics)|songs?\s*(?:&|/|and|\+)\s*signs?)|dub(?:bed)?|commentary)\b""",
        RegexOption.IGNORE_CASE
    )
    private val onlySigns = Regex("""^(?:[a-z\s]{2,20})\s*[-:(\[]?\s*(?:signs?|songs?|lyrics)\s*[)\]]?$""", RegexOption.IGNORE_CASE)
    internal fun dialogueTrack(language: String?, name: String?, forced: Boolean): Boolean =
        !forced && englishLanguage.matches(language.orEmpty().trim()) &&
            !nonDialogueCaption.containsMatchIn(name.orEmpty()) && !onlySigns.matches(name.orEmpty().trim())

    internal fun isDialogueSubtitleTrack(language: String?, name: String?, forced: Boolean): Boolean =
        !forced && !language.isNullOrBlank() &&
            !nonDialogueCaption.containsMatchIn(name.orEmpty()) && !onlySigns.matches(name.orEmpty().trim())

    private val ipLiteral = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$|^\[.*]$""")

    internal data class DirectStream(
        val url: String,
        val headers: Map<String, String>
    )

    private val vttTiming = Regex("""^(?:\d+:)?\d{2}:\d{2}\.\d{3}\s+-->\s+(?:\d+:)?\d{2}:\d{2}\.\d{3}(?:[ \t].*)?$""")

    // A provider sometimes returns an error page or an empty file with HTTP 200.
    // Only inspect the start of a standalone file. HLS segments may have no dialogue.
    internal fun hasWebVttCues(prefix: String): Boolean {
        val lines = prefix.removePrefix("\uFEFF").lineSequence().iterator()
        if (!lines.hasNext() || lines.next().substringBefore(' ').substringBefore('\t') != "WEBVTT") return false
        while (lines.hasNext()) {
            if (vttTiming.matches(lines.next()) && lines.hasNext() && lines.next().isNotBlank()) return true
        }
        return false
    }

    internal fun embeddedSubtitleLanguages(manifest: String): Set<String> {
        if (!manifest.startsWith("#EXTM3U")) return emptySet()
        return manifest.lineSequence().filter { it.startsWith("#EXT-X-MEDIA:") }.mapNotNull { line ->
            val attributes = hlsAttribute.findAll(line.substringAfter(':')).associate {
                it.groupValues[1] to it.groupValues[2].trim('"')
            }
            if (attributes["TYPE"] != "SUBTITLES" || attributes["URI"].isNullOrBlank()) return@mapNotNull null
            val lang = SubtitleLanguageCatalog.inferLanguage(attributes["LANGUAGE"], attributes["NAME"])
            if (!isDialogueSubtitleTrack(lang, attributes["NAME"], attributes["FORCED"] == "YES")) return@mapNotNull null
            lang
        }.toSet()
    }

    internal fun hasEnglishSubtitles(manifest: String): Boolean = manifest.startsWith("#EXTM3U") &&
        manifest.lineSequence().filter { it.startsWith("#EXT-X-MEDIA:") }.any { line ->
            val attributes = hlsAttribute.findAll(line.substringAfter(':')).associate {
                it.groupValues[1] to it.groupValues[2].trim('"')
            }
            attributes["TYPE"] == "SUBTITLES" && !attributes["URI"].isNullOrBlank() &&
                dialogueTrack(attributes["LANGUAGE"], attributes["NAME"], attributes["FORCED"] == "YES")
        }

    private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString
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
            headers = headers
        )
    }

    internal fun segments(source: JsonObject): PlaybackSegments? {
        val archive = source.obj("skip")?.takeIf { it.text("channel") == "sub" }
        val duration = archive?.text("dur")?.toDoubleOrNull()?.takeIf { it in 1.0..86400.0 }
            ?.let { (it * 1000).roundToLong() }
        fun range(key: String): Pair<Long, Long>? {
            val value = (archive?.obj(if (key == "intro") "op" else "ed") ?: source.obj(key)) ?: return null
            val start = value.text("start")?.toDoubleOrNull() ?: return null
            val end = value.text("end")?.toDoubleOrNull() ?: return null
            if (start !in 0.0..86400.0 || end !in 0.0..86400.0 || end <= start) return null
            if (end - start > 300.0 || duration != null && end * 1000 > duration + 1500) return null
            return (start * 1000).roundToLong() to (end * 1000).roundToLong()
        }
        val intro = range("intro")
        val outro = range("outro")
        if (intro == null && outro == null && duration == null) return null
        if (intro != null && outro != null && intro.second > outro.first) return null
        return PlaybackSegments(intro?.first, intro?.second, outro?.first, outro?.second, episodeLengthMs = duration)
    }

    internal fun captions(source: JsonObject): String? =
        allCaptions(source).firstOrNull { SubtitleLanguageCatalog.primaryCode(it.language) == "en" }?.url

    internal fun allCaptions(source: JsonObject): List<ExternalSubtitleTrack> {
        if (source.text("language") != "sub") return emptyList()
        val tracks = source.get("tracks")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        data class Candidate(val track: ExternalSubtitleTrack, val score: Int, val dedupeKey: String)
        val bestByKey = LinkedHashMap<String, Candidate>()
        for (element in tracks) {
            val track = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (track.text("kind") !in setOf("captions", "subtitles")) continue
            val label = track.text("label")?.trim().orEmpty()
            val lang = SubtitleLanguageCatalog.inferLanguage(track.text("srclang") ?: track.text("language"), label)
            if (!isDialogueSubtitleTrack(lang, label, track.flag("forced"))) continue
            val url = track.text("file")?.toHttpUrlOrNull()?.takeIf(::isVipMediaUrl) ?: continue
            val innerPath = url.queryParameter("url")?.toHttpUrlOrNull()?.encodedPath?.lowercase().orEmpty()
            // vipstreams.pk/api/media returns HTTP 400 on .ass/.ssa tracks even when format=vtt is requested.
            if (innerPath.endsWith(".ass") || innerPath.endsWith(".ssa")) continue
            var score = 0
            if (innerPath.endsWith(".vtt")) score += 100
            if (label.equals("English", ignoreCase = true) ||
                label.equals(SubtitleLanguageCatalog.baseDisplayName(lang, label), ignoreCase = true)
            ) score += 20
            if (label.contains("full", ignoreCase = true) ||
                label.contains("dialogue", ignoreCase = true) ||
                label.contains("cr english", ignoreCase = true)
            ) score += 10
            if (label.contains("honorifics", ignoreCase = true)) score -= 2
            if (track.flag("default")) score += 1
            val variant = SubtitleLanguageCatalog.variantNote(label).orEmpty().lowercase()
            val dedupeKey = "$lang|$variant"
            val candidate = Candidate(
                track = ExternalSubtitleTrack(
                    url = url.toString(),
                    language = lang,
                    label = label.ifBlank { SubtitleLanguageCatalog.baseDisplayName(lang) },
                    isDefault = SubtitleLanguageCatalog.primaryCode(lang) == "en" && track.flag("default")
                ),
                score = score,
                dedupeKey = dedupeKey
            )
            val prev = bestByKey[dedupeKey]
            if (prev == null || candidate.score > prev.score) bestByKey[dedupeKey] = candidate
        }
        val sorted = bestByKey.values.sortedWith(
            compareBy<Candidate>(
                { if (SubtitleLanguageCatalog.primaryCode(it.track.language) == "en") 0 else 1 },
                { -it.score },
                { it.track.label.lowercase() }
            )
        )
        return sorted.mapIndexed { idx, entry ->
            entry.track.copy(isDefault = idx == 0 && SubtitleLanguageCatalog.primaryCode(entry.track.language) == "en")
        }
    }

    internal fun settlarCaptions(session: JsonObject): String? =
        allSettlarCaptions(session).firstOrNull { SubtitleLanguageCatalog.primaryCode(it.language) == "en" }?.url

    internal fun allSettlarCaptions(session: JsonObject): List<ExternalSubtitleTrack> {
        val tracks = session.get("subtitles")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        data class Candidate(val track: ExternalSubtitleTrack, val score: Int, val dedupeKey: String)
        val bestByKey = LinkedHashMap<String, Candidate>()
        for (element in tracks) {
            val track = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val srclang = track.text("srclang")?.trim().orEmpty().lowercase()
            val label = track.text("label")?.trim().orEmpty()
            val language = SubtitleLanguageCatalog.inferLanguage(srclang, label)
            if (!isDialogueSubtitleTrack(language, label, track.flag("forced"))) continue
            val url = track.text("url")?.toHttpUrlOrNull()?.takeIf(::isSettlarMediaUrl) ?: continue
            val pick = track.text("pick")?.trim()?.lowercase().orEmpty()
            var score = 0
            when (pick) {
                "plain" -> score += 100
                "both" -> score += 90
                "ass" -> continue
            }
            if (track.flag("default")) score += 30
            if (label.equals("English", ignoreCase = true) ||
                label.equals(SubtitleLanguageCatalog.baseDisplayName(language, label), ignoreCase = true)
            ) score += 25
            val variant = SubtitleLanguageCatalog.variantNote(label).orEmpty().lowercase()
            val dedupeKey = "$language|$variant"
            val candidate = Candidate(
                track = ExternalSubtitleTrack(
                    url = url.toString(),
                    language = language,
                    label = label.ifBlank { SubtitleLanguageCatalog.baseDisplayName(language) },
                    isDefault = SubtitleLanguageCatalog.primaryCode(language) == "en" && track.flag("default")
                ),
                score = score,
                dedupeKey = dedupeKey
            )
            val prev = bestByKey[dedupeKey]
            if (prev == null || candidate.score > prev.score) bestByKey[dedupeKey] = candidate
        }
        val sorted = bestByKey.values.sortedWith(
            compareBy<Candidate>(
                { if (SubtitleLanguageCatalog.primaryCode(it.track.language) == "en") 0 else 1 },
                { -it.score },
                { it.track.label.lowercase() }
            )
        )
        return sorted.mapIndexed { idx, entry ->
            entry.track.copy(isDefault = idx == 0 && SubtitleLanguageCatalog.primaryCode(entry.track.language) == "en")
        }
    }

    internal fun verifySettlarBootstrap(
        root: JsonObject,
        aniId: Int,
        malId: Int,
        epNumber: Int,
        editions: EnglishEditions? = null
    ): String? {
        val ep = EnglishEpisode(aniId, malId, epNumber)
        if (!EnglishRouteCheck.valid(root, ep, bootstrap = true, editions = editions)) return null
        val avail = root.obj("availability")
        if (avail != null && !avail.flag("sub")) return null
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

    private fun resolveSettlar(episode: EnglishEpisode): AnimationSource.VideoUrlResult? {
        val anipmHeaders = mapOf("Accept" to "application/json", "Referer" to "https://anipm.pk/")
        val bootstrap = runCatching { fetchJson(episode.settlarBootstrap(), anipmHeaders) }.getOrNull() ?: return null
        val editions = if (bootstrap.obj("core")?.get("malId")?.isJsonNull == true)
            EnglishEditions.load(SakuraApplication.context) else null
        val selection = verifySettlarBootstrap(bootstrap, episode.aniId, episode.malId, episode.number, editions)
            ?: return null
        val sessionUrl = HttpUrl.Builder()
            .scheme("https")
            .host("anipm.pk")
            .addPathSegments("api/anime/settlar/session")
            .addQueryParameter("selection", selection)
            .addQueryParameter("provider", "anipm")
            .addQueryParameter("ep", episode.number.toString())
            .addQueryParameter("channel", "sub")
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
        if (englishLanguage.matches(audioLang)) return null
        val playbackHeaders = mapOf(
            "User-Agent" to USER_AGENT,
            "Referer" to "https://embed.settlar.io/",
            "Origin" to "https://embed.settlar.io"
        )
        // Prefer Settlar's native embedded HLS subtitle tracks for exact MPEG-TS sync,
        // and supplement with any extra non-duplicate JSON subtitle languages not in the manifest.
        val manifestText = runCatching {
            val req = Request.Builder().url(mediaUrl).apply {
                playbackHeaders.forEach { (k, v) -> header(k, v) }
            }.build()
            client.newCall(req).execute().use { res ->
                if (res.isSuccessful) res.peekBody(64 * 1024L).string() else ""
            }
        }.getOrDefault("")
        val hasEmbeddedSubs = hasEnglishSubtitles(manifestText)
        val jsonTracks = allSettlarCaptions(embedData)
        val captionsUrl = when {
            hasEmbeddedSubs -> EnglishStream.EMBEDDED_CAPTIONS
            else -> jsonTracks.firstOrNull { SubtitleLanguageCatalog.primaryCode(it.language) == "en" }?.url
        } ?: return null
        val externalTracks = if (hasEmbeddedSubs) {
            val embeddedLangs = embeddedSubtitleLanguages(manifestText)
            jsonTracks.filter { track ->
                track.language !in embeddedLangs &&
                    SubtitleLanguageCatalog.primaryCode(track.language) !in embeddedLangs.mapTo(HashSet()) { SubtitleLanguageCatalog.primaryCode(it) }
            }.map { it.copy(isDefault = false) }
        } else jsonTracks
        return AnimationSource.VideoUrlResult(
            url = mediaUrl.toString(),
            headers = playbackHeaders,
            englishCaptions = captionsUrl,
            englishSegments = segments(bootstrap),
            subtitleTracks = externalTracks
        )
    }

    // Only use a track supplied alongside this exact video. A title-matched SRT may be
    // timed for another cut or be drawn on top of subtitles already burned into the image.
    internal fun subtitledStream(info: JsonObject): AnimationSource.VideoUrlResult? {
        val all = allCaptions(info)
        val text = all.firstOrNull { SubtitleLanguageCatalog.primaryCode(it.language) == "en" }?.url ?: return null
        val video = directStream(info) ?: return null
        return AnimationSource.VideoUrlResult(
            url = video.url,
            headers = video.headers,
            englishCaptions = text,
            englishSegments = segments(info),
            subtitleTracks = all
        )
    }

    // A MAL-only fallback cannot distinguish season-relative numbers in a shared entry.
    internal fun canUseMalRoute(episode: EnglishEpisode): Boolean =
        !episode.dub && !EnglishEditions.requiresEditionKey(episode) && episode.aniId != 146984

    private val backupClient by lazy { client.newBuilder().callTimeout(3, TimeUnit.SECONDS).build() }

    private fun subtitledBackup(episode: EnglishEpisode): AnimationSource.VideoUrlResult? {
        if (!canUseMalRoute(episode)) return null
        for (server in listOf("yuri", "flow")) {
            val url = "https://api.aniflow.cc/meu8/mal/${episode.malId}/${episode.number}/sub?server=$server"
            val verified = try {
                backupClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    response.isSuccessful && hasEnglishSubtitles(response.peekBody(64 * 1024L).string())
                }
            } catch (_: IOException) { false }
            if (verified) return AnimationSource.VideoUrlResult(
                url = url, englishCaptions = EnglishStream.EMBEDDED_CAPTIONS
            )
        }
        return null
    }

    suspend fun resolve(episode: EnglishEpisode): Resource<AnimationSource.VideoUrlResult> = withContext(Dispatchers.IO) {
        try {
            // Both player and preview already retry the remaining playlist, retaining the
            // episode and timestamp. Do not route both entries to the same failing URL.
            val stream = if (episode.server == 2) {
                resolveSettlar(episode) ?: EnglishEditions.standalone(episode)?.let(::resolveSettlar)
                    ?: subtitledBackup(episode)
            } else {
                fetchJson(episode.hlsInfo())?.takeIf { EnglishRouteCheck.valid(it, episode, bootstrap = false) }
                    ?.let(::subtitledStream)
            }
            if (stream == null) Resource.Error("English subtitles are unavailable for this title.")
            else Resource.Success(stream)
        } catch (_: IOException) {
            Resource.Error("Couldn't load English subtitles. Please try again.")
        } catch (_: com.google.gson.JsonParseException) {
            Resource.Error("English subtitles are unavailable for this title.")
        }
    }
}
