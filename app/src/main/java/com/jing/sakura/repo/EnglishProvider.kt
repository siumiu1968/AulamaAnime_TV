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
    internal fun hasEnglishAudio(manifest: String): Boolean = manifest.startsWith("#EXTM3U") &&
        manifest.lineSequence().any { it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it && englishAudio.containsMatchIn(it) }

    private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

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
        return source.get("tracks")?.takeIf { it.isJsonArray }?.asJsonArray?.firstNotNullOfOrNull { element ->
            val track = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@firstNotNullOfOrNull null
            if (track.text("kind") !in setOf("captions", "subtitles") ||
                !track.text("label").equals("English", ignoreCase = true)
            ) return@firstNotNullOfOrNull null
            val url = track.text("file")?.toHttpUrlOrNull() ?: return@firstNotNullOfOrNull null
            url.takeIf { it.isHttps && it.host == "vipstreams.pk" && it.port == 443 &&
                it.username.isEmpty() && it.password.isEmpty() && it.encodedPath == "/api/media" }?.toString()
        }
    }

    suspend fun resolve(episode: EnglishEpisode): Resource<AnimationSource.VideoUrlResult> = withContext(Dispatchers.IO) {
        try {
            if (episode.dub) {
                // Only offer an audio track explicitly identified as English. Some servers
                // silently serve a Japanese-only playlist for shows with no dub.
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
            val request = Request.Builder().url(episode.captions).build()
            val info = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else JsonParser.parseString(response.peekBody(512 * 1024L).string())
                    .takeIf { it.isJsonObject }?.asJsonObject
            } ?: return@withContext Resource.Error("English subtitles unavailable")
            val text = captions(info) ?: return@withContext Resource.Error("No English subtitles for this episode")
            Resource.Success(AnimationSource.VideoUrlResult(
                url = episode.manifest("yuri"),
                fallbackUrls = listOf(episode.manifest("flow")),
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
