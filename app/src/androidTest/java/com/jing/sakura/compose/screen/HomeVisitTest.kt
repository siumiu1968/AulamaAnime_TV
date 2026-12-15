package com.jing.sakura.compose.screen

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.jing.sakura.TvOptions
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeVisitTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exitMatchesTheDecodedPoseEvenWhenPlaybackIsBehind() {
        for ((film, frame) in listOf(SetupFilm.Push to 16, SetupFilm.Push to 28,
                SetupFilm.Paws to 29, SetupFilm.Paws to 88, SetupFilm.Paws to 105)) {
            val visit = HomeVisit(true)
            visit.pose(film, frame)
            visit.leave()
            val take = film.exitTake(frame)
            assertEquals(take, visit.take)
            visit.pose(SetupFilm.Paws, 0)
            assertEquals(take, visit.take)
        }
    }

    @Test fun onlyUninterruptedFeaturedFocusStartsTheVisitAndAnyInputReturnsTheCopy() {
        val before = TvOptions.simpleMotion
        val focused = mutableStateOf(false)
        val input = mutableIntStateOf(0)
        val clock = compose.mainClock
        var visit: HomeVisit? = null
        try {
            TvOptions.simpleMotion = false
            compose.setContent {
                val current = rememberHomeVisit(focused.value, input.intValue)
                SideEffect { visit = current }
            }
            clock.autoAdvance = false
            clock.advanceTimeBy(181_000)
            compose.runOnIdle {
                assertNull(visit)
                focused.value = true
            }
            clock.advanceTimeBy(179_500)
            compose.runOnIdle {
                assertNull(visit)
                input.intValue++
            }
            clock.advanceTimeBy(179_500)
            compose.runOnIdle { assertNull(visit) }
            clock.advanceTimeBy(850)
            compose.runOnIdle {
                assertNotNull(visit)
                assertEquals(0f, visit!!.push, .001f)
            }
            clock.advanceTimeBy(720)
            compose.runOnIdle {
                assertTrue(visit!!.push in 0.35f..0.9f)
                input.intValue++
            }
            clock.advanceTimeBy(165)
            compose.runOnIdle {
                assertTrue(visit!!.leaving)
                assertEquals(1, visit!!.take)
                input.intValue++
            }
            clock.advanceTimeBy(260)
            compose.runOnIdle {
                assertFalse(visit!!.compact)
                assertEquals(0f, visit!!.push, .001f)
            }
            clock.advanceTimeBy(1_000)
            compose.runOnIdle { assertNull(visit) }
            clock.advanceTimeBy(183_000)
            compose.runOnIdle {
                assertTrue(visit!!.compact)
                assertEquals(1f, visit!!.push, .001f)
                focused.value = false
            }
            clock.advanceTimeBy(1_300)
            compose.runOnIdle { assertNull(visit) }
        } finally {
            clock.autoAdvance = true
            compose.runOnIdle { TvOptions.simpleMotion = before }
        }
    }
}
