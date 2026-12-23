package com.jing.sakura.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8

/** One cancellable, low-priority download per active episode. A new foreground open wins. */
@UnstableApi
internal class EpisodePreload(
    private val client: OkHttpClient,
    private val headers: Map<String, String>,
    namespace: String,
    private val hls: HlsLookahead?,
    private val full: () -> Boolean,
    private val spare: () -> Boolean
) {
    private val prefix = (namespace + headers.toSortedMap()).encodeUtf8().sha256().hex()
    @Volatile var mp4: Mp4Object? = null
    @Volatile private var position = 0L
    private var job: Job? = null
    private var pending: MediaReadAhead? = null
    fun key(spec: DataSpec) = (prefix + spec.uri).encodeUtf8().sha256().hex()
    fun accepts(spec: DataSpec) = full() && spec.httpMethod == DataSpec.HTTP_METHOD_GET &&
        (hls?.contains(spec) ?: true)
    fun canRecord(spec: DataSpec) = accepts(spec) && (hls != null || mp4 != null)

    @Synchronized fun cancel() {
        job?.cancel()
        job = null
        pending?.cancel()
        pending = null
    }

    fun progress(offset: Long) { if (hls == null) position = offset }

    @Synchronized fun move(spec: DataSpec) {
        cancel()
        position = spec.position
        if (!accepts(spec)) return
        job = CoroutineScope(Dispatchers.IO).launch {
            var cursor = spec
            var bytes = 0L
            while (isActive && bytes < EPISODE_CACHE_LIMIT) {
                delay(750)
                if (!spare() || !EpisodeDiskCache.canDownload()) continue
                val cache = EpisodeDiskCache.available() ?: break
                val target = if (hls != null) hls.next(cursor) else nextRange(cache, spec)
                if (target == null) break
                cursor = target
                val key = key(target)
                val length = if (target.length > 0) target.length else
                    ContentMetadata.getContentLength(cache.getContentMetadata(key)) - target.position
                if (length > 0 && cache.isCached(key, target.position, length)) continue
                val downloaded = runCatching { fetch(cache, target, key) }.getOrNull() ?: break
                bytes += downloaded
            }
        }
    }

    private fun nextRange(cache: Cache, spec: DataSpec): DataSpec? {
        val end = mp4?.length ?: return null
        val key = key(spec)
        var from = position
        while (from < end) {
            val length = cache.getCachedLength(key, from, end - from)
            if (length < 0) {
                // Skip the in-flight fragment still owned by the foreground HTTP stream.
                val hole = cache.startReadWriteNonBlocking(key, from, minOf(-length, CACHE_CHUNK))
                if (hole == null) {
                    from += minOf(-length, CACHE_CHUNK)
                    continue
                }
                if (hole.isHoleSpan) cache.releaseHoleSpan(hole)
                return spec.buildUpon().setPosition(from).setLength(minOf(-length, CACHE_CHUNK)).build()
            }
            from += length
        }
        return null
    }

    private suspend fun fetch(cache: Cache, spec: DataSpec, key: String): Long? {
        val url = spec.uri.toString().toHttpUrlOrNull() ?: return null
        val file = mp4
        val start = spec.position
        val last = start + spec.length - 1
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
            header("Accept-Encoding", "identity")
            if (spec.length > 0) header("Range", "bytes=$start-$last")
            if (file != null) header("If-Range", file.value)
        }.build()
        val context = currentCoroutineContext()
        val read = synchronized(this) {
            if (!context.isActive || !spare()) return null
            MediaReadAhead.start(client, request, 2 * CACHE_CHUNK) { response ->
                !response.header("Cache-Control").orEmpty().contains("no-store", true) &&
                    if (file != null) file.accepts(response, start, last)
                    else response.request.url == url && response.identityEncoding() &&
                        if (spec.length < 0) response.code == 200 else response.code == 206 &&
                            response.header("Content-Range")?.substringBefore('/') == "bytes $start-$last"
            }?.also { pending = it }
        } ?: return null
        val response = try { read.take(6000) } finally {
            synchronized(this) { if (pending === read) pending = null }
        } ?: return null
        return response.use {
            val body = it.body ?: return null
            val size = body.contentLength()
            if (!context.isActive || !spare() || size <= 0 || spec.length > 0 && size != spec.length) return null
            val hole = cache.startReadWriteNonBlocking(key, start, size) ?: return null
            if (hole.isCached) return null
            try {
                if (!hole.isOpenEnded && hole.length < size) return null
                val path = cache.startFile(key, start, size)
                try {
                    path.outputStream().use { out -> body.byteStream().copyTo(out) }
                    cache.commitFile(path, size)
                } catch (e: Exception) {
                    path.delete()
                    throw e
                }
                if (spec.length < 0) cache.applyContentMetadataMutations(key,
                    ContentMetadataMutations.setContentLength(ContentMetadataMutations(), start + size))
                size
            } finally { cache.releaseHoleSpan(hole) }
        }
    }
}
