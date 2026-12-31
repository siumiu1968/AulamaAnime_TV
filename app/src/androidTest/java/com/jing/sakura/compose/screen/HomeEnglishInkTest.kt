package com.jing.sakura.compose.screen

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.filters.SdkSuppress
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.createAulamaMaterialTypography
import com.jing.sakura.compose.theme.createAulamaTvTypography
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 26)
class HomeEnglishInkTest {
    @get:Rule val compose = createComposeRule()

    @Test fun staticTitlePreservesTheTailOfQ() = checkInk()
    @Test fun scrollingTitlePreservesTheTailOfQ() = checkInk(scrolling = true)
    @Test fun threeLineSynopsisPreservesTheLastDescender() = checkInk(caption = true)
    @Test fun traditionalTitlePreservesTallAndDeepGlyphs() = checkInk(language = TvLanguage.Traditional)
    @Test fun simplifiedTitlePreservesTallAndDeepGlyphs() = checkInk(language = TvLanguage.Simplified)

    @OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
    private fun checkInk(
        scrolling: Boolean = false, caption: Boolean = false, language: TvLanguage = TvLanguage.English
    ) {
        // Extreme upper and lower outlines in the two bundled CJK fonts.
        val word = when (language) {
            TvLanguage.Traditional -> "椉中弎"
            TvLanguage.Simplified -> "宴中弎"
            else -> "GROTESQQQUE"
        }
        val text = when {
            caption -> List(3) { "Jumping, playing, flying" }.joinToString("\n")
            scrolling -> "$word $word $word $word"
            else -> word
        }
        val size = if (caption) 15 else if (scrolling) (if (language == TvLanguage.English) 27 else 29) else 35
        val lines = if (caption) 3 else 1
        val width = 320.dp
        val scale = mutableFloatStateOf(1f)
        val referenceStyle = mutableStateOf<TextStyle?>(null)
        val before = TvOptions.simpleMotion
        val previous = TvSession.foreground.value
        val awake = TvSession.awake.value
        try {
            TvOptions.simpleMotion = false
            compose.mainClock.autoAdvance = false
            compose.setContent {
                val host = LocalContext.current as Activity
                LaunchedEffect(host) {
                    TvSession.foreground.value = host
                    TvSession.awake.value = true
                }
                CompositionLocalProvider(LocalDensity provides Density(scale.floatValue),
                    LocalTvLanguage provides language) {
                    androidx.tv.material3.MaterialTheme(typography = remember { createAulamaTvTypography(language) }) {
                        MaterialTheme(typography = remember { createAulamaMaterialTypography(language) }) {
                            Column(Modifier.width(width).background(Color.Black)) {
                                Box(Modifier.testTag("actual").fillMaxWidth()) {
                                    if (caption) HomeArtworkSynopsis(text, Modifier.width(width))
                                    else HomeArtworkTitle(text, width, Color.White, featured = true, moving = scrolling)
                                }
                                // Use exactly the same font and gradient for anti-aliased edges,
                                // but allow unrestricted vertical room without a scrolling layer.
                                Box(Modifier.testTag("reference").fillMaxWidth().padding(vertical = 6.dp)) {
                                    Text(text, style = referenceStyle.value ?: LocalTextStyle.current, softWrap = caption,
                                        lineHeight = (size * 1.8).sp, maxLines = lines, overflow = TextOverflow.Visible)
                                }
                            }
                        }
                    }
                }
            }
            for (density in listOf(1f, 1280f / 960f, 2f)) {
                compose.runOnIdle { scale.floatValue = density }
                // Capture the actual marquee after measuring, before its 1.5 s initial delay.
                compose.mainClock.advanceTimeBy(240L)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("actual")))
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val actual = layouts.single()
                assertEquals(size.sp, actual.layoutInput.style.fontSize)
                assertEquals(lines, actual.lineCount)
                assertFalse("Unexpected ellipsis at $density", actual.isLineEllipsized(lines - 1))
                if (!caption) assertEquals("Hero slot at $density", with(Density(density)) { 44.dp.roundToPx() },
                    compose.onNodeWithTag("actual").fetchSemanticsNode().size.height)
                compose.runOnIdle { referenceStyle.value = actual.layoutInput.style }
                compose.mainClock.advanceTimeByFrame()
                val reference = inkHeights("reference")
                val rendered = inkHeights("actual")
                assertEquals("Unreadable reference at $density", lines, reference.size)
                if (reference != rendered) {
                    val edges = listOf("reference", "actual").associateWith { tag ->
                        val image = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
                        val peaks = (0 until image.height).map { y ->
                            (0 until image.width).maxOf { x -> (image[x, y].red * 255).toInt() }
                        }
                        peaks.dropWhile { it == 0 }.dropLastWhile { it == 0 }.let { it.take(3) to it.takeLast(3) }
                    }
                    fail("Ink at $density, baseline ${actual.firstBaseline}, ${actual.size}: $reference vs $rendered, peak red $edges")
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle {
                TvOptions.simpleMotion = before
                TvSession.foreground.value = previous
                TvSession.awake.value = awake
            }
        }
    }

    private fun inkHeights(tag: String): List<Int> {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val heights = mutableListOf<Int>()
        var ink = 0
        for (y in 0 until pixels.height) {
            if ((0 until pixels.width).any { x -> pixels[x, y].red > .2f }) ink++
            else if (ink > 0) {
                heights.add(ink)
                ink = 0
            }
        }
        if (ink > 0) heights.add(ink)
        return heights
    }
}
