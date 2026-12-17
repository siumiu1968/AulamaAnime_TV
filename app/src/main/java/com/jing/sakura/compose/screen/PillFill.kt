package com.jing.sakura.compose.screen

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

/** Keep the leading edge round at every level, including fills narrower than the pill height. */
internal fun Modifier.pillFill(gradient: Brush, focused: Boolean = true, fraction: () -> Float): Modifier =
    clip(CircleShape).drawWithCache {
        val radius = CornerRadius(size.height / 2f)
        val width = 16.dp.toPx()
        val glint = Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent), endX = width)
        onDrawBehind {
            drawRect(if (focused) Color.White else Color(0x99303044))
            val edge = size.width * fraction().coerceIn(0f, 1f)
            if (edge <= 0f) return@onDrawBehind
            val left = minOf(0f, edge - size.height)
            val fill = Size(edge - left, size.height)
            drawRoundRect(gradient, Offset(left, 0f), fill, radius, alpha = if (focused) 1f else .28f)
            if (focused && edge < size.width) {
                val x = edge - width * .7f
                translate(left = x) {
                    drawRoundRect(glint, Offset(left - x, 0f), fill, radius,
                        alpha = .32f * ((size.width - edge) / width).coerceAtMost(1f))
                }
            }
        }
    }
