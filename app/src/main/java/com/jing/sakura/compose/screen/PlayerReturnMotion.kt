package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas

/** The bottom edge pinches first. The top follows it into the centre of the lower edge. */
internal class PlayerReturnMesh {
    val vertices = FloatArray((ROWS + 1) * 4)
    private fun ease(t: Float): Float {
        val u = t.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    fun update(width: Float, height: Float, progress: Float) {
        val top = ease((progress - .16f) / .84f)
        for (row in 0..ROWS) {
            val v = row.toFloat() / ROWS
            val y = top + (1f - top) * v
            val pinch = ease((progress - (1f - v) * .38f) / .62f)
            val inset = width * .5f * pinch
            val i = 4 * row
            vertices[i] = inset
            vertices[i + 1] = height * y
            vertices[i + 2] = width - inset
            vertices[i + 3] = height * y
        }
    }

    companion object { const val ROWS = 48 }
}

@Composable
internal fun PlayerReturnOverlay(frame: Bitmap, modifier: Modifier, onEnd: () -> Unit) {
    val mesh = remember { PlayerReturnMesh() }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val phase = remember(frame) { Animatable(0f) }
    val duration = motion(440)
    LaunchedEffect(phase, duration) {
        phase.animateTo(1f, tween(duration, easing = LinearEasing))
        onEnd()
    }
    Canvas(modifier) {
        val t = phase.value
        mesh.update(size.width, size.height, t)
        paint.alpha = (255f * ((1f - t) / .20f).coerceIn(0f, 1f)).toInt()
        drawContext.canvas.nativeCanvas.drawBitmapMesh(frame, 1, PlayerReturnMesh.ROWS,
            mesh.vertices, 0, null, 0, paint)
    }
}
