package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeedBoostOverlayTest {
    @Test fun labelMovesWithThePillBetweenWholePixels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val boost = SpeedBoostOverlay(instrumentation.targetContext)
            val dp = boost.resources.displayMetrics.density
            val width = 1600 + (94 * dp).toInt()
            val height = (160 * dp).toInt()
            boost.layout(0, 0, width, height)
            boost.showBoost(null)
            val side = (72 * dp).toInt()
            val frame = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frame)
            canvas.translate(side / 2f - width / 2f, side / 2f - (height - 64 * dp))
            // Track the label and arrows before and after the fill reaches them.
            // Sample each column below the label to account for the blue gradient.
            for (charge in listOf(.08f, 1f)) {
                val offsets = (0..16).map { step ->
                    frame.eraseColor(Color.TRANSPARENT)
                    // A 1,600 px track over 25,600 ms moves 1/16 px per step.
                    boost.updateCharge(charge, 12_800L + step, 25_600L)
                    boost.draw(canvas)
                    var weight = 0L
                    var moment = 0L
                    for (x in (12 * dp).toInt() until (61 * dp).toInt()) {
                        val background = Color.blue(frame.getPixel(x, (46 * dp).toInt()))
                        for (y in (28 * dp).toInt() until (44 * dp).toInt()) {
                            val blue = Color.blue(frame.getPixel(x, y))
                            val contrast = (if (charge < .5f) blue - background else background - blue).coerceAtLeast(0)
                            weight += contrast
                            moment += contrast * x
                        }
                    }
                    assertTrue(weight > 0)
                    moment.toFloat() / weight - step / 16f
                }
                val drift = offsets.max() - offsets.min()
                assertTrue("2× drifted $drift px at charge=$charge", drift < .25f)
            }
        }
    }

    @Test fun chargeFollowsTheHiddenSeekBarThenOnlyTheCornerLockRemains() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val frame = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        lateinit var boost: SpeedBoostOverlay
        instrumentation.runOnMainSync {
            val root = FrameLayout(instrumentation.targetContext)
            val bar = View(root.context)
            boost = SpeedBoostOverlay(root.context)
            root.addView(bar)
            root.addView(boost)
            root.layout(0, 0, frame.width, frame.height)
            bar.layout(160, 840, 1760, 880)
            bar.translationY = 420f
            boost.layout(0, 0, frame.width, frame.height)
            boost.showBoost(bar)
            for (percent in listOf(0, 25, 100)) {
                frame.eraseColor(Color.TRANSPARENT)
                boost.updateCharge(.6f, percent.toLong(), 100L)
                boost.draw(canvas)
                // The playhead follows playback even though the charge hasn't changed.
                assertEquals(255, Color.alpha(frame.getPixel(160 + 16 * percent, 860)))
                assertTrue(Color.alpha(frame.getPixel(186, 860)) > 0)
                assertTrue(Color.alpha(frame.getPixel(1734, 860)) > 0)
            }
            // The fill curves back near the bottom, even halfway through the pill.
            frame.eraseColor(Color.TRANSPARENT)
            boost.updateCharge(.5f, 50, 100)
            boost.draw(canvas)
            val dp = boost.resources.displayMetrics.density
            val x = 960 - (5 * dp).toInt()
            val inner = frame.getPixel(x, 860 + (8.5f * dp).toInt())
            val outer = frame.getPixel(x, 860 + (12.8f * dp).toInt())
            assertTrue(Color.blue(inner) > Color.blue(outer) + 100)
            boost.lockBoost()
        }
        SystemClock.sleep(420)
        instrumentation.runOnMainSync {
            frame.eraseColor(Color.TRANSPARENT)
            boost.draw(canvas)
            assertEquals(Color.TRANSPARENT, frame.getPixel(960, 860))
            assertEquals(Color.TRANSPARENT, frame.getPixel(1760, 860))
            val inset = 24f * boost.resources.displayMetrics.density
            var top = frame.height
            var right = -1
            for (y in 0 until frame.height / 3) {
                for (x in frame.width * 2 / 3 until frame.width) {
                    if (Color.alpha(frame.getPixel(x, y)) in 1..254) {
                        top = minOf(top, y)
                        right = maxOf(right, x)
                    }
                }
            }
            assertEquals(inset, top.toFloat(), 1f)
            assertEquals(inset, (frame.width - 1 - right).toFloat(), 1f)
        }
    }
}
