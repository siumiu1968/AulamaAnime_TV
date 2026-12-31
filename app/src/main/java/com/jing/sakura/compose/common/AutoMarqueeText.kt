package com.jing.sakura.compose.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.jing.sakura.home.HERO_TITLE_END_PAUSE_MS
import com.jing.sakura.home.featuredTitleScrollMillis
import kotlinx.coroutines.delay

/** Scrolls only when the single-line title genuinely overflows its bounded area. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalTvMaterial3Api::class)
@Composable
fun AutoMarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color,
    style: TextStyle,
    enabled: Boolean = true,
    velocity: Dp = 24.dp,
    featuredReading: MutableState<Boolean>? = null
) {
    var overflows by remember(text) { mutableStateOf(false) }
    val singlePass = enabled && featuredReading != null
    var viewport by remember { mutableIntStateOf(0) }
    var textWidth by remember(text) { mutableIntStateOf(0) }
    val measured = singlePass && viewport > 0 && (textWidth > 0 || text.isEmpty())
    val distance = if (measured) (textWidth - viewport).coerceAtLeast(0) else 0
    val scrolls = if (singlePass) distance > 2 else enabled && overflows
    var marqueeStarted by remember(text, scrolls) { mutableStateOf(false) }
    val edgeFade = if (style.fontSize.value >= 20f) 20.dp else 14.dp

    // The English featured carousel reads once and rests on the last word. Other
    // titles still use the looping foundation marquee below.
    val density = LocalDensity.current.density
    val offset = if (singlePass) remember(text, distance, density, featuredReading) { Animatable(0f) } else null
    LaunchedEffect(scrolls, offset, measured) {
        marqueeStarted = false
        if (offset != null && featuredReading != null && measured) {
            // A resize cancels the old animation. Only the replacement layout can release the carousel.
            if (scrolls) {
                featuredReading.value = true
                delay(MARQUEE_INITIAL_DELAY_MILLIS)
                offset.animateTo(distance.toFloat(),
                    tween(featuredTitleScrollMillis(textWidth, viewport, density), easing = LinearEasing))
                delay(HERO_TITLE_END_PAUSE_MS)
            }
            featuredReading.value = false
        } else if (scrolls) {
            // Keep the first glyph fully readable until it starts to move.
            delay(MARQUEE_EDGE_FADE_DELAY_MILLIS)
            marqueeStarted = true
        }
    }

    Box(
        modifier = modifier
            .then(if (singlePass) Modifier.onSizeChanged { viewport = it.width } else Modifier)
            .clipToBounds()
            .graphicsLayer {
                compositingStrategy = if (scrolls)
                    CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithContent {
                drawContent()
                if (scrolls && size.width > 0f) {
                    val fadeFraction = (edgeFade.toPx() / size.width).coerceIn(0f, 0.16f)
                    val fadePx = fadeFraction * size.width
                    val leading = when {
                        offset != null -> Color.Black.copy(alpha = (1f - offset.value / fadePx).coerceIn(0f, 1f))
                        shouldDrawMarqueeEdgeFade(scrolls, marqueeStarted) -> Color.Transparent
                        else -> Color.Black
                    }
                    val trailing = if (offset != null) Color.Black.copy(
                        alpha = (1f - (distance - offset.value) / fadePx).coerceIn(0f, 1f)
                    ) else Color.Transparent
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0f to leading,
                                fadeFraction to Color.Black,
                                (1f - fadeFraction) to Color.Black,
                                1f to trailing
                            )
                        ),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
    ) {
        Text(
            text = text,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            style = style,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (offset != null) {
                        Modifier.drawWithContent {
                            translate(left = -offset.value) { this@drawWithContent.drawContent() }
                        }.wrapContentWidth(Alignment.Start, unbounded = true)
                            .onSizeChanged { textWidth = it.width }
                    } else if (scrolls) {
                        Modifier.basicMarquee(
                            iterations = Int.MAX_VALUE,
                            animationMode = MarqueeAnimationMode.Immediately,
                            repeatDelayMillis = 1_000,
                            initialDelayMillis = MARQUEE_INITIAL_DELAY_MILLIS.toInt(),
                            spacing = MarqueeSpacing(48.dp),
                            velocity = velocity
                        )
                    } else {
                        Modifier
                    }
                )
        )
        if (enabled && !singlePass) {
            Text(
                text = text,
                color = Color.Transparent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                onTextLayout = { overflows = it.didOverflowWidth },
                style = style,
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics { }
                    .graphicsLayer { alpha = 0f }
            )
        }
    }
}

private const val MARQUEE_INITIAL_DELAY_MILLIS = 1_500L
private const val MARQUEE_EDGE_FADE_DELAY_MILLIS = MARQUEE_INITIAL_DELAY_MILLIS + 50L
