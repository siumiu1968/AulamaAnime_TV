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
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeDetailTitleTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shelfTitleKeepsItsSingleLineThroughLoadingAndDetail() = checkHandoff(false)
    @Test fun featuredTitleKeepsItsFittedSizeEvenIfThePosterChanges() = checkHandoff(true)
    @Test fun reducedMotionKeepsTheHomeSize() = checkHandoff(true, reduced = true)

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
