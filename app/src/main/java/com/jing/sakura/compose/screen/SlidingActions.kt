package com.jing.sakura.compose.screen

import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import com.jing.sakura.TvAudio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.toSize

internal class PillSlot {
    var bounds by mutableStateOf(Rect.Zero)
}

internal class PillTrack(val large: Boolean) {
    var active by mutableStateOf<PillSlot?>(null)

    fun focus(slot: PillSlot, focused: Boolean) {
        if (focused) {
            if (active != null && active !== slot) TvAudio.tick()
            active = slot
        } else if (active === slot) active = null
    }
}

internal val LocalPillTrack = staticCompositionLocalOf<PillTrack?> { null }

@Composable
internal fun Modifier.trackPill(track: PillTrack?, changed: (Boolean) -> Unit): Modifier {
    if (track == null) return onFocusChanged { changed(it.isFocused) }
    val slot = remember(track) { PillSlot() }
    DisposableEffect(slot) { onDispose { track.focus(slot, false) } }
    return onGloballyPositioned { slot.bounds = Rect(it.positionInParent(), it.size.toSize()) }
        .onFocusChanged {
            track.focus(slot, it.isFocused)
            changed(it.isFocused)
        }
}

private val NavigationColors = listOf(Color(0xffbd205e), Color(0xff942375))

/** One interrupted spring follows the focused control, including changes of width and direction. */
@Composable
internal fun SlidingActions(large: Boolean = false, branded: Boolean = false, content: @Composable (Modifier) -> Unit) {
    val track = remember(large) { PillTrack(large) }
    val slot = track.active
    val target = slot?.bounds?.takeUnless { it.isEmpty }
    val reduced = motion() == 0
    // Start at the focused button on entry. Only slide between buttons in this strip.
    val rect = if (target == null) null else animateRectAsState(
        targetValue = target,
        animationSpec = if (reduced) snap() else spring(dampingRatio = 1f, stiffness = if (branded) 1350f else 850f),
        label = "focus pill"
    )
    val indicator = if (rect == null) Modifier else if (branded) Modifier.drawBehind {
        val r = rect.value
        // The label is already animating its own width. A second spring would trail the text.
        val width = maxOf(r.width, slot?.bounds?.width ?: r.width)
        drawRoundRect(Brush.horizontalGradient(NavigationColors, r.left, r.left + width),
            r.topLeft, r.size.copy(width = width), CornerRadius(r.height / 2))
    } else Modifier.graphicsLayer {
        // Isolate just the active strip. Text changes colour exactly where the pill passes over it.
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        val r = rect.value
        val radius = CornerRadius(r.height / 2)
        drawRoundRect(Ink, r.topLeft, r.size, radius, blendMode = BlendMode.SrcAtop)
        drawRoundRect(Color.White, r.topLeft, r.size, radius, blendMode = BlendMode.DstOver)
    }
    CompositionLocalProvider(LocalPillTrack provides track) { content(indicator) }
}

@Composable
internal fun SlidingRow(
    modifier: Modifier = Modifier, large: Boolean = false, branded: Boolean = false,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit
) {
    SlidingActions(large, branded) { indicator ->
        Row(modifier.then(indicator), horizontalArrangement, verticalAlignment, content)
    }
}
