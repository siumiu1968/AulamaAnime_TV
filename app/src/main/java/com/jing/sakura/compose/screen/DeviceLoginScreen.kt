package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import com.jing.sakura.R
import com.jing.sakura.TvAudio
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.englishLabel
import com.jing.sakura.data.*
import kotlinx.coroutines.delay

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.jing.sakura.auth.AuthUiState
import com.jing.sakura.auth.GuestModeStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val QrBitmapCache = object : android.util.LruCache<String, ImageBitmap>(8) {}

@Composable internal fun CodeImage(value: String, size: Int) {
    val cached = remember(value) { QrBitmapCache.get(value) }
    val bitmap by produceState<ImageBitmap?>(cached, value) {
        if (this.value != null) return@produceState
        val encoded = withContext(Dispatchers.Default) {
            runCatching {
                val bits = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 0, 0)
                val w = bits.width
                val pixels = IntArray(w * w) { if (bits[it % w, it / w]) 0xff0a1426.toInt() else 0 }
                Bitmap.createBitmap(pixels, w, w, Bitmap.Config.ARGB_8888).asImageBitmap()
            }.getOrNull()
        }
        if (encoded != null) QrBitmapCache.put(value, encoded)
        this.value = encoded
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(listOf(Color(0xfff3f8ff), Color(0xffcdeafe))))) {
        bitmap?.let { Image(it, "QR Code", Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
}

internal data class WelcomeCopy(val slogan: String, val loginButton: String, val guestButton: String,
    val loginDescription: String, val guestDescription: String)

internal fun welcomeCopy(language: TvLanguage) = when (language) {
    TvLanguage.English -> WelcomeCopy("What's on tonight?", "Sign in", "Continue as a guest",
        "Sync your watch history.", "History stays on this TV.")
    TvLanguage.Cantonese -> WelcomeCopy("今日想睇咩？", "登入 Aulama ID", "以訪客身份試睇",
        "登入後可跨裝置儲存觀看記錄。", "由安裝起試睇一個月，記錄留喺呢部電視。")
    TvLanguage.Traditional -> WelcomeCopy("今天想看什麼？", "登入 Aulama ID", "訪客試用",
        "登入後可跨裝置儲存觀看記錄。", "安裝起試用一個月，記錄只存於這部電視。")
    TvLanguage.Simplified -> WelcomeCopy("今天想看什么？", "登录 Aulama ID", "访客试用",
        "登录后可跨设备保存观看记录。", "安装起试用一个月，记录只保存在这台电视。")
}

// The sign-in service can also return untranslated messages or protocol error codes.
internal fun englishSignInError(message: String): String = when (val text = englishLabel(message.trim())) {
    "access_denied" -> "Sign-in was declined. Try again."
    "expired_token" -> "Code expired. Get a new code."
    else -> if (text.isBlank() || text.any { it in '\u3400'..'\u9fff' } || '_' in text)
        "Couldn't sign in. Try again." else text
}

@Composable
internal fun DeviceLoginScreen(state: AuthUiState, onLogin: () -> Unit, onGuest: () -> Unit, onCancel: () -> Unit,
                      onRetry: () -> Unit, welcomeSlide: WelcomeSlide?) {
    if (state is AuthUiState.Checking) { ProgressScreen(); return }
    val welcome = state is AuthUiState.Welcome || state is AuthUiState.Guest
    val cancel = { TvAudio.effect(); onCancel() }
    BackHandler(!welcome, cancel)
    val copy = welcomeCopy(LocalTvLanguage.current)
    val context = LocalContext.current
    val store = remember { GuestModeStorage(context) }
    var eligible by remember { mutableStateOf(store.eligible()) }
    val active = interactive()
    LaunchedEffect(welcome, active) {
        if (!welcome || !active) return@LaunchedEffect
        eligible = store.eligible()
        if (eligible) {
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
    // Replace one page root at a time. Countdown ticks keep the same code, focus and layout.
    key(state::class) {
        Box(Modifier.fillMaxSize().background(Ink)) {
            if (welcome) WelcomeShowcase(welcomeSlide) else WelcomeAurora(showStars = true)
            Column(Modifier.padding(start = 60.dp, top = 29.dp)) { Logo(115) }
            Column(Modifier.align(Alignment.CenterStart).padding(start = 60.dp, top = 22.dp).width(462.dp)) {
                Heading(if (welcome) copy.slogan else copy.loginButton, 35,
                    color = if (welcome) Color.White else Color(0xffadf1ff))
                Spacer(Modifier.height(13.dp))
                if (welcome) Caption(copy.loginDescription, size = 17)
                Spacer(Modifier.height(28.dp))
                if (welcome) {
                    Action(copy.loginButton, Modifier.width(254.dp).focusRequester(focus), Icons.Rounded.Person) {
                        TvAudio.effect(R.raw.tv_login)
                        onLogin()
                    }
                    Spacer(Modifier.height(10.dp))
                    if (eligible) Action(copy.guestButton, Modifier.width(254.dp), Icons.Rounded.PlayArrow) {
                        TvAudio.effect()
                        onGuest()
                    }
                    Spacer(Modifier.height(16.dp))
                    if (eligible && LocalTvLanguage.current == TvLanguage.English) {
                        val end = remember(store) {
                            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, java.util.Locale.ENGLISH)
                                .format(java.util.Date(store.endsAt))
                        }
                        Caption("Your trial ends $end.")
                    }
                    Caption(if (eligible) copy.guestDescription else words("訪客試用已結束，請登入繼續觀看。","試用期已過，登入就可以繼續睇。", en = "Your trial has ended. Sign in to continue."))
                    TakeFocus(focus)
                } else {
                    when (state) {
                        is AuthUiState.Waiting -> {
                            Caption(words("用手機掃描右方 QR Code", "用手機掃右邊嘅 QR Code", "用手机扫描右侧二维码", en = "Scan the QR code to sign in"), size = 21, color = Color.White)
                            Spacer(Modifier.height(23.dp))
                            Caption(words("或開啟以下網址，輸入配對碼", "或者去呢個網址，輸入配對碼", "或打开以下网址，输入配对码", en = "Or visit this site and enter the code"), size = 16)
                            Caption(state.code.verificationUri, size = 18, color = Color(0xffffd0ec), lines = 2)
                            Spacer(Modifier.height(9.dp))
                            Heading(state.code.userCode, 39)
                            Caption("${state.remainingSeconds / 60}:${(state.remainingSeconds % 60).toString().padStart(2,'0')} " + words("後失效","後過期", en = "remaining"))
                        }
                        is AuthUiState.RateLimited -> Caption(words("請稍候，${state.retryAfterSeconds} 秒後自動重試。",
                            "等一等，${state.retryAfterSeconds} 秒後會自動再試。", en = "Retrying in ${state.retryAfterSeconds} ${if (state.retryAfterSeconds == 1L) "second" else "seconds"}…"))
                        is AuthUiState.RequestingCode -> Caption(words("正在取得配對碼…","攞緊配對碼…", en = "Getting a code…"))
                        is AuthUiState.Expired -> Caption(words("配對碼已過期","配對碼過咗期", en = "Code expired"))
                        is AuthUiState.Error -> Caption(if (LocalTvLanguage.current == TvLanguage.English)
                            englishSignInError(state.message) else state.message, lines = 2)
                        else -> Unit
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val retry = state is AuthUiState.Error || state is AuthUiState.Expired
                        if (retry) Action(words("再試一次", en = "Try again"), Modifier.focusRequester(focus)) {
                            TvAudio.effect(R.raw.tv_login)
                            onRetry()
                        }
                        Action(words("返回", en = "Back"), if (retry) Modifier else Modifier.focusRequester(focus), onClick = cancel)
                        TakeFocus(focus, retry)
                    }
                }
            }
            if (code != null) Box(Modifier.align(Alignment.CenterEnd).padding(end = 82.dp)) {
                ScanCode(remember(code) { code.approvalUrl })
            } else if (state is AuthUiState.RequestingCode) {
                LoadingLight(Modifier.align(Alignment.CenterEnd).padding(end = 170.dp).size(108.dp, 46.dp))
            }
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
