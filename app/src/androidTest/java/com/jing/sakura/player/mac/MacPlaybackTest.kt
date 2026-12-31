package com.jing.sakura.player.mac

import android.media.ImageReader
import android.graphics.ImageFormat
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.player.PlaybackRecovery
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test

/** Optional loopback integration. Requires the test-only Mac bridge, a reversed
 * localhost port and a synthetic tagged 1080p/24 AVC + AAC fixture. */
@androidx.annotation.OptIn(UnstableApi::class)
class MacPlaybackTest {
    @Test fun missingMacReturnsToOriginalAtCurrentPosition() {
        val inst = InstrumentationRegistry.getInstrumentation()
        // The tiny 160x90 preview bypasses MacLink as an unsupported track.
        val bytes = inst.context.assets.open("mac-fallback-avc.mp4").use { it.readBytes() }
        fun original() = ProgressiveMediaSource.Factory { ByteArrayDataSource(bytes) }
            .createMediaSource(MediaItem.fromUri("memory:///mac-fallback-avc.mp4"))
        val fallback = CountDownLatch(1)
        val unexpected = AtomicReference<PlaybackException?>()
        lateinit var player: ExoPlayer
        inst.runOnMainSync {
            player = ExoPlayer.Builder(inst.targetContext).build()
            player.volume = 0f
            var recovered = false
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (recovered || PlaybackRecovery.cause(error) != PlaybackRecovery.Failure.MAC_TRANSPORT) {
                        unexpected.set(error)
                        fallback.countDown()
                        return
                    }
                    recovered = true
                    player.switchMacSource(original(), null)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (recovered && state == Player.STATE_READY) fallback.countDown()
                }
            })
            val missing = MacTicket(MacEndpoint(SocketFactory.getDefault(),
                InetSocketAddress("127.0.0.1",0),"0".repeat(48)),ByteArray(32)) { error("unreachable") }
            val enabled = MacAssistConfig(upscale = Mac4kLevel.QUALITY)
            player.setMediaSource(MacSource(original(), missing, enabled), 1250L)
            player.prepare()
        }
        try {
            assertTrue("No fallback after Mac transport failure", fallback.await(10, TimeUnit.SECONDS))
            unexpected.get()?.let { throw it }
            inst.runOnMainSync {
                assertEquals(1250L,player.currentPosition)
                assertFalse(player.playWhenReady)
                assertEquals("video/avc",player.videoFormat?.sampleMimeType)
            }
        } finally { inst.runOnMainSync { player.release() } }
    }

    @Test fun pairRenderAndSeek() {
        val args = InstrumentationRegistry.getArguments()
        val pin = args.getString("testPin")
        assumeNotNull(pin)
        val priority = args.getString("handoff") == "1"
        val endpoint = MacEndpoint(SocketFactory.getDefault(),
            InetSocketAddress("127.0.0.1",args.getString("testPort")!!.toInt()),pin!!, multiTV = priority, handoff = priority)
        val ticket = kotlinx.coroutines.runBlocking {
            var prompts = 0
            suspend fun connect(bound: String?) = endpoint.pair({}, {
                check(it == "012345")
                prompts++
            },bound,priority = priority,newCode = { 12345 }) { challenge ->
                challenge.joinToString("") { "%02x".format(it.toInt() and 255) }.toByteArray()
            }
            val other = if (pin.first() == '0') "1" + pin.drop(1) else "0" + pin.drop(1)
            assertTrue(runCatching { connect(other) }.exceptionOrNull() is IllegalArgumentException)
            val untrusted = MacEndpoint(SocketFactory.getDefault(),
                InetSocketAddress("127.0.0.1",args.getString("testPort")!!.toInt()),other)
            assertTrue(runCatching { untrusted.connect({}).close() }.isFailure)
            assertTrue(runCatching { connect(pin) }.isFailure)
            assertEquals(0, prompts)
            connect(null)
            connect(pin).also { assertEquals(1, prompts) }
        }
        if (priority) ticket.requestPriority(playback = true)
        val inst = InstrumentationRegistry.getInstrumentation()
        val bytes = File(inst.targetContext.cacheDir,"assist.mp4").readBytes()
        val source = if (args.getString("hls") == "1")
            androidx.media3.exoplayer.hls.HlsMediaSource.Factory(
                androidx.media3.datasource.DefaultDataSource.Factory(inst.targetContext))
                .createMediaSource(MediaItem.fromUri(android.net.Uri.fromFile(
                    File(inst.targetContext.cacheDir,"assist.m3u8"))))
        else ProgressiveMediaSource.Factory { ByteArrayDataSource(bytes) }
            .createMediaSource(MediaItem.fromUri("memory:///assist.mp4"))
        val target = ImageReader.newInstance(3840,2160,ImageFormat.PRIVATE,3)
        target.setOnImageAvailableListener({ it.acquireLatestImage()?.close() },Handler(Looper.getMainLooper()))
        val probe = if (args.getString("packets") == "1")
            PacketProbe(File(inst.targetContext.cacheDir,"received.hevc")) else null
        lateinit var player: ExoPlayer
        val error = AtomicReference<PlaybackException?>()
        var ready = CountDownLatch(1)
        val ended = CountDownLatch(1)
        inst.runOnMainSync {
            val factory = androidx.media3.exoplayer.DefaultRenderersFactory(inst.targetContext)
            player = ExoPlayer.Builder(inst.targetContext) { handler, video, audio, text, metadata ->
                factory.createRenderers(handler,video,audio,text,metadata).map {
                    if (probe != null && it.trackType == C.TRACK_TYPE_VIDEO) probe else it
                }.toTypedArray()
            }.build()
            player.volume = 0f
            player.setVideoSurface(target.surface)
            player.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) {
                    error.set(e)
                    ready.countDown()
                    ended.countDown()
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) ready.countDown()
                    if (state == Player.STATE_ENDED) ended.countDown()
                }
            })
            player.setMediaSource(MacSource(source, ticket, MacAssistConfig(Mac4kLevel.QUALITY, MacHdrLevel.HIGH)))
            player.prepare()
        }
        try {
            fun awaitReady() {
                assertTrue("prepare timeout", ready.await(16,TimeUnit.SECONDS))
                error.get()?.let { throw it }
                inst.runOnMainSync {
                    val format = probe?.format ?: player.videoFormat
                    assertEquals("video/hevc",format?.sampleMimeType)
                    assertEquals(3840,format?.width)
                    assertEquals(2160,format?.height)
                    assertEquals(C.COLOR_TRANSFER_ST2084,format?.colorInfo?.colorTransfer)
                    assertEquals("audio/mp4a-latm",player.audioFormat?.sampleMimeType)
                }
            }
            awaitReady()
            inst.runOnMainSync {
                ready = CountDownLatch(1)
                player.seekTo(2250L)
            }
            awaitReady()
            inst.runOnMainSync {
                assertEquals(2250L,player.currentPosition)
                player.play()
            }
            assertTrue("end timeout",ended.await(12,TimeUnit.SECONDS))
            error.get()?.let { throw it }
            if (probe != null) assertTrue(probe.frames >= 90)
            else inst.runOnMainSync { assertTrue((player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0) }
        } finally {
            inst.runOnMainSync { player.release() }
            target.close()
            probe?.out?.close()
        }
    }

    /** On an emulator without a Main10 decoder, capture the video packets at the
     * renderer boundary for independent decoding. Audio still uses Media3. */
    private class PacketProbe(file: File) : BaseRenderer(C.TRACK_TYPE_VIDEO) {
        val out = file.outputStream()
        private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
        var frames = 0
        var format: Format? = null
        private var pts = Long.MIN_VALUE
        private var done = false
        override fun getName() = "HEVC packet capture"
        override fun isEnded() = done
        override fun isReady() = isSourceReady || done
        override fun supportsFormat(format: Format) = RendererCapabilities.create(
            if (format.sampleMimeType == "video/avc") C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)
        override fun onPositionReset(positionUs: Long, joining: Boolean) {
            frames = 0
            done = false
            pts = Long.MIN_VALUE
            out.channel.truncate(0)
        }
        override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
            if (done || pts > positionUs + 150000) return
            val holder = formatHolder
            buffer.clear()
            when (readSource(holder,buffer,0)) {
                C.RESULT_FORMAT_READ -> format = holder.format
                C.RESULT_BUFFER_READ -> {
                    if (buffer.isEndOfStream) { done = true; return }
                    check(buffer.timeUs > pts && (frames > 0 || buffer.isKeyFrame))
                    pts = buffer.timeUs
                    frames++
                    buffer.flip()
                    while (buffer.data!!.hasRemaining()) out.channel.write(buffer.data!!)
                }
            }
        }
    }
}
