package com.jing.sakura.player

import android.app.Activity
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.widget.FrameLayout
import androidx.leanback.widget.SeekBar
import androidx.leanback.widget.PlaybackSeekUi
import androidx.leanback.widget.PlaybackTransportRowPresenter
import androidx.leanback.media.PlaybackGlueHost
import androidx.leanback.media.PlayerAdapter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackHeldSeekTest {
    private class SeekAdapter : PlayerAdapter() {
        var positionMs = 100_000L
        val seeks = mutableListOf<Long>()
        override fun play() = Unit
        override fun pause() = Unit
        override fun isPrepared() = true
        override fun getDuration() = 24 * 60_000L
        override fun getCurrentPosition() = positionMs
        override fun seekTo(positionInMs: Long) { positionMs = positionInMs; seeks += positionInMs }
    }

    private class SeekHost : PlaybackGlueHost(), PlaybackSeekUi {
        var seekClient: PlaybackSeekUi.Client? = null
        override fun setPlaybackSeekUiClient(client: PlaybackSeekUi.Client?) { seekClient = client }
    }

    @Test fun nativeAndCecDirectionsUseOneSeekAndIgnoreOtherFocus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, androidx.leanback.R.style.Theme_Leanback)
            val adapter = SeekAdapter()
            val glue = ProgressTransportControlGlue(context, Activity(), adapter,
                updateProgress = {}, openComments = {}, chooseEpisode = {}, switchSourceFallback = {},
                playPreviousEpisode = {}, playNextEpisode = {}, open4kModePicker = {}, openSpeedPicker = {})
            val seekHost = SeekHost()
            glue.isSeekEnabled = true
            glue.host = seekHost
            val presenter = glue.playbackRowPresenter as PlaybackTransportRowPresenter
            val parent = FrameLayout(context)
            val holder = presenter.onCreateViewHolder(parent) as PlaybackTransportRowPresenter.ViewHolder
            parent.addView(holder.view)
            presenter.onBindViewHolder(holder, glue.controlsRow)
            holder.setPlaybackSeekUiClient(checkNotNull(seekHost.seekClient))
            val seek = holder.view.findViewById<SeekBar>(androidx.leanback.R.id.playback_progress)
            seek.requestFocus()

            fun send(action: Int, key: Int, time: Long, repeat: Int = 0, down: Long = 1_000L) {
                val event = KeyEvent(down, time, action, key, repeat)
                if (!glue.prepareProgressSeekKeyEvent(event, seek, scrubbing = false, controlsVisible = true) &&
                    !glue.onKey(seek, key, event)) seek.dispatchKeyEvent(event)
            }
            send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1_000)
            assertEquals(1, adapter.seeks.size)
            assertEquals(105_000.0, adapter.positionMs.toDouble(), 1.0)
            send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1_050, 1)
            assertEquals(1, adapter.seeks.size)
            var previous = adapter.positionMs
            for ((time, step) in listOf(1_800L to 10_000L, 3_000L to 20_000L, 7_000L to 28_800L)) {
                send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, time, 2)
                assertEquals(step.toDouble(), (adapter.positionMs - previous).toDouble(), 1.0)
                previous = adapter.positionMs
            }
            assertEquals(4, adapter.seeks.size)
            send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 7_001)
            send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 7_200, 6)
            assertEquals(5_000.0, (previous - adapter.positionMs).toDouble(), 1.0)
            send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT, 7_201)
            // Match a bridge that produces a fresh downTime and no repeat flag on every pulse.
            for (t in 8_000L..12_000L step 200) {
                val before = adapter.positionMs
                send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, t, down = t)
                send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, t + 30, down = t)
                assertEquals(PlaybackSeekPolicy.heldIncrementMs(adapter.duration, t - 8_000).toDouble(),
                    (adapter.positionMs - before).toDouble(), 1.0)
            }
            // The fragment passes Back directly to the seek bar while scrubbing.
            seek.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            seek.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            assertEquals(100_000L, adapter.positionMs)
            val writes = adapter.seeks.size
            val oldHold = KeyEvent(1_000, 8_000, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 99)
            assertFalse(glue.prepareProgressSeekKeyEvent(oldHold, null, scrubbing = false, controlsVisible = true))
            assertEquals(writes, adapter.seeks.size)
            assertTrue(seek.hasFocus())
            presenter.onUnbindViewHolder(holder)
            glue.host = null
        }
    }
}
