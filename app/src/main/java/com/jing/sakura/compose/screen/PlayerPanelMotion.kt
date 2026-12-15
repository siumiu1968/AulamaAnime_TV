package com.jing.sakura.compose.screen

import android.graphics.Matrix
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.jing.sakura.TvOptions
import kotlin.math.round

/**
 * The edge nearest the transport reaches the button first. Project successive bands
 * of one recorded panel onto a taper, sharing vertices to avoid gaps. Never read the
 * video surface or copy pixels back to the CPU.
 */
@Composable
internal fun Modifier.playerPanelMotion(closing: Boolean, finished: () -> Unit): Modifier {
    val duration = motion(if (closing) 300 else 270)
    val origin = LocalCardOrigin.current
    val button = remember { origin?.take() }
    val panel = remember { CardOrigin() }
    val reveal = remember { Animatable(if (duration > 0) 0f else 1f) }
    val onFinished by rememberUpdatedState(finished)
    LaunchedEffect(closing) {
        val target = if (closing) 0f else 1f
        if (duration > 0) reveal.animateTo(target, tween(duration, easing = FastOutSlowInEasing))
        if (closing) onFinished()
    }
    if (duration == 0) return this
    val bands = if (TvOptions.constrained) 8 else 16
    return onGloballyPositioned { panel.bounds = it.boundsInWindow() }.drawWithCache {
        val layer = obtainGraphicsLayer()
        layer.compositingStrategy = CompositingStrategy.Offscreen
        val projection = Matrix()
        val src = FloatArray(8)
        val dst = FloatArray(8)
        val width = size.width
        val height = size.height
        onDrawWithContent {
            val open = reveal.value
            if (open >= 1f) {
                drawContent()
                return@onDrawWithContent
            }
            if (open <= 0f || width < 1f || height < 1f) return@onDrawWithContent
            val panelBounds = panel.bounds
            val target = if (button == null || panelBounds == null || panelBounds.isEmpty) {
                Rect(width * .3f, height * .75f, width * .7f, height * .95f)
            } else button.translate(-panelBounds.topLeft)
            layer.record { this@onDrawWithContent.drawContent() }
            layer.alpha = (open * 3.5f).coerceAtMost(1f)
            val folded = 1f - open
            val top = target.top * ((folded - .24f) / .76f).coerceAtLeast(0f)
            val bottom = height + (target.bottom - height) * (folded / .76f).coerceAtMost(1f)
            val canvas = drawContext.canvas.nativeCanvas
            for (i in 0..bands) {
                val v = i.toFloat() / bands
                val y = round(top + (bottom - top) * v)
                val t = ((folded - .38f * (1f - v)) / .62f).coerceIn(0f, 1f)
                val bend = t * t * (3f - 2f * t)
                val left = target.left * bend
                val right = width + (target.right - width) * bend
                if (i != 0 && y > dst[1]) {
                    src[4] = width
                    src[5] = height * v
                    src[7] = src[5]
                    dst[4] = right
                    dst[5] = y
                    dst[6] = left
                    dst[7] = y
                    if (projection.setPolyToPoly(src, 0, dst, 0, 4)) {
                        canvas.save()
                        canvas.clipRect(minOf(dst[0], left), dst[1], maxOf(dst[2], right), y)
                        canvas.concat(projection)
                        drawLayer(layer)
                        canvas.restore()
                    }
                }
                src[1] = height * v
                src[2] = width
                src[3] = src[1]
                dst[0] = left
                dst[1] = y
                dst[2] = right
                dst[3] = y
            }
        }
    }
}
