package com.jing.sakura.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

@androidx.annotation.OptIn(UnstableApi::class)
class EpisodeDiskCacheTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val uri = Uri.parse("https://fixture.invalid/a.ts?temporary=private")
    private val client = OkHttpClient()
    private val spec = DataSpec(uri)
    private val bytes = ByteArray(4096) { (it % 127).toByte() }

    private fun withCache(evictor: EpisodeEvictor, test: (SimpleCache) -> Unit) {
        val dir = File(context.cacheDir, "fixture-" + UUID.randomUUID())
        val db = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(dir, evictor, db)
        try { test(cache) } finally {
            cache.release()
            SimpleCache.delete(dir, db)
            db.close()
        }
    }

    private fun consume(reader: DataSource, request: DataSpec): ByteArray {
        try {
            val size = reader.open(request)
            val output = ByteArray(size.toInt())
            var read = 0
            while (read < size) {
                val count = reader.read(output, read, output.size - read)
                check(count > 0)
                read += count
            }
            return output
        } finally { reader.close() }
    }

    @Test fun rewindingUsesExactOriginalBytesAndIsolatesRequests() {
        withCache(EpisodeEvictor { 1L shl 30 }) { cache ->
            val playlist = HlsLookahead(client) { false }
            fun parse(end: String) {
                val list = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\na.ts?temporary=private\n#EXTINF:2,\nb.ts\n" + end
                playlist.createPlaylistParser().parse(uri, list.byteInputStream())
            }
            fun session(scope: String) = EpisodePreload(client, emptyMap(), scope, playlist, { true }, { false })
            val source = session("first")
            var calls = 0
            fun reader() = EpisodeReader(DataSource.Factory {
                val delegate = ByteArrayDataSource(bytes)
                object : DataSource by delegate {
                    override fun open(dataSpec: DataSpec): Long {
                        calls++
                        return delegate.open(dataSpec)
                    }
                }
            }, source) { cache }
            try {
                parse("")
                assertFalse(source.accepts(spec))
                parse("#EXT-X-ENDLIST\n")
                assertTrue(source.accepts(spec))
                assertArrayEquals(bytes, consume(reader(), spec))
                assertTrue(cache.keys.none { "private" in it || "fixture" in it })
                assertNotEquals(source.key(spec), session("second").key(spec))
                assertArrayEquals(bytes.copyOfRange(500, 600), consume(reader(), spec.subrange(500, 100)))
                assertEquals(1, calls)
                cache.getCachedSpans(source.key(spec)).first().file!!.delete()
                assertArrayEquals(bytes, consume(reader(), spec))
                assertEquals(2, calls)
            } finally { source.cancel() }
        }
    }

    @Test fun evictsOldestAndReclaimsSpaceWhenVolumeShrinks() {
        val reserve = 512L * 1024 * 1024
        var free = 2 * reserve
        val evictor = EpisodeEvictor(8192) { free }
        withCache(evictor) { cache ->
            fun write(key: String) {
                val upstream = RecordingSource(ByteArrayDataSource(bytes), cache) { true }
                assertArrayEquals(bytes, consume(upstream, spec.buildUpon().setKey(key).build()))
                assertTrue(cache.cacheSpace <= 8192)
            }
            write("one")
            write("two")
            Thread.sleep(10)
            cache.startReadWriteNonBlocking("one", 0, 1)
            write("three")
            assertTrue(cache.isCached("one", 0, 4096))
            assertFalse(cache.isCached("two", 0, 4096))
            free = reserve - 8192
            evictor.trim(cache, 1)
            assertEquals(0L, cache.cacheSpace)
            write("stream-only")
            assertEquals(0L, cache.cacheSpace)
        }
    }

    @Test fun fillsToTwoMinutesAndStopsPrefetchDuringPauseOrSeek() {
        val id = PlayerId.UNSET
        val control = PreviewHandoffLoadControl.create(false)
        control.onPrepared(id)
        fun load(seconds: Long, playing: Boolean = true) = control.shouldContinueLoading(
            LoadControl.Parameters(id, Timeline.EMPTY, MediaPeriodId(Any()), 0, seconds * 1_000_000,
                1f, playing, false, C.TIME_UNSET))
        try {
            assertEquals(60_000_000L, control.getBackBufferDurationUs(id))
            assertTrue(load(0))
            assertTrue(load(119))
            assertFalse(load(120))
            assertTrue(control.canPrefetch)
            assertFalse(load(120, false))
            assertFalse(control.canPrefetch)
            assertTrue(load(1))
            assertFalse(control.canPrefetch)
        } finally { control.onReleased(id) }
    }
}
