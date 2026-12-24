package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jing.sakura.home.SupportAudience
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

internal val Gold = Color(0xffffd362)

@Composable
internal fun StarFromSettings(close: () -> Unit, hide: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink)) {
        WelcomeAurora(showStars = true)
        FitWelcomeType(1.3f) { StarSupportScreen(null, close, hide) }
    }
}

@Composable
internal fun StarSupportScreen(audience: SupportAudience?, onDismiss: () -> Unit, hideEntry: (() -> Unit)? = null) {
    val primary = remember { FocusRequester() }
    val label = when (audience) {
        SupportAudience.NewInstall -> words("下一步", en = "Next")
        SupportAudience.Upgrade -> words("我知道了", en = "Got it")
        null -> words("返回設定", cn = "返回设置", en = "Back to settings")
    }
    Row(
        Modifier.fillMaxSize().padding(start = 62.dp, end = 80.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Logo(121)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Heading("GitHub", 39)
                Spacer(Modifier.width(9.dp))
                Icon(Icons.Rounded.Star, null, Modifier.size(42.dp), tint = Gold)
                Heading("Star", 40, color = Gold)
            }
            Spacer(Modifier.height(18.dp))
            FitWelcomeType(1.19f) {
                NoteLine(words("開發這系列 App，光是 AI 訂閱費",
                    "整呢系列 App，淨係交 AI 訂閱費，", "开发这系列应用，光是 AI 订阅费", en = "The AI tools I use to build this app"))
                NoteLine(words("就快讓我的錢包見底了！", "我個銀包都就嚟見底喇！", "就快把我的钱包掏空了！", en = "are hard on my wallet!"))
            }
            Spacer(Modifier.height(20.dp))
            Heading(words("喜歡 Aulama Anime TV？", "鍾意 Aulama Anime TV？",
                "喜欢 Aulama Anime TV？", en = "Enjoying Aulama Anime TV?"), 22)
            Heading(words("請掃碼加星，支持我繼續開發。",
                "掃個碼畀粒星，支持我繼續開發。", "请扫码加星，支持我继续开发。", en = "Scan to star us on GitHub."), 20)
            Spacer(Modifier.height(31.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Action(label, Modifier.focusRequester(primary).widthIn(min = 149.dp),
                    if (hideEntry == null) Icons.AutoMirrored.Rounded.ArrowForward else Icons.AutoMirrored.Rounded.ArrowBack,
                    onClick = onDismiss)
                val secondary = if (hideEntry == null) words("狠心拒絕", cn = "狠心拒绝", en = "No thanks")
                    else words("不再顯示", "唔再顯示", "不再显示", en = "Don’t show again")
                Action(secondary, Modifier.widthIn(min = 123.dp), onClick = hideEntry ?: onDismiss)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            StarCode()
            Spacer(Modifier.height(14.dp))
            FitWelcomeType(1.13f) {
                Caption("siumiu1968 / AulamaAnime_TV", size = 15, color = Color(0xffdddff6))
            }
        }
    }
    TakeFocus(primary)
}

@Composable
private fun NoteLine(text: String) {
    Text(text, color = Color(0xffd3d5e8), fontWeight = FontWeight.Black, fontSize = 18.sp,
        lineHeight = 29.sp, maxLines = 1, softWrap = false)
}

private data class Star(val center: Offset, val radius: Float, val phase: Float)

@Composable
internal fun StarSky(twinCodes: Boolean = false, cycle: () -> Float) {
    Box(Modifier.fillMaxSize().drawWithCache {
        val rng = Random(340)
        val unit = size.width / 960f
        val center = Offset(size.width * .79f, size.height * .48f)
        val nebula = Brush.radialGradient(
            listOf(Color(0xff393480), Color(0x96261a5b), Color.Transparent), center, 465f * unit
        )
        val leftGlow = if (twinCodes) Brush.radialGradient(
            listOf(Color(0xbb174878), Color(0x60183762), Color.Transparent),
            Offset(size.width * .20f, size.height * .44f), 340f * unit) else null
        // Keep the reading column clear and the QR quiet zone completely opaque.
        val dust = List(165) {
            Star(Offset(rng.nextFloat() * size.width, rng.nextFloat() * size.height),
                (.35f + rng.nextFloat() * .8f) * unit, rng.nextFloat() * 6.28f)
        }.filterNot {
            if (twinCodes) it.center.x in (175f * unit)..(785f * unit)
            else it.center.x in (55f * unit)..(557f * unit) && it.center.y in (77f * unit)..(470f * unit)
        }
        val stars = if (twinCodes) listOf(
            Star(Offset(.108f * size.width, .23f * size.height), 13f * unit, .4f),
            Star(Offset(.046f * size.width, .61f * size.height), 7f * unit, 2.1f),
            Star(Offset(.161f * size.width, .82f * size.height), 9f * unit, 5f),
            Star(Offset(.864f * size.width, .115f * size.height), 8f * unit, 2.7f),
            Star(Offset(.942f * size.width, .428f * size.height), 15f * unit, 1f),
            Star(Offset(.874f * size.width, .76f * size.height), 8f * unit, 4f)
        ) else listOf(
            Star(Offset(.606f * size.width, .166f * size.height), 14f * unit, .8f),
            Star(Offset(.893f * size.width, .104f * size.height), 8f * unit, 2.8f),
            Star(Offset(.943f * size.width, .371f * size.height), 17f * unit, 2f),
            Star(Offset(.586f * size.width, .768f * size.height), 8f * unit, 1.3f),
            Star(Offset(.917f * size.width, .859f * size.height), 11f * unit, 3.5f)
        )
        val star = Path().apply {
            for (i in 0 until 10) {
                val angle = Math.PI * (i / 5.0 - .5)
                val r = if (i % 2 == 0) 1f else .5f
                val x = cos(angle).toFloat() * r
                val y = sin(angle).toFloat() * r
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        onDrawBehind {
            val t = cycle() * (2 * Math.PI).toFloat()
            drawRect(nebula)
            if (leftGlow != null) drawRect(leftGlow)
            for (point in dust) {
                drawCircle(Color.White, point.radius, point.center, alpha = .4f + .25f * sin(point.phase + t))
            }
            for (point in stars) {
                val pulse = sin(t + point.phase)
                val scale = point.radius * (1f + .09f * pulse)
                withTransform({
                    translate(point.center.x, point.center.y + 3f * unit * pulse)
                    rotate(22f * cos(point.phase) + pulse * 6f, Offset.Zero)
                    scale(scale, scale, Offset.Zero)
                }) { drawPath(star, Gold, alpha = .84f + .15f * pulse) }
            }
        }
    })
}
