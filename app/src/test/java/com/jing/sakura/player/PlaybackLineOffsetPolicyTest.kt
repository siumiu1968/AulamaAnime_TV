package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackLineOffsetPolicyTest {
    @Test
    fun shiftsForwardWhenSwitchingToLineWithLeadingBumper() {
        // Cycani (0s) at 50s -> GG Traditional (+5s) lands on 55s (same frame)
        assertEquals(
            55_000L,
            PlaybackLineOffsetPolicy.shiftPositionMs(
                positionMs = 50_000L,
                fromOffsetMs = 0L,
                toOffsetMs = 5_000L,
                targetDurationMs = 1_425_000L
            )
        )
    }

    @Test
    fun shiftsBackwardWhenSwitchingFromOffsetLineBackToCanonical() {
        // GG Traditional (+5s) at 55s -> Cycani (0s) lands back on 50s
        assertEquals(
            50_000L,
            PlaybackLineOffsetPolicy.shiftPositionMs(
                positionMs = 55_000L,
                fromOffsetMs = 5_000L,
                toOffsetMs = 0L,
                targetDurationMs = 1_420_000L
            )
        )
    }

    @Test
    fun clampsAtZeroWhenSwitchingOutOfLeadingBumper() {
        assertEquals(
            0L,
            PlaybackLineOffsetPolicy.shiftPositionMs(
                positionMs = 2_500L,
                fromOffsetMs = 5_000L,
                toOffsetMs = 0L,
                targetDurationMs = 1_420_000L
            )
        )
    }

    @Test
    fun clampsSafelyBeforeEndOfTargetStream() {
        assertEquals(
            1_423_500L,
            PlaybackLineOffsetPolicy.shiftPositionMs(
                positionMs = 1_419_500L,
                fromOffsetMs = 0L,
                toOffsetMs = 5_000L,
                targetDurationMs = 1_425_000L
            )
        )
    }
}
