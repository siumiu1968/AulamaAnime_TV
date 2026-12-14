package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DanmakuViewTest {
    @Test fun packagedDictionariesSupportBothTraditionalWritingSystems() {
        assertEquals("裏面的台詞", localizeDanmaku("里面的台词", TvLanguage.Cantonese))
        assertEquals("裡面的臺詞", localizeDanmaku("里面的台词", TvLanguage.Traditional))
        assertEquals("里面的台词", localizeDanmaku("里面的台词", TvLanguage.Simplified))
    }

    @Test fun changingPositionOrDisablingCommentsClearsStaleText() {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.runOnMainSync {
            val view = DanmakuView(inst.targetContext, null)
            view.layout(0, 0, 960, 540)
            val bitmap = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(bitmap.width * bitmap.height)
            val canvas = Canvas(bitmap)
            var time = 0L
            view.position = { time }
            fun count(ms: Long): Int {
                time = ms
                bitmap.eraseColor(Color.TRANSPARENT)
                view.draw(canvas)
                bitmap.getPixels(pixels, 0, 960, 0, 0, 960, 540)
                return pixels.count { Color.alpha(it) > 0 }
            }
            view.submit(parseDanmaku("""{"items":[{"time":3,"content":"Hello","type":"scroll","color":"#00CCFF"}]}""", TvLanguage.Traditional))
            assertEquals(0, count(1000))
            val showing = count(3400)
            assertTrue(showing > 0)
            assertEquals(showing, count(3400))
            assertEquals(0, count(16000))
            assertEquals(showing, count(3400))
            view.submit(emptyList())
            assertEquals(View.GONE, view.visibility)
            assertEquals(0, count(3400))
            bitmap.recycle()
        }
    }
}
