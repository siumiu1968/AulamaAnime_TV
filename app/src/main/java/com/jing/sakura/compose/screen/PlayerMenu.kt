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

@Composable internal fun PlayerChoices(title: String, labels: List<String>, chosen: Int, close: () -> Unit, choose: (Int) -> Unit) {
    val first = remember { FocusRequester() }
    val index = chosen.coerceIn(0,labels.lastIndex.coerceAtLeast(0))
    val duration = motion(185)
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(duration)) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ClearVideoDim()
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) TvSession.interact()
            false
        }, contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.fillMaxSize().focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, null, onClick = close))
            Column(Modifier.padding(end = 24.dp, top = 18.dp, bottom = 18.dp).width(250.dp).graphicsLayer {
                alpha = enter.value; translationX = (1f-enter.value)*size.width*.25f
            }.floatingPanel().padding(horizontal = 16.dp, vertical = 18.dp)) {
                Heading(title, 21, Modifier.padding(start = 10.dp))
                Spacer(Modifier.height(16.dp))
                LazyColumn(state = rememberLazyListState(index), contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(labels.size) { i ->
                        CompositionLocalProvider(InPanel provides true) {
                        Action(labels[i], Modifier.fillMaxWidth().then(if (i==index) Modifier.focusRequester(first) else Modifier),
                            if (i==index) Icons.Rounded.Check else null, selected = i==index) { close(); choose(i) }
                        }
                    }
                }
            }
        }
        TakeFocus(first)
    }
}

@Composable internal fun CommentControls(allowComments: Boolean, close: () -> Unit, changed: () -> Unit) {
    val first = remember { FocusRequester() }
    Panel(words("彈幕"), close, overVideo = true) {
        if (allowComments) {
            PlaybackChoices(player = true, first = first, changed = changed)
        } else Caption(words("登入 Aulama ID 即可開啟彈幕。","登入 Aulama ID 就可以睇彈幕。"), lines = 2)
        Action(words("返回播放"), Modifier.fillMaxWidth().then(if (!allowComments) Modifier.focusRequester(first) else Modifier), onClick = close)
        TakeFocus(first)
    }
}

@Composable internal fun ClearVideoDim() {
    val window = (LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    SideEffect { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) }
}
