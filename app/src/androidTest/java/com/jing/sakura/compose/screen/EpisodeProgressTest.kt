package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EpisodeProgressTest {
    @get:Rule val compose = createComposeRule()

    @Test fun roundedTipAdvancesWithinEpisodePill() {
        val fractions = listOf(0f, .01f, .5f, .99f, 1f)
        compose.setContent {
            Row(Modifier.background(Color.Black)) {
                fractions.forEachIndexed { i, progress ->
                    Box(Modifier.testTag("episode$i").size(104.dp, 42.dp).clip(RoundedCornerShape(50))
                        .background(Color.DarkGray).drawBehind { drawEpisodeProgress(progress, Color.White) })
                }
            }
        }
        val spans = fractions.indices.map { i ->
            val pixels = compose.onNodeWithTag("episode$i").captureToImage().toPixelMap()
            fun right(y: Int) = (0 until pixels.width).lastOrNull { pixels[it, y].red > .55f } ?: -1
            val middle = right(pixels.height - with(compose.density) { 2.dp.roundToPx() })
            if (i == 2) {
                assertEquals(pixels.width / 2f, middle.toFloat(), 1.5f)
                assertTrue("Moving tip must curve in at the bottom", right(pixels.height - 1) < middle)
            }
            middle
        }
        assertEquals(-1, spans.first())
        assertTrue("Visible tips $spans", spans[1] > 0 && spans[1] < spans[2] && spans[2] < spans[3] && spans[3] <= spans[4])
    }
}
