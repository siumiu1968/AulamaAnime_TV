package com.jing.sakura.compose.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.detail.detailMetadata
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeDetailTitleTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shelfTitleKeepsItsSingleLineThroughLoadingAndDetail() = checkHandoff(false)
    @Test fun featuredTitleKeepsItsFittedSizeEvenIfThePosterChanges() = checkHandoff(true)
    @Test fun reducedMotionKeepsTheHomeSize() = checkHandoff(true, reduced = true)

    @Test fun mediumEnglishFeaturedTitleShrinksToFitWithoutMicroScrollAndHandsOffToDetail() {
        val title = "Shangri-La Frontier Season 3"
        val width = 396.dp
        val stage = mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalTvLanguage provides TvLanguage.English) {
                val arrival = remember { mutableStateOf(1f) }
                if (stage.intValue == 0) {
                    Box(Modifier.width(width)) { HomeArtworkTitle(title, width, Color.Cyan, featured = true) }
                } else {
                    DetailHeading(title, "2026 · TV", "Synopsis", Color.Cyan, 80f, width,
                        entrance = arrival, fromFeatured = true, homeWidth = width)
                }
            }
        }
        fun layout(): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.single()
        }
        val home = layout()
        assertTrue("Expected shrunk static size in 21..34sp, got ${home.layoutInput.style.fontSize}",
            home.layoutInput.style.fontSize.value in 21f..34f)
        assertEquals(1, home.lineCount)
        assertTrue("Title must fit without micro-scroll: ${home.size.width} <= 396", home.size.width <= 396)
        compose.runOnIdle { stage.intValue = 1 }
        val detail = layout()
        assertEquals(home.layoutInput.style.fontSize, detail.layoutInput.style.fontSize)
        assertEquals(1, detail.lineCount)
    }

    @Test fun sameCountCompletionUsesTheHomeGreenInEveryLanguageAndClearsForTheNextTitle() {
        val language = mutableStateOf(TvLanguage.Traditional)
        val title = mutableStateOf("A")
        val finished = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides language.value) {
                DetailHeading(title.value,
                    detailMetadata(listOf("2026", "TV", "Drama"), "12", finished.value),
                    "", Color.Cyan, 80f, 396.dp)
            }
        }
        compose.onNodeWithText("已完結").assertDoesNotExist()
        for ((locale, label) in listOf(TvLanguage.Traditional to "已完結", TvLanguage.Cantonese to "已完結",
            TvLanguage.Simplified to "已完结", TvLanguage.English to "Completed")) {
            compose.runOnIdle { language.value = locale; finished.value = true }
            compose.waitUntil(10_000L) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val span = layouts.single().layoutInput.text.spanStyles.single()
            assertEquals(Color(0xff69edaa), span.item.color)
            assertEquals(0, span.start)
            assertEquals(label.length, span.end)
        }
        compose.runOnIdle { title.value = "B"; finished.value = false }
        compose.onNodeWithText("Completed").assertDoesNotExist()
        compose.onNodeWithText("TV").assertIsDisplayed()
    }

    @Test fun longMarqueeBecomesTwoReadableLinesInsteadOfClipping() {
        val title = "這是一部需要完整顯示標題的長篇奇幻冒險電視動畫第二季"
        val loaded = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalTvLanguage provides TvLanguage.Traditional) {
                val arrival = remember { mutableStateOf(1f) }
                DetailHeading(title, "", "", Color.Cyan, 80f, 396.dp,
                    entrance = arrival.takeIf { loaded.value }, homeWidth = 396.dp)
            }
        }
        for (ready in listOf(false, true)) {
            compose.runOnIdle { loaded.value = ready }
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val result = layouts.single()
            assertEquals(2, result.lineCount)
            assertTrue(result.layoutInput.style.fontSize.value in 22f..29f)
            assertFalse(result.hasVisualOverflow)
            assertEquals(title.length, result.getLineEnd(1))
        }
    }

    private fun checkHandoff(featured: Boolean, reduced: Boolean = false) {
        val title = "世界最強的魔女，就此開始"
        val width = 396.dp
        val stage = mutableIntStateOf(0)
        val previous = TvOptions.simpleMotion
        try {
            TvOptions.simpleMotion = reduced
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f), LocalTvLanguage provides TvLanguage.Traditional) {
                    val arrival = remember { mutableStateOf(1f) }
                    if (stage.intValue == 0) {
                        Box(Modifier.width(width)) { HomeArtworkTitle(title, width, Color.Cyan, featured) }
                    } else {
                        DetailHeading(title, "2026 · TV", "作品簡介", Color.Cyan, 80f,
                            if (stage.intValue == 1) width else 468.dp,
                            entrance = arrival.takeIf { stage.intValue == 2 },
                            fromFeatured = featured, homeWidth = width)
                    }
                }
            }
            fun layout(): TextLayoutResult {
                val results = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                return results.single()
            }
            val home = layout()
            assertTrue(home.layoutInput.style.fontSize.value <= if (featured) 35f else 31f)
            for (step in 1..2) {
                compose.runOnIdle { stage.intValue = step }
                val result = layout()
                assertEquals(home.layoutInput.style.fontSize, result.layoutInput.style.fontSize)
                assertEquals(home.layoutInput.style.lineHeight, result.layoutInput.style.lineHeight)
                assertEquals(1, result.lineCount)
                assertFalse(result.isLineEllipsized(0))
                assertFalse(result.didOverflowWidth)
            }
        } finally {
            TvOptions.simpleMotion = previous
        }
    }
}
