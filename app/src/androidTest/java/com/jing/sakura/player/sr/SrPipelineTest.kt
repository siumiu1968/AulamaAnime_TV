package com.jing.sakura.player.sr

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ConfigurationInfo
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.GLES30
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.BuildConfig
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

// Test-only synthetic SMPTE bars. 1080p, 24000/1001, libx264 -g 8 -bf 3, BT.709.
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SrPipelineTest {
    // The ARM emulator can offer ES 3.0 without compute shaders. Check the
    // actual context before running the two tests that use hybrid.glsl.
    private fun assumeComputeSupport(context: Context) {
        val manager = checkNotNull(context.getSystemService(ActivityManager::class.java))
        val reported = manager.deviceConfigurationInfo.reqGlEsVersion
        assumeTrue("OpenGL ES 3 context unavailable",
            reported == ConfigurationInfo.GL_ES_VERSION_UNDEFINED || reported >= 0x00030000)
        val display = GlUtil.getDefaultEglDisplay()
        val gl = GlUtil.createEglContext(EGL14.EGL_NO_CONTEXT, display, 3, GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_8888)
        try {
            val surface = GlUtil.createFocusedPlaceholderEglSurface(gl, display)
            try {
                val version = IntArray(2)
                GLES30.glGetIntegerv(GLES30.GL_MAJOR_VERSION, version, 0)
                GLES30.glGetIntegerv(GLES30.GL_MINOR_VERSION, version, 1)
                GlUtil.checkGlError()
                val (major, minor) = version
                check(major > 0 && minor >= 0) { "Invalid OpenGL ES version $major.$minor" }
                assumeTrue("Compute shaders require OpenGL ES 3.1, got $major.$minor",
                    major > 3 || (major == 3 && minor >= 1))
            } finally {
                if (surface != EGL14.EGL_NO_SURFACE) GlUtil.destroyEglSurface(display, surface)
            }
        } finally {
            GlUtil.destroyEglContext(display, gl)
        }
    }

    private fun withBars(test: (Context, ByteArray, List<Pair<Long, ByteArray>>) -> Unit) {
        assumeTrue(BuildConfig.TV_SR_PACKAGED && Build.VERSION.SDK_INT >= 31 &&
            Build.SUPPORTED_ABIS.any { it.startsWith("arm") })
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val file = File.createTempFile("sr-bars", ".ts", context.cacheDir)
        instrument.context.assets.open("sr-bars.ts").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            extractor.selectTrack(0)
            val format = extractor.getTrackFormat(0)
            val config = (0..1).fold(ByteArray(0)) { prev, n ->
                val data = format.getByteBuffer("csd-$n") ?: return@fold prev
                prev + ByteArray(data.remaining()).also { data.get(it) }
            }
            assertEquals("video/avc", format.getString(MediaFormat.KEY_MIME))
            assertTrue(config.isNotEmpty())
            val units = mutableListOf<Pair<Long, ByteArray>>()
            val data = ByteBuffer.allocateDirect(1 shl 20)
            val base = extractor.sampleTime
            while (extractor.sampleTime >= 0) {
                data.clear()
                val size = extractor.readSampleData(data, 0)
                data.position(0)
                units.add(extractor.sampleTime - base to ByteArray(size).also { data.get(it) })
                extractor.advance()
            }
            assertTrue(units.size > 4)
            assertTrue(units.zipWithNext().any { (a, b) -> a.first > b.first })
            test(context, config, units)
        } finally {
            extractor.release()
            file.delete()
        }
    }

    @Test
    fun acceptsOnlyCompatibleStreams() = withBars { _, config, _ ->
        val video = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(1920).setHeight(1080).setFrameRate(23.976f).setInitializationData(listOf(config)).build()
        assertTrue(SrSupport.video(video))
        assertTrue(SrSupport.video(video.buildUpon().setFrameRate(-1f).build()))
        assertFalse(SrSupport.video(video.buildUpon().setFrameRate(30f).build()))
        val encrypted = video.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build()
        assertFalse(SrSupport.video(encrypted))
        assertTrue(SrSupport.passthroughOnly(encrypted))
        assertFalse(SrSupport.video(video.buildUpon().setHeight(2160).setWidth(3840).build()))
        assertFalse(SrSupport.video(video.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build()))
        assertFalse(SrSupport.video(video.buildUpon().setColorInfo(
            ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build()).build()))
        assertFalse(SrSupport.video(video.buildUpon().setInitializationData(listOf(byteArrayOf(1))).build()))
        val audio = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setChannelCount(2).setSampleRate(48000).build()
        assertTrue(SrSupport.audio(audio))
        assertFalse(SrSupport.audio(audio.buildUpon().setSampleRate(44100).build()))
        assertFalse(SrSupport.audio(audio.buildUpon().setChannelCount(6).build()))
    }

    @Test
    @SdkSuppress(minSdkVersion = 24)
    fun hdrMetadataAloneDoesNotIdentifyTheTransferFunction() {
        val sdr = ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT709)
            .setColorRange(C.COLOR_RANGE_LIMITED).setColorTransfer(C.COLOR_TRANSFER_SDR)
            .setHdrStaticInfo(ByteArray(25)).build()
        val input = Format.Builder().setColorInfo(sdr).build()
        val decoder = MediaFormat.createVideoFormat(MimeTypes.VIDEO_H264, 1920, 1080).apply {
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            setByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO, ByteBuffer.allocate(25))
        }
        assertFalse(SrSupport.passthroughOnly(input))
        assertTrue(SrSupport.confirmed709(input, decoder))
        assertFalse(SrSupport.confirmed709(Format.Builder().build(), null))
        for (transfer in listOf(C.COLOR_TRANSFER_HLG, C.COLOR_TRANSFER_ST2084)) {
            val hdr = input.buildUpon().setColorInfo(ColorInfo.Builder()
                .setColorSpace(C.COLOR_SPACE_BT2020).setColorTransfer(transfer).build()).build()
            assertTrue(SrSupport.passthroughOnly(hdr))
            assertFalse(SrSupport.confirmed709(hdr, decoder))
            decoder.setInteger(MediaFormat.KEY_COLOR_TRANSFER, transfer)
            assertFalse(SrSupport.confirmed709(input, decoder))
            decoder.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        decoder.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
        assertFalse(SrSupport.confirmed709(input, decoder))
    }

    @Test
    fun reorderedFramesDrainAndSeek() = withBars { context, config, units ->
        assumeComputeSupport(context)
        val end = SystemClock.elapsedRealtime() + 130_000L
        SrPipeline(context.assets, config, shared = false).use { pipe ->
            pipe.start()
            fun await(test: () -> Boolean) {
                while (!test()) {
                    pipe.failure?.let { throw AssertionError("SR failure", it) }
                    check(SystemClock.elapsedRealtime() < end) { "SR timeout" }
                    Thread.sleep(5)
                }
            }
            fun send(offset: Long, from: Long = Long.MIN_VALUE) {
                for ((pts, bytes) in units + (0L to ByteArray(0))) {
                    var input: SrPipeline.AccessUnit? = null
                    await { input = pipe.input(); input != null }
                    input!!.bytes.put(bytes)
                    pipe.submit(input!!, bytes.size, pts + offset, from)
                }
            }
            fun receive(expected: List<Long>) {
                val actual = mutableListOf<Long>()
                while (true) {
                    await { pipe.peek() != null || pipe.complete }
                    val out = pipe.peek() ?: break
                    actual.add(out.pts)
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(out.bytes, 0, out.size, options)
                    assertEquals(3840, options.outWidth)
                    assertEquals(2160, options.outHeight)
                    if (actual.size == 1) {
                        val bitmap = BitmapFactory.decodeByteArray(out.bytes, 0, out.size)
                        assertNotNull(bitmap)
                        assertNotEquals(bitmap.getPixel(400, 640), bitmap.getPixel(2600, 640))
                        bitmap.recycle()
                    }
                    pipe.consume()
                }
                assertEquals(expected, actual)
            }
            send(0)
            receive(units.map { it.first }.sorted())
            pipe.flush()
            send(4_000_000)
            pipe.flush()
            send(-50_000, -10_000)
            receive(units.map { it.first - 50_000 }.filter { it >= -10_000 }.sorted())
        }
    }

    @Test
    fun queuedRecoveryCannotDisableANewerSession() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val route = SrRoute(instrument.targetContext, MediaCodecAdapter.Factory { error("unused") })
        var signalled = 0
        assertFalse(route.requestFallback())
        instrument.runOnMainSync {
            route.fallback = Runnable { signalled += 10 }
            assertTrue(route.requestFallback())
            route.fallback = Runnable { signalled++ }
            assertTrue(route.requestFallback())
        }
        instrument.waitForIdleSync()
        assertEquals(1, signalled)
    }

    // The emulator lacks the Realtek MJPEG decoder. Exercise the application adapter
    // and GPU with a controlled final queue, including late hardware callbacks.
    @Test
    fun pauseSeekPrerollAndEndOfStream() = withBars { context, config, units ->
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        assumeComputeSupport(context)
        val output = ByteBuffer.allocateDirect(SrPipeline.MAX_PACKET)
        val received = mutableListOf<Long>()
        var ended = false
        var permit = false
        var released = false
        lateinit var callback: MediaCodecAdapter.OnFrameRenderedListener
        val hardware = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MediaCodecAdapter::class.java)) {
                proxy, method, args ->
            when (method.name) {
                "dequeueInputBufferIndex" -> if (permit) 0 else -1
                "getInputBuffer" -> output
                "queueInputBuffer" -> {
                    val size = args!![2] as Int
                    val flags = args[4] as Int
                    val time = if (flags == MediaCodec.BUFFER_FLAG_END_OF_STREAM) {
                        assertEquals(0, size)
                        ended = true
                        Long.MAX_VALUE
                    } else {
                        assertEquals(MediaCodec.BUFFER_FLAG_KEY_FRAME, flags)
                        assertEquals(size, output.position())
                        assertEquals(0xffd8, output.getShort(0).toInt() and 65535)
                        assertEquals(0xffd9, output.getShort(size - 2).toInt() and 65535)
                        args[3] as Long
                    }
                    callback.onFrameRendered(proxy as MediaCodecAdapter, time, System.nanoTime())
                }
                "setOnFrameRenderedListener" -> callback = args!![0] as MediaCodecAdapter.OnFrameRenderedListener
                "flush" -> Unit
                "release" -> released = true
                else -> error(method.name)
            }
        } as MediaCodecAdapter
        val route = SrRoute(context, MediaCodecAdapter.Factory { error("ordinary") })
        val pipe = SrPipeline(context.assets, config, shared = false)
        val codec = SrCodec(hardware, pipe, route, context.getSystemService(PowerManager::class.java))
        val deadline = SystemClock.elapsedRealtime() + 30_000L
        val start = 1_003_000_000L
        var position = start
        fun await(test: () -> Boolean) {
            while (!test()) {
                check(SystemClock.elapsedRealtime() < deadline) { "output timeout" }
                codec.pump(position, false)
                Thread.sleep(4)
            }
        }
        fun submit(pts: Long, bytes: ByteArray) {
            await { codec.dequeueInputBufferIndex() == 0 }
            codec.getInputBuffer(0).put(bytes)
            codec.queueInputBuffer(0, 0, bytes.size, pts,
                if (bytes.isEmpty()) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
        }
        try {
            codec.setOnFrameRenderedListener({ sender, pts, _ ->
                assertSame(codec, sender)
                received.add(pts)
            }, Handler(Looper.getMainLooper()))
            val late = callback
            units.forEach { (time, bytes) -> submit(time, bytes) }
            await { codec.dequeueInputBufferIndex() == 0 }
            codec.flush()
            late.onFrameRendered(hardware, 42, System.nanoTime())
            assertTrue(received.isEmpty())
            assertFalse(route.running)
            route.startUs = start
            val expected = mutableListOf<Long>()
            repeat(5) { n ->
                val offset = start + n * units.size * 41_708L
                units.forEach { (time, bytes) ->
                    submit(offset + time, bytes)
                    expected.add(offset + time)
                }
            }
            submit(0, ByteArray(0))
            await { pipe.buffered == SrTiming.PREROLL }
            assertFalse(codec.ready)
            assertTrue(received.isEmpty())
            permit = true
            repeat(8) { codec.pump(position, false) }
            assertTrue(route.running)
            assertTrue(codec.ready)
            assertEquals(expected.filter { it <= position + 400_000 }.sorted(), received)
            while (!ended) {
                check(SystemClock.elapsedRealtime() < deadline)
                position = received.last()
                codec.pump(position, true)
                Thread.sleep(5)
            }
            assertEquals(expected.sorted() + Long.MAX_VALUE, received)
            assertEquals(-1, codec.dequeueInputBufferIndex())
        } finally {
            codec.release()
        }
        assertTrue(released)
        assertFalse(route.running)
    }
}
