package com.jing.sakura.compose.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import com.jing.sakura.TvOptions
import com.jing.sakura.data.AnimeData
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class CatalogNavigationTest {
    @get:Rule val compose = createComposeRule()

    private val covers = (1..15).map { AnimeData("$it", "", "Cover $it", sourceId = "test") }

    @Test fun wheelKeepsThreeDaysAcrossWidthChangesAndRapidReversals() {
        val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        var wide by mutableStateOf(false)
        compose.setContent {
            val entry = remember { FocusRequester() }
            var cursor by remember { mutableIntStateOf(4) }
            WeekdayWheel(days, cursor, Modifier.width(if (wide) 400.dp else 240.dp).focusRequester(entry),
                move = { cursor += it }, enter = {})
            TakeFocus(entry)
        }
        fun visible(vararg expected: String) {
            compose.waitForIdle()
            val labels = compose.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text),
                useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }
            assertEquals(expected.toList(), labels.map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text })
        }
        visible("Thu", "Fri", "Sat")
        compose.runOnIdle { wide = true }
        visible("Thu", "Fri", "Sat")
        compose.onRoot().performKeyInput { repeat(3) { pressKey(Key.DirectionRight) } }
        visible("Sun", "Mon", "Tue")
        compose.onRoot().performKeyInput {
            repeat(9) { pressKey(Key.DirectionRight) }
            repeat(3) { pressKey(Key.DirectionLeft) }
        }
        visible("Sat", "Sun", "Mon")
    }

    @Test fun posterSoundsFollowActualMovesIncludingRepeatsAndRespectMute() {
        val sounds = mutableListOf<Int>()
        val original = TvOptions.effects
        try {
            TvOptions.effects = true
            compose.setContent {
                val entry = remember { FocusRequester() }
                PosterRail(covers, 98.dp, 152.dp, Modifier.focusRequester(entry), loop = false,
                    playMove = { sounds.add(it) }, entrance = rememberPosterEntrance(6), focus = {}, open = {})
                TakeFocus(entry)
            }
            compose.onRoot().performKeyInput {
                pressKey(Key.DirectionLeft)
                repeat(8) { pressKey(Key.DirectionRight) }
                pressKey(Key.DirectionLeft)
            }
            compose.onNodeWithContentDescription("Cover 8").assertIsFocused()
            compose.runOnIdle {
                assertEquals(List(8) { 1 } + -1, sounds)
            }
            compose.onRoot().performKeyInput {
                keyDown(Key.DirectionRight)
                advanceEventTime(1000)
                keyUp(Key.DirectionRight)
            }
            compose.onNodeWithContentDescription("Cover 15").assertIsFocused()
            compose.runOnIdle {
                assertEquals(16, sounds.size)
                TvOptions.effects = false
            }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
            compose.onNodeWithContentDescription("Cover 14").assertIsFocused()
            compose.runOnIdle { assertEquals(16, sounds.size) }
        } finally {
            compose.runOnIdle { TvOptions.effects = original }
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test fun discoverHoldsColumnAcrossScrollingAndShortLastRow() {
        val list = (1..42).map { AnimeData("$it", "", "Cover $it", sourceId = "test") }
        val end = androidx.paging.LoadState.NotLoading(true)
        val items = flowOf(PagingData.from(list, androidx.paging.LoadStates(
            androidx.paging.LoadState.NotLoading(false), end, end)))
        val header = DiscoverFilter()
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rememberDiscoverScroll()) {
                    CatalogGrid(items.collectAsLazyPagingItems(), header = header) {}
                }
                Action("Filter", Modifier.focusRequester(header.button)) {}
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Cover 4").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { header.firstRow[3].requestFocus() }
        fun move(key: Key, hold: Boolean = false) {
            compose.onRoot().performKeyInput {
                if (hold) {
                    keyDown(key)
                    advanceEventTime(830)
                    keyUp(key)
                } else pressKey(key)
            }
            compose.waitForIdle()
            assertEquals(3, header.column)
        }
        move(Key.DirectionDown, true)
        repeat(9) { move(Key.DirectionDown) }
        compose.onNodeWithText("Cover 42").assertIsFocused()
        move(Key.DirectionUp)
        compose.onNodeWithText("Cover 39").assertIsFocused()
        move(Key.DirectionUp, true)
        repeat(8) { move(Key.DirectionUp) }
        compose.onNodeWithText("Filter").assertIsFocused()
    }

    @Test fun searchScrollsUnderHeadingAndOnlyOpensDetails() {
        val items = flowOf(PagingData.from((1..40).map { AnimeData("$it", "", "Cover $it", sourceId = "test") }))
        var opened = ""
        compose.setContent {
            SearchResults("Example", items.collectAsLazyPagingItems(), setOf("1"), "") { opened = it.id }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Cover 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Cover 1").assertIsFocused().assert(
            SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick))
        repeat(4) { compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.waitForIdle() }
        compose.onNodeWithText("Cover 21").assertIsFocused()
        val heading = compose.onNodeWithText("Example", substring = true).assertIsDisplayed()
        assertTrue(compose.onNodeWithText("Cover 21").getUnclippedBoundsInRoot().top >=
            heading.getUnclippedBoundsInRoot().bottom)
        repeat(4) { compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }; compose.waitForIdle() }
        compose.onNodeWithText("Cover 1").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("1", opened) }
    }

    @Test fun fiveAcrossAndDownKeepsTheColumn() {
        val items = flowOf(PagingData.from(covers))
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                CatalogGrid(items.collectAsLazyPagingItems()) {}
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Cover 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Cover 1").assertIsFocused()
        compose.onRoot().performKeyInput { repeat(4) { pressKey(Key.DirectionRight) } }
        compose.onNodeWithText("Cover 5").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Cover 10").assertIsFocused()
    }

    @Test fun aSecondGridRowDoesNotCompressTheFirstRowIntoABlink() {
        val simple = TvOptions.simpleMotion
        var grid: PosterEntrance? = null
        try {
            TvOptions.simpleMotion = false
            compose.mainClock.autoAdvance = false
            compose.setContent { grid = rememberPosterEntrance(10, columns = 5) }
            compose.mainClock.advanceTimeBy(320)
            compose.runOnIdle {
                val wave = checkNotNull(grid)
                assertTrue(wave.progress(0) > wave.progress(1))
                assertTrue(wave.progress(1) > wave.progress(2))
                assertEquals(0f, wave.progress(4))
                assertTrue(wave.progress(5) in 0.01f..0.9f)
                assertEquals(0f, wave.progress(9))
            }
            compose.mainClock.advanceTimeBy(680)
            compose.runOnIdle { assertNull(grid) }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { TvOptions.simpleMotion = simple }
        }
    }

    @Test fun revealWaitsForVisibilityAndNavigationCanFinishIt() {
        val visible = mutableStateOf(false)
        val simple = TvOptions.simpleMotion
        var wave: PosterEntrance? = null
        try {
            TvOptions.simpleMotion = false
            compose.mainClock.autoAdvance = false
            compose.setContent { wave = rememberPosterEntrance(5, visible.value) }
            compose.mainClock.advanceTimeBy(700)
            compose.runOnIdle {
                assertEquals(0f, wave!!.progress(0))
                visible.value = true
            }
            compose.mainClock.advanceTimeBy(192)
            compose.runOnIdle {
                assertTrue(wave!!.progress(0) > wave!!.progress(4))
                wave!!.finish()
                assertEquals(1f, wave!!.progress(4))
            }
            compose.mainClock.advanceTimeBy(32)
            compose.runOnIdle { assertNull(wave) }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { TvOptions.simpleMotion = simple }
        }
    }
}
