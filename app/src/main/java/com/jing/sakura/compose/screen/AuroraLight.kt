package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** One soft light field, bent differently across its width as it crosses the screen. */
internal class AuroraLight {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val vertices = FloatArray((COLUMNS + 1) * (ROWS + 1) * 2)
    private val texture = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        val glow = Paint().apply {
            shader = RadialGradient(0f, 0f, 1f, intArrayOf(-1, 0x98ffffff.toInt(), 0x26ffffff, 0x00ffffff),
                floatArrayOf(0f, .35f, .68f, 1f), Shader.TileMode.CLAMP)
        }
        fun plume(x: Float, y: Float, width: Float, height: Float, angle: Float, intensity: Int) {
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(angle)
            canvas.scale(width, height)
            glow.alpha = intensity
            canvas.drawCircle(0f, 0f, 1f, glow)
            canvas.restore()
        }
        plume(221f, 122f, 268f, 136f, -3f, 110)
        plume(344f, 126f, 177f, 99f, 7f, 85)
        // Vary the reach and direction once, never re-roll the light from frame to frame.
        val rng = Random(340)
        repeat(34) {
            val x = 48f + rng.nextFloat() * 416f
            val y = 98f + rng.nextFloat() * 62f
            plume(x, y, 9f + rng.nextFloat() * 34f, 46f + rng.nextFloat() * 73f,
                -24f + rng.nextFloat() * 54f, rng.nextInt(18, 64))
        }
        val color = Paint().apply {
            shader = LinearGradient(0f, 0f, 512f, 0f,
                intArrayOf(0x0002bba9, 0xb000d8cc.toInt(), 0xe417c7ec.toInt(), 0xda596cff.toInt(),
                    0xdaa95af7.toInt(), 0xc9fa4ea9.toInt(), 0x00ff467a),
                floatArrayOf(0f, .21f, .35f, .49f, .61f, .75f, 1f), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        canvas.drawPaint(color)
        // Fade the tips of the longest rays before the edge of the texture.
        color.shader = LinearGradient(0f, 0f, 0f, 256f, intArrayOf(0, -1, -1, 0),
            floatArrayOf(0f, .19f, .81f, 1f), Shader.TileMode.CLAMP)
        color.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        canvas.drawPaint(color)
    }

    fun draw(canvas: Canvas, width: Float, height: Float, phase: Float) {
        for (pass in -1..1) {
            val t = phase + pass - .27f
            val fade = (1f - abs(t) / .83f).coerceIn(0f, 1f)
            if (fade <= 0f) continue
            drawMesh(canvas, width, height, t, 0f, fade * fade * (3 - 2 * fade))
        }
    }

    // Stay behind the welcome text while individual folds of light travel across it.
    fun drawWelcome(canvas: Canvas, width: Float, height: Float, cycle: Float, dock: Float) {
        val wave = cycle * (2 * Math.PI).toFloat()
        val drift = .105f * sin(wave - 1.25f)
        drawMesh(canvas, width * (1f - .38f * dock), height, drift, wave,
            .82f - .30f * dock + .055f * sin(2f * wave))
    }

    private fun drawMesh(canvas: Canvas, width: Float, height: Float, t: Float, wave: Float, alpha: Float) {
        paint.alpha = (255 * alpha).toInt()
        for (i in 0..COLUMNS) {
            val u = i.toFloat() / COLUMNS - .5f
            val x = .5f + .84f * t + 1.56f * u
            val y = .5f + .90f * t - .83f * u +
                .089f * sin(12f * u + 4f * t - wave) + .041f * sin(23f * u - 6f * t + 1f - 2f * wave)
            val spread = .54f + .115f * sin(17f * u - 4f * t - 2f * wave) + .048f * sin(41f * u + 6f * t + wave)
            val slant = .08f * u + .035f * sin(11f * u + 3f * t + wave)
            for (j in 0..ROWS) {
                val v = 2f * j / ROWS - 1f
                val index = (j * (COLUMNS + 1) + i) * 2
                vertices[index] = width * (x + v * slant)
                vertices[index + 1] = height * (y + v * spread)
            }
        }
        canvas.drawBitmapMesh(texture, COLUMNS, ROWS, vertices, 0, null, 0, paint)
    }

    private companion object {
        const val COLUMNS = 48
        const val ROWS = 4
    }
}
