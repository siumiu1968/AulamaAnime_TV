package com.jing.sakura.player

internal enum class CenterKeyAction {
    NONE,
    SHORT_PRESS,
    START_BOOST,
    STOP_BOOST,
    LOCK_BOOST
}

internal enum class CenterKeyRoute {
    GLOBAL_PLAYBACK,
    FOCUSED_CONTROL
}

internal object PlaybackCenterKeyRoutingPolicy {
    fun route(controlsOverlayVisible: Boolean, actionFocused: Boolean): CenterKeyRoute =
        if (controlsOverlayVisible && actionFocused) {
            CenterKeyRoute.FOCUSED_CONTROL
        } else {
            CenterKeyRoute.GLOBAL_PLAYBACK
        }
}

/** Remote input state, including brief key-up gaps from repeating remotes. */
internal class PlaybackCenterKeyController(
    private val longPressThresholdMs: Long = DEFAULT_LONG_PRESS_THRESHOLD_MS
) {
    private var downAtMs: Long? = null
    private var lastDownAtMs: Long? = null
    private var releasedAtMs: Long? = null
    private var boosting = false
    private var sawHoldContinuation = false
    private var consumeBackUp = false
    val isBoosting: Boolean get() = boosting
    var isLocked = false
        private set
    private var unlockOnRelease = false
    // A locked speed outlives the original key sequence. Its UP still belongs to
    // that hold, but the next OK must be available to the focused skip button.
    val hasPendingPress: Boolean get() = downAtMs != null
    val isActive: Boolean get() = hasPendingPress || boosting
    val defersSkipPrompt: Boolean get() = isActive && !isLocked

    fun charge(nowMs: Long): Float = if (isLocked) 1f else
        downAtMs?.let {
            val held = (releasedAtMs ?: nowMs) - it
            ((held - longPressThresholdMs).toFloat() / (LOCK_THRESHOLD_MS - longPressThresholdMs).coerceAtLeast(1L))
                .coerceIn(0f, 1f)
        } ?: 0f

    // Back is a pair. Letting its UP reach Leanback after restoring speed would close the player.
    fun onBackKey(down: Boolean, repeatCount: Int = 0): CenterKeyAction? {
        if (down && repeatCount == 0) consumeBackUp = boosting
        if (!consumeBackUp && !boosting) return null
        if (!down) consumeBackUp = false
        return if (boosting) cancel() else CenterKeyAction.NONE
    }

    fun onKeyDown(eventTimeMs: Long, repeatCount: Int): CenterKeyAction {
        if (repeatCount > 0 && downAtMs == null) return CenterKeyAction.NONE
        val wasReleased = releasedAtMs != null
        releasedAtMs = null
        if (isLocked) {
            if (downAtMs == null && repeatCount == 0) unlockOnRelease = true
            downAtMs = downAtMs ?: eventTimeMs
            lastDownAtMs = eventTimeMs
            return CenterKeyAction.NONE
        }
        // A fresh initial press while not boosting replaces any orphaned down timestamp
        // left behind by a missed ACTION_UP from an earlier tap.
        if (repeatCount == 0 && !boosting) {
            downAtMs = eventTimeMs
            lastDownAtMs = eventTimeMs
            sawHoldContinuation = false
            return CenterKeyAction.NONE
        }
        if (downAtMs == null) downAtMs = eventTimeMs
        if (repeatCount > 0 || wasReleased) sawHoldContinuation = true
        lastDownAtMs = eventTimeMs
        return onLongPressTimeout(eventTimeMs)
    }

    fun onLongPressTimeout(nowMs: Long): CenterKeyAction {
        val startedAt = downAtMs ?: return CenterKeyAction.NONE
        if (releasedAtMs != null || isLocked) return CenterKeyAction.NONE
        val lastActivity = lastDownAtMs ?: startedAt
        // If no repeat or re-press arrives for over STALE_HOLD_TIMEOUT_MS, ACTION_UP was lost.
        if (nowMs - lastActivity >= STALE_HOLD_TIMEOUT_MS) return cancel()
        if (!boosting && nowMs - startedAt >= longPressThresholdMs) {
            boosting = true
            return CenterKeyAction.START_BOOST
        }
        if (boosting && sawHoldContinuation && nowMs - startedAt >= LOCK_THRESHOLD_MS) {
            isLocked = true
            return CenterKeyAction.LOCK_BOOST
        }
        return CenterKeyAction.NONE
    }

    fun onKeyUp(eventTimeMs: Long): CenterKeyAction {
        val startedAt = downAtMs ?: return CenterKeyAction.NONE
        // A release exactly at 3 s can arrive before the next display frame.
        if (boosting && !isLocked && sawHoldContinuation && releasedAtMs == null &&
            eventTimeMs - startedAt >= LOCK_THRESHOLD_MS
        ) {
            isLocked = true
            downAtMs = null
            lastDownAtMs = null
            return CenterKeyAction.LOCK_BOOST
        }
        if (isLocked) {
            downAtMs = null
            lastDownAtMs = null
            return if (unlockOnRelease) cancel() else CenterKeyAction.NONE
        }
        if (boosting) {
            releasedAtMs = eventTimeMs
            return CenterKeyAction.NONE
        }
        downAtMs = null
        lastDownAtMs = null
        sawHoldContinuation = false
        return CenterKeyAction.SHORT_PRESS
    }

    fun onReleaseTimeout(nowMs: Long): CenterKeyAction {
        val released = releasedAtMs ?: return CenterKeyAction.NONE
        return if (nowMs - released >= RELEASE_GRACE_MS) cancel() else CenterKeyAction.NONE
    }

    fun cancel(): CenterKeyAction {
        downAtMs = null
        lastDownAtMs = null
        releasedAtMs = null
        sawHoldContinuation = false
        isLocked = false
        unlockOnRelease = false
        val action = if (boosting) CenterKeyAction.STOP_BOOST else CenterKeyAction.NONE
        boosting = false
        return action
    }

    companion object {
        const val DEFAULT_LONG_PRESS_THRESHOLD_MS = 500L
        const val LOCK_THRESHOLD_MS = 3_000L
        const val RELEASE_GRACE_MS = 220L
        const val STALE_HOLD_TIMEOUT_MS = 1_200L
    }
}
