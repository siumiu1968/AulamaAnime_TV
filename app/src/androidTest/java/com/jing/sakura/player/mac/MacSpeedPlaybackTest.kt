package com.jing.sakura.player.mac

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.player.PreviewHandoffLoadControl
import com.jing.sakura.player.episodeSelector
import com.jing.sakura.player.finishProgressPreview
import com.jing.sakura.player.previewProgressFrame
import com.jing.sakura.player.tvPlayerBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/** Optional real decoder test. Use the loopback test bridge, an adb reverse port
 * and cache/assist.mp4 (at least twice the requested seconds + 30 s of 1080p AVC + silent AAC). */
@androidx.annotation.OptIn(UnstableApi::class)
class MacSpeedPlaybackTest {
    @Test fun sustainedDoubleSpeedKeepsUhdAndRenews() {
        val args = InstrumentationRegistry.getArguments()
        val pin = args.getString("speedPin")
        assumeNotNull(pin)
        val endpoint = MacEndpoint(SocketFactory.getDefault(),
            InetSocketAddress("127.0.0.1", args.getString("testPort")!!.toInt()), pin!!,
            multiTV = true, handoff = true)
        val ticket = runBlocking {
            endpoint.pair({}, {}, null, priority = true, newCode = { 12345 }) { challenge ->
                challenge.joinToString("") { "%02x".format(it.toInt() and 255) }.toByteArray()
            }
        }
        ticket.requestPriority(playback = true)
        val guard = MacStreamGuard()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
            .createMediaSource(MediaItem.fromUri(Uri.fromFile(File(context.cacheDir, "assist.mp4"))))
        val config = MacAssistConfig(Mac4kLevel.QUALITY,
            if (args.getString("hdr") == "1") MacHdrLevel.HIGH else MacHdrLevel.OFF)
        val error = AtomicReference<PlaybackException?>()
        val ready = CountDownLatch(1)
        val firstFrames = AtomicInteger()
        lateinit var player: ExoPlayer
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val screen = SurfaceView(host)
                host.setContentView(screen)
                player = tvPlayerBuilder(context)
                    .setLoadControl(PreviewHandoffLoadControl.create(previewing = false))
                    .setTrackSelector(episodeSelector(context, true)).build()
                player.volume = 0f
                player.setVideoSurfaceView(screen)
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { firstFrames.incrementAndGet() }
                    override fun onPlayerError(e: PlaybackException) {
                        error.set(e)
                        ready.countDown()
                    }
                    override fun onPlaybackStateChanged(state: Int) {
                        guard.playback(state == Player.STATE_BUFFERING, SystemClock.elapsedRealtime())
                        if (state == Player.STATE_READY) ready.countDown()
                    }
                })
                player.setMediaSource(MacSource(source, ticket, config))
                player.prepare()
                player.play()
            }
            try {
                assertTrue("Prepare timeout", ready.await(25, TimeUnit.SECONDS))
                error.get()?.let { throw it }
                var renewed = 0
                var bypasses = 0
                var elapsed = 0L
                var progress = 0L
                var frames = 0
                var startTime = 0L
                var startPosition = 0L
                var startFrames = 0
                var lease = MacStreamGuard.Lease.WAIT
                val seconds = args.getString("seconds")?.toInt() ?: 105
                for (i in 0..seconds + 8) {
                    if (i > 0) SystemClock.sleep(1_000)
                    error.get()?.let { throw it }
                    scenario.onActivity {
                        val now = SystemClock.elapsedRealtime()
                        val time = player.currentPosition
                        val counters = player.videoDecoderCounters!!
                        val shown = counters.renderedOutputBufferCount
                        val drops = counters.droppedBufferCount
                        val buffer = player.totalBufferedDuration
                        val speed = player.playbackParameters.speed
                        val bypass = guard.behind(now, time, speed, drops, buffer, shown)
                        if (bypass) bypasses++
                        if (i % 5 == 0 || bypass || !player.isPlaying) {
                            Log.i("MacSpeedQA", "t=$i ms=$time speed=$speed frames=$shown drops=$drops buffered=$buffer state=${player.playbackState} bypass=$bypass")
                        }
                        assertEquals(3840, player.videoFormat?.width)
                        assertEquals(2160, player.videoFormat?.height)
                        assertFalse("Continuous buffering", guard.stalled(now, ticket.lastFrameMs))
                        lease = guard.lease(ticket.acceptedAtMs, now)
                        if (i == 4 || i == seconds + 4) {
                            val fast = i == 4
                            if (fast) {
                                startTime = now
                                startPosition = time
                                startFrames = shown
                            } else {
                                elapsed = now - startTime
                                progress = time - startPosition
                                frames = shown - startFrames
                            }
                            ticket.fastPlayback = fast
                            player.setPlaybackSpeed(if (fast) 2f else 1f)
                            guard.resetRate()
                        }
                    }
                    if (lease == MacStreamGuard.Lease.RENEW) {
                        assertTrue(runBlocking { ticket.renew() })
                        renewed++
                    }
                    assertNotEquals(MacStreamGuard.Lease.EXPIRED, lease)
                }
                Log.i("MacSpeedQA", "elapsed=$elapsed progress=$progress frames=$frames renewals=$renewed bypasses=$bypasses")
                assertEquals(0, bypasses)
                assertTrue("2x playback clock", progress in elapsed * 18 / 10..elapsed * 21 / 10)
                assertTrue("Video must keep rendering", frames >= seconds * 20)
                if (seconds >= 95) assertTrue(renewed >= 2)
                fun awaitPicture(width: Int, before: Int) {
                    val deadline = SystemClock.elapsedRealtime() + 15_000L
                    while (SystemClock.elapsedRealtime() < deadline) {
                        error.get()?.let { throw it }
                        var rendered = false
                        scenario.onActivity {
                            rendered = firstFrames.get() > before && player.videoFormat?.width == width &&
                                player.playbackState == Player.STATE_READY
                        }
                        if (rendered) return
                        SystemClock.sleep(100)
                    }
                    fail("Missing picture at width $width")
                }
                val before = firstFrames.get()
                var original = 0L
                scenario.onActivity {
                    player.pause()
                    original = player.currentPosition
                    player.previewProgressFrame(original - 10_000, true, ticket.route)
                }
                awaitPicture(1920, before)
                val during = firstFrames.get()
                scenario.onActivity {
                    assertFalse(player.playWhenReady)
                    player.finishProgressPreview(original, ticket.route, config)
                }
                awaitPicture(3840, during)
                scenario.onActivity {
                    assertFalse(player.playWhenReady)
                    assertEquals(original.toDouble(), player.currentPosition.toDouble(), 50.0)
                }
            } finally {
                scenario.onActivity { player.release() }
            }
        }
    }
}
