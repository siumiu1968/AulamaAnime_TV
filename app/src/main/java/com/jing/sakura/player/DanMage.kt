package com.jing.sakura.player

import com.jing.sakura.repo.EnglishProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Public, read-only GetChat. The project uses indexed, little-endian fields.
 * See github.com/teststaybaka/danmage, interface/service.ts and interface/chat_entry.ts. */
internal object DanMage {
    private const val CRUNCHYROLL = 2
    private const val MAX_BYTES = 512 * 1024
    private val key = Regex("[a-zA-Z0-9]{6,20}/[a-z0-9][a-z0-9-]{0,200}")
    private val client by lazy {
        EnglishProvider.client.newBuilder().followRedirects(false)
            .callTimeout(3, TimeUnit.SECONDS).build()
    }

    private fun ByteBuffer.string(read: Boolean): String? {
        val size = int
        if (size == -1) return null
        require(size in 0..remaining())
        if (!read || size > 1024) {
            position(position() + size)
            return null
        }
        return String(ByteArray(size).also { get(it) }, Charsets.UTF_8)
    }

    private fun ByteBuffer.entry(watchKey: String, durationMs: Long?): Cue? {
        var platform = 0
        var video: String? = null
        var body: String? = null
        var ms = Double.NaN
        var seen = 0
        val fields = int
        require(fields in 0..8)
        repeat(fields) {
            val field = int
            require(field in 1..8 && seen and (1 shl field) == 0)
            seen = seen or (1 shl field)
            when (field) {
                1, 4, 5 -> string(false) // Skip the post ID and profile fields without decoding them.
                2 -> platform = int
                3 -> video = string(true)
                6 -> body = string(true)
                7 -> ms = double
                8 -> double // Creation date is never a media position.
            }
        }
        if (platform != CRUNCHYROLL || video != watchKey || !ms.isFinite() || ms < 0 ||
            ms >= (durationMs?.takeIf { it > 0 } ?: 24 * 60_000L)) return null
        val text = body ?: return null
        if ('\uFFFD' in text) return null
        return EnglishDanmaku.timedLine(text, durationMs, atSeconds = ms.toLong() / 1000)
            ?.copy(ms = ms.toLong(), source = CommentSource.DanMage)
    }

    internal fun parse(bytes: ByteArray, watchKey: String, durationMs: Long?): List<Cue>? {
        if (bytes.size !in 12..MAX_BYTES || !key.matches(watchKey)) return null
        return try {
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (data.int != 1 || data.int != 1) return null
            val size = data.int
            if (size !in 0..2000) return null
            val cues = (0 until size).mapNotNull { data.entry(watchKey, durationMs) }
            if (data.hasRemaining()) return null
            cues.distinctBy { it.ms to it.text.lowercase(Locale.ROOT) }.sortedBy { it.ms }
        } catch (_: BufferUnderflowException) { null }
          catch (_: IllegalArgumentException) { null }
    }

    internal fun read(watchKey: String, durationMs: Long?): List<Cue>? {
        if (!key.matches(watchKey)) return null
        val id = watchKey.toByteArray()
        val payload = ByteBuffer.allocate(20 + id.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(2).putInt(1).putInt(CRUNCHYROLL).putInt(2).putInt(id.size).put(id).array()
        val request = Request.Builder().url("https://www.danmage.com/GetChat")
            .header("User-Agent", "AulamaAnime-TV/1.0 (https://aulama.org/anime/)")
            .post(payload.toRequestBody("application/octet-stream".toMediaType())).build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                if (body.contentType()?.subtype != "octet-stream" || body.contentLength() > MAX_BYTES ||
                    body.source().request(MAX_BYTES + 1L)) return null
                parse(body.bytes(), watchKey, durationMs)
            }
        } catch (_: IOException) { null }
    }
}
