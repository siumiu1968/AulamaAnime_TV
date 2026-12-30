package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.createAulamaMaterialTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 26)
@OptIn(ExperimentalTestApi::class)
class HomeNavigationMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun englishLabelsOfDifferentLengthsStayInStep() = checkNavigation(TvLanguage.English)
    @Test fun traditionalLabelsStayInStep() = checkNavigation(TvLanguage.Traditional)

    private fun checkNavigation(language: TvLanguage) {
        val previous = TvOptions.simpleMotion
        val first = FocusRequester()
        val names = if (language == TvLanguage.English) listOf("Home", "Discover", "Schedule", "History", "Favorites")
            else listOf("首頁", "發現", "時間表", "紀錄", "收藏")
        var opened = -1
        try {
            TvOptions.simpleMotion = false
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides language) {
                    MaterialTheme(typography = remember { createAulamaMaterialTypography(language) }) {
                        Box(Modifier.background(Color.Black).width(520.dp).testTag("strip")) {
                            HomeNavigation(Modifier, Modifier.focusRequester(first),
                                { opened = 0 }, { opened = 1 }, { opened = 2 }, { opened = 3 }, { opened = 4 })
                        }
                    }
                }
            }
            compose.runOnIdle { first.requestFocus() }
            fun tab(i: Int) = compose.onNodeWithContentDescription(names[i])
            fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
            tab(0).assertIsFocused()
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            fun move(key: Key, target: Int) {
                val direction = if (key == Key.DirectionRight) 1 else -1
                var last = pill()
                val start = last
                press(key)
                repeat(17) {
                    compose.mainClock.advanceTimeByFrame()
                    val now = pill()
                    // Allow for integer rounding of the two independently measured strings.
                    assertTrue("Reversed on ${names[target]}: $last -> $now",
                        (now.first - last.first) * direction >= -1 && (now.last - last.last) * direction >= -1)
                    last = now
                }
                val bounds = tab(target).assertIsFocused().fetchSemanticsNode().boundsInRoot
                val origin = compose.onNodeWithTag("strip").fetchSemanticsNode().boundsInRoot.left
                assertEquals(bounds.center.x - origin, (last.first + last.last + 1) / 2f, 1f)
                assertTrue((last.first - start.first) * direction > 0)
            }
            for (i in 1..4) move(Key.DirectionRight, i)
            for (i in 3 downTo 0) move(Key.DirectionLeft, i)

            // Reverse before the previous label has finished closing.
            repeat(3) { press(Key.DirectionRight) }
            press(Key.DirectionLeft)
            tab(2).assertIsFocused()
            press(Key.DirectionCenter)
            compose.runOnIdle { assertEquals(2, opened) }
            compose.mainClock.advanceTimeBy(320)
            val animated = pill()
            compose.runOnIdle { TvOptions.simpleMotion = true }
            press(Key.DirectionLeft)
            press(Key.Tab)
            compose.mainClock.advanceTimeBy(32)
            tab(2).assertIsFocused()
            assertEquals(animated, pill())
            tab(3).performTouchInput { click() }
            compose.runOnIdle { assertEquals(3, opened) }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { TvOptions.simpleMotion = previous }
        }
    }

    private fun pill(): IntRange {
        val pixels = compose.onNodeWithTag("strip").captureToImage().toPixelMap()
        // Sample above the glyphs so the pink Home icon never counts as part of the fill.
        val y = pixels.height / 8
        fun filled(x: Int) = pixels[x, y].let { it.red > .4f && it.green < .3f && it.blue > .2f }
        val line = 0 until pixels.width
        return line.first(::filled)..line.last(::filled)
    }
}
