package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.animation.AnimationUtils
import android.view.animation.Transformation
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerWindowMotionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun loadingArcGrowsAndShrinksContinuouslyAcrossTheLoop() {
        val surface = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
        val ring = PlayerLoadingRing().apply { setBounds(0, 0, 144, 144) }
        val pixels = IntArray(144 * 144)
        fun ink(ms: Long): Int {
            surface.eraseColor(Color.TRANSPARENT)
            ring.drawAt(Canvas(surface), ms)
            surface.getPixels(pixels, 0, 144, 0, 0, 144, 144)
            return pixels.count { Color.alpha(it) > 128 }
        }
        assertEquals(0, ink(0))
        val short = ink(1350)
        val first = pixels.copyOf()
        val middle = ink(1350 + 338)
        val long = ink(1350 + 675)
        assertTrue(short > 0 && long > short * 3 && middle in (short + 1) until long)
        assertTrue(ink(1350 + 1013) in (short + 1) until long)
        assertEquals(short.toFloat(), ink(2700).toFloat(), 12f)
        assertTrue(!first.contentEquals(pixels))
        // The 1600 ms turn and 1350 ms sweep realign after 43.2 seconds.
        ink(1350 + 43_200)
        assertTrue(first.contentEquals(pixels))
    }

    @Test fun episodeOpensAtRailAndFallsBackToBottomCentreOnExit() {
        val motion = PlayerWindowMotion.select(null, reduced = false)
        for (opening in listOf(true, false)) {
            val animation = AnimationUtils.loadAnimation(context, if (opening) motion.enter else motion.exit)
            animation.initialize(1920, 1080, 1920, 1080)
            fun sample(time: Long) = Transformation().also { animation.getTransformation(time, it) }
            val start = sample(0)
            val middle = sample(animation.duration / 2)
            val end = sample(animation.duration)
            val small = if (opening) start else end
            val full = if (opening) end else start
            assertEquals(0f, small.alpha, .001f)
            assertEquals(1f, full.alpha, .001f)
            assertTrue(middle.alpha > 0f && middle.alpha < 1f)
            assertTrue(small.matrix.mapRadius(1f) < middle.matrix.mapRadius(1f))
            assertTrue(middle.matrix.mapRadius(1f) < 1f)
            assertEquals(1f, full.matrix.mapRadius(1f), .001f)
            for (frame in listOf(small, middle)) {
                val x = if (opening) 1920 * .11f else 960f
                val y = if (opening) 1080 * .72f else 1080f
                val anchor = floatArrayOf(x, y)
                frame.matrix.mapPoints(anchor)
                assertEquals(x, anchor[0], .5f)
                assertEquals(y, anchor[1], .5f)
            }
        }
    }

    @Test fun previewContinuesInPlaceAndFadesBackWithoutZooming() {
        val motion = PlayerWindowMotion.select("preview", reduced = false)
        assertEquals(0, motion.enter)
        assertEquals(0, motion.openBehind)
        val fade = AnimationUtils.loadAnimation(context, motion.exit)
        fade.initialize(1920, 1080, 1920, 1080)
        fade.getTransformation(0, Transformation())
        val middle = Transformation()
        fade.getTransformation(fade.duration / 2, middle)
        assertTrue(middle.matrix.isIdentity)
        assertTrue(middle.alpha > 0f && middle.alpha < 1f)
    }

    @Test fun reducedMotionSkipsBothDirectionsAndWindowPreviewIsDisabled() {
        for (handoff in listOf(null, "preview")) {
            val motion = PlayerWindowMotion.select(handoff, reduced = true)
            assertEquals(listOf(0, 0, 0, 0), listOf(motion.enter, motion.openBehind, motion.closeBehind, motion.exit))
        }
        val attrs = context.obtainStyledAttributes(
            R.style.Theme_SakuraPlayback, intArrayOf(android.R.attr.windowDisablePreview))
        try {
            assertTrue(attrs.getBoolean(0, false))
        } finally {
            attrs.recycle()
        }
    }
}
