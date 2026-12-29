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
            var mac = false
            val preview = mutableListOf<Long>()
            var scrubbing = false
            val glue = ProgressTransportControlGlue(context, Activity(), adapter,
                updateProgress = {}, openComments = {}, chooseEpisode = {},
                playPreviousEpisode = {}, playNextEpisode = {}, open4kModePicker = {}, openSpeedPicker = {},
                previewSeek = { position, _ -> if (mac) preview += position else adapter.seekTo(position) })
            val seekHost = SeekHost()
            glue.isSeekEnabled = true
            glue.host = seekHost
            val presenter = glue.playbackRowPresenter as PlaybackTransportRowPresenter
            val parent = FrameLayout(context)
            val holder = presenter.onCreateViewHolder(parent) as PlaybackTransportRowPresenter.ViewHolder
            parent.addView(holder.view)
            presenter.onBindViewHolder(holder, glue.controlsRow)
            // Match AnimePlayerFragment: Leanback enters seek mode with a synthetic
            // key. Only the smooth cursor owns the target during that event.
            val client = checkNotNull(seekHost.seekClient)
            holder.setPlaybackSeekUiClient(object : PlaybackSeekUi.Client() {
                override fun isSeekEnabled() = client.isSeekEnabled
                override fun getPlaybackSeekDataProvider() = client.playbackSeekDataProvider
                override fun onSeekPositionChanged(pos: Long) {
                    if (!glue.isSuppressingNativeSeekUpdate) client.onSeekPositionChanged(pos)
                }
                override fun onSeekStarted() {
                    scrubbing = true
                    client.onSeekStarted()
                }
                override fun onSeekFinished(cancelled: Boolean) {
                    val handled = glue.finishSmoothProgressSeek(cancelled)
                    client.onSeekFinished(cancelled && !handled)
                    scrubbing = false
                }
            })
            val seek = holder.view.findViewById<SeekBar>(androidx.leanback.R.id.playback_progress)
            seek.requestFocus()

            fun send(action: Int, key: Int, time: Long, repeat: Int = 0, down: Long = 1_000L) {
                val event = KeyEvent(down, time, action, key, repeat)
                if (!glue.prepareProgressSeekKeyEvent(event, seek, scrubbing = scrubbing, controlsVisible = true) &&
                    !glue.onKey(seek, key, event)) seek.dispatchKeyEvent(event)
            }
            send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1_000)
            assertEquals(1, adapter.seeks.size)
            assertEquals(105_000.0, adapter.positionMs.toDouble(), 1.0)
            send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1_050, 1)
            assertEquals(1, adapter.seeks.size)
            // Held motion is frame driven. Repeats alone must not flush the decoder.
            for (t in 1_100L..1_800L step 100) {
                send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, t, 2)
            }
            assertEquals(1, adapter.seeks.size)
            fun finish(key: Int) {
                assertTrue(scrubbing)
                glue.freezeProgressSeek()
                seek.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                seek.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                assertFalse(scrubbing)
            }
            finish(KeyEvent.KEYCODE_BACK)
            assertEquals(100_000L, adapter.positionMs)

            mac = true
            adapter.seeks.clear()
            glue.controlsRow.currentPosition = adapter.positionMs
            // CEC sends separate pulses. No intermediate Mac stream may be opened.
            for (t in listOf(8_000L, 8_200L)) {
                send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, t, down = t)
                send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, t + 30, down = t)
                assertTrue(adapter.seeks.isEmpty())
            }
            finish(KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals(listOf(105_000L, 110_000L), preview)
            assertEquals(listOf(110_000L), adapter.seeks)
            send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 9_000, down = 9_000)
            send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT, 9_050, down = 9_000)
            assertEquals(1, adapter.seeks.size)
            finish(KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals(listOf(110_000L, 105_000L), adapter.seeks)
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
