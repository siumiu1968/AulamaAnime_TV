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
            boost.lockBoost()
        }
        SystemClock.sleep(420)
        instrumentation.runOnMainSync {
            frame.eraseColor(Color.TRANSPARENT)
            boost.draw(canvas)
            assertEquals(Color.TRANSPARENT, frame.getPixel(960, 860))
            assertEquals(Color.TRANSPARENT, frame.getPixel(1760, 860))
            assertTrue((0 until 160 step 2).any { y ->
                (1600 until frame.width step 2).any { x -> Color.alpha(frame.getPixel(x, y)) in 1..254 }
            })
        }
    }
}
