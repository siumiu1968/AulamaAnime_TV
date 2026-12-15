package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.player.PlaybackSourceFallback
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PlayerMenuTest {
    @get:Rule val compose = createComposeRule()
    private val routes = listOf(
        PlaybackSourceFallback(0, "主線路A", 11),
        PlaybackSourceFallback(2, "主線路B", 9)
    )
    private val labels = (1..36).map { "第${it}集" }
    private var closing = 0
    private var closes = 0
    private var switched: PlaybackSourceFallback? = null
    private var episode = -1

    private fun open(lines: List<PlaybackSourceFallback> = routes) {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional,
                LocalCardOrigin provides CardOrigin().apply { activate(Rect(100f, 620f, 213f, 675f)) }) {
                PlayerChoices("選擇集數", labels, 11, { closes++ }, lines, 0, { switched = it },
                    showControls = { closing++ }) { episode = it }
            }
        }
        compose.waitForIdle()
    }

    @Test fun currentLabelIsCenteredAndBackReturnsToLineWithoutSwitching() {
        open()
        val selected = compose.onNodeWithText("第12集").assertIsSelected().assertIsFocused()
        val labelX = compose.onNodeWithText("第12集", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        val nextX = compose.onNodeWithText("第13集", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        assertEquals(nextX, labelX, 1f)
        selected.performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("主線路A").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("選擇線路").assertExists()
        Espresso.pressBack()
        compose.onNodeWithText("主線路A").assertIsFocused()
        assertEquals(0, closes)
        assertNull(switched)
        compose.onNodeWithText("主線路A").performTouchInput { click() }
        compose.onNodeWithText("主線路A").assertIsSelected().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("主線路B").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, closes)
            assertEquals(routes.last(), switched)
            assertEquals(-1, episode)
        }
    }

    @Test fun returnFlightDoesNotDismissTwiceOrChooseAnotherEpisode() {
        open()
        val selected = compose.onNodeWithText("第12集")
        compose.mainClock.autoAdvance = false
        selected.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeByFrame()
        selected.performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, closing)
            if (closes == 0) assertEquals(-1, episode) // Reduced motion can finish on the first frame.
        }
        compose.mainClock.advanceTimeBy(400)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle {
            assertEquals(1, closes)
            assertEquals(11, episode)
            assertNull(switched)
        }
    }

    @Test fun singleLineStillSelectsEpisodesWithoutAnEmptyPicker() {
        open(routes.take(1))
        compose.onNodeWithText("主線路A").assertDoesNotExist()
        compose.onNodeWithText("第12集").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("第13集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(12, episode)
            assertEquals(1, closes)
            assertNull(switched)
        }
    }
}
