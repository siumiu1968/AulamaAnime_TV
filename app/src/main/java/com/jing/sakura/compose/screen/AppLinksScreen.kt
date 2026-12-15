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

@Composable
internal fun AppLinksScreen(back: () -> Unit, nextLabel: String? = null) {
    val button = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
        WelcomeAurora(showStars = true, twinCodes = true)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PageTitle(words("請用手機掃描 QR Code", "用手機掃 QR Code", "请用手机扫码"), 28)
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(78.dp)) {
                AppLink(words("網頁版", cn = "网页版"), "aulama.org/anime", WEB_URL)
                AppLink(words("Android App", cn = "Android 应用"), words("下載中心", cn = "下载中心"), WEB_URL + "downloads/")
            }
            Spacer(Modifier.height(26.dp))
            Action(nextLabel ?: words("返回設定", cn = "返回设置"), Modifier.focusRequester(button),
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
