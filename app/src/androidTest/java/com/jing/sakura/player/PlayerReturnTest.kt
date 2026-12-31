package com.jing.sakura.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.children
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.screen.PlayerReturnOverlay
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.repo.CycaniSource
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerReturnTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun blackAndMissingBuffersStillFoldAndFinishOnce() {
        val black = Bitmap.createBitmap(50, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        for (frame in listOf(black, null)) {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                val done = CountDownLatch(1)
                val ends = AtomicInteger()
                val folds = AtomicInteger()
                scenario.onActivity { host ->
                    val overlay = PlayerReturnOverlay(host, frame, null) { ends.incrementAndGet(); done.countDown() }
                    host.setContentView(overlay)
                    val sample = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(sample)
                    overlay.viewTreeObserver.addOnDrawListener {
                        if (overlay.width > 0 && overlay.height > 0) {
                            canvas.save()
                            canvas.scale(160f / overlay.width, 90f / overlay.height)
                            overlay.draw(canvas)
                            canvas.restore()
                            // The lower corners pull inward while the centre is still black.
                            if (Color.blue(sample.getPixel(2, 72)) - Color.blue(sample.getPixel(80, 72)) > 18)
                                folds.incrementAndGet()
                        }
                    }
                }
                assertTrue(done.await(5, TimeUnit.SECONDS))
                assertTrue(folds.get() > 0)
                assertEquals(1, ends.get())
            }
        }
    }

    @Test fun lastLocalEpisodeFoldsBeforeClosingFromPreviewAndDetail() = checkReturn(automatic = true)

    @Test fun backFoldsFromHistoryAndFullScreenPreview() = checkReturn(automatic = false)

    private fun checkReturn(automatic: Boolean) {
        val previous = TvOptions.simpleMotion
        val clip = File.createTempFile("episode", ".mp4", context.cacheDir)
        try {
            TvOptions.simpleMotion = false
            instrumentation.context.assets.open("preview-prepared.mp4").use { input ->
                clip.outputStream().use { input.copyTo(it) }
            }
            for (handoff in listOf(false, true)) {
                // Reuse the local player for all entries. A warm launch uses normal episode motion.
                val detail = automatic && !handoff
                val arg = NavigateToPlayerArg("Test", "test-return", "", 0,
                    listOf(AnimePlayListEpisode("1", "test-return-1")), CycaniSource.SOURCE_ID, detailWarm = !handoff)
                assumeTrue(PlayerWindowMotion.forLaunch(context, arg) != PlayerWindowMotion.None)
                val ended = CountDownLatch(1)
                val playing = CountDownLatch(1)
                val intent = Intent(context, PlaybackActivity::class.java).putExtra("return_to_detail", detail)
                instrumentation.runOnMainSync {
                    val selector = DefaultTrackSelector(context)
                    val player = ExoPlayer.Builder(context).setTrackSelector(selector).build()
                    if (!automatic) player.repeatMode = Player.REPEAT_MODE_ONE
                    player.addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (isPlaying) playing.countDown()
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) ended.countDown()
                        }
                    })
                    val uri = Uri.fromFile(clip)
                    player.setMediaItem(MediaItem.fromUri(uri))
                    player.prepare()
                    val ticket = PreviewPlaybackHandoff.register(arg, uri.toString(), emptyMap(),
                        player, selector, null) {}
                    intent.putExtra("video", ticket)
                }
                ActivityScenario.launch<PlaybackActivity>(intent).use { scenario ->
                    val draws = AtomicInteger()
                    val duplicates = AtomicInteger()
                    scenario.onActivity { activity ->
                        val root = activity.findViewById<FrameLayout>(R.id.playback_root)
                        root.viewTreeObserver.addOnDrawListener {
                            val count = root.children.count { it is PlayerReturnOverlay }
                            if (count > 1) duplicates.incrementAndGet()
                            if (count > 0 && draws.incrementAndGet() == 1) root.post { activity.finish() }
                        }
                    }
                    if (automatic) {
                        assertTrue("Clip did not reach its end", ended.await(10, TimeUnit.SECONDS))
                    } else {
                        assertTrue("Clip failed to start", playing.await(8, TimeUnit.SECONDS))
                        instrumentation.waitForIdleSync()
                        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    }
                    val deadline = SystemClock.uptimeMillis() + 8000
                    while (scenario.state != Lifecycle.State.DESTROYED && SystemClock.uptimeMillis() < deadline)
                        SystemClock.sleep(50)
                    assertEquals(Lifecycle.State.DESTROYED, scenario.state)
                    assertTrue("Missing fold (automatic=$automatic, handoff=$handoff)", draws.get() > 2)
                    assertEquals(0, duplicates.get())
                }
            }
        } finally {
            TvOptions.simpleMotion = previous
            clip.delete()
        }
    }
}
