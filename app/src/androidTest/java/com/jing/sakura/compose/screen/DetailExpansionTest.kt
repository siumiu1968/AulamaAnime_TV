package com.jing.sakura.compose.screen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.detail.DetailRatingState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DetailExpansionTest {
    @get:Rule val compose = createComposeRule()
    private val expansion = DetailExpansion()
    private val changes = mutableListOf<Int>()
    private val long = "這是一段很長的作品簡介，可以用遙控器向下捲動。".repeat(36)
    private fun show(description: String = long, initial: Int = 0) {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                val fallback = remember { FocusRequester() }
                var rating by remember { mutableStateOf(DetailRatingState(true, initial)) }
                Box(Modifier.fillMaxSize()) {
                    Column {
                        DetailHeading("測試作品", "2026 · TV", description, Color.Cyan,
                            -1f, 360.dp, remember { mutableStateOf(1f) }, expansion = expansion)
                        Row(Modifier.padding(start = Margin).belowExpansion(expansion)) {
                            Action("播放", Modifier.focusRequester(fallback)) {}
                            DetailTriggers(expansion, rating)
                        }
                    }
                    DetailExpansionContent(expansion, rating, fallback, emptyList(), 0, Color.Cyan, {}) {
                        changes.add(it)
                        rating = rating.copy(score = it)
                        true
                    }
                }
            }
        }
    }
    @Test fun shortOrEmptyCopyHasNoRedundantButton() {
        show("全篇只有一句。")
        compose.onNodeWithText("簡介").assertDoesNotExist()
        compose.onNodeWithText("評分").assertIsDisplayed()
    }
    @Test fun fourthLineUsesOnlyTheSpaceLeftByTheTitleAndTags() {
        val height = mutableStateOf(300.dp)
        val title = "劇".repeat(68)
        val body = "劇".repeat(200)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalTvLanguage provides TvLanguage.Traditional) {
                Box(Modifier.height(height.value)) {
                    DetailHeading(title, "2026 · TV", body, Color.Cyan,
                        -1f, 400.dp, remember { mutableStateOf(1f) }, expansion = expansion)
                }
            }
        }
        fun summary(): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(body).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single()
        }
        val four = summary()
        assertEquals(4, four.lineCount)
        val top = compose.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top
        val thirdLine = compose.onNodeWithText(body).fetchSemanticsNode().boundsInRoot.top + four.getLineBottom(2)
        compose.runOnIdle { height.value = (thirdLine - top).dp + 28.dp }
        assertEquals(3, summary().lineCount)
    }
    private fun assertReadingCentered() {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText("測試作品").fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithText("返回").fetchSemanticsNode().boundsInRoot
        // The focused button grows slightly about its center.
        assertEquals(root.center.y, (title.top + back.bottom) / 2f, back.height * .05f)
        assertEquals(title.left, back.left, back.width * .03f)
        assertTrue(title.top > root.top && back.bottom < root.bottom)
    }
    @Test fun fittingSynopsisCentersEvenWithReducedMotionAndClosesInPlace() {
        val previous = TvOptions.simpleMotion
        try {
            TvOptions.simpleMotion = true
            show(long.take(150))
            val title = compose.onNodeWithText("測試作品")
            val original = title.fetchSemanticsNode().boundsInRoot
            compose.onNodeWithText("簡介").performClick()
            assertReadingCentered()
            compose.runOnIdle { assertEquals(0, expansion.scroll.maxValue) }
            compose.onNodeWithText("返回").performTouchInput { click() }
            compose.onNodeWithText("簡介").assertIsFocused()
            assertEquals(original, title.fetchSemanticsNode().boundsInRoot)
        } finally {
            compose.runOnIdle { TvOptions.simpleMotion = previous }
        }
    }
    @Test fun readingAndReturningPreservesFocusAndRestartsAtTheTop() {
        show()
        val read = compose.onNodeWithText("簡介")
        read.performTouchInput { click() }
        val back = compose.onNodeWithText("返回")
        back.assertIsFocused().assertIsDisplayed()
        assertReadingCentered()
        compose.onNodeWithText("播放").assertDoesNotExist()
        back.performKeyInput { pressKey(Key.DirectionDown) }
        compose.runOnIdle { assertTrue(expansion.scroll.value > 0) }
        back.performKeyInput { pressKey(Key.DirectionCenter) }
        read.assertIsFocused()
        read.performKeyInput { pressKey(Key.DirectionCenter) }
        back.assertIsFocused()
        compose.runOnIdle { assertEquals(0, expansion.scroll.value) }
        Espresso.pressBack()
        read.assertIsFocused()
    }
    @Test fun arrowsKeepDraftPrivateUntilOkAndBackDiscardsIt() {
        show(initial = 3)
        val trigger = compose.onNodeWithText("3 / 5")
        val stars = compose.onNodeWithContentDescription("為作品評分")
        trigger.performClick()
        stars.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        stars.assert(hasStateDescription("4 / 5"))
        Espresso.pressBack()
        trigger.assertIsFocused()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        trigger.performKeyInput { pressKey(Key.DirectionCenter) }
        stars.performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("2 / 5").assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(2), changes) }
    }
    @Test fun removalRequiresExplicitActionAndTapTargetsTheChosenStar() {
        show(initial = 4)
        compose.onNodeWithText("4 / 5").performClick()
        compose.onNodeWithContentDescription("為作品評分").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("移除").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("評分").assertIsFocused().performClick()
        compose.onNodeWithContentDescription("5 / 5").performTouchInput { click() }
        compose.onNodeWithText("5 / 5").assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(0, 5), changes) }
    }

    @Test fun movingLeftAndRightAnimatesTheFillWithoutSavingADraft() {
        show()
        compose.onNodeWithText("評分").performClick()
        val stars = compose.onNodeWithContentDescription("為作品評分").assertIsFocused()
        val second = compose.onNodeWithContentDescription("2 / 5")
        fun goldPixels(): Int {
            val pixels = second.captureToImage().toPixelMap()
            var count = 0
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
                val color = pixels[x, y]
                if (color.red > .85f && color.green > .6f && color.blue < .55f) count++
            }
            return count
        }
        compose.mainClock.autoAdvance = false
        try {
            assertEquals(0, goldPixels())
            stars.performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(80)
            val filling = goldPixels()
            compose.mainClock.advanceTimeBy(530)
            val full = goldPixels()
            stars.performKeyInput { pressKey(Key.DirectionLeft) }
            compose.mainClock.advanceTimeBy(80)
            val draining = goldPixels()
            compose.mainClock.advanceTimeBy(530)
            assertTrue("fill: $filling / $full, drain: $draining", filling in 1 until full && draining in 1 until full)
            assertEquals(0, goldPixels())
        } finally {
            compose.mainClock.autoAdvance = true
        }
        stars.performKeyInput {
            pressKey(Key.DirectionRight); pressKey(Key.DirectionRight); pressKey(Key.DirectionLeft)
        }
        stars.assert(hasStateDescription("2 / 5")).performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("移除").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("評分").assertIsFocused()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
    }

    private fun showLines(counts: List<Int>) {
        val options = listOf("主線路A", "主線路B（簡中）", "後備A", "後備B", "後備C").zip(counts) { name, count ->
            AnimePlayList(name, List(count) { AnimePlayListEpisode("$it", "$name-$it") })
        }
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                val fallback = remember { FocusRequester() }
                Box(Modifier.fillMaxSize()) {
                    Action("線路", Modifier.focusRequester(expansion.line).belowExpansion(expansion)) {
                        expansion.show(DetailPane.Lines)
                    }
                    DetailExpansionContent(expansion, DetailRatingState(true, 0), fallback,
                        options, 1, Color.Cyan, { changes.add(it) }) { false }
                }
            }
        }
        compose.onNodeWithText("線路").performClick()
    }

    @Test fun countColorsCompareAvailableLinesAndAdaptToFocus() {
        showLines(listOf(6, 12, 9, 12, 0))
        fun countColor(label: String): Color {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val text = layouts.single().layoutInput.text
            val span = text.spanStyles.single()
            assertEquals(label.substringAfter("   "), text.text.substring(span.start, span.end))
            return span.item.color
        }
        assertEquals(Color(0xffff8585), countColor("主線路A   6 集"))
        assertEquals(Color(0xffffd264), countColor("後備A   9 集"))
        assertEquals(Color(0xff087044), countColor("主線路B（簡中）   12 集"))
        assertEquals(Color(0xff69edaa), countColor("後備B   12 集"))
        compose.onNodeWithText("後備C", substring = true).assertDoesNotExist()
        compose.onNodeWithText("主線路B（簡中）   12 集").performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals(Color(0xffb52635), countColor("主線路A   6 集"))
        assertEquals(Color(0xff69edaa), countColor("主線路B（簡中）   12 集"))
    }

    @Test fun emptyLinesLeaveNoGapsAndOkUsesTheOriginalPlaylistIndex() {
        showLines(listOf(0, 12, 0, 8, 9))
        compose.onNodeWithText("暫不可用", substring = true).assertDoesNotExist()
        compose.onNodeWithText("主線路A", substring = true).assertDoesNotExist()
        compose.onNodeWithText("後備A", substring = true).assertDoesNotExist()
        compose.onNodeWithText("主線路B（簡中）   12 集").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("後備B   8 集").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("後備C   9 集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("線路").assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(4), changes) }
    }

    @Test fun unavailableSelectionFallsBackToTheOnlyPlayableLine() {
        showLines(listOf(0, 0, 8))
        compose.onNodeWithText("後備A   8 集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(2), changes) }
    }

    @Test fun checkedLineKeepsItsFullNameAndCountAndRestoresFocus() {
        showLines(List(4) { 15 })
        val checked = compose.onNodeWithText("主線路B（簡中）   15 集").assertIsFocused()
        val layouts = mutableListOf<TextLayoutResult>()
        checked.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(Color(0xff087044), layout.layoutInput.text.spanStyles.single().item.color)
        assertEquals(1, layout.lineCount)
        assertFalse(layout.isLineEllipsized(0))
        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(0, visibleEnd = true))
        assertTrue(layout.getLineRight(0) <= layout.size.width + 0.5f)
        checked.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("後備B   15 集").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("線路").assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(3), changes) }
    }
}
