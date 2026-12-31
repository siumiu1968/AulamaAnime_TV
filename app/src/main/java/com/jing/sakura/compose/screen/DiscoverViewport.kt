@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.jing.sakura.compose.screen

import android.os.Build
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jing.sakura.TvOptions
import kotlin.math.abs
import kotlin.math.ceil

internal val DiscoverHeaderHeight = 80.dp
internal const val CatalogColumns = 5

internal class DiscoverFilter {
    val button = FocusRequester()
    val firstRow = List(CatalogColumns) { FocusRequester() }
    var column = CatalogColumns - 1
    var bounds by mutableStateOf(Rect.Zero)
    var gridOrigin by mutableStateOf(Offset.Zero)
}

@Composable
internal fun rememberDiscoverScroll(): BringIntoViewSpec {
    val header = with(LocalDensity.current) { DiscoverHeaderHeight.toPx() }
    val reduced = motion() == 0
    return remember(header, reduced) {
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> =
                if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 450f)

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                // Ignore the final fractional pixel once a row has settled.
                val delta = offset - (header + containerSize - size) / 2f
                return if (abs(delta) <= 1.5f) 0f else delta
            }
        }
    }
}

// Record one display list. Only a shallow, downsampled strip is rendered offscreen.
// On older boxes bilinear downsampling still softens the cover without a GPU blur.
private class HeaderBand(
    cache: CacheDrawScope, edge: Float, blurRadius: Dp, fallbackStep: Float, strength: Float = 1f
) {
    private val source = cache.obtainGraphicsLayer()
    private val band = cache.obtainGraphicsLayer()
    private val blur = Build.VERSION.SDK_INT >= 31 && !TvOptions.constrained
    private val step = if (blur) 4f else fallbackStep
    private val bandSize = with(cache) {
        IntSize(ceil(size.width / step).toInt(), ceil((edge + 16.dp.toPx()) / step).toInt())
    }
    private val softness = Brush.verticalGradient(0f to Color.White, .44f to Color.White,
        .73f to Color.White.copy(.76f), 1f to Color.Transparent, endY = edge / step)

    init {
        band.compositingStrategy = CompositingStrategy.Offscreen
        band.alpha = strength
        if (blur) {
            val radius = with(cache) { blurRadius.toPx() } / step
            band.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
        }
    }

    fun draw(scope: ContentDrawScope) = with(scope) {
        source.record { scope.drawContent() }
        drawLayer(source)
        band.record(size = bandSize) {
            scale(1f / step, Offset.Zero) { drawLayer(source) }
            drawRect(softness, blendMode = BlendMode.DstIn)
        }
        drawBand(scope)
    }

    fun drawBand(scope: DrawScope) = scope.scale(step, Offset.Zero) { drawLayer(band) }
}

internal fun Modifier.softHeaderFade(height: Dp) = drawWithCache {
    val band = HeaderBand(this, height.toPx(), 3.dp, fallbackStep = 5f, strength = .58f)
    onDrawWithContent { band.draw(this) }
}

internal fun Modifier.discoverHeaderFade(state: LazyGridState, filter: DiscoverFilter?) = onGloballyPositioned {
    filter?.gridOrigin = it.positionInRoot()
}.drawWithCache {
    val edge = DiscoverHeaderHeight.toPx() + 10.dp.toPx()
    val band = HeaderBand(this, edge, 9.dp, fallbackStep = 9f)
    val shade = Brush.verticalGradient(0f to Ink.copy(.88f), .45f to Ink.copy(.68f),
        .72f to Ink.copy(.34f), 1f to Color.Transparent, endY = edge)
    val lens = filter?.let { it.bounds.translate(-it.gridOrigin) } ?: Rect.Zero
    val path = Path().apply { addRoundRect(RoundRect(lens, CornerRadius(lens.height / 2))) }
    val glint = Brush.verticalGradient(0f to Color.White.copy(.23f), .3f to Color.White.copy(.02f),
        .82f to Color.Transparent, 1f to Color.White.copy(.14f), startY = lens.top, endY = lens.bottom)
    val stroke = Stroke(.65.dp.toPx().coerceAtLeast(1f))
    onDrawWithContent {
        if (!state.canScrollBackward) {
            drawContent()
        } else {
            band.draw(this)
            // Reuse the blurred strip. A slight optical magnification inside the capsule
            // bends its background without tinting the artwork or blurring the label.
            if (!lens.isEmpty) clipPath(path) {
                scale(1.065f, 1.12f, lens.center) {
                    band.drawBand(this)
                }
            }
            drawRect(shade, size = Size(size.width, edge))
        }
        if (!lens.isEmpty) drawPath(path, glint, style = stroke)
    }
}
