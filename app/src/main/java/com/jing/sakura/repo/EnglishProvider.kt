package com.jing.sakura.repo

import com.google.gson.JsonParser
import com.google.gson.JsonObject
import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.data.Resource
import com.jing.sakura.player.EnglishEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Keep third-party media off the account and browser sessions. */
internal object EnglishProvider {
    val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    private val englishAudio = Regex("""(?:[:,])LANGUAGE="(?:eng|en|en-[a-z]+)"(?:,|$)""", RegexOption.IGNORE_CASE)
    private val englishCaptionLabel = Regex("""^english(?:\s|$|\(|\[|-|:)""", RegexOption.IGNORE_CASE)
    private val nonDialogueCaption = Regex("""\b(?:forced|signs\s*only|signs\s*[&/]\s*songs|songs\s*[&/]\s*signs)\b""", RegexOption.IGNORE_CASE)
    private val ipLiteral = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$|^\[.*]$""")

    internal data class DirectStream(
        val url: String,
        val pathKey: String,
        val headers: Map<String, String>
    )

    internal fun hasEnglishAudio(manifest: String): Boolean = manifest.startsWith("#EXTM3U") &&
        manifest.lineSequence().any { it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it && englishAudio.containsMatchIn(it) }

    private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.flag(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean == true

    private fun isPublicHttpsUrl(url: okhttp3.HttpUrl): Boolean =
        url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            '.' in url.host && !url.host.equals("localhost", ignoreCase = true) && !ipLiteral.matches(url.host)

    private fun isVipMediaUrl(url: okhttp3.HttpUrl): Boolean =
        url.isHttps && url.host == "vipstreams.pk" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.encodedPath == "/api/media"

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

    private fun fetchHlsInfo(url: String): JsonObject? {
        val request = Request.Builder().url(url).build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else JsonParser.parseString(response.peekBody(512 * 1024L).string())
                .takeIf { it.isJsonObject }?.asJsonObject
        }
    }

    suspend fun resolve(episode: EnglishEpisode): Resource<AnimationSource.VideoUrlResult> = withContext(Dispatchers.IO) {
        try {
            if (episode.dub) {
                val dubInfo = runCatching { fetchHlsInfo(episode.hlsInfo("dub")) }.getOrNull()
                val dubStream = dubInfo?.takeIf { it.text("language") == "dub" }?.let(::directStream)
                if (dubStream != null) {
                    // Verify dub is distinct from the sub stream; fail closed if sub cannot be checked.
                    val subInfo = runCatching { fetchHlsInfo(episode.hlsInfo("sub")) }.getOrNull()
                    val subStream = subInfo?.let(::directStream)
                    if (subStream != null && dubStream.pathKey != subStream.pathKey) {
                        return@withContext Resource.Success(
                            AnimationSource.VideoUrlResult(
                                url = dubStream.url,
                                headers = dubStream.headers,
                                englishSegments = segments(dubInfo)
                            )
                        )
                    }
                    if (subStream != null) {
                        return@withContext Resource.Error("English dub is unavailable for this episode")
                    }
                }
                // Fallback: only offer an audio track explicitly identified as English.
                for (server in listOf("yuri", "flow")) {
                    val url = episode.manifest(server)
                    val verified = try {
                        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                            response.isSuccessful && hasEnglishAudio(response.peekBody(64 * 1024L).string())
                        }
                    } catch (_: IOException) { false }
                    if (verified) return@withContext Resource.Success(AnimationSource.VideoUrlResult(url = url))
                }
                return@withContext Resource.Error("No verified English audio for this episode")
            }
            val info = fetchHlsInfo(episode.hlsInfo("sub"))
                ?: return@withContext Resource.Error("English subtitles unavailable")
            val text = captions(info) ?: return@withContext Resource.Error("No English subtitles for this episode")
            val direct = directStream(info)
            val primaryUrl = direct?.url ?: episode.manifest("yuri")
            val fallbacks = if (direct != null) {
                listOf(episode.manifest("yuri"), episode.manifest("flow"))
            } else {
                listOf(episode.manifest("flow"))
            }
            Resource.Success(AnimationSource.VideoUrlResult(
                url = primaryUrl,
                headers = direct?.headers.orEmpty(),
                fallbackUrls = fallbacks,
                englishCaptions = text,
                englishSegments = segments(info)
            ))
        } catch (_: IOException) {
            Resource.Error("Could not load English subtitles")
        } catch (_: com.google.gson.JsonParseException) {
            Resource.Error("English subtitles unavailable")
        }
    }
}
