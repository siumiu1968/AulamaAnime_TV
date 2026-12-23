package com.jing.sakura.compose.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.jing.sakura.TvOptions

@Composable
internal fun MacPreview() {
    // Illustrate a transfer without discovering devices or starting a playback session.
    val animate = motion() > 0 && !TvOptions.constrained
    val time = if (animate) sceneClock(interactive(), 1880) else { { 1880f } }
    val bezel = Brush.verticalGradient(listOf(Color(0xffc1c7df), Color(0xff555976)))
    val screen = Brush.linearGradient(listOf(Color(0xff101428), Color(0xff242047)))
    Row(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(116.dp).offset(y = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(100.dp, 66.dp).background(bezel, RoundedCornerShape(6.dp))
                .padding(2.dp).background(screen, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center) { Logo(73) }
            Box(Modifier.fillMaxWidth().height(5.dp).background(bezel,
                RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)))
        }
        Canvas(Modifier.weight(1f).height(20.dp).padding(horizontal = 4.dp)) {
            val t = time()
            val line = Brush.horizontalGradient(listOf(Color(0xff72faff), Color(0xffffc6fa)))
            drawLine(Color(0xff282341), Offset(0f, center.y), Offset(size.width, center.y),
                6.dp.toPx(), StrokeCap.Round)
            drawLine(line, Offset(0f, center.y), Offset(size.width * smooth(t, 300, 700), center.y),
                2.dp.toPx(), StrokeCap.Round)
            repeat(3) { i ->
                val p = progress(t, 300 + i * 440, 700)
                if (p > 0f && p < 1f) drawCircle(Color.White, 3.dp.toPx(), Offset(size.width * p, center.y))
            }
        }
        Column(Modifier.width(147.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().aspectRatio(16f / 9).background(bezel, RoundedCornerShape(5.dp))
                .padding(2.dp).background(screen, RoundedCornerShape(3.dp)),
                horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.revealSignal(time, 960)) { PictureBadge() }
                Box(Modifier.revealSignal(time, 1400)) { HdrBadge() }
            }
            Box(Modifier.size(10.dp, 7.dp).background(Color(0xff555976)))
            Box(Modifier.size(56.dp, 3.dp).background(bezel, RoundedCornerShape(2.dp)))
        }
    }
}

private fun Modifier.revealSignal(time: () -> Float, start: Int) = graphicsLayer {
    val p = smooth(time(), start, 380)
    alpha = p
    scaleX = .75f + .6f * p
    scaleY = scaleX
    translationY = (1f - p) * 8.dp.toPx()
}
