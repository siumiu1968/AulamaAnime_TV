package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave

internal fun progress(time: Float, start: Int, duration: Int): Float =
    ((time - start) / duration).coerceIn(0f, 1f)

/** Centre lines traced in the 1080 × 470 wordmark's coordinates. The artwork supplies the ink. */
internal class WordmarkTrace(private val bitmap: Bitmap) {
    companion object {
        const val DURATION = 2680
    }

    private val still = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fallback by lazy(LazyThreadSafetyMode.NONE) { PenTrace(bitmap) }

    fun draw(canvas: Canvas, time: Float) {
        if (time >= DURATION) canvas.drawBitmap(bitmap, 0f, 0f, still)
        else fallback.draw(canvas, time)
    }
}

// No path or gradient allocation for a decoded opening that only needs to dock the still.
private class PenTrace(private val bitmap: Bitmap) {
    private class Stroke(val start: Int, val duration: Int, val width: Float, path: String) {
        val fullPath = PathParser.createPathFromPathData(path)!!
        val measure = PathMeasure(fullPath, false)
        val length = measure.length
    }

    private val strokes = listOf(
        Stroke(460, 570, 115f, "M66 388 C113 272 239 82 278 64 Q303 43 325 94 L430 330 Q433 391 372 385 L295 364"),
        Stroke(794, 318, 112f, "M79 321 Q26 445 232 379 Q346 338 405 362"),
        Stroke(1140, 390, 75f, "M466 306 L514 194 Q634 174 593 227 L545 308"),
        Stroke(1490, 210, 69f, "M670 187 L610 314"),
        Stroke(1670, 115, 51f, "M664 155 Q690 132 719 124"),
        Stroke(1760, 270, 72f, "M669 311 L731 193 Q833 164 787 235 L742 313"),
        Stroke(1955, 185, 73f, "M802 203 Q895 158 860 230 L814 315"),
        Stroke(2080, 358, 72f, "M901 253 Q1000 251 1011 199 Q1009 170 929 197 L888 293 Q890 335 1013 280"),
        Stroke(2350, 330, 58f, "M405 414 C561 305 874 372 1009 329")
    )
    private val face = PathParser.createPathFromPathData(
        "M134 358 Q128 347 138 336 Q119 316 162 290 L186 266 Q163 273 155 261 " +
            "Q186 269 193 210 Q182 187 182 144 Q211 148 237 160 Q257 146 283 146 " +
            "Q309 121 328 111 Q346 144 345 189 Q395 267 403 345 L401 352 " +
            "C354 327 205 368 134 358Z"
    )!!
    private val emblem = PathParser.createPathFromPathData(
        "M0 0 H431 L452 278 Q472 322 468 343 Q456 375 393 411 L332 434 H0Z"
    )!!
    private val ribbon = Path().apply {
        addPath(emblem)
        addPath(face)
        fillType = Path.FillType.EVEN_ODD
    }
    // Follow the slanted gaps in the artwork so a wide nib can't expose the next letter.
    private val n = PathParser.createPathFromPathData("M448 166 H647 L573 329 H448Z")!!
    private val i = PathParser.createPathFromPathData("M645 172 H706 L633 328 H572Z")!!
    private val m = PathParser.createPathFromPathData("M707 167 H914 L839 326 H632Z")!!
    private val e = PathParser.createPathFromPathData("M914 167 H1054 V311 L962 324 H840Z")!!
    private val underline = PathParser.createPathFromPathData("M395 386 Q579 318 920 326 L962 324 L1060 309 V455 H395Z")!!
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.FILTER_BITMAP_FLAG)
    private val spark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 39f,
            intArrayOf(-1, 0xceefffff.toInt(), 0x7254eaff, 0x0054eaff),
            floatArrayOf(0f, .097f, .32f, 1f), Shader.TileMode.CLAMP)
    }
    private val point = FloatArray(2)
    private val trail = Path()

    fun draw(canvas: Canvas, time: Float) {
        // Keep the cat centred at first, making room as the letters are written.
        val write = progress(time, 1030, 1370)
        canvas.translate(274f * (1f - write * write * (3f - 2f * write)), 0f)
        if (time < 1112f) {
            drawCat(canvas, time)
        } else canvas.withSave {
            clipPath(emblem)
            fill.alpha = 255
            drawBitmap(bitmap, 0f, 0f, fill)
        }
        strokes.forEachIndexed { index, stroke ->
            if (index < 2 && time >= 1112f) return@forEachIndexed
            val t = progress(time, stroke.start, stroke.duration)
            if (t == 0f) return@forEachIndexed
            // Only the moving tip needs a new segment. Reuse finished curves so
            // the renderer can cache their geometry as the word slides left.
            val length = stroke.length * t
            val path = if (t == 1f) stroke.fullPath else {
                trail.rewind()
                stroke.measure.getSegment(0f, length, trail, true)
                trail
            }
            ink.strokeWidth = stroke.width
            canvas.withSave {
                when (index) {
                    0, 1 -> clipPath(ribbon)
                    2 -> clipPath(n)
                    3 -> clipPath(i)
                    4 -> clipRect(642f, 95f, 748f, 172f)
                    5, 6 -> clipPath(m)
                    7 -> clipPath(e)
                    else -> clipPath(underline)
                }
                drawPath(path, ink)
            }
            if (t < 1f && stroke.measure.getPosTan(length, point, null)) {
                spark.alpha = (255 * minOf(1f, t * 9, (1 - t) * 7)).toInt()
                canvas.withSave {
                    translate(point[0], point[1])
                    drawCircle(0f, 0f, 39f, spark)
                }
            }
        }
        // Blend the fine highlights back in before the complete mark moves away.
        if (time > 2570f) {
            fill.alpha = (255 * progress(time, 2570, WordmarkTrace.DURATION - 2570)).toInt()
            canvas.drawBitmap(bitmap, 0f, 0f, fill)
        }
    }

    private fun drawCat(canvas: Canvas, time: Float) {
        val pop = progress(time, 95, 145)
        if (pop == 0f) return
        val settle = progress(time, 240, 142)
        val size = 1f - .36f * (1f - pop) * (1f - pop) + .065f * (1f - settle) * (1f - settle)
        if (settle < 1f) canvas.withSave {
            translate(266f, 245f)
            scale(6f, 6f)
            spark.alpha = (215 * minOf(1f, pop * 2) * (1f - settle)).toInt()
            drawCircle(0f, 0f, 39f, spark)
        }
        canvas.withSave {
            scale(size, size, 266f, 245f)
            clipPath(face)
            fill.alpha = (255 * minOf(1f, pop * 2)).toInt()
            drawBitmap(bitmap, 0f, 0f, fill)
        }
    }
}
