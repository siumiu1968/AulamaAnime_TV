package com.jing.sakura.compose.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Keep the destination heading in place. A cache hit never needs a splash screen. */
@Composable
internal fun CatalogWaiting(title: String? = null) {
    val fade = motion(160)
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(250)
        waiting = true
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
        if (title != null) Box(Modifier.height(80.dp).padding(start = Margin), contentAlignment = Alignment.CenterStart) {
            PageTitle(title)
        }
        AnimatedVisibility(waiting, Modifier.align(Alignment.Center), enter = fadeIn(tween(fade))) {
            LoadingLight(Modifier.size(110.dp, 48.dp))
        }
    }
}

private val RevealCurve = CubicBezierEasing(.2f, .6f, .35f, 1f)

/** Match the web catalogue. One clock per visible batch, independent of image fetches. */
internal class PosterEntrance(visibleCount: Int) {
    private val step = minOf(32f, 120f / (visibleCount - 1).coerceAtLeast(1))
    private val elapsed = Animatable(0f)

    private var finished by mutableStateOf(false)

    suspend fun play() {
        // Let the page start fading in before the first cover moves.
        elapsed.animateTo(440f, tween(440, delayMillis = 80, easing = LinearEasing))
    }

    fun finish() { finished = true }

    fun progress(index: Int): Float {
        if (finished) return 1f
        val delay = (index * step).coerceIn(0f, 120f)
        return RevealCurve.transform(((elapsed.value - delay) / 320f).coerceIn(0f, 1f))
    }
}

@Composable
internal fun rememberPosterEntrance(count: Int, visible: Boolean = true): PosterEntrance? {
    var shown by rememberSaveable { mutableStateOf(false) }
    if (shown || motion() == 0) return null
    val entrance = remember { PosterEntrance(count) }
    LaunchedEffect(entrance, visible) {
        if (visible) {
            try {
                entrance.play()
            } finally {
                shown = true
            }
        }
    }
    return entrance
}

internal fun Modifier.enterPoster(entrance: PosterEntrance?, index: Int): Modifier =
    if (entrance == null) this else graphicsLayer {
        val progress = entrance.progress(index)
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = progress
        translationY = (1f - progress) * 16.dp.toPx()
    }
