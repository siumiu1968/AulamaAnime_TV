package com.jing.sakura.compose.screen

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import com.jing.sakura.data.AnimeData
import androidx.test.filters.SdkSuppress
import com.jing.sakura.compose.common.posterCorners
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 26)
class PosterRenderingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun blendCoversBothSidesOfTheArtworkSeamAndWarmsTheNeighbours() {
        val bitmap = android.graphics.Bitmap.createBitmap(72, 120, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.CYAN)
        for (width in listOf(703, 801, 1021, 1317)) {
            val mask = coverBlend(bitmap, IntSize(1920, 1080), width).toPixelMap()
            val edge = (1920 - width) * mask.width / 1920f - .5f
            for (y in 0 until mask.height) {
                assertTrue(mask[edge.toInt(), y].alpha == 1f && mask[edge.toInt()+1, y].alpha == 1f)
                assertTrue(mask[mask.width-1, y].alpha == 0f)
            }
        }
        val items = (0..4).map { AnimeData("$it", "", "", imageUrl = "image$it", sourceId = "one") }
        assertTrue(items.nearbyCovers(items.first(), true) == listOf("image0", "image1", "image4"))
        assertTrue(items.nearbyCovers(items[3]) == listOf("image3", "image4", "image2"))
    }

    @Test fun displayTitleLightensGraduallyAndOnlyTheCompletionLabelIsGreen() {
        compose.setContent {
            androidx.compose.foundation.layout.Column(Modifier.background(Color.Black)) {
                ArtworkTitle("MMMMMMMMM", 355.dp, Color(0xffed6190), Modifier.testTag("gradient"), moving = false)
                EpisodeCaption("2026  已完結", Modifier.testTag("done"), 22, Color.White)
            }
        }
        val title = compose.onNodeWithTag("gradient").captureToImage().toPixelMap()
        val green = (0 until title.width).mapNotNull { x ->
            (0 until title.height).map { y -> title[x, y] }.filter { it.red > .65f }.maxOfOrNull { it.green }
        }
        val bands = green.chunked((green.size + 4) / 5).map { it.average() }
        assertTrue("Keep one gentle transition without a bright stripe", bands.size == 5 &&
            bands.zipWithNext().all { (a, b) -> b >= a } &&
            bands[2] in 0.34..0.43 && bands.first() < 0.35 && bands.last() > 0.54)
        val done = compose.onNodeWithTag("done").captureToImage().toPixelMap()
        fun hasMint(range: IntRange) = range.any { x ->
            (0 until done.height).any { y -> done[x, y].green > .8f && done[x, y].red < .6f }
        }
        assertTrue(!hasMint(0 until done.width / 3) && hasMint(done.width / 2 until done.width))
    }

    @Test fun brightPosterCannotBleedThroughADarkOverlayAtAnyCorner() {
        compose.setContent {
            Box(Modifier.size(149.dp, 212.dp).testTag("poster").background(Color.Black)) {
                Box(Modifier.fillMaxSize().posterCorners().background(Color.White)) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .94f)))
                }
            }
        }
        val pixels = compose.onNodeWithTag("poster").captureToImage().toPixelMap()
        val radius = pixels.width / 8
        val centre = pixels[pixels.width / 2, pixels.height / 2].red
        assertTrue(centre in 0.04f..0.08f)
        for (left in listOf(0, pixels.width - radius)) for (top in listOf(0, pixels.height - radius)) {
            for (x in left until left + radius) for (y in top until top + radius) {
                assertTrue("Light fringe at ($x, $y)", pixels[x, y].red <= centre + .01f)
            }
        }
    }
}
