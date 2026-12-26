package com.jing.sakura.compose.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jing.sakura.TvAudio
import com.jing.sakura.auth.GuestImportPrompt
import com.jing.sakura.compose.theme.TvDialog

@Composable
internal fun GuestImportDialog(
    account: String, prompt: GuestImportPrompt, decide: (Boolean) -> Unit, pause: () -> Unit
) {
    val progress = prompt.progress
    val first = remember { FocusRequester() }
    val back = { if (progress != null) pause() else decide(false) }
    TvDialog(back, dismissOnClickOutside = false) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.width(422.dp).cardOpening().background(Color(0xf4151620), RoundedCornerShape(26.dp))
                .padding(26.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Heading(account.ifBlank { "Aulama ID" }, 16, color = Rose, scroll = true)
                Heading(when {
                    progress != null -> words("正在匯入遊客資料", en = "Importing guest data")
                    prompt.interrupted -> words("部分資料仍在電視上", "仲有資料留喺電視度", en = "Some data is still on this TV")
                    else -> words("要匯入遊客資料嗎？", "要唔要匯入遊客資料？", en = "Import guest data?")
                }, 24)
                val counts = listOfNotNull(
                    if (prompt.historyCount > 0) words("${prompt.historyCount} 筆觀看紀錄", en = "History: ${prompt.historyCount}") else null,
                    if (prompt.favoriteCount > 0) words("${prompt.favoriteCount} 部收藏作品", "${prompt.favoriteCount} 套收藏", en = "Favorites: ${prompt.favoriteCount}") else null
                ).joinToString("  ·  ")
                Caption(if (progress != null) "$progress / ${prompt.historyCount + prompt.favoriteCount}" else counts,
                    color = Color.White, size = 16)
                Caption(words("匯入後，這些資料只會在你的帳戶顯示。選擇分開保留，資料就留在這台電視的遊客模式。",
                    "匯入後，呢啲資料只會喺你嘅帳戶顯示。揀分開保留，就會留喺呢部電視嘅遊客模式。", en = "Imported data will only appear in your account. Keep it separate to leave it in guest mode on this TV."), lines = 3)
                CompositionLocalProvider(InPanel provides true) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (progress != null) {
                            Action(words("暫停匯入", en = "Pause import"), Modifier.weight(1f).focusRequester(first), onClick = pause)
                        } else {
                            Action(words("分開保留", en = "Keep separate"), Modifier.weight(1f).focusRequester(first), onClick = back)
                            Action(if (prompt.interrupted) words("繼續匯入", en = "Resume import") else words("匯入帳戶", en = "Import"),
                                Modifier.weight(1f), Icons.Rounded.CloudUpload) {
                                TvAudio.effect()
                                decide(true)
                            }
                        }
                    }
                }
            }
        }
        TakeFocus(first, progress != null)
    }
}
