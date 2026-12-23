package com.jing.sakura.player

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.buffer
import java.io.IOException
import java.util.ArrayDeque

private const val BLOCK = 256L * 1024
private const val SAMPLE = 64L * 1024
private val openRange = Regex("bytes=([0-9]+)-", RegexOption.IGNORE_CASE)
private val returnedRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)

internal data class Mp4Object(val url: HttpUrl, val length: Long, val validator: String, val value: String) {
    fun accepts(response: Response, start: Long, end: Long): Boolean =
        response.code == 206 && response.request.url == url && response.identityEncoding() &&
            response.header(validator) == value &&
            response.header("Content-Range").equals("bytes $start-$end/$length", true) &&
            response.body?.contentLength() == end - start + 1

    companion object {
        fun from(response: Response, start: Long): Mp4Object? {
            val url = response.request.url
            val mime = response.body?.contentType()
            if (mime?.subtype != "mp4" && !(url.encodedPath.endsWith(".mp4", true) &&
                        (mime == null || mime.subtype == "octet-stream"))) return null
            val remaining = response.body?.contentLength() ?: return null
            if (!response.identityEncoding() || remaining < 4 * BLOCK || remaining > Long.MAX_VALUE - start) return null
            val size = start + remaining
            when (response.code) {
                200 -> if (start != 0L || !response.header("Accept-Ranges").equals("bytes", true)) return null
                206 -> {
                    val fields = returnedRange.matchEntire(response.header("Content-Range").orEmpty())?.groupValues ?: return null
                    if (fields[1].toLongOrNull() != start || fields[2].toLongOrNull() != size - 1 ||
                        fields[3].toLongOrNull() != size) return null
                }
                else -> return null
            }
            // Never splice different encodes, rotating CDN objects, or weak ETags.
            val etag = response.header("ETag")
            if (etag != null) return if (etag.startsWith('"') && etag.endsWith('"'))
                Mp4Object(url, size, "ETag", etag) else null
            val modified = response.headers.getDate("Last-Modified") ?: return null
            val date = response.headers.getDate("Date") ?: return null
            if (date.time - modified.time < 60_000L) return null
            return Mp4Object(url, size, "Last-Modified", response.header("Last-Modified")!!)
        }
    }
}

/** Stream the very first bytes normally. Split only a slow, validated, seekable MP4. */
internal class ParallelMp4(
    private val client: OkHttpClient,
    private val validated: (Mp4Object) -> Unit = {},
    private val lanes: (bytesPerSecond: Long) -> Int
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (request.method != "GET" || request.header("If-Range") != null) return response
        val range = request.header("Range")
        val start = if (range == null) 0L else openRange.matchEntire(range)?.groupValues?.get(1)
            ?.toLongOrNull() ?: return response
        val file = Mp4Object.from(response, start) ?: return response
        val body = response.body ?: return response
        validated(file)
        val source = RangeReader(client, request, file, start, body.source(), lanes)
        return response.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
    }
}

private class RangeReader(
    private val client: OkHttpClient,
    private val request: Request,
    private val file: Mp4Object,
    start: Long,
    private var active: Source,
    private val lanes: (Long) -> Int
) : Source {
    private val pending = ArrayDeque<MediaReadAhead>()
    private var position = start
    private var boundary = start + SAMPLE
    private var scheduled = boundary
    private var readingOriginal = true
    private var readNanos = 0L
    private var sampled = 0L
    private var speed = 0L
    private var closed = false

    private fun requestAt(offset: Long, end: String): Request = request.newBuilder()
        .header("Range", "bytes=$offset-$end")
        .header("If-Range", file.value)
        .header("Accept-Encoding", "identity").build()

    private fun fill(count: Int) {
        while (pending.size < count && scheduled < file.length) {
            val first = scheduled
            val last = first + minOf(BLOCK, file.length - first) - 1
            val read = MediaReadAhead.start(client, requestAt(first, last.toString()), last - first + 1) {
                file.accepts(it, first, last)
            } ?: break
            pending.add(read)
            scheduled = last + 1
        }
    }

    private fun clearPending() {
        while (pending.isNotEmpty()) pending.removeFirst().cancel()
    }

    private fun singleStream(recheck: Boolean = false) {
        clearPending()
        if (!readingOriginal) {
            active.close()
            val resumed = client.newCall(requestAt(position, "")).execute()
            if (!file.accepts(resumed, position, file.length - 1)) {
                resumed.close()
                throw IOException("MP4 representation changed during ranged read")
            }
            active = resumed.body!!.source()
        }
        readingOriginal = true
        sampled = 0L
        readNanos = 0L
        boundary = if (recheck) position + minOf(BLOCK, file.length - position) else file.length
    }

    private fun advance() {
        if (readingOriginal && pending.isEmpty()) {
            speed = sampled * 1_000_000_000L / readNanos.coerceAtLeast(1)
            sampled = 0L
            readNanos = 0L
            val count = lanes(speed).coerceIn(1, 4)
            if (file.length - position < 2 * BLOCK) return singleStream()
            boundary = position + BLOCK
            scheduled = boundary
            // Probe with one extra request first. A shared Wi-Fi bottleneck can make
            // the original stream slower, in which case we can still keep it intact.
            if (count > 1) fill(1)
            return
        }
        if (pending.isEmpty()) return singleStream(recheck = true)
        if (readingOriginal && sharedLinkSlowed(speed, sampled, readNanos)) return singleStream()
        val read = pending.removeFirst()
        val response = read.take(if (readingOriginal) 250L else 2500L)
            ?: return singleStream()
        active.close()
        readingOriginal = false
        val body = response.body!!
        active = body.source()
        boundary = position + body.contentLength()
        // The current block is now in RAM. Only queued network reads count as active lanes.
        speed = (speed * 2 + read.bytesPerSecond) / 3
        val count = lanes(speed).coerceIn(1, 4)
        if (count > 1) fill(count)
    }

    override fun read(sink: Buffer, byteCount: Long): Long {
        check(!closed)
        if (byteCount == 0L) return 0
        if (position == file.length) return -1
        if (position == boundary) advance()
        val before = System.nanoTime()
        val n = active.read(sink, minOf(byteCount, boundary - position))
        if (n < 0L) throw IOException("Truncated MP4 response")
        if (readingOriginal) {
            sampled += n
            readNanos += System.nanoTime() - before
        }
        position += n
        return n
    }

    override fun timeout() = active.timeout()

    override fun close() {
        if (closed) return
        closed = true
        clearPending()
        active.close()
    }
}
