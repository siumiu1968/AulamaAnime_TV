package com.jing.sakura.player

import android.app.Activity
import android.content.Context
import android.view.KeyEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.leanback.media.PlaybackTransportControlGlue
import androidx.leanback.media.PlayerAdapter
import androidx.leanback.widget.PlaybackRowPresenter
import androidx.leanback.widget.PlaybackTransportRowPresenter
import androidx.leanback.widget.Action
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.PlaybackControlsRow.FastForwardAction
import androidx.leanback.widget.PlaybackControlsRow.PlayPauseAction
import androidx.leanback.widget.PlaybackControlsRow.RewindAction
import androidx.leanback.widget.PlaybackControlsRow.SkipNextAction
import androidx.leanback.widget.PlaybackControlsRow.SkipPreviousAction
import com.jing.sakura.R

/** Official Leanback transport controls with only episode-specific extensions. */
internal class ProgressTransportControlGlue<T : PlayerAdapter>(
    context: Context,
    private val activity: Activity,
    impl: T,
    private val onPlayPauseAction: (PlayPauseAction) -> Boolean = { false },
    private val updateProgress: () -> Unit,
    private val openComments: () -> Unit,
    private val chooseEpisode: () -> Unit,
    private val switchSourceFallback: () -> Unit,
    private val playPreviousEpisode: () -> Unit,
    private val playNextEpisode: () -> Unit,
    private val open4kModePicker: () -> Unit,
    private val openSpeedPicker: () -> Unit
) : PlaybackTransportControlGlue<T>(context, impl) {

    private val appContext = context
    private var secondaryActionsAdapter: ArrayObjectAdapter? = null

    private val previousAction = SkipPreviousAction(context)
    private val rewindAction = RewindAction(context)
    private val fastForwardAction = FastForwardAction(context)
    private val nextAction = SkipNextAction(context)
    private val episodeListAction = Action(
        ACTION_EPISODE_LIST,
        context.getString(R.string.player_episode_list),
        null,
        ContextCompat.getDrawable(context, R.drawable.play_list)
    )
    private val fast4kAction = Action(
        ACTION_FAST_4K,
        context.getString(Tv4kMode.OFF.labelRes),
        null,
        ContextCompat.getDrawable(context, R.drawable.ic_player_4k_off)
    )
    private val commentsAction = Action(
        17L, "彈幕", null, ContextCompat.getDrawable(context, R.drawable.ic_danmaku)
    )
    private val speedAction = Action(
        13L, "播放速度 · 1×", null,
        ContextCompat.getDrawable(context, R.drawable.ic_player_speed)
    )
    private val sourceFallbackAction = Action(
        ACTION_SOURCE_FALLBACK,
        context.getString(R.string.player_switch_source),
        null,
        ContextCompat.getDrawable(context, R.drawable.play_list)
    )

    override fun onCreatePrimaryActions(primaryActionsAdapter: ArrayObjectAdapter) {
        super.onCreatePrimaryActions(primaryActionsAdapter)
        primaryActionsAdapter.add(0, previousAction)
        primaryActionsAdapter.add(1, rewindAction)
        primaryActionsAdapter.add(fastForwardAction)
        primaryActionsAdapter.add(nextAction)
    }

    override fun onCreateSecondaryActions(secondaryActionsAdapter: ArrayObjectAdapter) {
        super.onCreateSecondaryActions(secondaryActionsAdapter)
        this.secondaryActionsAdapter = secondaryActionsAdapter
        secondaryActionsAdapter.add(episodeListAction)
        secondaryActionsAdapter.add(commentsAction)
        secondaryActionsAdapter.add(speedAction)
        secondaryActionsAdapter.add(fast4kAction)
    }

    private val heldSeek = PlaybackHeldSeekController()
    private var heldStepMs: Long? = null
    private var transportPresenter: PlaybackTransportRowPresenter? = null

    override fun onCreateRowPresenter(): PlaybackRowPresenter = super.onCreateRowPresenter().also {
        transportPresenter = it as? PlaybackTransportRowPresenter
        updateSeekIncrement()
    }

    private fun updateSeekIncrement() {
        val duration = playerAdapter.duration
        transportPresenter?.defaultSeekIncrement = PlaybackSeekPolicy.fraction(
            duration, heldStepMs ?: PlaybackSeekPolicy.incrementMs(duration))
    }

    fun resetProgressSeek() {
        heldSeek.reset()
        clearHeldStep()
    }

    private fun clearHeldStep() {
        if (heldStepMs == null) return
        heldStepMs = null
        updateSeekIncrement()
    }

    /** Consume only throttled repeats. Accepted keys travel to the native SeekBar exactly once. */
    fun prepareProgressSeekKeyEvent(event: KeyEvent, progressFocused: Boolean): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> 0
        }
        if (!progressFocused || direction == 0 || event.isCanceled || !isSeekEnabled ||
            seekProvider != null || playerAdapter.duration <= 0L) {
            resetProgressSeek()
            return false
        }
        if (event.action == KeyEvent.ACTION_UP) {
            heldSeek.onKeyUp(direction, event.deviceId, event.eventTime)
            clearHeldStep()
            return false
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        heldStepMs = heldSeek.onKeyDown(direction, event.downTime, event.eventTime,
            event.repeatCount, playerAdapter.duration, event.deviceId) ?: return true
        updateSeekIncrement()
        return false
    }

    override fun onUpdateProgress() {
        updateSeekIncrement()
        super.onUpdateProgress()
        updateProgress()
    }

    override fun onActionClicked(action: Action) {
        when (action) {
            previousAction -> playPreviousEpisode()
            rewindAction -> seekBy(-PlaybackSeekPolicy.incrementMs(playerAdapter.duration))
            fastForwardAction -> seekBy(PlaybackSeekPolicy.incrementMs(playerAdapter.duration))
            nextAction -> playNextEpisode()
            episodeListAction -> chooseEpisode()
            sourceFallbackAction -> switchSourceFallback()
            fast4kAction -> open4kModePicker()
            commentsAction -> openComments()
            speedAction -> openSpeedPicker()
            is PlayPauseAction -> if (!onPlayPauseAction(action)) {
                super.onActionClicked(action)
            }
            else -> super.onActionClicked(action)
        }
    }

    override fun onKey(view: View?, keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) return true
            if (host.isControlsOverlayVisible) {
                host.hideControlsOverlay(true)
            } else {
                activity.finish()
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN) return true
            chooseEpisode()
            return true
        }

        if (!host.isControlsOverlayVisible) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) host.showControlsOverlay(true)
                    return super.onKey(view, keyCode, event)
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) host.showControlsOverlay(true)
                    return super.onKey(view, keyCode, event)
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.action == KeyEvent.ACTION_UP) {
                        if (playerAdapter.isPlaying) playerAdapter.pause() else playerAdapter.play()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_UP) host.showControlsOverlay(true)
                    return true
                }
            }
        }
        return super.onKey(view, keyCode, event)
    }

    private fun seekBy(deltaMs: Long) {
        val target = (playerAdapter.currentPosition + deltaMs).coerceAtLeast(0L)
        val duration = playerAdapter.duration
        playerAdapter.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
    }

    fun updateSpeedAction(speed: Float) {
        speedAction.label1 = "播放速度 · ${speed.toString().removeSuffix(".0")}×"
        secondaryActionsAdapter?.let { adapter ->
            val index = adapter.indexOf(speedAction)
            if (index >= 0) adapter.notifyArrayItemRangeChanged(index, 1)
        }
    }

    fun update4kAction(mode: Tv4kMode, mac: Boolean = false) {
        fast4kAction.label1 = if (mac) "Mac 4K HDR" else appContext.getString(mode.labelRes)
        fast4kAction.icon = ContextCompat.getDrawable(
            appContext,
            if (mac || mode.isEnabled) R.drawable.ic_player_4k_on else R.drawable.ic_player_4k_off
        )
        secondaryActionsAdapter?.let { adapter ->
            val index = adapter.indexOf(fast4kAction)
            if (index >= 0) adapter.notifyArrayItemRangeChanged(index, 1)
        }
    }

    fun showSourceFallbackAction(visible: Boolean) {
        val adapter = secondaryActionsAdapter ?: return
        val index = adapter.indexOf(sourceFallbackAction)
        if (visible && index < 0) adapter.add(sourceFallbackAction)
        if (!visible && index >= 0) adapter.remove(sourceFallbackAction)
    }

    companion object {
        private const val ACTION_EPISODE_LIST = 10L
        private const val ACTION_FAST_4K = 11L
        private const val ACTION_SOURCE_FALLBACK = 12L
    }
}
