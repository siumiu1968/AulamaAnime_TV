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

internal data class RegionBlockCopy(
    val eyebrow: String,
    val title: String,
    val message: String,
    val connectionTip: String,
    val retry: String
)

internal fun regionBlockCopy(countryCode: String, language: TvLanguage): RegionBlockCopy {
    val chineseTip = when (language) {
        TvLanguage.Cantonese, TvLanguage.Traditional -> "連線提示  若目前經 VPN 或代理連線，請先停用，或改用其他地區節點後再試。"
        TvLanguage.Simplified -> "连接提示  若目前经 VPN 或代理连接，请先停用，或改用其他地区节点后再试。"
    }
    return if (countryCode.equals("JP", ignoreCase = true)) {
        RegionBlockCopy(
            eyebrow = "接続制限 403",
            title = "この地域では\nご利用いただけません",
            message = "現在の接続地域ではサービスをご利用いただけません。接続先を変更して、もう一度お試しください。",
            connectionTip = chineseTip,
            retry = "再試行"
        )
    } else {
        RegionBlockCopy(
            eyebrow = "CONNECTION RESTRICTION 403",
            title = "This service is unavailable\nin your region",
            message = "Aulama Anime is unavailable from your current connection. Change your connection and try again.",
            connectionTip = chineseTip,
            retry = when (language) {
                TvLanguage.Cantonese, TvLanguage.Traditional -> "重新嘗試"
                TvLanguage.Simplified -> "重新尝试"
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
    onSkip: () -> Unit = {}
) {
    val focus = remember { FocusRequester() }
    val other = remember { FocusRequester() }
    val copy = regionBlockCopy(countryCode,LocalTvLanguage.current)
    Dialog(onDismissRequest = onExit,properties = DialogProperties(usePlatformDefaultWidth = false,dismissOnClickOutside=false)) {
        Column(Modifier.fillMaxSize().background(Ink).padding(horizontal = 77.dp),verticalArrangement = Arrangement.Center) {
            Logo(120)
            Spacer(Modifier.height(32.dp))
            Heading(words("所在地區暫未開放","你所在嘅地區暫未開放"),32)
            Spacer(Modifier.height(13.dp))
            Caption(copy.message,Modifier.width(590.dp),lines = 2,size = 16)
            Spacer(Modifier.height(26.dp))
            Action(if (retrying) "…" else copy.retry,Modifier.focusRequester(focus).focusProperties {
                up = FocusRequester.Cancel; down = if (canSkip) other else FocusRequester.Cancel
                left = FocusRequester.Cancel; right = FocusRequester.Cancel
            },Icons.Rounded.Refresh) { if (!retrying) onRetry() }
            if (canSkip) {
                Spacer(Modifier.height(9.dp))
                Action(words("跳過限制"),Modifier.focusRequester(other).focusProperties {
                    up = focus; down = FocusRequester.Cancel; left = FocusRequester.Cancel; right = FocusRequester.Cancel
                }) { if (!retrying) onSkip() }
            }
        }
        TakeFocus(focus,canSkip)
    }
}
