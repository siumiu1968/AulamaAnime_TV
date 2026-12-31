package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.player.PlaybackSourceFallback
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PlayerMenuTest {
    @get:Rule val compose = createComposeRule()
    private fun line(name: String, range: IntRange) = AnimePlayList(name, range.map {
        AnimePlayListEpisode("第${it}集", "$name-$it")
    })
    private val routes = listOf(line("cyc線路", 1..36), line("空白", 1..0),
        line("gg線路（繁中）", 3..24), line("後備 A", 1..5))
    private val labels = (1..36).map { "第${it}集" }
    private var closing = 0
    private var closes = 0
    private var switched: PlaybackSourceFallback? = null
    private var episode = -1

    private fun open(lines: List<AnimePlayList> = routes) {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional,
                LocalCardOrigin provides CardOrigin().apply { activate(Rect(100f, 620f, 213f, 675f)) }) {
                PlayerChoices("選擇集數", labels, 11, { closes++ }, lines, 0, { switched = it },
                    showControls = { closing++ }) { episode = it }
            }
        }
        compose.waitForIdle()
    }

    @Test fun scrollingKeepsTheEpisodeFocusClearOfThePinnedSource() {
        open()
        val source = compose.onNodeWithText("cyc線路")
        val sourceBounds = source.fetchSemanticsNode().boundsInRoot
        val list = compose.onNode(hasScrollToIndexAction())
        fun checkFocus(number: Int) {
            val row = compose.onNodeWithText("第${number}集").assertIsFocused()
            val bounds = row.fetchSemanticsNode().boundsInRoot
            val viewport = list.fetchSemanticsNode().boundsInRoot
            assertEquals(sourceBounds, source.fetchSemanticsNode().boundsInRoot)
            assertTrue(viewport.top > sourceBounds.bottom)
            // A focused 40 dp row grows slightly. Allow for that scale inside the 20 dp inset.
            val clearance = bounds.height * .45f
            assertTrue("Episode $number touches the top fade", bounds.top - viewport.top >= clearance)
            assertTrue("Episode $number touches the bottom fade", viewport.bottom - bounds.bottom >= clearance)
        }
        checkFocus(12)
        compose.onNode(isFocused()).performKeyInput { repeat(4) { pressKey(Key.DirectionDown) } }
        checkFocus(16)
        compose.onNode(isFocused()).performKeyInput { repeat(4) { pressKey(Key.DirectionUp) } }
        checkFocus(12)
        repeat(11) { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) } }
        checkFocus(1)
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
        source.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        checkFocus(1)
        repeat(35) { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) } }
        checkFocus(36)
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
        checkFocus(35)
        assertNull(switched)
        assertEquals(-1, episode)
    }

    @Test fun englishBackupFocusesTheSameEpisodeAfterAnInsertedExtra() {
        val primary = AnimePlayList("English Sub", listOf(AnimePlayListEpisode("Ep 1", "en1:111048:40269:1")))
        val backup = AnimePlayList("English Sub (Backup)", listOf(
            AnimePlayListEpisode("Ep 1", "en2:100891:36903:1"),
            AnimePlayListEpisode("Ep 13", "en2:111048:40269:1")
        ))
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English,
                LocalCardOrigin provides CardOrigin()) {
                PlayerChoices("Episodes", listOf("Ep 1"), 0, { closes++ }, listOf(primary, backup), 0,
                    { switched = it }, showControls = { closing++ }) { episode = it }
            }
        }
        compose.onNodeWithText("Ep 1").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("English Sub").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("English Sub").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("English Sub (Backup)").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Ep 13").assertIsSelected().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(PlaybackSourceFallback(1, "English Sub (Backup)", 1), switched) }
    }

    @Test fun currentLabelIsCenteredAndBackReturnsToLineWithoutSwitching() {
        open()
        val selected = compose.onNodeWithText("第12集").assertIsSelected().assertIsFocused()
        val labelX = compose.onNodeWithText("第12集", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        val nextX = compose.onNodeWithText("第13集", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        assertEquals(nextX, labelX, 1f)
        selected.performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("cyc線路").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("選擇線路").assertExists()
        Espresso.pressBack()
        compose.onNodeWithText("cyc線路").assertIsFocused()
        assertEquals(0, closes)
        assertNull(switched)
        compose.onNodeWithText("cyc線路").performTouchInput { click() }
        compose.onNodeWithText("cyc線路   36 集").assertIsSelected().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("gg線路（繁中）   22 集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("第12集").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        assertNull(switched)
        assertEquals(0, closes)
        compose.onNodeWithText("第13集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, closes)
            assertEquals(PlaybackSourceFallback(2, "gg線路（繁中）", 10), switched)
            assertEquals(-1, episode)
        }
    }

    @Test fun missingEpisodeStartsAtFirstAndBackCancelsPreview() {
        open()
        compose.onNodeWithText("cyc線路").performClick()
        compose.onNodeWithText("空白", substring = true).assertDoesNotExist()
        compose.onNodeWithText("後備 A   5 集").performTouchInput { click() }
        compose.onNodeWithText("第1集").assertIsFocused().assertIsNotSelected()
        Espresso.pressBack()
        compose.runOnIdle {
            assertEquals(1, closes)
            assertNull(switched)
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
        compose.onNodeWithText("cyc線路").assertDoesNotExist()
        compose.onNodeWithText("第12集").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("第13集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(12, episode)
            assertEquals(1, closes)
            assertNull(switched)
        }
    }
}
