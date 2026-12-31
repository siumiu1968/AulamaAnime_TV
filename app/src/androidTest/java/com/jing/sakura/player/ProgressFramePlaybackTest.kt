package com.jing.sakura.player

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.leanback.R as LeanbackR
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.repo.CycaniSource
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Optional hardware test using the same silent 1080p cache/assist.mp4 as the Mac playback test. */
@androidx.annotation.OptIn(UnstableApi::class)
class ProgressFramePlaybackTest {
    @Test fun fullScreenFramesFollowTheHoldAndOnlyOkCommits() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val file = File(context.cacheDir, "assist.mp4")
        assumeTrue(file.isFile)
        val frames = AtomicInteger()
        val intent = Intent(context, PlaybackActivity::class.java)
        lateinit var player: ExoPlayer
        inst.runOnMainSync {
            val arg = NavigateToPlayerArg("Test", "test-frames", "", 0,
                listOf(AnimePlayListEpisode("1", "test-frames-1")), CycaniSource.SOURCE_ID)
            val selector = DefaultTrackSelector(context)
            player = tvPlayerBuilder(context).setTrackSelector(selector).build()
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { frames.incrementAndGet() }
            })
            val uri = Uri.fromFile(file)
            player.setMediaItem(MediaItem.fromUri(uri), 60_000)
            player.prepare()
            intent.putExtra("video", PreviewPlaybackHandoff.register(arg, uri.toString(), emptyMap(),
                player, selector, null) {})
        }
        ActivityScenario.launch<PlaybackActivity>(intent).use { scenario ->
            fun await(description: String, condition: (PlaybackActivity) -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 8_000
                do {
                    var ready = false
                    scenario.onActivity { ready = condition(it) }
                    if (ready) return
                    SystemClock.sleep(45)
                } while (SystemClock.uptimeMillis() < deadline)
                fail(description)
            }
            fun key(code: Int) = scenario.onActivity {
                it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            await("full player ready") { frames.get() > 0 && player.isPlaying && it.hasWindowFocus() }
            fun focusBar() {
                var visible = false
                scenario.onActivity { visible = it.findViewById<View>(LeanbackR.id.playback_progress)?.isShown == true }
                if (!visible) key(KeyEvent.KEYCODE_DPAD_UP)
                await("progress focus") {
                    val bar = it.findViewById<View>(LeanbackR.id.playback_progress)
                    bar != null && bar.isShown && bar.requestFocus() && bar.hasFocus()
                }
            }
            fun drag(right: Boolean): Long {
                focusBar()
                val code = if (right) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                val down = SystemClock.uptimeMillis()
                val before = frames.get()
                var repeat = 0
                do {
                    scenario.onActivity {
                        it.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, repeat++))
                    }
                    SystemClock.sleep(85)
                } while (SystemClock.uptimeMillis() - down < 1_600)
                assertTrue("multiple preview frames during hold", frames.get() - before >= 2)
                scenario.onActivity {
                    it.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
                }
                await("paused preview") { !player.playWhenReady && player.playbackState == Player.STATE_READY }
                var position = 0L
                scenario.onActivity { position = player.currentPosition }
                return position
            }
            var origin = 0L
            scenario.onActivity { player.pause(); origin = player.currentPosition }
            val right = drag(true)
            assertTrue(right > origin + 5_000)
            key(KeyEvent.KEYCODE_BACK)
            await("Back restores the paused frame") {
                !player.playWhenReady && player.playbackState == Player.STATE_READY &&
                    abs(player.currentPosition - origin) < 50
            }
            scenario.onActivity { player.play() }
            await("resumed") { player.isPlaying }
            val left = drag(false)
            assertTrue(left < origin - 5_000)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("OK resumes at the displayed frame") {
                player.isPlaying && player.currentPosition in left..left + 800
            }
        }
    }
}
