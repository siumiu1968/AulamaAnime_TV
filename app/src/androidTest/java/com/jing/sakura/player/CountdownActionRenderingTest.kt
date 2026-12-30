package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.R
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class CountdownActionRenderingTest {
    @Test fun countdownHasARoundedLeadingEdgeEvenBeforeTheFirstRadiusIsFilled() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        instrument.runOnMainSync {
            val context = ContextThemeWrapper(instrument.targetContext, R.style.Theme_SakuraPlayback)
            val button = CountdownActionButton(context)
            for ((w, h) in listOf(128 to 40, 171 to 53, 256 to 80)) {
                button.layout(0, 0, w, h)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                for (progress in listOf(.09f, .5f, .85f)) {
                    bitmap.eraseColor(Color.TRANSPARENT)
                    button.drawSurface(canvas, Color.BLACK, progress)
                    val x = (1.5f + (w - 3f) * progress - h * .07f).toInt()
                    // The tip reaches x at mid-height, but both shoulders (including the glow) fall behind it.
                    assertTrue(Color.blue(bitmap.getPixel(x, h / 2)) > 80)
                    assertEquals(Color.BLACK, bitmap.getPixel(x, h / 6))
                    assertEquals(Color.BLACK, bitmap.getPixel(x, h - 1 - h / 6))
                }
                button.drawSurface(canvas, Color.BLACK, 1f)
                assertTrue(Color.blue(bitmap.getPixel(w - 4, h / 2)) > 80)
            }
        }
    }

    @Test fun skipAndContinueShareASmoothSingleEdgeDuringCountdown() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        instrument.runOnMainSync {
            val context = ContextThemeWrapper(instrument.targetContext, R.style.Theme_SakuraPlayback)
            val root = LayoutInflater.from(context).inflate(R.layout.activity_playback, null)
            for (id in listOf(R.id.player_skip_segment, R.id.player_continue_outro)) {
                val button = root.findViewById<CountdownActionButton>(id)
                assertNull(button.background)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) assertFalse(button.defaultFocusHighlightEnabled)
                for ((w, h) in listOf(128 to 40, 171 to 53, 256 to 80)) {
                    button.layout(0, 0, w, h)
                    fun surface(progress: Float) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                        button.drawSurface(Canvas(it), Color.WHITE, progress)
                    }
                    val idle = surface(0f)
                    val filling = surface(.84f)
                    val full = surface(1f)
                    var blended = 0
                    for (y in 0 until h) for (x in 0 until w) {
                        val alpha = Color.alpha(idle.getPixel(x, y))
                        if (alpha in 1..254) blended++
                        if (x == 0 || y == 0 || x == w - 1 || y == h - 1) assertEquals(0, alpha)
                        assertTrue(abs(Color.alpha(filling.getPixel(x, y)) - alpha) <= 1)
                        assertTrue(abs(Color.alpha(full.getPixel(x, y)) - alpha) <= 1)
                    }
                    assertTrue("Rounded edges need partial coverage", blended > h)
                    assertNotEquals(Color.WHITE, filling.getPixel(w / 2, h / 2))
                    assertEquals(Color.WHITE, filling.getPixel(w - 5, h / 2))
                }
            }
        }
    }
}
