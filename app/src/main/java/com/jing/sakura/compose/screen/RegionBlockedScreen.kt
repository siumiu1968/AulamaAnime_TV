@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.jing.sakura.compose.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.auth.RegionAccessProbeResult
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.TvDialog

internal data class RegionBlockCopy(
    val eyebrow: String,
    val title: String,
    val message: String,
    val connectionTip: String,
    val retry: String
)

internal fun regionBlockCopy(countryCode: String, language: TvLanguage): RegionBlockCopy {
    val connectionTip = when (language) {
        TvLanguage.English -> "If you use a VPN or proxy, check its location.\nThen try connecting again."
        TvLanguage.Cantonese -> "如果你用緊 VPN 或代理伺服器，\n可以暫停連線，或者轉用其他地區嘅節點再試。"
        TvLanguage.Traditional -> "若您正在使用 VPN 或代理伺服器，\n請先停用，或改用其他地區的節點後再試。"
        TvLanguage.Simplified -> "如果您正在使用 VPN 或代理服务器，\n请先停用，或改用其他地区的节点后再试。"
    }
    if (language == TvLanguage.English) return RegionBlockCopy(
        eyebrow = "Error 403",
        title = "Unavailable in your region",
        message = "Aulama Anime is not available in your current location.",
        connectionTip = connectionTip,
        retry = "Try again"
    )
    return if (countryCode.equals("JP", ignoreCase = true)) {
        RegionBlockCopy(
            eyebrow = "接続制限 403",
            title = "この地域では\nご利用いただけません",
            message = "現在の接続地域ではサービスをご利用いただけません。\n接続先を変更して、もう一度お試しください。",
            connectionTip = connectionTip,
            retry = "再試行"
        )
    } else {
        RegionBlockCopy(
            eyebrow = "CONNECTION RESTRICTION 403",
            title = "This service is unavailable\nin your region",
            message = "Aulama Anime is unavailable from your current connection.\nChange your connection and try again.",
            connectionTip = connectionTip,
            retry = when (language) {
                TvLanguage.Simplified -> "重新尝试"
                else -> "重新嘗試"
            }
        )
    }
}

@Composable
fun RegionBlockedScreen(
    countryCode: String,
    retrying: Boolean,
    onRetry: () -> Unit,
    onExit: () -> Unit,
    canSkip: Boolean = false,
    onSkip: () -> Unit = {},
    skipping: Boolean = false,
    result: RegionAccessProbeResult? = null
) {
    val focus = remember { FocusRequester() }
    val other = remember { FocusRequester() }
    val copy = regionBlockCopy(countryCode, LocalTvLanguage.current)
    FitWelcomeType(1.12f) {
        TvDialog(onExit, dismissOnClickOutside = false) {
            Box(Modifier.fillMaxSize().background(Ink)) {
                AsyncImage(R.drawable.tv_rain_window, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                    0f to Color(0xc4061020), .35f to Color(0xb3081426),
                    .50f to Color(0x78091425), .68f to Color.Transparent
                )))
                val idle = SetupFilm.RubEyes
                SceneFilm(idle, R.raw.tv_rub_rest, time = { idle.durationMs.toFloat() },
                    height = .88f, top = .045f, moving = interactive() && motion() > 0,
                    idle = idle, centre = { 739f })
                Column(Modifier.align(Alignment.CenterStart).padding(start = 72.dp).width(508.dp)) {
                    Logo(121)
                    Spacer(Modifier.height(22.dp))
                    Text(copy.eyebrow, color = Color(0xff83e9ff), fontWeight = FontWeight.Bold,
                        fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 1.sp)
                    Spacer(Modifier.height(6.dp))
                    // Keep the Japanese notice intact even if the app uses simplified Chinese.
                    Text(copy.title, color = Color.White, fontSize = 34.sp, lineHeight = 41.sp,
                        fontWeight = FontWeight.Black)
                    Spacer(Modifier.height(10.dp))
                    Text(copy.message, color = Color(0xffd3d5e3), fontSize = 15.sp, lineHeight = 23.sp)
                    Spacer(Modifier.height(19.dp))
                    Text(words("連線提示", cn = "连接提示", en = "Connection notice"), color = Color(0xffc1b2ff),
                        fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 21.sp)
                    Text(copy.connectionTip, color = Color(0xfff1effa), fontSize = 16.sp, lineHeight = 24.sp)
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        val spin = remember { Animatable(0f) }
                        val animate = motion() > 0
                        LaunchedEffect(retrying, animate) {
                            spin.snapTo(0f)
                            if (retrying && animate) spin.animateTo(360f,
                                infiniteRepeatable(tween(870, easing = LinearEasing)))
                        }
                        val rotating = Modifier.graphicsLayer { rotationZ = spin.value }
                        Action(if (retrying && !skipping) "…" else copy.retry,
                            Modifier.width(153.dp).focusRequester(focus).focusProperties {
                                up = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                down = if (canSkip) other else FocusRequester.Cancel
                                right = down
                            }, Icons.Rounded.Refresh, iconModifier = if (!skipping) rotating else Modifier
                        ) { if (!retrying) onRetry() }
                        if (canSkip) {
                            Action(if (retrying && skipping) "…" else words("跳過限制", cn = "跳过限制", en = "Request access"),
                                Modifier.width(if (LocalTvLanguage.current == TvLanguage.English) 214.dp else 153.dp)
                                    .focusRequester(other).focusProperties {
                                    up = focus
                                    left = focus
                                    down = FocusRequester.Cancel
                                    right = FocusRequester.Cancel
                                }, if (retrying && skipping) Icons.Rounded.Refresh else Icons.AutoMirrored.Rounded.ArrowForward,
                                idleColor = Color(0x664862a5), iconModifier = if (skipping) rotating else Modifier
                            ) { if (!retrying) onSkip() }
                        }
                    }
                    RegionFeedback(retrying, skipping, result)
                }
            }
            TakeFocus(focus, canSkip)
        }
    }
}

@Composable
private fun RegionFeedback(retrying: Boolean, skipping: Boolean, result: RegionAccessProbeResult?) {
    val message = when {
        retrying && skipping -> words("正在確認帳戶權限…", "確認緊帳戶權限…", en = "Checking account permissions…")
        retrying -> words("正在重新檢查連線…", "重新檢查緊連線…", en = "Checking connection…")
        result == RegionAccessProbeResult.Unavailable ->
            words("暫時無法連線至伺服器，請稍後再試。", "暫時連唔到伺服器，請稍後再試。", en = "Cannot reach the server. Try again later.")
        result == RegionAccessProbeResult.Blocked && skipping ->
            words("伺服器未授權此帳戶跳過限制。", "伺服器未批准呢個帳戶跳過限制。", en = "This account does not have access.")
        result == RegionAccessProbeResult.Blocked ->
            words("目前的連線地區仍未開放，請更換連線後再試。", "而家連線嘅地區仲未開放，請轉換連線再試。", en = "This region is unavailable. Check your connection and try again.")
        else -> ""
    }
    // Reserve the status line so that the retry target never moves under the remote.
    Box(Modifier.height(39.dp).padding(top = 11.dp)) {
        key(retrying, result) {
            val duration = motion(170)
            val visible = remember { androidx.compose.animation.core.MutableTransitionState(false).apply {
                targetState = message.isNotEmpty()
            } }
            AnimatedVisibility(visible, enter = fadeIn(tween(duration)) +
                slideInVertically(tween(duration)) { it / 4 }) {
                Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (retrying) Color(0xffaeeaff) else Color(0xffffbc9d),
                    fontSize = 15.sp, lineHeight = 22.sp)
            }
        }
    }
}
