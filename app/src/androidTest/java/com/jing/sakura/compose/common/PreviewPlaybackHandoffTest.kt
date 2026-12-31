package com.jing.sakura.compose.common

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.view.allViews
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.home.HeroPreviewSpec
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.player.PreviewPlaybackHandoff
import com.jing.sakura.player.PreviewPlaybackTransfer
import com.jing.sakura.player.PreviewHandoffLoadControl
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PreviewPlaybackHandoffTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun customEntryDelayStartsWithPlaybackNotWhenTheFirstFrameIsPrepared() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bytes = instrumentation.context.assets.open("preview-prepared.mp4").use { it.readBytes() }
        val prefs = TvPreviewPreferences.get(instrumentation.targetContext)
        val previousMs = prefs.timing(PreviewTimer.AutoEnter).value
        val previousAuto = prefs.autoEnterPlayer.value
        val active = mutableStateOf(true)
        val armed = mutableStateOf(false)
        val firstFrame = AtomicBoolean()
        val continued = AtomicReference<NavigateToPlayerArg?>()
        val error = AtomicReference<String?>()
        val visible = mutableStateOf(1f)
        HeroPreviewPreparationTest.FixtureServer(bytes).use { server ->
            server.allowResponse.countDown()
            val arg = NavigateToPlayerArg("Preview", "fixture", "", 0,
                listOf(AnimePlayListEpisode("第 1 集", "fixture-episode")), "fixture")
            val spec = HeroPreviewSpec("configured-preview", server.url, emptyMap(), 0L, "", arg)
            try {
                val threshold = PreviewTimer.AutoEnter.values.first
                prefs.setTiming(PreviewTimer.AutoEnter, threshold)
                prefs.setAutoEnterPlayer(true)
                compose.setContent {
                    if (active.value) RetainedHeroPreview(spec, visible, retainWhileFading = true,
                        playbackEnabled = armed.value, onReady = { firstFrame.set(true) },
                        onError = { error.set(it) }, onContinuePlayback = { continued.set(it) })
                }
                compose.waitUntil(10_000) { error.get() != null || firstFrame.get() }
                assertNull(error.get())
                SystemClock.sleep(1_100)
                assertNull(continued.get())
                val start = SystemClock.elapsedRealtime()
                compose.runOnIdle {
                    // Repeat the two-second fixture for the shortest supported time.
                    val view = compose.activity.window.decorView.allViews.filterIsInstance<PlayerView>().single()
                    checkNotNull(view.player).repeatMode = Player.REPEAT_MODE_ONE
                    armed.value = true
                }
                compose.waitUntil(threshold + 6_000) { error.get() != null || continued.get() != null }
                assertNull(error.get())
                assertTrue(SystemClock.elapsedRealtime() - start >= threshold)
                assertEquals(arg.animeId, continued.get()!!.animeId)
            } finally {
                compose.runOnIdle { active.value = false }
                compose.runOnIdle { PreviewPlaybackHandoff.expire(continued.get()?.previewHandoffId) }
                prefs.setTiming(PreviewTimer.AutoEnter, previousMs)
                prefs.setAutoEnterPlayer(previousAuto)
            }
        }
    }

    @Test fun transfersBufferedPlayerOnceAndPreviewCleanupDoesNotReleaseIt() = transferBufferedPlayer(manual = false)

    @Test fun manualPlayReusesTheExactVisibleEpisodeWithAutoEntryOff() = transferBufferedPlayer(manual = true)

    private fun transferBufferedPlayer(manual: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bytes = instrumentation.context.assets.open("preview-prepared.mp4").use { it.readBytes() }
        val server = HeroPreviewPreparationTest.FixtureServer(bytes)
        server.allowResponse.countDown()
        val continued = AtomicReference<NavigateToPlayerArg?>()
        val error = AtomicReference<String?>()
        lateinit var controller: HeroPreviewController
        lateinit var view: PlayerView
        lateinit var initialPlayer: ExoPlayer
        lateinit var transfer: PreviewPlaybackTransfer
        lateinit var counters: DecoderCounters
        var decoderStarts = 0
        var positionBefore = 0L
        val fullPlayerVisible = mutableStateOf(false)
        val previewFrameReady = AtomicBoolean()
        val fullFrameReady = AtomicBoolean()
        val focused = AtomicBoolean(true)
        var initialized = false
        var transferred = false
        val episode = AnimePlayListEpisode("第 1 集", "fixture-episode")
        val arg = NavigateToPlayerArg("Preview", "fixture", "", 0, listOf(episode), "fixture")
        val spec = HeroPreviewSpec("fixture-preview", server.url, emptyMap(), 0L, "", arg, danmakuTrack = "fixture-line")
        try {
            compose.runOnUiThread {
                controller = HeroPreviewController(compose.activity.applicationContext, OkHttpClient(), { previewFrameReady.set(true) },
                    { error.set(it) }, {}, { continued.set(it) }, { focused.get() })
                initialized = true
                view = controller.createPlayerView(compose.activity)
            }
            compose.setContent {
                if (fullPlayerVisible.value) {
                    AndroidView(factory = { context ->
                        SurfaceView(context).also { transfer.player.setVideoSurfaceView(it) }
                    }, modifier = Modifier.fillMaxSize())
                } else {
                    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                }
            }
            compose.runOnIdle {
                controller.setContinuationEnabled(true)
                controller.load(spec)
                controller.start()
                initialPlayer = view.player as ExoPlayer
            }
            compose.waitUntil(timeoutMillis = 10_000) {
                error.get() != null || (previewFrameReady.get() &&
                    compose.runOnIdle { initialPlayer.isPlaying && initialPlayer.currentPosition > 150L })
            }
            assertNull(error.get())
            compose.runOnIdle {
                val bufferedBefore = initialPlayer.bufferedPosition
                positionBefore = initialPlayer.currentPosition
                counters = checkNotNull(initialPlayer.videoDecoderCounters)
                counters.ensureUpdated()
                decoderStarts = counters.decoderInitCount
                focused.set(false)
                controller.continuePlayback()
                assertNull(continued.get())
                focused.set(true)
                controller.setContinuationEnabled(false)
                controller.continuePlayback()
                assertNull(continued.get())
                if (manual) {
                    val mismatch = arg.copy(playlist = listOf(episode.copy(episodeId = "other-line")))
                    assertSame(mismatch, promotePlayingPreview(compose.activity, mismatch))
                    val cast = arg.copy(castSender = "Remote")
                    assertSame(cast, promotePlayingPreview(compose.activity, cast))
                    val other = arg.copy(sourceId = "other-source")
                    assertSame(other, promotePlayingPreview(compose.activity, other))
                    continued.set(promotePlayingPreview(compose.activity, arg))
                } else {
                    controller.setContinuationEnabled(true)
                    controller.continuePlayback()
                }
                val handoffArg = checkNotNull(continued.get()) {
                    "Missing transfer at ${initialPlayer.currentPosition}ms, state=${initialPlayer.playbackState} " +
                        "playing=${initialPlayer.isPlaying}, ready=${previewFrameReady.get()}, error=${error.get()}"
                }
                assertTrue(handoffArg.resumePositionMs >= positionBefore)
                assertEquals(spec.url, PreviewPlaybackHandoff.source(handoffArg, episode.episodeId)?.url)
                assertNull(PreviewPlaybackHandoff.source(handoffArg, "another-episode"))
                assertNull(PreviewPlaybackHandoff.claim(handoffArg.copy(animeId = "another-anime")))
                controller.release()
                transfer = checkNotNull(PreviewPlaybackHandoff.claim(handoffArg))
                transferred = true
                assertEquals("fixture-line", transfer.source.danmakuTrack)
                assertSame(initialPlayer, transfer.player)
                assertSame(counters, transfer.player.videoDecoderCounters)
                counters.ensureUpdated()
                assertEquals(decoderStarts, counters.decoderInitCount)
                assertTrue(transfer.player.bufferedPosition >= bufferedBefore)
                assertTrue(transfer.player.currentPosition >= positionBefore)
                assertEquals(Player.STATE_READY, transfer.player.playbackState)
                assertNull(PreviewPlaybackHandoff.claim(handoffArg))
                assertNotNull(transfer.snapshot)
                transfer.player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { fullFrameReady.set(true) }
                })
                fullPlayerVisible.value = true
            }
            compose.waitUntil(timeoutMillis = 5_000) { fullFrameReady.get() }
            compose.runOnIdle {
                assertTrue(transfer.player.isPlaying)
                assertTrue(transfer.player.currentPosition >= positionBefore)
                assertSame(counters, transfer.player.videoDecoderCounters)
                counters.ensureUpdated()
                // API 21/22 cannot retarget a running codec to a different Surface.
                // Allow exactly that one codec restart. The player and buffer must survive.
                val surfaceRestart = if (Build.VERSION.SDK_INT < 23) 1 else 0
                assertEquals(decoderStarts + surfaceRestart, counters.decoderInitCount)
            }
        } finally {
            if (initialized) compose.runOnUiThread {
                controller.release()
                if (transferred) {
                    transfer.player.release()
                    transfer.snapshot?.recycle()
                }
                PreviewPlaybackHandoff.expire(continued.get()?.previewHandoffId)
            }
            server.close()
        }
    }

    @Test fun abandonedHandoffExpiresAndReleasesItsDecoderAndSnapshot() {
        val releases = AtomicInteger()
        compose.runOnUiThread {
            val context = compose.activity.applicationContext
            val selector = DefaultTrackSelector(context)
            val player = ExoPlayer.Builder(context).setTrackSelector(selector).build()
            val detached = AtomicInteger()
            player.addAnalyticsListener(object : AnalyticsListener {
                override fun onPlayerReleased(eventTime: AnalyticsListener.EventTime) { releases.incrementAndGet() }
            })
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            val arg = NavigateToPlayerArg("Fixture", "fixture", "", 0,
                listOf(AnimePlayListEpisode("第 1 集", "fixture-episode")), "fixture")
            val ticket = PreviewPlaybackHandoff.register(arg, "file:///fixture.mp4", emptyMap(),
                player, selector, bitmap) { detached.incrementAndGet() }
            val root = compose.activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val originalCount = root.childCount
            PreviewPlaybackHandoff.coverOutgoingWindow(compose.activity, ticket)
            assertEquals(originalCount + 1, root.childCount)
            val frame = root.getChildAt(originalCount) as android.widget.ImageView
            assertEquals(android.widget.ImageView.ScaleType.CENTER_CROP, frame.scaleType)
            assertTrue(frame.background is android.graphics.drawable.ColorDrawable)
            assertEquals(android.graphics.Color.BLACK, (frame.background as android.graphics.drawable.ColorDrawable).color)
            PreviewPlaybackHandoff.expire(ticket.previewHandoffId)
            PreviewPlaybackHandoff.expire(ticket.previewHandoffId)
            assertEquals(originalCount, root.childCount)
            assertEquals(1, detached.get())
            assertTrue(bitmap.isRecycled)
            assertNull(PreviewPlaybackHandoff.claim(ticket))
            assertNull(PreviewPlaybackHandoff.source(ticket, "fixture-episode"))
        }
        compose.waitUntil(timeoutMillis = 5_000) { releases.get() == 1 }
    }

    @Test fun unhealthyPlayerIsRejectedTogetherWithItsPreparedSource() {
        val releases = AtomicInteger()
        compose.runOnUiThread {
            val context = compose.activity.applicationContext
            val selector = DefaultTrackSelector(context)
            val player = ExoPlayer.Builder(context).setTrackSelector(selector).build()
            player.addAnalyticsListener(object : AnalyticsListener {
                override fun onPlayerReleased(eventTime: AnalyticsListener.EventTime) { releases.incrementAndGet() }
            })
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            val arg = NavigateToPlayerArg("Fixture", "fixture", "", 0,
                listOf(AnimePlayListEpisode("第 1 集", "fixture-episode")), "fixture")
            val ticket = PreviewPlaybackHandoff.register(arg, "file:///expired.mp4", emptyMap(),
                player, selector, bitmap) {}
            assertNotNull(PreviewPlaybackHandoff.source(ticket, "fixture-episode"))
            assertNull(PreviewPlaybackHandoff.claim(ticket)) // IDLE never belongs in the full player.
            assertNull(PreviewPlaybackHandoff.source(ticket, "fixture-episode"))
            assertTrue(bitmap.isRecycled)
        }
        compose.waitUntil(timeoutMillis = 5_000) { releases.get() == 1 }
    }

    @Test fun activePreviewRefillsEarlyWithoutIncreasingHiddenPreloadOrStartDelay() {
        compose.runOnUiThread {
            val control = PreviewHandoffLoadControl.create()
            val playerId = PlayerId.UNSET
            val period = MediaPeriodId(Any())
            fun at(ms: Long, playing: Boolean = true, rebuffering: Boolean = false) =
                LoadControl.Parameters(playerId, Timeline.EMPTY, period, 0L, ms * 1_000L,
                    1f, playing, rebuffering, C.TIME_UNSET)
            control.onPrepared(playerId)
            try {
                assertTrue(control.shouldContinueLoading(at(0, playing = false)))
                assertFalse(control.shouldContinueLoading(at(5_000, playing = false)))
                assertTrue(control.shouldStartPlayback(at(400)))
                assertTrue(control.shouldContinueLoading(at(5_000)))
                assertFalse(control.shouldContinueLoading(at(12_000)))
                assertFalse(control.shouldContinueLoading(at(8_000)))
                assertTrue(control.shouldContinueLoading(at(5_900)))
                assertFalse(control.shouldStartPlayback(at(800, rebuffering = true)))
                assertTrue(control.shouldStartPlayback(at(1_800, rebuffering = true)))
                assertFalse(control.canPrefetch)
            } finally {
                control.onReleased(playerId)
            }
        }
    }

    @Test fun promotionRestoresNormalBufferPolicyWithoutDiscardingAllocations() {
        compose.runOnUiThread {
            val control = PreviewHandoffLoadControl.create()
            val playerId = PlayerId.UNSET
            val parameters = LoadControl.Parameters(playerId, Timeline.EMPTY, MediaPeriodId(Any()),
                60_000_000L, 12_000_000L, 1f, true, false, C.TIME_UNSET)
            control.onPrepared(playerId)
            assertEquals(60_000_000L, control.getBackBufferDurationUs(playerId))
            assertTrue(control.retainBackBufferFromKeyframe(playerId))
            val allocator = control.allocator
            val allocation = allocator.allocate()
            val allocated = allocator.totalBytesAllocated
            assertFalse(control.shouldContinueLoading(parameters))
            control.promote()
            assertSame(allocator, control.allocator)
            assertEquals(allocated, allocator.totalBytesAllocated)
            assertTrue(control.shouldContinueLoading(parameters)) // Full playback fills its usual buffer.
            allocator.release(allocation)
            control.onReleased(playerId)
        }
    }
}
