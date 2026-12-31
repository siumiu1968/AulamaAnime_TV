package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class HomeArtworkScaleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun preservesLargeArtAndOnlyUpscalesForTheHeightOfTheScreen() {
        assertEquals(532.dp, coverDisplayWidth(1460, 2064))
        assertEquals(532.dp, coverDisplayWidth(1064, 1580))
        assertEquals(460.dp, coverDisplayWidth(920, 1270))
        assertEquals(382.5.dp, coverDisplayWidth(765, 1080))
        assertTrue(coverDisplayWidth(640, 892) in 387.dp..388.dp)
        assertEquals(320.dp, coverDisplayWidth(240, 600))
    }

    @Test fun aFullHeightPosterIsNotZoomedAgainToFillTheRightHalf() {
        val file = File.createTempFile("hero-scale-", ".png", compose.activity.cacheDir)
        try {
            val b = Bitmap.createBitmap(765, 1080, Bitmap.Config.ARGB_8888)
            b.eraseColor(android.graphics.Color.MAGENTA)
            file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
            val url = file.toURI().toASCIIString()
            lateinit var frame: androidx.compose.runtime.State<CoverFrame?>
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    frame = rememberCoverFrame(url, emptyList(), IntSize(1920, 1080), true)
                }
            }
            compose.waitUntil(timeoutMillis = 6000) { frame.value != null }
            val cover = checkNotNull(frame.value)
            assertEquals("Keep source pixels before sizing the poster", 765, cover.image.width)
            assertEquals(1080, cover.image.height)
            assertTrue("Full-height poster should occupy its native width, got ${cover.width}",
                cover.width in 382.dp..383.dp)
        } finally {
            file.delete()
        }
    }
}
