package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp

private const val WEB_URL = "https://aulama.org/anime/"
private const val SUPPORT_EMAIL = "support@aulama.org"

@Composable
internal fun FeedbackScreen(back: () -> Unit) {
    val button = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Ink)) {
        WelcomeAurora(showStars = true)
        Row(Modifier.fillMaxSize().padding(horizontal = 84.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                PageTitle(words("回報問題", cn = "反馈问题", en = "Report an issue"), 32)
                Spacer(Modifier.height(18.dp))
                Heading(SUPPORT_EMAIL, 29)
                Spacer(Modifier.height(15.dp))
                Caption(words("請來信告訴我們在哪一步遇到問題。",
                    "請電郵話我哋知，你喺邊一步遇到問題。",
                    "请发邮件告诉我们在哪一步遇到了问题。", en = "Tell us when the problem occurred."), size = 18, lines = 2)
                Caption(words("如果方便，請附上電視型號和截圖。",
                    "方便嘅話，請附上電視型號同截圖。",
                    "如果方便，请附上电视型号和截图。", en = "If possible, include your TV model and a screenshot."), size = 18, lines = 2)
                Spacer(Modifier.height(31.dp))
                Action(words("返回設定", cn = "返回设置", en = "Back to settings"), Modifier.focusRequester(button),
                    Icons.AutoMirrored.Rounded.ArrowBack, onClick = back)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val scan = words("用手機掃碼寫電郵", "用手機掃碼寫電郵", "用手机扫码写邮件", en = "Scan to email us")
                ScanCode("mailto:$SUPPORT_EMAIL", size = 230, description = scan)
                Spacer(Modifier.height(14.dp))
                Caption(scan, size = 17)
            }
        }
    }
    TakeFocus(button)
}

@Composable
internal fun appLinksTitle() = words("網頁版與其他 App", "網頁版同其他 App", "网页版与其他应用", en = "Web and apps")

@Composable
internal fun AppLinksScreen(back: () -> Unit, nextLabel: String? = null) {
    val button = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
        WelcomeAurora(showStars = true, twinCodes = true)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PageTitle(appLinksTitle(), 28)
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(78.dp)) {
                AppLink(words("網頁版", cn = "网页版", en = "Web app"), "aulama.org/anime", WEB_URL)
                AppLink(
                    words("下載中心", cn = "下载中心", en = "Downloads"),
                    words("下載 macOS 和 Android App", "下載 macOS 同 Android App", "下载 macOS 和 Android App", en = "Get the macOS and Android apps"),
                    WEB_URL + "downloads/"
                )
            }
            Spacer(Modifier.height(26.dp))
            Action(nextLabel ?: words("返回設定", cn = "返回设置", en = "Back to settings"), Modifier.focusRequester(button),
                if (nextLabel == null) Icons.AutoMirrored.Rounded.ArrowBack else Icons.AutoMirrored.Rounded.ArrowForward,
                onClick = back)
        }
    }
    TakeFocus(button)
}

@Composable
private fun AppLink(title: String, caption: String, url: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        ScanCode(url, size = 250, description = "$title QR Code")
        Spacer(Modifier.height(12.dp))
        Heading(title, 22)
        Caption(caption, size = 15)
    }
}
