package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQuickSeekControllerTest {
    private val duration = 24 * 60_000L

    @Test fun singleTapCommitsImmediatelyByFiveSeconds() {
        val controller = PlaybackQuickSeekController()
        val step = controller.onKeyDown(1, 0, currentPositionMs = 60_000L, durationMs = duration, nowMs = 1_000L)
        assertNotNull(step)
        assertEquals(65_000L, step!!.targetPositionMs)
        assertEquals(5, step.displayedDeltaSec)
        assertEquals("+5s", PlaybackQuickSeekController.formatDelta(step.displayedDeltaSec))
        assertTrue(step.commitImmediately)
        assertNull(step.debounceCommitDelayMs)
        assertFalse(controller.hasPendingCommit)
        assertNull(controller.onKeyUp(1))
    }

    @Test fun macTapsAndReversalsCommitOnlyTheFinalTarget() {
        val controller = PlaybackQuickSeekController()
        for ((i, direction) in listOf(1, 1, 1, 1, 1, -1).withIndex()) {
            val step = controller.onKeyDown(direction, 0, 60_000L, duration, 1000L + i * 80L,
                coalesceFirst = true)!!
            assertFalse(step.commitImmediately)
            assertEquals(PlaybackQuickSeekController.MAC_COALESCE_MS, step.debounceCommitDelayMs)
            assertNull(controller.onKeyUp(direction))
        }
        assertEquals(80_000L, controller.consumePendingCommit())
        assertNull(controller.consumePendingCommit())
    }

    @Test fun macTapsDuringHandshakeKeepOnlyTheLastTargetEvenAtAnEdge() {
        val controller = PlaybackQuickSeekController()
        for (time in listOf(0L, 330L, 840L)) {
            val step = controller.onKeyDown(-1, 0, 9_000L, duration, time, coalesceFirst = true)!!
            assertFalse(step.commitImmediately)
            assertTrue(step.debounceCommitDelayMs!! > 510L)
            assertNull(controller.onKeyUp(-1))
        }
        assertEquals(0L, controller.consumePendingCommit())
        assertNull(controller.consumePendingCommit())
    }

    @Test fun singleMacTapShowsTheTargetImmediatelyAndCommitsOnce() {
        val controller = PlaybackQuickSeekController()
        val first = controller.onKeyDown(1, 0, 10_000L, duration, 0L, coalesceFirst = true)!!
        assertEquals(5, first.displayedDeltaSec)
        assertFalse(first.commitImmediately)
        assertEquals(15_000L, controller.consumePendingCommit())
        assertNull(controller.consumePendingCommit())
    }

    @Test fun rapidTapsAccumulateFromVirtualTargetAndCoalesceSeek() {
        val controller = PlaybackQuickSeekController()
        val s1 = controller.onKeyDown(1, 0, currentPositionMs = 100_000L, durationMs = duration, nowMs = 1_000L)!!
        assertEquals(105_000L, s1.targetPositionMs)
        assertEquals(5, s1.displayedDeltaSec)
        assertTrue(s1.commitImmediately)

        // Player position is still stale (100_000L) during rapid taps.
        val s2 = controller.onKeyDown(1, 0, currentPositionMs = 100_000L, durationMs = duration, nowMs = 1_160L)!!
        assertEquals(110_000L, s2.targetPositionMs)
        assertEquals(10, s2.displayedDeltaSec)
        assertFalse(s2.commitImmediately)
        assertEquals(PlaybackQuickSeekController.COALESCE_COMMIT_MS, s2.debounceCommitDelayMs)

        val s3 = controller.onKeyDown(1, 0, currentPositionMs = 100_000L, durationMs = duration, nowMs = 1_310L)!!
        assertEquals(115_000L, s3.targetPositionMs)
        assertEquals(15, s3.displayedDeltaSec)
        assertEquals(3, s3.pulseCount)
        assertTrue(controller.hasPendingCommit)

        // Discrete key-up does not prematurely flush while rapid tapping continues.
        assertNull(controller.onKeyUp(1))
        assertEquals(115_000L, controller.consumePendingCommit())
        assertNull(controller.consumePendingCommit())
    }

    @Test fun reversingDirectionMidBurstStepsFromVirtualTarget() {
        val controller = PlaybackQuickSeekController()
        controller.onKeyDown(1, 0, 100_000L, duration, nowMs = 1_000L)
        controller.onKeyDown(1, 0, 100_000L, duration, nowMs = 1_150L)
        controller.onKeyDown(1, 0, 100_000L, duration, nowMs = 1_300L) // virtualTarget = 115_000L

        val back = controller.onKeyDown(-1, 0, 100_000L, duration, nowMs = 1_450L)!!
        assertEquals(-1, back.direction)
        assertEquals(110_000L, back.targetPositionMs)
        assertEquals(-5, back.displayedDeltaSec)
        assertEquals("-5s", PlaybackQuickSeekController.formatDelta(back.displayedDeltaSec))
        assertTrue(back.commitImmediately)
    }

    @Test fun burstExpiresAfterIdleWindowAndStartsFreshFromCurrentPosition() {
        val controller = PlaybackQuickSeekController()
        controller.onKeyDown(1, 0, 60_000L, duration, nowMs = 1_000L)
        val fresh = controller.onKeyDown(
            1, 0,
            currentPositionMs = 68_000L,
            durationMs = duration,
            nowMs = 1_000L + PlaybackQuickSeekController.BURST_WINDOW_MS + 100L
        )!!
        assertEquals(73_000L, fresh.targetPositionMs)
        assertEquals(5, fresh.displayedDeltaSec)
        assertEquals(1, fresh.pulseCount)
        assertTrue(fresh.commitImmediately)
    }

    @Test fun heldRepeatsThrottleAndFlushImmediatelyOnRelease() {
        val controller = PlaybackQuickSeekController()
        controller.onKeyDown(1, 0, 50_000L, duration, nowMs = 1_000L)
        // Too soon after tap 1 -> throttled
        assertNull(controller.onKeyDown(1, 1, 50_000L, duration, nowMs = 1_060L))
        // Accepted repeat
        val r1 = controller.onKeyDown(1, 2, 50_000L, duration, nowMs = 1_180L)!!
        assertEquals(60_000L, r1.targetPositionMs)
        assertEquals(10, r1.displayedDeltaSec)
        assertFalse(r1.commitImmediately)
        val r2 = controller.onKeyDown(1, 3, 50_000L, duration, nowMs = 1_350L)!!
        assertEquals(65_000L, r2.targetPositionMs)
        assertEquals(15, r2.displayedDeltaSec)

        // Release flushes immediately
        assertEquals(65_000L, controller.onKeyUp(1))
        assertNull(controller.consumePendingCommit())
    }

    @Test fun boundaryClampingPreventsRunawayAccumulationAtStartOrEnd() {
        val controller = PlaybackQuickSeekController()
        val first = controller.onKeyDown(-1, 0, currentPositionMs = 2_000L, durationMs = duration, nowMs = 1_000L)!!
        assertEquals(0L, first.targetPositionMs)
        assertEquals(-5, first.displayedDeltaSec)
        assertTrue(first.commitImmediately)

        val second = controller.onKeyDown(-1, 0, currentPositionMs = 0L, durationMs = duration, nowMs = 1_150L)!!
        assertEquals(0L, second.targetPositionMs)
        assertEquals(-5, second.displayedDeltaSec)
        assertFalse(second.commitImmediately)
        assertNull(second.debounceCommitDelayMs)
    }

    @Test fun unknownDurationSafelyIgnoresSeek() {
        val controller = PlaybackQuickSeekController()
        assertNull(controller.onKeyDown(1, 0, 0L, durationMs = 0L, nowMs = 1_000L))
    }
}
