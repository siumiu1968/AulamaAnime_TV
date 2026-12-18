package com.jing.sakura.compose.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningFrameTimeTest {
    @Test fun normalTvRefreshRatesStayOnTheSoundtrack() {
        for (fps in listOf(24, 25, 30, 50, 60, 120)) {
            val interval = 1000f / fps
            var time = 0f
            for (frame in 1..fps * 3) {
                val target = frame * interval
                time = openingFrameTime(time, target, interval)
                assertEquals(target, time, .01f)
            }
        }
    }

    @Test fun aMissedFrameDoesNotSwallowTheShortStrokeAndTheClockCatchesUp() {
        var time = openingFrameTime(1670f, 1790f, 120f)
        assertTrue(time in 1700f..1712f)
        repeat(40) { frame ->
            val target = 1790f + (frame + 1) * 16f
            val next = openingFrameTime(time, target, 16f)
            assertTrue(next > time && next <= target && next - time < 19f)
            time = next
        }
        assertEquals(2430f, time, .01f)
    }

    @Test fun wordmarkFinishesBeforeDockStarts() {
        assertTrue(WordmarkTrace.DURATION < DOCK_START)
        assertTrue(OPENING_HOME_MOVIE_MS >= WordmarkTrace.DURATION + 2_000)
    }

    @Test fun openingPlaysOncePerProcessUntilExplicitRestart() {
        com.jing.sakura.home.MainActivity.resetOpeningForRestart()
        assertTrue(com.jing.sakura.home.MainActivity.shouldShowOpening())
        com.jing.sakura.home.MainActivity.markOpeningHandled()
        assertTrue(!com.jing.sakura.home.MainActivity.shouldShowOpening())
        com.jing.sakura.home.MainActivity.resetOpeningForRestart()
        assertTrue(com.jing.sakura.home.MainActivity.shouldShowOpening())
    }

    @Test fun sustainedLowFrameRateCannotBuildAnUnboundedDelay() {
        var time = 0f
        repeat(40) { frame ->
            val target = (frame + 1) * 80f
            time = openingFrameTime(time, target, 80f)
            assertTrue(target - time in 0f..96f)
        }
    }
}
