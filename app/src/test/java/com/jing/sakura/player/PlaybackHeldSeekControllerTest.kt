package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHeldSeekControllerTest {
    private val duration = 24 * 60_000L

    @Test fun repeatsAccelerateByHeldTimeAndFastRepeatsDoNotMultiplyNativeSeeks() {
        val controller = PlaybackHeldSeekController()
        assertEquals(5_000L, controller.onKeyDown(1, 100, 100, 0, duration))
        assertNull(controller.onKeyDown(1, 100, 150, 1, duration))
        assertEquals(5_000L, controller.onKeyDown(1, 100, 300, 2, duration))
        assertEquals(10_000L, controller.onKeyDown(1, 100, 900, 3, duration))
        assertEquals(20_000L, controller.onKeyDown(1, 100, 2100, 4, duration))
        assertEquals(28_800L, controller.onKeyDown(1, 100, 6100, 5, duration))
    }

    @Test fun releaseDirectionChangeNewPressAndFocusResetAllStartWithSmallStep() {
        val controller = PlaybackHeldSeekController()
        controller.onKeyDown(1, 100, 100, 0, duration)
        assertEquals(28_800L, controller.onKeyDown(1, 100, 6100, 5, duration))
        assertEquals(5_000L, controller.onKeyDown(-1, 100, 6300, 6, duration))
        controller.reset()
        assertEquals(5_000L, controller.onKeyDown(-1, 100, 10_000, 20, duration))
        assertEquals(5_000L, controller.onKeyDown(-1, 10_500, 10_500, 0, duration))
        assertEquals(5_000L, controller.onKeyDown(1, 11_000, 11_000, 0, duration))
    }

    @Test fun cecPulsesWithFreshDownTimesAndReleasesAccelerateInBothDirections() {
        val c = PlaybackHeldSeekController()
        for (key in listOf(1, -1)) {
            for (elapsed in 0L..4_000L step 200) {
                val t = 1_000 + elapsed
                assertEquals(PlaybackSeekPolicy.heldIncrementMs(duration, elapsed),
                    c.onKeyDown(key, t, t, 0, duration))
                c.onKeyUp(key, 0, t + 30)
            }
            assertEquals(5_000L, c.onKeyDown(key, 5_500, 5_500, 0, duration))
        }
    }

    @Test fun separateTapsAndDeviceChangesDoNotInheritAcceleration() {
        val c = PlaybackHeldSeekController()
        for (t in listOf(100L, 220L, 330L, 800L, 1200L, 1600L)) {
            assertEquals(5_000L, c.onKeyDown(1, t, t, 0, duration))
            c.onKeyUp(1, 0, t + 35)
        }
        assertEquals(20_000L, c.onKeyDown(1, 1600, 3600, 5, duration))
        c.onKeyUp(1, 0, 3601)
        assertEquals(5_000L, c.onKeyDown(1, 3700, 3700, 0, duration))
        for (t in 3900L..4500L step 200) c.onKeyDown(1, t, t, 0, duration)
        assertEquals(5_000L, c.onKeyDown(1, 4700, 4700, 0, duration, deviceId = 2))
    }

    @Test fun slowerBridgeNeedsFourPulsesAndARealPauseResetsTheHold() {
        val c = PlaybackHeldSeekController()
        val steps = (0L..1_200L step 400).map { t ->
            val step = c.onKeyDown(-1, t, t, 0, duration)
            c.onKeyUp(-1, 0, t + 80)
            step
        }
        assertEquals(listOf(5_000L, 5_000L, 5_000L, 10_000L), steps)
        assertEquals(5_000L, c.onKeyDown(-1, 2_000, 2_000, 0, duration))
    }

    @Test fun denseCecBurstsAreThrottledWithoutLosingHeldTime() {
        val c = PlaybackHeldSeekController()
        val steps = (0L..4_000L step 50).mapNotNull { t -> c.onKeyDown(-1, t, t, 0, duration) }
        assertTrue(steps.size <= 24)
        assertTrue(steps.last() >= 20_000L)
        assertEquals(5_000L, c.onKeyDown(1, 4_050, 4_050, 0, duration))
    }
}
