package com.jing.sakura.player

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.leanback.R as LeanbackR
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.auth.PlaybackSegments
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

@androidx.annotation.OptIn(UnstableApi::class)
class OutroNavigationTest {
    @Test fun downFromContinue() = checkPrompt(true)
    @Test fun downFromNext() = checkPrompt(false)

    @Test fun zeroSecondIntroAppearsImmediatelyOnEntry() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val file = File.createTempFile("intro-zero-test-", ".mp4", context.cacheDir)
        val caption = File.createTempFile("intro-zero-test-", ".vtt", context.cacheDir)
        inst.context.assets.open("outro-silent.mp4").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        caption.writeText("WEBVTT\n\n00:00:00.000 --> 00:01:25.000\nTest\n")
        val intent = Intent(context, PlaybackActivity::class.java)
        val prev = TvOptions.introPrompt
        TvOptions.introPrompt = true
        try {
            inst.runOnMainSync {
                val arg = NavigateToPlayerArg("Local test", "en:999999999:999999999", "", 0,
                    (1..2).map { AnimePlayListEpisode("$it", "en1:999999999:999999999:$it") }, EnglishSource.ID)
                val selector = DefaultTrackSelector(context)
                val player = ExoPlayer.Builder(context).setTrackSelector(selector).build()
                player.volume = 0f
                val uri = Uri.fromFile(file)
                val sub = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(caption)).setLanguage("en")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).setMimeType(MimeTypes.TEXT_VTT).build()
                player.setMediaItem(MediaItem.Builder().setUri(uri).setSubtitleConfigurations(listOf(sub)).build())
                player.prepare()
                intent.putExtra("video", PreviewPlaybackHandoff.register(arg, uri.toString(), emptyMap(),
                    player, selector, null, englishCaptions = Uri.fromFile(caption).toString(),
                    englishSegments = PlaybackSegments(introStartMs = 0L, introEndMs = 80_000L)) {})
            }
            ActivityScenario.launch<PlaybackActivity>(intent).use { scenario ->
                val limit = SystemClock.uptimeMillis() + 10_000L
                var shown = false
                while (SystemClock.uptimeMillis() < limit && !shown) {
                    scenario.onActivity { activity ->
                        val button = activity.findViewById<View>(R.id.player_skip_segment)
                        shown = button.isShown && button.hasFocus()
                    }
                    if (!shown) SystemClock.sleep(50)
                }
                assertTrue("00:00 intro skip button did not appear on entry", shown)
            }
        } finally {
            TvOptions.introPrompt = prev
            file.delete()
            caption.delete()
        }
    }

    private fun checkPrompt(fromContinue: Boolean) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        // The 90-second silent colour clip belongs to androidTest only.
        val file = File.createTempFile("outro-test-", ".mp4", context.cacheDir)
        val caption = File.createTempFile("outro-test-", ".vtt", context.cacheDir)
        inst.context.assets.open("outro-silent.mp4").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        caption.writeText("WEBVTT\n\n00:00:00.000 --> 00:01:25.000\nTest\n")
        val intent = Intent(context, PlaybackActivity::class.java)
        val prev = TvOptions.outroPrompt
        TvOptions.outroPrompt = true
        try {
            inst.runOnMainSync {
                val arg = NavigateToPlayerArg("Local test", "en:999999999:999999999", "", 0,
                    (1..2).map { AnimePlayListEpisode("$it", "en1:999999999:999999999:$it") }, EnglishSource.ID)
                val selector = DefaultTrackSelector(context)
                val player = ExoPlayer.Builder(context).setTrackSelector(selector).build()
                player.volume = 0f
                val uri = Uri.fromFile(file)
                val sub = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(caption)).setLanguage("en")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).setMimeType(MimeTypes.TEXT_VTT).build()
                player.setMediaItem(MediaItem.Builder().setUri(uri).setSubtitleConfigurations(listOf(sub)).build())
                player.prepare()
                intent.putExtra("video", PreviewPlaybackHandoff.register(arg, uri.toString(), emptyMap(),
                    player, selector, null, englishCaptions = Uri.fromFile(caption).toString(),
                    englishSegments = PlaybackSegments(outroStartMs = 6_500, outroEndMs = 90_000, outroAction = "next")) {})
            }
            ActivityScenario.launch<PlaybackActivity>(intent).use { scenario ->
                fun await(label: String, test: (PlaybackActivity) -> Boolean) {
                    val limit = SystemClock.uptimeMillis() + 14_500
                    do {
                        var found = false
                        scenario.onActivity { found = test(it) }
                        if (found) return
                        SystemClock.sleep(50)
                    } while (SystemClock.uptimeMillis() < limit)
                    fail(label)
                }
                fun key(code: Int) = scenario.onActivity {
                    it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
                fun PlaybackActivity.hasHeader() = findViewById<View>(R.id.player_header).isShown
                val next = R.id.player_skip_segment
                val keep = R.id.player_continue_outro
                await("countdown with controls hidden") {
                    it.findViewById<View>(next).hasFocus() && it.findViewById<View>(keep).isShown && !it.hasHeader()
                }
                fun choice(code: Int, dest: Int) {
                    key(code)
                    scenario.onActivity {
                        assertTrue("wrong focus for key $code", it.findViewById<View>(dest).hasFocus())
                        assertFalse("title appeared on key $code", it.hasHeader())
                    }
                }
                choice(KeyEvent.KEYCODE_DPAD_RIGHT, keep)
                choice(KeyEvent.KEYCODE_DPAD_LEFT, next)
                choice(KeyEvent.KEYCODE_DPAD_UP, next)
                choice(KeyEvent.KEYCODE_DPAD_RIGHT, keep)
                choice(KeyEvent.KEYCODE_DPAD_RIGHT, keep)
                if (!fromContinue) choice(KeyEvent.KEYCODE_DPAD_LEFT, next)
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                await("down opens progress, title and episode together") {
                    it.hasHeader() && it.findViewById<View>(R.id.player_header_title).isShown &&
                    it.findViewById<View>(R.id.player_header_episode).isShown &&
                    it.findViewById<View>(LeanbackR.id.playback_progress)?.hasFocus() == true
                }
            }
        } finally {
            TvOptions.outroPrompt = prev
            file.delete()
            caption.delete()
        }
    }
}
