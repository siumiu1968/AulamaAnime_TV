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
        val glideDuration = DOCK_END - DOCK_START
        assertTrue(OPENING_HOME_MOVIE_MS - glideDuration >= WordmarkTrace.DURATION + 2_000)
    }

    @Test fun homeLayersOverlapInOrderAndReachTheirFinalPositions() {
        val layers = HomeLayer.values()
        for ((before, after) in layers.toList().zipWithNext()) {
            assertTrue(before.startMs < after.startMs)
            assertTrue(before.amount(after.startMs.toFloat()) in 0.01f..0.99f)
        }
        for (layer in layers) {
            assertEquals(0f, layer.amount(layer.startMs.toFloat()), 0f)
            assertEquals(1f, layer.amount((layer.startMs + HomeLayer.DURATION).toFloat()), 0f)
        }
        assertEquals(1f, openingLightAlpha(DOCK_END.toFloat()), 0f)
        assertEquals(0f, openingLightAlpha(OPENING_END.toFloat()), 0f)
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
