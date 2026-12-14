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

@Composable
fun FirstLaunchSupportDialog(onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Row(Modifier.fillMaxSize().background(Ink).padding(horizontal = 82.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Logo(139)
                Spacer(Modifier.height(28.dp))
                Heading(words("歡迎使用 Aulama Anime TV","歡迎嚟到 Aulama Anime TV"), 28)
                Spacer(Modifier.height(12.dp))
                Caption(words("喜歡這個 App？掃碼到 GitHub 給一顆 Star，支持我繼續開發。","鍾意呢個 App？掃碼去 GitHub 畀粒 Star，支持我繼續開發。"), Modifier.width(350.dp), 2, 16)
                Spacer(Modifier.height(30.dp))
                Action(words("開始使用","開始"), Modifier.focusRequester(focus), Icons.Rounded.ArrowForward, onClick = onDismiss)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CodeImage("https://github.com/siumiu1968/AulamaAnime_TV", 180)
                Spacer(Modifier.height(10.dp))
                Caption("siumiu1968 / AulamaAnime_TV", size = 12)
            }
        }
        TakeFocus(focus)
    }
}
