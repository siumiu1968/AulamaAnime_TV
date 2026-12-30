package com.jing.sakura.compose.screen

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.player.DANMAKU_SCROLL_MS
import com.jing.sakura.player.DanmakuPainter

private val SampleColors = intArrayOf(0xffffff, 0x78dfff, 0xff9bc8, 0xffdf88)

@Composable
internal fun DanmakuPreview(panelWidth: Dp, dimBackground: Boolean = false) {
    if (!TvOptions.commentsFor(LocalTvLanguage.current == TvLanguage.English)) return
    val label = words("彈幕預覽", cn = "弹幕预览", en = "Comment preview")
    val font = if (LocalTvLanguage.current == TvLanguage.Simplified) R.font.resource_han_rounded_cn_heavy
        else R.font.resource_han_rounded_hk_heavy
    val context = LocalContext.current
    val painter = remember(context, font) {
        DanmakuPainter().apply { paint.typeface = ResourcesCompat.getFont(context, font) }
    }
    val lanes = TvOptions.lanes
    val samples = remember(label, lanes) { Array(lanes) { "$label ${it + 1}" } }
    val inset = panelWidth + 16.dp
    // Independent of playback, so the preview also works with a paused episode.
    val duration = motion(DANMAKU_SCROLL_MS * 3 / 4)
    val progress = if (duration == 0) null else rememberInfiniteTransition(label = "Danmaku").animateFloat(
        0f, 1f, infiniteRepeatable(tween(duration, easing = LinearEasing)), label = "Scroll"
    )
    Spacer(Modifier.fillMaxSize()
        .then(if (dimBackground) Modifier.background(Color.Black.copy(.55f)) else Modifier)
        .padding(end = inset).clipToBounds().semantics { contentDescription = label }
        .drawWithCache {
            // Clip to the free space, but keep the full playback scale and speed.
            val width = size.width + inset.roundToPx()
            painter.configure(width, size.height)
            val cycle = (width * .75f).coerceAtLeast(1f)
            val textWidth = samples.maxOf { painter.paint.measureText(it) }
            val copies = (cycle / (textWidth + painter.paint.textSize * 1.5f)).toInt().coerceIn(1, 4)
            val pitch = cycle / copies
            onDrawBehind {
                val phase = progress?.value ?: 0f
                val canvas = drawContext.canvas.nativeCanvas
                for (lane in samples.indices) {
                    val offset = (.44f + lane * .37f - phase * copies) % 1f
                    var x = (offset - 1f) * pitch
                    while (x < size.width) {
                        if (x + textWidth > 0f) {
                            painter.draw(canvas, samples[lane], x, lane, SampleColors[lane % SampleColors.size])
                        }
                        x += pitch
                    }
                }
            }
        })
}
