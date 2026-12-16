package com.jing.sakura.compose.screen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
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
                    DetailExpansionContent(expansion, rating, fallback) {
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
    @Test fun readingAndReturningPreservesFocusAndRestartsAtTheTop() {
        show()
        val read = compose.onNodeWithText("簡介")
        read.performTouchInput { click() }
        val back = compose.onNodeWithText("返回")
        back.assertIsFocused().assertIsDisplayed()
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
}
