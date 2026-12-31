package com.jing.sakura.player

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.leanback.media.PlaybackTransportControlGlue
import androidx.leanback.media.PlayerAdapter
import androidx.leanback.widget.ItemAlignmentFacet
import androidx.leanback.widget.PlaybackRowPresenter
import androidx.leanback.widget.PlaybackTransportRowPresenter
import androidx.leanback.widget.SeekBar
import androidx.leanback.widget.Action
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ControlButtonPresenterSelector
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.SinglePresenterSelector
import androidx.leanback.widget.PlaybackControlsRow.PlayPauseAction
import androidx.leanback.widget.PlaybackControlsRow.SkipNextAction
import androidx.leanback.widget.PlaybackControlsRow.SkipPreviousAction
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import kotlin.math.roundToInt

/** Official Leanback transport controls with only episode-specific extensions. */
internal class ProgressTransportControlGlue<T : PlayerAdapter>(
    context: Context,
    private val activity: Activity,
    impl: T,
    private val onPlayPauseAction: (PlayPauseAction) -> Boolean = { false },
    private val updateProgress: () -> Unit,
    private val openComments: (() -> Unit)?,
    private val openSubtitles: (() -> Unit)? = null,
    private val chooseEpisode: () -> Unit,
    private val playPreviousEpisode: () -> Unit,
    private val playNextEpisode: () -> Unit,
    private val open4kModePicker: () -> Unit,
    private val openSpeedPicker: () -> Unit,
    private val hasPreviousEpisode: () -> Boolean = { false },
    private val hasNextEpisode: () -> Boolean = { false },
    movieSubtitles: Boolean = false,
    private val previewSeek: (Long, Boolean) -> Unit = { position, _ -> impl.seekTo(position) },
    private val confirmSeek: (Long) -> Unit = { impl.seekTo(it) }
) : PlaybackTransportControlGlue<T>(context, impl) {

    private val appContext = context
    private var primaryAdapter: ArrayObjectAdapter? = null
    private var secondaryActionsAdapter: ArrayObjectAdapter? = null

    private val previousAction = SkipPreviousAction(context).apply {
        icon = ContextCompat.getDrawable(context, R.drawable.ic_player_skip_previous)
    }
    private val nextAction = SkipNextAction(context).apply {
        icon = ContextCompat.getDrawable(context, R.drawable.ic_player_skip_next)
    }
    private val episodeListAction = Action(
        ACTION_EPISODE_LIST,
        if (movieSubtitles) (if (openSubtitles != null) "Source" else "Subtitles") else context.getString(R.string.player_episode_list),
        null,
        ContextCompat.getDrawable(context, R.drawable.play_list)
    )
    private val subtitlesAction = Action(
        ACTION_SUBTITLES,
        "Subtitles · ${SubtitleLanguageCatalog.shortBadge(TvOptions.englishSubtitleLanguage)}",
        null,
        ContextCompat.getDrawable(context, R.drawable.ic_player_subtitles)
    )
    private val fast4kAction = Action(
        ACTION_FAST_4K,
        context.getString(Tv4kMode.OFF.labelRes),
        null,
        ContextCompat.getDrawable(context, R.drawable.ic_player_display)
    )
    private val commentsAction = Action(
        17L, "彈幕", null, ContextCompat.getDrawable(context, R.drawable.ic_danmaku)
    )
    private val speedAction = Action(
        13L, "播放速度 · 1×", null,
        ContextCompat.getDrawable(context, R.drawable.ic_player_speed)
    )
    override fun onCreatePrimaryActions(primaryActionsAdapter: ArrayObjectAdapter) {
        super.onCreatePrimaryActions(primaryActionsAdapter)
        primaryAdapter = primaryActionsAdapter
        // Keep Leanback's original action so its playback state and accessibility labels stay in sync.
        val playPause = primaryActionsAdapter[0] as PlayPauseAction
        val state = playPause.index
        playPause.setDrawables(arrayOf(
            requireNotNull(ContextCompat.getDrawable(appContext, R.drawable.ic_player_play)),
            requireNotNull(ContextCompat.getDrawable(appContext, R.drawable.ic_player_pause))
        ))
        playPause.index = state
        primaryActionsAdapter.add(0, previousAction)
        primaryActionsAdapter.add(nextAction)
        primaryActionsAdapter.add(speedAction)
        // Leanback actions don't expose an enabled state. Keep its presenter for icons,
        // accessibility and playback updates, then bind availability by action identity.
        val buttons = (primaryActionsAdapter.presenterSelector as ControlButtonPresenterSelector).secondaryPresenter
        primaryActionsAdapter.presenterSelector = SinglePresenterSelector(object : Presenter() {
            override fun onCreateViewHolder(parent: ViewGroup) = buttons.onCreateViewHolder(parent)
            override fun onUnbindViewHolder(viewHolder: ViewHolder) = buttons.onUnbindViewHolder(viewHolder)
            override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
                buttons.onBindViewHolder(viewHolder, item)
                (viewHolder.view as ControlChip).setActionAvailable(when (item) {
                    previousAction -> hasPreviousEpisode()
                    nextAction -> hasNextEpisode()
                    else -> true
                })
            }
        })
    }

    fun refreshEpisodeActions() {
        val adapter = primaryAdapter ?: return
        adapter.notifyArrayItemRangeChanged(adapter.indexOf(previousAction), 1)
        adapter.notifyArrayItemRangeChanged(adapter.indexOf(nextAction), 1)
    }

    override fun onCreateSecondaryActions(secondaryActionsAdapter: ArrayObjectAdapter) {
        super.onCreateSecondaryActions(secondaryActionsAdapter)
        this.secondaryActionsAdapter = secondaryActionsAdapter
        secondaryActionsAdapter.add(episodeListAction)
        if (openSubtitles != null) secondaryActionsAdapter.add(subtitlesAction)
        if (openComments != null) secondaryActionsAdapter.add(commentsAction)
        secondaryActionsAdapter.add(fast4kAction)
    }

    fun secondaryActionSlot(name: String): Int {
        val adapter = secondaryActionsAdapter ?: return -1
        val target = when (name) {
            "episode" -> episodeListAction
            "subtitles" -> subtitlesAction
            "comments" -> commentsAction
            "quality" -> fast4kAction
            else -> return -1
        }
        return adapter.indexOf(target)
    }

    fun updateSubtitleAction(languageCode: String) {
        val label = "Subtitles · ${SubtitleLanguageCatalog.shortBadge(languageCode)}"
        if (subtitlesAction.label1 == label) return
        subtitlesAction.label1 = label
        secondaryActionsAdapter?.let { adapter ->
            val index = adapter.indexOf(subtitlesAction)
            if (index >= 0) adapter.notifyArrayItemRangeChanged(index, 1)
        }
    }

    private val smoothScrubber = PlaybackSmoothScrubber()
    var seekOriginMs: Long? = null
        private set
    private var transportPresenter: PlaybackTransportRowPresenter? = null
    private var attachedSeekBar: SeekBar? = null
    private var smoothFrameScheduled = false
    var isSuppressingNativeSeekUpdate: Boolean = false
        private set

    private val smoothFrameTick = object : Runnable {
        override fun run() {
            smoothFrameScheduled = false
            val bar = attachedSeekBar ?: return
            val duration = playerAdapter.duration
            if (duration <= 0L) return
            if (!bar.isAttachedToWindow) {
                resetProgressSeek()
                return
            }
            val output = smoothScrubber.onFrame(SystemClock.uptimeMillis()) ?: return
            applySmoothScrubOutput(bar, duration, output)
        }
    }

    override fun onCreateRowPresenter(): PlaybackRowPresenter = super.onCreateRowPresenter().also {
        // Leanback may bind the first row before installing its bottom alignment.
        // Use the same anchor on the first frame and after a background/foreground cycle.
        it.setFacet(ItemAlignmentFacet::class.java, ItemAlignmentFacet().apply {
            alignmentDefs.single().itemAlignmentOffsetPercent = 100f
        })
        transportPresenter = it as? PlaybackTransportRowPresenter
        updateSeekIncrement()
    }

    private fun updateSeekIncrement() {
        val duration = playerAdapter.duration
        transportPresenter?.defaultSeekIncrement = PlaybackSeekPolicy.fraction(
            duration, PlaybackSeekPolicy.incrementMs(duration)
        )
    }

    fun resetProgressSeek() {
        stopSmoothFrameLoop()
        seekOriginMs = null
        smoothScrubber.reset()
        updateSeekIncrement()
    }

    fun freezeProgressSeek() {
        stopSmoothFrameLoop()
        smoothScrubber.freezeSelection()
    }

    // Finish before Leanback resumes playback. It must not issue a second,
    // approximate seek to the previous keyframe when Back is pressed.
    fun finishSmoothProgressSeek(cancelled: Boolean): Boolean {
        val origin = seekOriginMs ?: return false
        stopSmoothFrameLoop()
        val target = smoothScrubber.finishAndConsumeFinalSeek(cancelled, deferred = true) ?: origin
        seekOriginMs = null
        confirmSeek(target)
        controlsRow?.currentPosition = target
        updateSeekIncrement()
        return true
    }

    private fun stopSmoothFrameLoop() {
        attachedSeekBar?.removeCallbacks(smoothFrameTick)
        smoothFrameScheduled = false
    }

    private fun scheduleSmoothFrameLoop(bar: SeekBar) {
        attachedSeekBar = bar
        if (smoothFrameScheduled) return
        smoothFrameScheduled = true
        bar.postOnAnimation(smoothFrameTick)
    }

    private fun applySmoothScrubOutput(
        bar: SeekBar,
        duration: Long,
        output: PlaybackSmoothScrubber.FrameOutput
    ) {
        val max = bar.max.takeIf { it > 0 } ?: Int.MAX_VALUE
        val progress = ((output.visualPositionMs.toDouble() / duration.toDouble()) * max)
            .roundToInt()
            .coerceIn(0, max)
        bar.progress = progress
        controlsRow?.currentPosition = output.visualPositionMs
        // Never trigger end-of-episode navigation by previewing the right edge.
        val picture = output.commitSeekMs ?: output.previewMs
        if (picture != null) {
            previewSeek(picture.coerceAtMost((duration - 1L).coerceAtLeast(0L)), output.commitSeekMs != null)
        }
        if (output.keepAnimating) {
            scheduleSmoothFrameLoop(bar)
        } else {
            stopSmoothFrameLoop()
        }
    }

    /**
     * Smooth 60fps D-pad scrubbing on Leanback's SeekBar. Enters Leanback's native seek mode on the
     * first press with zero jump, then drives visual progress at display vsync while throttling
     * underlying decoder seeks and committing the exact position on release/confirm.
     */
    fun syncQuickSeekPosition(positionMs: Long) {
        controlsRow?.currentPosition = positionMs
    }

    fun prepareProgressSeekKeyEvent(
        event: KeyEvent,
        seekBar: SeekBar?,
        scrubbing: Boolean,
        controlsVisible: Boolean = host?.isControlsOverlayVisible == true
    ): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> 0
        }
        val duration = playerAdapter.duration
        if (direction == 0) return false
        val inProgress = scrubbing && smoothScrubber.isActive
        if (!inProgress && (!controlsVisible || seekBar?.hasFocus() != true ||
                !isSeekEnabled || seekProvider != null)) return false
        // Never let a transient focus or duration loss dispatch pulses a second time to
        // Leanback's step-based seek handler while the smooth preview owns this gesture.
        if (seekBar == null || duration <= 0L) return inProgress
        if (event.isCanceled && event.action != KeyEvent.ACTION_UP) return inProgress
        attachedSeekBar = seekBar
        val nowMs = SystemClock.uptimeMillis()
        if (event.action == KeyEvent.ACTION_UP) {
            val output = smoothScrubber.onKeyUp(direction, event.deviceId, event.eventTime, nowMs)
            if (output != null) applySmoothScrubOutput(seekBar, duration, output)
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false

        if (!smoothScrubber.isActive) {
            seekOriginMs = playerAdapter.currentPosition.coerceIn(0L, duration)
        }
        if (!scrubbing) {
            // Enter Leanback's native seek mode (hiding rows & saving cancel position) without
            // jumping the SeekBar or issuing a premature seek.
            val presenter = transportPresenter
            presenter?.defaultSeekIncrement = 0f
            isSuppressingNativeSeekUpdate = true
            try {
                seekBar.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, event.keyCode))
            } finally {
                isSuppressingNativeSeekUpdate = false
                updateSeekIncrement()
            }
        }

        val currentPos = if (smoothScrubber.isActive) {
            smoothScrubber.currentVisualPositionMs
        } else {
            seekOriginMs ?: playerAdapter.currentPosition.coerceIn(0L, duration)
        }
        val output = smoothScrubber.onKeyDown(
            direction = direction,
            downTimeMs = event.downTime,
            eventTimeMs = event.eventTime,
            repeatCount = event.repeatCount,
            currentPositionMs = currentPos,
            durationMs = duration,
            nowMs = nowMs,
            deviceId = event.deviceId,
            simpleMotion = TvOptions.simpleMotion
        )
        applySmoothScrubOutput(seekBar, duration, output)
        return true
    }

    override fun onUpdateProgress() {
        if (smoothScrubber.isActive) return
        updateSeekIncrement()
        super.onUpdateProgress()
        updateProgress()
    }

    override fun onActionClicked(action: Action) {
        when (action) {
            previousAction -> if (hasPreviousEpisode()) playPreviousEpisode()
            nextAction -> if (hasNextEpisode()) playNextEpisode()
            episodeListAction -> chooseEpisode()
            subtitlesAction -> openSubtitles?.invoke()
            fast4kAction -> open4kModePicker()
            commentsAction -> openComments?.invoke()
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
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    // Silent ±5s quick-seek is handled by AnimePlayerFragment without waking UI.
                    return true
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

    fun updateSpeedAction(speed: Float) {
        speedAction.label1 = "播放速度 · ${speed.toString().removeSuffix(".0")}×"
        primaryAdapter?.let { adapter ->
            val index = adapter.indexOf(speedAction)
            if (index >= 0) adapter.notifyArrayItemRangeChanged(index, 1)
        }
    }

    fun update4kAction(
        mode: Tv4kMode,
        mac: Boolean = false,
        macConfig: com.jing.sakura.player.mac.MacAssistConfig? = null,
    ) {
        val label = if (mac && macConfig != null) QualityPill.mac(macConfig).caption
            else appContext.getString(mode.labelRes)
        if (fast4kAction.label1 == label) return
        fast4kAction.label1 = label
        fast4kAction.icon = ContextCompat.getDrawable(
            appContext,
            if (mac) R.drawable.ic_player_laptop else R.drawable.ic_player_display
        )
        secondaryActionsAdapter?.let { adapter ->
            val index = adapter.indexOf(fast4kAction)
            if (index >= 0) adapter.notifyArrayItemRangeChanged(index, 1)
        }
    }

    companion object {
        private const val ACTION_EPISODE_LIST = 10L
        private const val ACTION_FAST_4K = 11L
        private const val ACTION_SUBTITLES = 12L
    }
}
