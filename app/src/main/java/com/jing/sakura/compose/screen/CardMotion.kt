package com.jing.sakura.compose.screen

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/** Window pixels also work across a Compose Dialog or a native player control. */
internal class CardOrigin {
    var bounds: Rect? = null
    private var clickedAt = 0L
    fun activate(rect: Rect?) {
        bounds = rect
        clickedAt = SystemClock.uptimeMillis()
    }
    fun take(): Rect? {
        val from = bounds
        bounds = null
        return from?.takeIf { !it.isEmpty && SystemClock.uptimeMillis() - clickedAt < 700 }
    }
}

internal val LocalCardOrigin = staticCompositionLocalOf<CardOrigin?> { null }

@Composable
internal fun Modifier.cardOpening(): Modifier {
    val duration = motion(270)
    if (duration == 0) return this
    val origin = LocalCardOrigin.current
    val from = remember { origin?.take() }
    val target = remember { CardOrigin() }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(duration, easing = FastOutSlowInEasing)) }
    return onGloballyPositioned { target.bounds = it.boundsInWindow() }.graphicsLayer {
        val t = reveal.value
        val dest = target.bounds
        alpha = (t * 2.2f).coerceAtMost(1f)
        if (from == null || dest == null || dest.isEmpty) {
            scaleX = .9f + .1f * t
            scaleY = scaleX
        } else {
            translationX = (from.center.x - dest.center.x) * (1f - t)
            translationY = (from.center.y - dest.center.y) * (1f - t)
            scaleX = t + (1f - t) * (from.width / dest.width).coerceIn(.04f, 1f)
            scaleY = t + (1f - t) * (from.height / dest.height).coerceIn(.04f, 1f)
        }
    }
}
