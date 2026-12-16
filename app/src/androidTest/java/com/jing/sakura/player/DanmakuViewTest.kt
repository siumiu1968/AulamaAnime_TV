package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.TvOptions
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

    @Test fun pausedSettingsAdjustLiveCommentsWithoutReplayingThem() {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.runOnMainSync {
            val oldOpacity = TvOptions.opacity
            val oldSize = TvOptions.size
            val oldLanes = TvOptions.lanes
            val bitmap = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val pixels = IntArray(960 * 120)
            val view = DanmakuView(inst.targetContext, null)
            var time = 0L
            view.position = { time }
            fun draw() {
                bitmap.eraseColor(Color.TRANSPARENT)
                view.draw(canvas)
                bitmap.getPixels(pixels, 0, 960, 0, 0, 960, 120)
            }
            fun ink(columns: IntRange): Int {
                var total = 0
                for (y in 0 until 120) for (x in columns) total += Color.alpha(pixels[y * 960 + x])
                return total
            }
            try {
                TvOptions.opacity = 100
                TvOptions.size = 14
                TvOptions.lanes = 2
                view.layout(0, 0, 960, 540)
                view.submit(listOf(Cue(1000, "MMMM", "scroll", 0x00CCFF), Cue(1000, "SECOND", "top", 0xFFFFFF)))
                view.setPlaying(true)
                // Step continuously, then pause two seconds after both cues entered.
                for (ms in 0L..3000L step 500L) {
                    time = ms
                    draw()
                }
                view.setPlaying(false)
                val moving = 660..790
                val fixed = 380..580
                val original = ink(moving)
                val second = ink(fixed)
                assertTrue(original > 0 && second > 0)

                TvOptions.opacity = 35
                view.applySettings()
                draw()
                val dimmed = ink(moving)
                assertTrue(dimmed in 1 until original)
                assertTrue(ink(fixed) in 1 until second)
                assertEquals(0, ink(800..959))

                TvOptions.size = 22
                TvOptions.lanes = 1
                view.applySettings()
                draw()
                val enlarged = ink(moving)
                assertTrue(enlarged > dimmed)
                assertEquals(0, ink(fixed))

                TvOptions.lanes = 2
                view.applySettings()
                draw()
                assertEquals(enlarged, ink(moving))
                assertEquals(0, ink(fixed))
            } finally {
                view.setPlaying(false)
                bitmap.recycle()
                TvOptions.opacity = oldOpacity
                TvOptions.size = oldSize
                TvOptions.lanes = oldLanes
            }
        }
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
