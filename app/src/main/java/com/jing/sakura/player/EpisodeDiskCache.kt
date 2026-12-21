package com.jing.sakura.player

import android.net.ConnectivityManager
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import com.jing.sakura.SakuraApplication
import java.io.File
import java.io.IOException
import java.util.TreeSet

internal const val CACHE_CHUNK = 2L * 1024 * 1024
internal const val EPISODE_CACHE_LIMIT = 512L * 1024 * 1024
private const val RESERVE = 512L * 1024 * 1024

/** Media3 serializes these callbacks under the cache lock. Include only episode files in the LRU. */
@UnstableApi
internal class EpisodeEvictor(
    private val limit: Long = EPISODE_CACHE_LIMIT,
    private val free: () -> Long
) : CacheEvictor {
    private val oldest = TreeSet(compareBy<CacheSpan> { it.lastTouchTimestamp }.thenBy { it.key }.thenBy { it.position })
    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() = Unit
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { oldest.remove(span) }
    override fun onSpanTouched(cache: Cache, old: CacheSpan, new: CacheSpan) {
        oldest.remove(old)
        oldest.add(new)
    }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        oldest.add(span)
        trim(cache, 0)
    }
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        val bytes = if (length < 0) CACHE_CHUNK else length
        trim(cache, bytes)
        if (free() < RESERVE + bytes) throw Cache.CacheException("Insufficient space for episode cache")
    }
    fun trim(cache: Cache, incoming: Long) {
        val budget = minOf(limit, cache.cacheSpace + free() - RESERVE) - incoming
        while (oldest.isNotEmpty() && cache.cacheSpace > budget) cache.removeSpan(oldest.pollFirst()!!)
    }
}

@UnstableApi
internal object EpisodeDiskCache {
    private val context get() = SakuraApplication.context
    private val dir by lazy { File(context.cacheDir, "episode-media") }
    // Called only by the loader, never during view creation.
    private val evictor = EpisodeEvictor { dir.usableSpace }
    private val store by lazy {
        SimpleCache(dir, evictor, StandaloneDatabaseProvider(context))
    }

    fun available(): Cache? = runCatching {
        store.checkInitialization()
        if (dir.usableSpace < RESERVE + CACHE_CHUNK) {
            // Let the evictor reclaim space before falling back to streaming on a full volume.
            synchronized(store) { evictor.trim(store, CACHE_CHUNK) }
        }
        store.takeIf { dir.usableSpace >= RESERVE + CACHE_CHUNK }
    }.getOrNull()

    fun canDownload(): Boolean = runCatching {
        val network = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        network.isActiveNetworkMetered.not() && dir.usableSpace >= RESERVE + 2 * CACHE_CHUNK
    }.getOrDefault(false)
}

/** Keep the existing progressive HTTP stream open. Only lock one fragment at a time so a
 * speculative range cannot lock out a seek and an open-ended MP4 cannot lock the entire file. */
@UnstableApi
internal class RecordingSource(
    private val upstream: DataSource, private val cache: Cache, private val eligible: () -> Boolean
) : DataSource by upstream {
    private var hole: CacheSpan? = null
    private var sink: CacheDataSink? = null
    private lateinit var spec: DataSpec
    private var position = 0L
    private var end = 0L
    private var boundary = 0L
    private var recording = false

    override fun open(dataSpec: DataSpec): Long {
        val length = upstream.open(dataSpec)
        spec = dataSpec
        position = spec.position
        end = if (length < 0) Long.MAX_VALUE else position + length
        recording = eligible() && spec.key != null && upstream.responseHeaders.none { (name, values) ->
            name.equals("Cache-Control", true) && values.any { it.contains("no-store", true) }
        }
        if (recording && length >= 0 && spec.length == C.LENGTH_UNSET.toLong()) recordLength()
        return length
    }

    private fun recordLength() {
        runCatching {
            cache.applyContentMetadataMutations(spec.key!!, ContentMetadataMutations.setContentLength(ContentMetadataMutations(), end))
        }.onFailure { recording = false }
    }

    private fun finish() {
        val span = hole ?: return
        hole = null
        try { sink?.close() } finally { sink = null; cache.releaseHoleSpan(span) }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = upstream.read(buffer, offset, length)
        if (!recording) return n
        if (n == C.RESULT_END_OF_INPUT && end == Long.MAX_VALUE) {
            end = position
            recordLength()
        }
        var copied = 0
        try {
            while (copied < n && position < end) {
                if (hole == null) {
                    val size = minOf(CACHE_CHUNK, end - position)
                    val span = cache.startReadWriteNonBlocking(spec.key!!, position, size)
                    if (span == null || span.isCached) {
                        // Another reader owns this range. Never wait on it.
                        position += n - copied
                        break
                    }
                    hole = span
                    boundary = position + if (span.isOpenEnded) size else minOf(size, span.length)
                    sink = CacheDataSink(cache, CACHE_CHUNK).also {
                        it.open(spec.buildUpon().setPosition(position).setLength(boundary - position).build())
                    }
                }
                val count = minOf((n - copied).toLong(), boundary - position).toInt()
                sink!!.write(buffer, offset + copied, count)
                position += count
                copied += count
                if (position == boundary) finish()
            }
        } catch (_: Exception) {
            recording = false
            runCatching { finish() }
        }
        return n
    }

    override fun close() {
        runCatching { finish() }
        upstream.close()
    }
}

/** A cache read error (e.g. Android reclaimed the file) must not restart the episode. */
@UnstableApi
internal class EpisodeReader(
    private val http: DataSource.Factory,
    private val session: EpisodePreload,
    private val disk: () -> Cache? = EpisodeDiskCache::available
) : DataSource {
    private val listeners = ArrayList<TransferListener>()
    private lateinit var spec: DataSpec
    private var active: DataSource? = null
    private var cached: CacheDataSource? = null
    private var readBytes = 0L

    override fun addTransferListener(listener: TransferListener) {
        listeners.add(listener)
        active?.addTransferListener(listener)
    }

    override fun open(dataSpec: DataSpec): Long {
        readBytes = 0
        spec = dataSpec
        session.move(dataSpec)
        val cache = if (session.accepts(dataSpec)) disk() else null
        if (cache == null) return bypass()
        spec = dataSpec.buildUpon().setKey(session.key(dataSpec)).build()
        val source = CacheDataSource.Factory().setCache(cache)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setUpstreamDataSourceFactory {
                RecordingSource(http.createDataSource(), cache) { session.canRecord(spec) }
            }.createDataSource()
        cached = source
        active = source
        listeners.forEach(source::addTransferListener)
        return try { source.open(spec) } catch (e: IOException) {
            if (!e.isCacheFailure()) throw e
            bypass()
        }
    }

    private fun IOException.isCacheFailure() = cached != null && generateSequence<Throwable>(this) { it.cause }
        .take(8).any { it is Cache.CacheException || it is androidx.media3.datasource.FileDataSource.FileDataSourceException }

    private fun bypass(): Long {
        runCatching { cached?.close() }
        cached = null
        val direct = http.createDataSource()
        active = direct
        listeners.forEach(direct::addTransferListener)
        return direct.open(spec.subrange(readBytes))
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = try { active!!.read(buffer, offset, length) } catch (e: IOException) {
            if (!e.isCacheFailure()) throw e
            bypass()
            active!!.read(buffer, offset, length)
        }
        if (n > 0) {
            readBytes += n
            session.progress(spec.position + readBytes)
        }
        return n
    }

    override fun getUri() = active?.uri
    override fun getResponseHeaders() = active?.responseHeaders ?: emptyMap()
    override fun close() {
        val previous = active
        active = null
        cached = null
        previous?.close()
    }
}
