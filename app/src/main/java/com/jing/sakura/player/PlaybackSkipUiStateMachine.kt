package com.jing.sakura.player

internal data class PlaybackSkipUiDecision(
    val active: ActivePlaybackSkip?,
    val isVisible: Boolean,
    val shouldStartCountdown: Boolean,
    val shouldRequestInitialFocus: Boolean,
    val shouldScheduleAutoHide: Boolean
)

internal enum class PlaybackSkipPromptState {
    INACTIVE,
    VISIBLE,
    HIDDEN
}

internal enum class PlaybackSkipPromptKeyKind {
    DIRECTION,
    CONFIRM
}

internal enum class PlaybackSkipPromptKeyAction {
    PASS_THROUGH,
    CONSUME,
    REVEAL_PROMPT,
    ACTIVATE_SKIP
}

/** Routes prompt wake-up and confirmation without depending on Android key classes. */
internal class PlaybackSkipPromptKeyController {
    private var capturedKeyId: Int? = null
    private var capturedKeyUpAction = PlaybackSkipPromptKeyAction.CONSUME

    fun onKeyDown(
        keyId: Int,
        keyKind: PlaybackSkipPromptKeyKind,
        promptState: PlaybackSkipPromptState,
        playerControlsVisible: Boolean,
        repeatCount: Int,
        speedLocked: Boolean = false
    ): PlaybackSkipPromptKeyAction {
        if (capturedKeyId != null) return PlaybackSkipPromptKeyAction.CONSUME
        // A timed-out intro prompt must never steal OK or arrows from a visible chip.
        if (playerControlsVisible || repeatCount > 0) {
            return PlaybackSkipPromptKeyAction.PASS_THROUGH
        }
        return when {
            // An unlocked OK can still begin a hold. At locked 2× use the first
            // OK just to wake the prompt, without unlocking or accepting it.
            promptState == PlaybackSkipPromptState.HIDDEN &&
                (keyKind == PlaybackSkipPromptKeyKind.DIRECTION || speedLocked) -> {
                capture(keyId, PlaybackSkipPromptKeyAction.CONSUME)
                PlaybackSkipPromptKeyAction.REVEAL_PROMPT
            }
            promptState == PlaybackSkipPromptState.VISIBLE && keyKind == PlaybackSkipPromptKeyKind.CONFIRM -> {
                capture(keyId, PlaybackSkipPromptKeyAction.ACTIVATE_SKIP)
                PlaybackSkipPromptKeyAction.CONSUME
            }
            else -> PlaybackSkipPromptKeyAction.PASS_THROUGH
        }
    }

    fun onKeyUp(keyId: Int): PlaybackSkipPromptKeyAction {
        if (capturedKeyId != keyId) return PlaybackSkipPromptKeyAction.PASS_THROUGH
        val action = capturedKeyUpAction
        capturedKeyId = null
        capturedKeyUpAction = PlaybackSkipPromptKeyAction.CONSUME
        return action
    }

    fun reset() {
        capturedKeyId = null
        capturedKeyUpAction = PlaybackSkipPromptKeyAction.CONSUME
    }

    private fun capture(keyId: Int, keyUpAction: PlaybackSkipPromptKeyAction) {
        capturedKeyId = keyId
        capturedKeyUpAction = keyUpAction
    }
}

/** Keeps skip actions predictable while progress seeking and D-pad input are in flight. */
internal class PlaybackSkipUiStateMachine {
    private var current: ActivePlaybackSkip? = null
    // A metadata gap must not undo an explicit cancellation in the same credits.
    private var countdownCancelled = false
    private val countingDown: Boolean
        get() = current?.advancesEpisode == true && !countdownCancelled && !currentEnteredThroughSeek
    private var dismissedType: ActivePlaybackSkip.Type? = null
    private var continuedOutroStartMs: Long? = null
    private var skipTargetMs: Long? = null
    private var nextEntryComesFromSeek = false
    private var currentEnteredThroughSeek = false
    // A late position tick or refreshed end timestamp is not a new intro/outro.
    private var timedOutType: ActivePlaybackSkip.Type? = null

    fun sameAction(next: ActivePlaybackSkip?): Boolean =
        next != null && current?.type == next.type && current?.advancesEpisode == next.advancesEpisode

    fun update(
        next: ActivePlaybackSkip?,
        wake: Boolean = false,
        appearing: Boolean = false
    ): PlaybackSkipUiDecision {
        if (next == null || next.type == dismissedType) {
            resetSegment()
            nextEntryComesFromSeek = false
            return PlaybackSkipUiDecision(null, false, false, false, false)
        }

        val changed = !sameAction(next)
        current = next
        if (changed) {
            currentEnteredThroughSeek = nextEntryComesFromSeek
            nextEntryComesFromSeek = false
        }
        if (next.advancesEpisode && timedOutType == next.type) countdownCancelled = true
        val reveal = wake && !countingDown
        if (reveal) timedOutType = null
        val visible = next.type != timedOutType
        val start = changed && visible && countingDown
        // A cancelled pair shares the skip prompt's timer, but only waking it should
        // take focus back from Continue or the seek bar.
        val showTransient = !countingDown && visible && (appearing || changed || reveal)
        return PlaybackSkipUiDecision(
            active = next,
            isVisible = visible,
            shouldStartCountdown = start,
            shouldRequestInitialFocus = if (next.advancesEpisode) start || reveal else showTransient,
            shouldScheduleAutoHide = showTransient
        )
    }

    fun onTransientActionTimeout(): Boolean {
        if (promptState() != PlaybackSkipPromptState.VISIBLE) return false
        timedOutType = current?.type
        return true
    }

    fun promptState(keyKind: PlaybackSkipPromptKeyKind? = null): PlaybackSkipPromptState = when {
        current == null || countingDown -> PlaybackSkipPromptState.INACTIVE
        current?.type == timedOutType -> PlaybackSkipPromptState.HIDDEN
        // With two visible choices, dispatch OK to the focused button, never the shortcut.
        current?.advancesEpisode == true && keyKind == PlaybackSkipPromptKeyKind.CONFIRM ->
            PlaybackSkipPromptState.INACTIVE
        else -> PlaybackSkipPromptState.VISIBLE
    }

    fun onRemoteInteraction(): Boolean {
        if (!countingDown) return false
        countdownCancelled = true
        return true
    }

    fun onContinuePlayback(outroStartMs: Long?) {
        if (current?.advancesEpisode != true) return
        continuedOutroStartMs = outroStartMs ?: 0L
        onActionTaken()
    }

    // Progress and segment metadata can still refer to the old position after a click.
    // Keep this choice through those callbacks and through the skip's own seek.
    fun onActionTaken() {
        val action = current ?: return
        dismissedType = action.type
        skipTargetMs = action.targetMs.takeUnless { action.advancesEpisode }
        resetSegment()
        nextEntryComesFromSeek = false
    }

    fun onSeek(positionMs: Long? = null) {
        // Continuing is final for this pass. A seek *inside* the credits is not a re-entry.
        continuedOutroStartMs?.let { start ->
            if (positionMs == null || positionMs >= start) return
            continuedOutroStartMs = null
        }
        countdownCancelled = false
        timedOutType = null
        if (positionMs == null || positionMs != skipTargetMs) dismissedType = null
        skipTargetMs = null
        resetSegment()
        nextEntryComesFromSeek = true
    }

    fun reset() {
        countdownCancelled = false
        continuedOutroStartMs = null
        timedOutType = null
        dismissedType = null
        skipTargetMs = null
        resetSegment()
        nextEntryComesFromSeek = false
    }

    private fun resetSegment() {
        current = null
        currentEnteredThroughSeek = false
    }

    companion object {
        const val AUTO_NEXT_COUNTDOWN_MS = 8_000L
        const val TRANSIENT_SKIP_VISIBLE_MS = 5_000L
    }
}
