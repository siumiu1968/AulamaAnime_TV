package com.jing.sakura.compose.screen

import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jing.sakura.compose.theme.setAulamaTvContent
import kotlinx.coroutines.delay

internal fun FrameLayout.showCastNotice(sender: String, title: String, episode: String) {
    val notice = ComposeView(context).apply {
        isFocusable = false
        elevation = 20f * resources.displayMetrics.density
    }
    addView(notice, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    notice.setAulamaTvContent {
        val device = when (sender) {
            "macos" -> "Mac App"
            "android" -> "Android App"
            "mobile" -> words("手機瀏覽器", en = "Mobile browser")
            "web" -> words("網頁版", en = "Web app")
            else -> words("投放裝置", en = "Casting device")
        }
        val duration = motion(180)
        Row(Modifier.padding(top = 25.dp).widthIn(max = 475.dp)
            .background(Color(0xED111621), RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Icon(Icons.Rounded.CastConnected, null, Modifier.size(24.dp), tint = Color(0xFF76EBD3))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val label = com.jing.sakura.compose.common.localizedText(episode)
                Caption(words("已連接 $device  ·  準備播放 $episode", en = "Connected to $device  ·  Loading $label"), size = 13, color = Color(0xFF9FEBD9))
                Heading(title, 17)
            }
        }
        LaunchedEffect(Unit) {
            if (duration > 0) {
                notice.alpha = 0f
                notice.translationY = -10f * notice.resources.displayMetrics.density
                notice.animate().alpha(1f).translationY(0f).setDuration(duration.toLong()).start()
            }
            delay(3_500L)
            notice.animate().alpha(0f).setDuration(duration.toLong()).withEndAction { removeView(notice) }.start()
        }
    }
}
