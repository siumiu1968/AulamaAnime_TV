@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.rememberPosterImageRequest
import com.jing.sakura.compose.common.rememberReducedMotion
import com.jing.sakura.data.*
import com.jing.sakura.detail.DetailActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.jing.sakura.auth.AuthUiState
import com.jing.sakura.auth.GuestModeStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun CodeImage(value: String, size: Int) {
    val bitmap by produceState<ImageBitmap?>(null, value) {
        this.value = withContext(Dispatchers.Default) {
            runCatching {
                val bits = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 480, 480)
                val w = bits.width
                val pixels = IntArray(w * w) { if (bits[it % w, it / w]) android.graphics.Color.BLACK else -1 }
                Bitmap.createBitmap(pixels, w, w, Bitmap.Config.ARGB_8888).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(Color.White)) {
        bitmap?.let { Image(it, "QR Code", Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
}

internal data class WelcomeCopy(val slogan: String, val loginButton: String, val guestButton: String,
    val loginDescription: String, val guestDescription: String)

internal fun welcomeCopy(language: TvLanguage) = when (language) {
    TvLanguage.Cantonese -> WelcomeCopy("今日想睇咩？", "登入 Aulama ID", "以訪客身份試睇",
        "登入後可跨裝置儲存觀看記錄。", "由安裝起試睇一個月，記錄留喺呢部電視。")
    TvLanguage.Traditional -> WelcomeCopy("今天想看什麼？", "登入 Aulama ID", "訪客試用",
        "登入後可跨裝置儲存觀看記錄。", "安裝起試用一個月，記錄只存於這部電視。")
    TvLanguage.Simplified -> WelcomeCopy("今天想看什么？", "登录 Aulama ID", "访客试用",
        "登录后可跨设备保存观看记录。", "安装起试用一个月，记录只保存在这台电视。")
}

@Composable
fun DeviceLoginScreen(state: AuthUiState, onLogin: () -> Unit, onGuest: () -> Unit, onCancel: () -> Unit,
                      onRetry: () -> Unit, welcomeAnime: List<AnimeData>) {
    if (state is AuthUiState.Checking) { ProgressScreen(); return }
    val welcome = state is AuthUiState.Welcome || state is AuthUiState.Guest
    BackHandler(!welcome && state !is AuthUiState.Checking, onCancel)
    val copy = welcomeCopy(LocalTvLanguage.current)
    val context = LocalContext.current
    val store = remember { GuestModeStorage(context) }
    var eligible by remember { mutableStateOf(store.eligible()) }
    var index by remember { mutableIntStateOf(0) }
    val active = interactive()
    val animate = motion() > 0
    LaunchedEffect(welcome, active, welcomeAnime.size, animate) {
        if (!welcome || !active) return@LaunchedEffect
        eligible = store.eligible()
        if (animate && welcomeAnime.size > 1) while (true) {
            delay(9500)
            index = (index + 1) % welcomeAnime.size
        }
    }
    LaunchedEffect(welcome, active) {
        if (welcome && active && eligible) {
            delay((store.endsAt - System.currentTimeMillis()).coerceAtLeast(0L))
            eligible = false
        }
    }
    val focus = remember { FocusRequester() }
    val code = when (state) {
        is AuthUiState.Waiting -> state.code
        is AuthUiState.RateLimited -> state.code
        else -> null
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
        val anime = welcomeAnime.getOrNull(index) ?: welcomeAnime.firstOrNull()
        if (welcome) {
            CinematicArt(anime?.imageUrl.orEmpty(), Modifier.fillMaxSize())
            anime?.let {
                val layout = welcomeTitleLayout(it.title)
                Box(Modifier.align(Alignment.BottomEnd).padding(38.dp).widthIn(max = 375.dp)) {
                    Caption(it.title, lines = layout.maxLines, size = layout.fontSizeSp - 6, color = Color.White)
                }
            }
        }
        Column(Modifier.padding(start = 60.dp, top = 29.dp)) { Logo(115) }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 60.dp, top = 22.dp).width(462.dp)) {
            Heading(if (welcome) copy.slogan else copy.loginButton, 35)
            Spacer(Modifier.height(13.dp))
            Caption(copy.loginDescription, size = 17)
            Spacer(Modifier.height(28.dp))
            if (welcome) {
                Action(copy.loginButton, Modifier.width(254.dp).focusRequester(focus), Icons.Rounded.Person, onClick = onLogin)
                Spacer(Modifier.height(10.dp))
                if (eligible) Action(copy.guestButton, Modifier.width(254.dp), Icons.Rounded.PlayArrow, onClick = onGuest)
                Spacer(Modifier.height(16.dp))
                Caption(if (eligible) copy.guestDescription else words("訪客試用已結束，請登入繼續觀看。","試用期已過，登入就可以繼續睇。"))
                TakeFocus(focus)
            } else {
                when (state) {
                    is AuthUiState.Waiting -> {
                        Caption(words("用手機掃描右方 QR Code，或開啟以下網址輸入配對碼。","用手機掃右邊嘅 QR Code，或者到以下網址輸入配對碼。"), lines = 2)
                        Caption(state.code.verificationUri, size = 16, color = Color.White)
                        Heading(state.code.userCode, 36)
                        Caption("${state.remainingSeconds / 60}:${(state.remainingSeconds % 60).toString().padStart(2,'0')} " + words("後失效","後過期"))
                    }
                    is AuthUiState.RateLimited -> Caption("${state.retryAfterSeconds} " + words("秒後重試","秒後再試"))
                    is AuthUiState.RequestingCode -> Caption(words("正在取得配對碼…","攞緊配對碼…"))
                    is AuthUiState.Expired -> Caption(words("配對碼已過期","配對碼過咗期"))
                    is AuthUiState.Error -> Caption(state.message, lines = 2)
                    else -> Unit
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val retry = state is AuthUiState.Error || state is AuthUiState.Expired
                    if (retry) Action(words("再試一次"), Modifier.focusRequester(focus), onClick = onRetry)
                    Action(words("返回"), if (retry) Modifier else Modifier.focusRequester(focus), onClick = onCancel)
                    TakeFocus(focus, retry)
                }
            }
        }
        if (code != null) Box(Modifier.align(Alignment.CenterEnd).padding(end = 99.dp)) {
            CodeImage(android.net.Uri.parse(code.verificationUri).buildUpon().appendQueryParameter("code", code.userCode).build().toString(), 240)
        }
    }
}
internal data class WelcomeTitleLayout(
    val fontSizeSp: Int,
    val lineHeightSp: Int,
    val maxLines: Int
)

/** Sizes the "now showing" caption so long titles shrink and wrap instead of ellipsizing. */
internal fun welcomeTitleLayout(title: String): WelcomeTitleLayout {
    val visibleLength = title.count { !it.isWhitespace() }
    return when {
        visibleLength <= 12 -> WelcomeTitleLayout(fontSizeSp = 24, lineHeightSp = 30, maxLines = 2)
        visibleLength <= 28 -> WelcomeTitleLayout(fontSizeSp = 20, lineHeightSp = 25, maxLines = 2)
        else -> WelcomeTitleLayout(fontSizeSp = 16, lineHeightSp = 21, maxLines = 3)
    }
}
