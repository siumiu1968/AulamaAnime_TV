package com.jing.sakura.compose.screen

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.createAulamaMaterialTypography
import com.jing.sakura.home.featuredTitleScrollMillis
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 26)
class FeaturedTitleRotationTest {
    @get:Rule val compose = createComposeRule()

    private val longTitle = "The Extraordinary Adventures of a Witch in a World of Magic Across Endless Forgotten Realms     QQQ"
    private var title by mutableStateOf(longTitle)
    private var width by mutableIntStateOf(320)
    private var manual by mutableStateOf(false)
    private var enabled by mutableStateOf(true)
    private var advances = 0

    private fun withHero(check: () -> Unit) {
        val previous = TvSession.foreground.value
        val awake = TvSession.awake.value
        val reduced = TvOptions.simpleMotion
        try {
            TvOptions.simpleMotion = false
            compose.mainClock.autoAdvance = false
            compose.setContent {
                val host = LocalContext.current as Activity
                LaunchedEffect(host) {
                    TvSession.foreground.value = host
                    TvSession.awake.value = true
                }
                CompositionLocalProvider(LocalDensity provides Density(1f), LocalTvLanguage provides TvLanguage.English) {
                    MaterialTheme(typography = remember { createAulamaMaterialTypography(TvLanguage.English) }) {
                        val reading = rememberHeroRotation(if (title == longTitle) 0 else 1,
                            2, manual, enabled, title) { advances++ }
                        Box(Modifier.width(width.dp).background(Color.Black).testTag("hero")) {
                            HomeArtworkTitle(title, width.dp, Color.White, featured = true, featuredReading = reading)
                        }
                    }
                }
            }
            compose.mainClock.advanceTimeBy(300)
            check()
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle {
                TvSession.foreground.value = previous
                TvSession.awake.value = awake
                TvOptions.simpleMotion = reduced
            }
        }
    }

    @Test fun readsTheLastWordThenPausesBeforeAdvancing() = withHero {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(longTitle).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val line = layouts.single()
        val duration = featuredTitleScrollMillis(line.size.width, 320, 1f)
        assertTrue(duration > 8_000)
        compose.mainClock.advanceTimeBy(8_000)
        compose.runOnIdle { assertEquals(0, advances) }
        compose.mainClock.advanceTimeBy(duration - 6_500L) // About 300 ms into the end pause.
        fun inkColumns(): List<Boolean> {
            val image = compose.onNodeWithTag("hero").captureToImage().toPixelMap()
            return (0 until image.width).map { x -> (0 until image.height).any { y -> image[x, y].red > .2f } }
        }
        val end = inkColumns()
        val shift = line.size.width - end.size
        val last = line.getBoundingBox(longTitle.lastIndex - 2).left.toInt() - shift
        val gap = line.getBoundingBox(longTitle.lastIndex - 5).left.toInt() - shift
        assertTrue("The gap preceding QQQ must be visible", end.subList(gap, last).none { it })
        assertTrue("The last Q must reach the unfaded right edge", end.takeLast(7).any { it })
        compose.mainClock.advanceTimeBy(600)
        assertEquals("The end of the title should stay still", end, inkColumns())
        compose.runOnIdle { assertEquals(0, advances) }
        compose.mainClock.advanceTimeBy(700)
        compose.runOnIdle { assertEquals(1, advances) }
    }

    @Test fun manualNavigationCancelsTheOldTitleAndKeepsTheResumeDelay() = withHero {
        compose.mainClock.advanceTimeBy(8_000)
        compose.runOnIdle { title = "Short"; manual = true }
        compose.mainClock.advanceTimeBy(19_800)
        compose.onNodeWithText("Short").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, advances) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(1, advances) }
    }

    @Test fun aNewCoverWidthCannotReleaseThePreviousScrollEarly() = withHero {
        compose.mainClock.advanceTimeBy(8_000)
        compose.runOnIdle { width = 288 }
        compose.mainClock.advanceTimeBy(8_000)
        compose.runOnIdle { assertEquals(0, advances) }
        compose.mainClock.advanceTimeBy(20_000)
        compose.runOnIdle { assertEquals(1, advances) }
    }

    @Test fun leavingTheHeroCancelsThePendingAdvanceAndShortTitlesKeepEightSeconds() = withHero {
        compose.mainClock.advanceTimeBy(8_000)
        compose.runOnIdle { enabled = false }
        compose.mainClock.advanceTimeBy(25_000)
        compose.runOnIdle { assertEquals(0, advances); title = "Short"; enabled = true }
        compose.mainClock.advanceTimeBy(7_800)
        compose.runOnIdle { assertEquals(0, advances) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(1, advances) }
    }
}
