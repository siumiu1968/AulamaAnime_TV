package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class AnimeLineEffectTest {
    @Test fun sourcePassPreservesFlatsAndSharpensSoftEdgesWithoutOvershoot() {
        val display = GlUtil.getDefaultEglDisplay()
        val context = GlUtil.createEglContext(display)
        val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
        try {
            val shades = intArrayOf(30, 30, 30, 85, 205, 225, 225, 225)
            val pixels = IntArray(64) {
                val value = shades[it % 8]
                Color.rgb(value, value, value)
            }
            val input = GlUtil.createTexture(Bitmap.createBitmap(pixels, 8, 8, Bitmap.Config.ARGB_8888))
            val output = GlUtil.createTexture(8, 8, false)
            val fbo = GlUtil.createFboForTexture(output)
            val program = AnimeLineEffect.toGlShaderProgram(
                InstrumentationRegistry.getInstrumentation().targetContext, false)
            try {
                val size = program.configure(8, 8)
                assertEquals(8, size.width)
                assertEquals(8, size.height)
                GlUtil.focusFramebufferUsingCurrentContext(fbo, 8, 8)
                program.drawFrame(input, 0)
                val result = ByteBuffer.allocateDirect(8*8*4)
                GLES20.glReadPixels(0, 0, 8, 8, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, result)
                GlUtil.checkGlError()
                val values = (0..7).map { result.get(it*4).toInt() and 255 }
                assertTrue(values.toString(), values[1] in 29..31 && values[6] in 224..226)
                assertTrue(values.toString(), values[3] < 85 && values[4] > 205)
                assertTrue(values.toString(), values.all { it in 29..226 })
            } finally {
                program.release()
                GlUtil.deleteFbo(fbo)
                GlUtil.deleteTexture(input)
                GlUtil.deleteTexture(output)
            }
        } finally {
            GlUtil.destroyEglSurface(display, surface)
            GlUtil.destroyEglContext(display, context)
        }
    }
}
