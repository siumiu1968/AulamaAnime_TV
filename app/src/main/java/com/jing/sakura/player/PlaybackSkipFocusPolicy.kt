package com.jing.sakura.player

internal enum class PlaybackSkipFocusZone {
    TRANSPORT,
    PROGRESS,
    PRIMARY_ACTION,
    SECONDARY_ACTION
}

internal enum class PlaybackSkipDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT
}

internal enum class PlaybackSkipFocusAction {
    KEEP_CURRENT,
    ENTER_PRIMARY,
    ENTER_SECONDARY,
    ENTER_PROGRESS,
    RETURN_TO_PRIMARY_CONTROLS
}

/** Keeps skip visibility independent from explicit D-pad focus navigation. */
internal object PlaybackSkipFocusPolicy {
    fun action(
        zone: PlaybackSkipFocusZone,
        direction: PlaybackSkipDirection,
        actionsVisible: Boolean,
        secondaryVisible: Boolean
    ): PlaybackSkipFocusAction = when (zone) {
        PlaybackSkipFocusZone.TRANSPORT -> {
            if (direction == PlaybackSkipDirection.UP) PlaybackSkipFocusAction.ENTER_PROGRESS
            else PlaybackSkipFocusAction.KEEP_CURRENT
        }
        PlaybackSkipFocusZone.PROGRESS -> {
            if (direction == PlaybackSkipDirection.UP && actionsVisible) {
                PlaybackSkipFocusAction.ENTER_PRIMARY
            } else {
                PlaybackSkipFocusAction.KEEP_CURRENT
            }
        }
        PlaybackSkipFocusZone.PRIMARY_ACTION -> when {
            direction == PlaybackSkipDirection.LEFT -> {
                PlaybackSkipFocusAction.RETURN_TO_PRIMARY_CONTROLS
            }
            direction == PlaybackSkipDirection.DOWN -> {
                PlaybackSkipFocusAction.ENTER_PROGRESS
            }
            direction == PlaybackSkipDirection.RIGHT && secondaryVisible -> {
                PlaybackSkipFocusAction.ENTER_SECONDARY
            }
            else -> PlaybackSkipFocusAction.KEEP_CURRENT
        }
        PlaybackSkipFocusZone.SECONDARY_ACTION -> when (direction) {
            PlaybackSkipDirection.DOWN -> PlaybackSkipFocusAction.ENTER_PROGRESS
            PlaybackSkipDirection.LEFT -> PlaybackSkipFocusAction.ENTER_PRIMARY
            else -> PlaybackSkipFocusAction.KEEP_CURRENT
        }
    }
}

internal object PlaybackSkipLayoutPolicy {
    const val FOCUS_SCALE = 1.025f
    const val OVERFLOW_PADDING_DP = 8f

    fun requiredOverflowDp(sizeDp: Float): Float =
        (sizeDp * (FOCUS_SCALE - 1f) / 2f).coerceAtLeast(0f)
}
