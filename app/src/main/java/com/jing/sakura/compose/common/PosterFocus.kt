package com.jing.sakura.compose.common

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

// Clip the finished image once. If each layer hits the rounded edge separately,
// bright artwork bleeds through the dark caption gradient at fractional pixels.
internal fun Modifier.posterCorners() = clip(PosterShape).graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}

// Use the same curve for the image and its outline, so they share one moving edge.
internal fun Modifier.selectionRing(tint: State<Color>, shape: RoundedCornerShape, intensity: State<Float>? = null) = drawWithCache {
    val radius = shape.topStart.toPx(size, this)
    val poster = shape == PosterShape
    // Invalidate the brush, not the poster composition, while its artwork colour settles.
    val brush = if (poster) artworkRim(tint.value, size) else SolidColor(tint.value)
    val line = if (poster) 2.7.dp.toPx() else 2.5.dp.toPx()
    // Straddle the clipped edge by at least one physical pixel to hide the antialias seam.
    val overlap = .62.dp.toPx().coerceAtLeast(1f)
    fun DrawScope.outline(width: Float, alpha: Float) {
        val offset = width / 2f - overlap
        drawRoundRect(brush, Offset(-offset, -offset),
            Size(size.width + 2f * offset, size.height + 2f * offset),
            CornerRadius(radius + offset), alpha = alpha * (intensity?.value ?: 1f), style = Stroke(width))
    }
    onDrawWithContent {
        drawContent()
        if (poster) outline(line + 3.dp.toPx(), .085f)
        outline(line + 1.35.dp.toPx(), .17f)
        outline(line, 1f)
    }
}

private fun artworkRim(accent: Color, size: Size): Brush {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(accent.toArgb(), hsv)
    fun tone(hue: Float, saturation: Float, value: Float) = Color.hsv(
        (hsv[0] + hue + 360f) % 360f,
        (hsv[1].coerceAtLeast(.42f) * saturation).coerceAtMost(.92f),
        value
    )
    // A soft highlight at the top left, the artwork colour across the middle,
    // and a neighbouring hue at the opposite corner. No continuous animation.
    return Brush.linearGradient(
        0f to tone(18f, .53f, 1f),
        .38f to accent,
        .72f to tone(-16f, 1.25f, .96f),
        1f to tone(-37f, .88f, 1f),
        start = Offset.Zero, end = Offset(size.width, size.height)
    )
}
