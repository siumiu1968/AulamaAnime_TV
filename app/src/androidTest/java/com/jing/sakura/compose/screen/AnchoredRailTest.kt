package com.jing.sakura.compose.screen

import androidx.compose.material3.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.NamedValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AnchoredRailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun returnInsertMovesTheWholeCardAndKeepsTheSelectionAcrossTheLoopThreshold() {
        fun titles(ids: String) = ids.map { AnimeData(it.toString(), "", it.toString(), sourceId = "fixture") }
        val source = mutableStateOf(titles("ABCDE"))
        var opened = ""
        compose.setContent {
            val entry = remember { FocusRequester() }
            PosterRail(source.value, 149.dp, 212.dp, Modifier.focusRequester(entry), animateChanges = true,
                playMove = {}, focus = {}, open = { opened = it.id })
            TakeFocus(entry)
        }
        fun titleX() = compose.onAllNodesWithText("A", useUnmergedTree = true).onFirst()
            .fetchSemanticsNode().boundsInRoot.center.x
        val before = titleX()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { source.value = titles("ZABCDE") }
            compose.mainClock.advanceTimeBy(112)
            val moving = titleX()
            compose.mainClock.advanceTimeBy(600)
            val after = titleX()
            org.junit.Assert.assertTrue("title positions $before / $moving / $after", before < moving && moving < after)
            compose.onNodeWithContentDescription("A").assertIsFocused()
            compose.onAllNodesWithText("Z", useUnmergedTree = true).onFirst().assertIsDisplayed()
            compose.runOnIdle { source.value = source.value.map { it.copy(currentEpisode = "02") } }
            compose.mainClock.advanceTimeBy(80)
            assertEquals(after, titleX(), 1f)
            compose.runOnIdle { source.value = titles("ABCDE") }
            compose.mainClock.advanceTimeBy(96)
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionCenter) }
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithContentDescription("B").assertIsFocused()
            compose.runOnIdle { assertEquals("B", opened) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun previewHidesOnlyPeersAndKeepsTheRowNavigableUntilThePreviewIsDismissed() {
        val playing = mutableStateOf(false)
        val items = listOf("A", "B", "C").map { AnimeData(it, "", it, sourceId = "test") }
        var opened = ""
        compose.setContent {
            val entry = remember { FocusRequester() }
            PosterRail(items, 98.dp, 152.dp, Modifier.focusRequester(entry).background(Color.Magenta),
                loop = false, preview = playing.value, playMove = {}, focus = {}, open = { opened = it.id })
            TakeFocus(entry)
        }
        val root = compose.onRoot()
        fun center(name: String) = compose.onNodeWithText(name, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - root.fetchSemanticsNode().boundsInRoot.topLeft
        val first = center("A")
        val second = center("B")
        fun pixel(position: androidx.compose.ui.geometry.Offset) =
            root.captureToImage().toPixelMap()[position.x.toInt(), position.y.toInt()]
        assertNotEquals(Color.Magenta, pixel(second))
        compose.runOnIdle { playing.value = true }
        compose.mainClock.advanceTimeBy(700)
        assertNotEquals(Color.Magenta, pixel(first))
        assertEquals(Color.Magenta, pixel(second))
        compose.onNodeWithText("B").assertDoesNotExist()
        root.performTouchInput { click(second) }
        compose.runOnIdle { assertEquals("", opened) }
        root.performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithContentDescription("B").assertIsFocused()
        root.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals("B", opened)
            playing.value = false
        }
        compose.mainClock.advanceTimeBy(700)
        assertNotEquals(Color.Magenta, pixel(second))
        root.performTouchInput { click(second) }
        compose.runOnIdle { assertEquals("C", opened) }
    }

    @Test fun shelfMarksFollowTheFocusedRowEvenWhenTheSameTitleIsInEveryRow() {
        val rows = listOf("推薦", "繼續", "今日", "劇場").map { name ->
            NamedValue(name, listOf(AnimeData("a", "", "作品", sourceId = "test")))
        }
        val featured = mutableStateOf(true)
        compose.setContent {
            val entry = remember { FocusRequester() }
            Shelves(rows, Modifier.fillMaxWidth().height(HomeShelfHeight), entry, remember { FocusRequester() },
                {}, home = true, showFirst = featured.value) {}
            TakeFocus(entry)
        }
        compose.onNodeWithContentDescription("第1層，共4層").assertDoesNotExist()
        compose.runOnIdle { featured.value = false }
        for (index in 1..4) {
            if (index > 1) compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithContentDescription("第${index}層，共4層").assertIsDisplayed()
        }
        compose.runOnIdle { featured.value = true }
        compose.onNodeWithContentDescription("共4層", substring = true).assertDoesNotExist()
        compose.runOnIdle { featured.value = false }
        compose.onNodeWithContentDescription("第1層，共4層").assertIsDisplayed()
    }

    @Test fun switchingShelvesMidScrollRestoresTheCardAndOpensTheFocusedShow() {
        val rows = listOf("推薦", "繼續", "今日", "劇場").mapIndexed { i, label ->
            NamedValue(label, (1..3).map { AnimeData("$i-$it", "", "$i-$it", sourceId = "test") })
        }
        var opened = ""
        compose.setContent {
            val entry = remember { FocusRequester() }
            Shelves(rows, Modifier.fillMaxWidth().height(HomeShelfHeight), entry, remember { FocusRequester() },
                {}, home = true) { opened = it.id }
            TakeFocus(entry)
        }
        compose.onNodeWithContentDescription("0-1").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("0-2").assertIsFocused()
        compose.mainClock.autoAdvance = false
        try {
            for (direction in listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown,
                Key.DirectionUp, Key.DirectionDown, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp)) {
                compose.onRoot().performKeyInput { pressKey(direction) }
                compose.mainClock.advanceTimeBy(100)
            }
            compose.mainClock.advanceTimeBy(1000)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithContentDescription("0-2").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals("0-2", opened) }
    }

    @Test fun quickDirectionChangesBringTheSelectedItemInAndOpenIt() {
        var opened = -1
        compose.setContent {
            val entry = remember { FocusRequester() }
            AnchoredRail(35, 0, 98.dp, 42.dp, 12.dp, Modifier.focusRequester(entry), false,
                { "episode $it" }, {}, { opened = it }) { i, _, _, _, modifier ->
                Text("item $i", modifier)
            }
            TakeFocus(entry)
        }
        compose.onNodeWithContentDescription("episode 0").assertIsFocused().performKeyInput {
            repeat(20) { pressKey(Key.DirectionRight) }
            repeat(7) { pressKey(Key.DirectionLeft) }
            pressKey(Key.DirectionCenter)
        }
        compose.mainClock.advanceTimeBy(1200)
        compose.onNodeWithContentDescription("episode 13").assertIsFocused()
        compose.onNodeWithText("item 13", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(Margin)
        compose.runOnIdle { assertEquals(13, opened) }
    }

    @Test fun refreshKeepsTheSameShowFocusedAndFindsANewSelectionAfterRemoval() {
        fun items(names: String) = names.map { AnimeData(it.toString(), "", it.toString(), sourceId = "test") }
        val source = mutableStateOf(items("ABCDEFGH"))
        var highlighted = ""
        var opened = ""
        compose.setContent {
            val entry = remember { FocusRequester() }
            PosterRail(source.value, 98.dp, 152.dp, Modifier.focusRequester(entry),
                focus = { highlighted = it.id }, open = { opened = it.id })
            TakeFocus(entry)
        }
        compose.onNodeWithContentDescription("A").assertIsFocused().performKeyInput {
            repeat(2) { pressKey(Key.DirectionRight) }
        }
        compose.runOnIdle {
            assertEquals("C", highlighted)
            source.value = items("CDBEFAGH")
        }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithContentDescription("C").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals("C", opened)
            source.value = items("ZB")
        }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithContentDescription("Z").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals("Z", highlighted)
            assertEquals(highlighted, opened)
        }
    }
}
