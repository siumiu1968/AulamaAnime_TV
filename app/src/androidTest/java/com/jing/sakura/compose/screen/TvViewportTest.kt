package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.*
import androidx.test.filters.SdkSuppress
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.compose.theme.TvDialog
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.NamedValue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TvViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun homeMascotRestsAgainstLeftEdgeBelowLogoWithFeetAtScreenBottom() {
        val before = TvOptions.simpleMotion
        try {
            TvOptions.simpleMotion = true
            compose.setContent {
                AulamaTvRoot {
                    Box(Modifier.fillMaxSize().background(Ink)) {
                        HomeTraveller(playing = false) { 1f }
                    }
                }
            }
            // The resting frame is decoded asynchronously. Use the visible silhouette,
            // since the transparent margins of the film are part of its layout.
            compose.waitUntil(5_000) {
                val pixels = compose.onRoot().captureToImage().toPixelMap()
                val w = pixels.width
                val h = pixels.height
                fun visible(x: Int, y: Int): Boolean {
                    val p = pixels[x, y]
                    return maxOf(p.red, p.green, p.blue) > .15f
                }
                fun row(y: Int) = (0 until w / 5 step 3).any { visible(it, y) }
                (h / 3..h * 3 / 5).any { visible(0, it) } &&
                    (h * 12 / 100..h * 15 / 100).any(::row) &&
                    (h * 97 / 100 until h).any(::row) &&
                    (0 until h / 10 step 3).none(::row)
            }
        } finally {
            compose.runOnIdle { TvOptions.simpleMotion = before }
        }
    }

    @Test fun settingsDialogKeepsTheTvScaleWhenSystemDpiDoesNotMatchTheWindow() {
        val width = mutableIntStateOf(1280)
        var dialogTextPx = 0f
        compose.setContent {
            val w = width.intValue
            Layout(content = {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                    AulamaTvRoot {
                        TvDialog(onDismissRequest = {}) {
                            val density = LocalDensity.current
                            SideEffect { dialogTextPx = with(density) { 29.sp.toPx() } }
                            FeedbackScreen {}
                        }
                    }
                }
            }) { children, bounds ->
                val child = children.single().measure(Constraints.fixed(w, w * 9 / 16))
                layout(bounds.maxWidth, bounds.maxHeight) { child.place(0, 0) }
            }
        }
        for (w in listOf(1280, 1920, 3840, 1366)) {
            compose.runOnIdle { width.intValue = w }
            compose.waitForIdle()
            assertEquals(w * 29f / 960f, dialogTextPx, .05f)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 26) // captureToImage
    fun resizingTheSameWindowKeepsTheTextAndNextShelfInPlace() {
        val width = mutableIntStateOf(1280)
        val rows = listOf("為你推介", "今日更新").map {
            NamedValue(it, listOf(AnimeData(it, "", it, sourceId = "test")))
        }
        var titlePx = 0f
        compose.setContent {
            val w = width.intValue
            val h = w * 9 / 16
            // Test both raw UHD windows and 1080p surfaces on a single emulator.
            Layout(content = {
                CompositionLocalProvider(LocalDensity provides Density(1.25f, .75f)) {
                    AulamaTvRoot {
                        val density = LocalDensity.current
                        SideEffect { titlePx = with(density) { 18.sp.toPx() } }
                        Box(Modifier.fillMaxSize().background(Ink)) {
                            Shelves(rows, Modifier.fillMaxWidth().padding(top = 540.dp - HomeShelfHeight).height(HomeShelfHeight),
                                remember { FocusRequester() }, remember { FocusRequester() },
                                {}, home = true) {}
                        }
                    }
                }
            }) { children, bounds ->
                val child = children.single().measure(Constraints.fixed(w, h))
                val scale = minOf(bounds.maxWidth.toFloat() / w, bounds.maxHeight.toFloat() / h)
                layout((w * scale).toInt(), (h * scale).toInt()) {
                    child.placeWithLayer(0, 0) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                    }
                }
            }
        }
        for (w in listOf(1280, 1920, 3840, 1366)) {
            compose.runOnIdle { width.intValue = w }
            compose.waitForIdle()
            assertEquals(w * 18f / 960f, titlePx, .05f)
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            for (x in 0 until pixels.width step 4) {
                assertEquals("Poster below the fold at $w px, x=$x", Ink.toArgb(), pixels[x, pixels.height - 2].toArgb())
            }
        }
    }
}
