package com.jing.sakura.compose.screen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.os.Build
import android.view.View
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Pull the lower edge in first. The two edges arrive together, never forming a spike. */
internal class PlayerReturnMesh {
    val vertices = FloatArray((ROWS + 1) * (COLUMNS + 1) * 2)
    private val rim = FloatArray(COLUMNS + 1) { col ->
        val x = 2f * col / COLUMNS - 1f
        x * x * x * x * x * x
    }
    private fun ease(t: Float): Float {
        val u = t.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    fun update(width: Float, height: Float, progress: Float) {
        val top = ease((progress - .055f) / .945f)
        val half = width * .5f
        val radius = half * (1f - ease((progress - .12f) / .88f))
        // S-shaped sides taper first, then relax while the whole frame settles.
        val pinch = .69f * ease(progress * 2f) * (1f - .73f * ease(progress * 2f - 1f))
        val curve = .16f * ease(progress / .68f)
        var i = 0
        for (row in 0..ROWS) {
            val v = row.toFloat() / ROWS
            val span = radius * (1f - pinch * ease(v))
            val remaining = height * (1f - top) * (1f - v)
            for (col in 0..COLUMNS) {
                vertices[i++] = half + span * (2f * col / COLUMNS - 1f)
                vertices[i++] = height - remaining * (1f - curve * rim[col])
            }
        }
    }

    companion object {
        const val COLUMNS = 16
        const val ROWS = 32
    }
}

/** Flatten the detail artwork once off the UI thread, using only the existing poster cache. */
internal fun returnBackdrop(cover: Bitmap): Bitmap? {
    if (cover.isRecycled || (Build.VERSION.SDK_INT >= 26 && cover.config == Bitmap.Config.HARDWARE)) return null
    return try {
        val w = 960
        val h = 540
        val artWidth = (cover.width * .725f).roundToInt().coerceIn(320, 532)
        val scale = maxOf(artWidth.toFloat() / cover.width, h.toFloat() / cover.height)
        val left = w - artWidth / 2f - cover.width * scale / 2f
        val plate = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val bounds = Rect(0, 0, w, h)
        Canvas(plate).apply {
            drawColor(0xff09090d.toInt())
            save()
            clipRect(w - artWidth, 0, w, h)
            translate(left, 0f)
            scale(scale, scale)
            drawBitmap(cover, 0f, 0f, paint)
            restore()
            drawBitmap(coverBlend(cover, IntSize(w, h), artWidth).asAndroidBitmap(), null, bounds, paint)
            paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
                intArrayOf(0x2609090d, 0x1709090d, 0x0009090d, 0x0009090d, 0xA309090d.toInt(), 0xff09090d.toInt()),
                floatArrayOf(0f, .075f, .18f, .54f, .82f, 1f), Shader.TileMode.CLAMP)
            drawRect(bounds, paint)
        }
        plate.prepareToDraw()
        plate
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

/** Advance only on an actual draw. A delayed first buffer or a late vsync must not skip the fold. */
internal class PlayerReturnOverlay(
    context: Context, frame: Bitmap?, private val backdrop: Bitmap?, private val onEnd: () -> Unit
) : View(context) {
    // At end of stream a decoder can relinquish its last buffer before PixelCopy.
    // Fold the unlit video plane instead, without another full-size allocation.
    private val frame = frame ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
        eraseColor(android.graphics.Color.BLACK)
    }
    private val mesh = PlayerReturnMesh()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = Rect()
    private var lastDraw = -1L
    private var elapsed = 0L
    private var complete = false

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun isOpaque() = true

    override fun onDraw(canvas: Canvas) {
        val now = drawingTime
        if (lastDraw >= 0) elapsed += (now - lastDraw).coerceIn(0L, 32L)
        lastDraw = now
        val t = (elapsed / 520f).coerceAtMost(1f)
        paint.alpha = 255
        bounds.set(0, 0, width, height)
        if (backdrop == null) {
            // Keep the curve visible even when the credits end on solid black.
            canvas.drawColor(0xff09090d.toInt())
            canvas.drawARGB((4f * t * (1f - t) * 46f).roundToInt(), 164, 164, 202)
        } else canvas.drawBitmap(backdrop, null, bounds, paint)
        if (t < 1f) {
            mesh.update(width.toFloat(), height.toFloat(), t)
            val fade = ((1f - t) / .28f).coerceIn(0f, 1f)
            paint.alpha = (255f * fade * fade * (3f - 2f * fade)).roundToInt()
            canvas.drawBitmapMesh(frame, PlayerReturnMesh.COLUMNS, PlayerReturnMesh.ROWS,
                mesh.vertices, 0, null, 0, paint)
            postInvalidateOnAnimation()
        } else if (!complete) {
            complete = true
            postOnAnimation { onEnd() }
        }
    }
}
