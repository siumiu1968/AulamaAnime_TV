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
import androidx.compose.ui.unit.Dp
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

/** One clock per batch. The next grid row follows the first without shortening its steps. */
internal class PosterEntrance(
    visibleCount: Int, private val columns: Int = visibleCount.coerceAtLeast(1),
    private val previousSlots: List<Int> = emptyList(),
    private val delayMs: Int = 64, private val stepMs: Int = 82, private val duration: Int = 400,
    private val arrivalDelayMs: Int = 0
) {
    private val last = (visibleCount - 1).coerceAtLeast(0)
    private fun start(index: Int) = index % columns * stepMs + index / columns * 140
    private val elapsed = Animatable(0f)

    var finished by mutableStateOf(false)
        private set

    suspend fun play() {
        // Let the page start fading in before the first cover moves.
        val total = duration + arrivalDelayMs + maxOf(start(last), start(minOf(last, columns - 1)))
        elapsed.animateTo(total.toFloat(), tween(total, delayMillis = delayMs, easing = LinearEasing))
    }

    fun finish() { finished = true }

    fun previousSlot(index: Int) = previousSlots.getOrNull(index) ?: -1
    val reflow get() = arrivalDelayMs > 0

    fun progress(index: Int, arriving: Boolean = false): Float {
        if (finished) return 1f
        val delay = start(index.coerceIn(0, last)) + if (arriving) arrivalDelayMs else 0
        return RevealCurve.transform(((elapsed.value - delay) / duration).coerceIn(0f, 1f))
    }
}

@Composable
internal fun rememberPosterEntrance(
    count: Int, visible: Boolean = true, columns: Int = count.coerceAtLeast(1), previousSlots: List<Int> = emptyList()
): PosterEntrance? {
    var shown by rememberSaveable { mutableStateOf(false) }
    val reduced = motion() == 0
    val entrance = remember { PosterEntrance(count, columns, previousSlots) }
    val active = !shown && !reduced && !entrance.finished
    LaunchedEffect(entrance, visible, active) {
        if (active && visible) {
            try {
                entrance.play()
            } finally {
                shown = true
            }
        }
    }
    return if (active) entrance else null
}

internal fun Modifier.enterPoster(entrance: PosterEntrance?, index: Int, stride: Dp = 0.dp): Modifier =
    if (entrance == null) this else graphicsLayer {
        val previous = entrance.previousSlot(index)
        if (previous >= 0) {
            // Existing covers move together, leaving space for arrivals without blinking.
            translationX = (previous - index) * stride.toPx() * (1f - entrance.progress(0))
        } else {
            val progress = entrance.progress(index, arriving = true)
            if (!entrance.reflow) compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = progress
            translationY = (1f - progress) * 16.dp.toPx()
        }
    }
