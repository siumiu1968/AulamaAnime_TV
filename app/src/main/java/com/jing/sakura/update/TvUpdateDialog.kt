package com.jing.sakura.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jing.sakura.BuildConfig
import com.jing.sakura.R
import com.jing.sakura.TvSession
import com.jing.sakura.compose.screen.Action
import com.jing.sakura.compose.screen.Caption
import com.jing.sakura.compose.screen.Heading
import com.jing.sakura.compose.screen.PageTitle
import com.jing.sakura.compose.screen.TakeFocus
import com.jing.sakura.compose.screen.cardOpening
import com.jing.sakura.compose.screen.motion
import com.jing.sakura.compose.screen.words
import kotlinx.coroutines.launch
import java.util.Locale

private val Ice = Color(0xff88e6ff)
private val Lilac = Color(0xffc5afff)
private val Mint = Color(0xff79efc8)

@Composable
fun TvUpdateDialog(
    update: TvUpdate,
    downloadState: TvUpdateDownloadState,
    onDownload: () -> Unit,
    onLater: () -> Unit
) {
    val downloadFocus = remember { FocusRequester() }
    val laterFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 118.dp.toPx() }
    val busy = downloadState.busy
    val ready = downloadState is TvUpdateDownloadState.ReadyToInstall
    val channel = TvUpdateChannelPreferences.get(LocalContext.current).channel.value
    val shape = RoundedCornerShape(28.dp)
    val notes = update.notes.ifBlank { stringResource(R.string.update_body) }
    val items = remember(notes) { parseTvReleaseNotes(notes) }
    val time = motion(165)
    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        Column(
            Modifier.width(548.dp).cardOpening().clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xff142437), Color(0xff151421), Color(0xff24172b))))
                .border(1.dp, Color.White.copy(.13f), shape)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    TvSession.interact()
                    val direction = when (event.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> return@onPreviewKeyEvent false
                    }
                    val delta = releaseNotesScrollDelta(direction, scroll.canScrollBackward, scroll.canScrollForward, step)
                    if (delta != 0f) scope.launch { scroll.scrollBy(delta) }
                    true
                }.padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PageTitle(words("發現新版本", cn = "发现新版本"), 26)
                Spacer(Modifier.width(12.dp))
                Heading(update.version, 26, Modifier.weight(1f))
                val preview = channel == TvUpdateChannel.Preview
                val tint = if (preview) Lilac else Ice
                Heading(if (preview) words("搶先版", cn = "抢先版") else words("正式版"), 13,
                    Modifier.background(tint.copy(.12f), RoundedCornerShape(50)).padding(horizontal = 13.dp, vertical = 6.dp),
                    color = tint)
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 192.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEachIndexed { index, item ->
                    when (item.kind) {
                        TvReleaseNoteKind.Heading -> Caption(item.text,
                            Modifier.padding(top = if (index > 0) 5.dp else 0.dp), lines = Int.MAX_VALUE,
                            size = 16, color = if (index == 0) Ice else Lilac)
                        TvReleaseNoteKind.Bullet -> Row {
                            Box(Modifier.padding(top = 9.dp, end = 10.dp).size(5.dp).background(Lilac, RoundedCornerShape(50)))
                            Caption(item.text, lines = Int.MAX_VALUE, size = 15, color = Color(0xffedeef7))
                        }
                        TvReleaseNoteKind.Paragraph -> Caption(item.text, lines = Int.MAX_VALUE, size = 15, color = Color(0xffedeef7))
                    }
                }
            }
            AnimatedContent(downloadState, contentKey = { it.javaClass },
                transitionSpec = { fadeIn(tween(time)) togetherWith fadeOut(tween(time)) }, label = "update progress") {
                DownloadProgress(it)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(15.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!busy) {
                    val failed = downloadState is TvUpdateDownloadState.Failed
                    val primary = when {
                        ready -> words("安裝更新", cn = "安装更新")
                        failed -> words("重新下載", cn = "重新下载")
                        else -> words("下載更新", cn = "下载更新")
                    }
                    val icon = when {
                        ready -> Icons.Rounded.InstallMobile
                        failed -> Icons.Rounded.Refresh
                        else -> Icons.Rounded.Download
                    }
                    Action(primary, Modifier.weight(1f).focusRequester(downloadFocus)
                        .focusProperties { right = laterFocus }, icon, onClick = onDownload)
                } else Spacer(Modifier.weight(1f))
                Action(words("稍後", "遲啲再講", "稍后"), Modifier.weight(.75f).focusRequester(laterFocus)
                    .focusProperties { if (!busy) left = downloadFocus }, Icons.Rounded.AccessTime, onClick = onLater)
            }
            TakeFocus(if (busy) laterFocus else downloadFocus, busy)
        }
    }
}

internal fun releaseNotesScrollDelta(
    direction: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    stepPx: Float
): Float = when {
    direction < 0 && canScrollBackward -> -stepPx
    direction > 0 && canScrollForward -> stepPx
    else -> 0f
}

@Composable
private fun DownloadProgress(state: TvUpdateDownloadState) {
    when (state) {
        TvUpdateDownloadState.Idle -> Caption(words("目前版本", "而家版本", "当前版本") + "  " + BuildConfig.VERSION_NAME, size = 13)
        TvUpdateDownloadState.Starting -> ProgressBlock(words("正在準備下載", cn = "正在准备下载"), null)
        is TvUpdateDownloadState.Downloading -> {
            val amount = formatMegabytes(state.downloadedBytes) + if (state.totalBytes > 0L) " / ${formatMegabytes(state.totalBytes)}" else ""
            val percent = state.percent?.let { " $it%" }.orEmpty()
            ProgressBlock(words("正在下載", cn = "正在下载") + percent + "    " + amount, state.percent?.div(100f))
        }
        TvUpdateDownloadState.PreparingInstall -> ProgressBlock(words("正在驗證安裝檔", cn = "正在验证安装包"), 1f)
        is TvUpdateDownloadState.ReadyToInstall -> Caption(state.message ?: words("下載完成，隨時可以安裝", "下載好喇，隨時可以安裝", "下载完成，随时可以安装"),
            color = if (state.message == null) Mint else Color(0xffffcf87), lines = 2)
        is TvUpdateDownloadState.Failed -> Caption(state.message, color = Color(0xffffa297), lines = 2)
    }
}

@Composable
private fun ProgressBlock(message: String, progress: Float?) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val track = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
        if (progress == null) {
            LinearProgressIndicator(modifier = track, color = Ice, trackColor = Color.White.copy(.14f))
        } else {
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = track,
                color = Ice, trackColor = Color.White.copy(.14f))
        }
        Caption(message, color = Ice)
    }
}

private fun formatMegabytes(bytes: Long): String =
    String.format(Locale.ROOT, "%.1f MB", bytes.coerceAtLeast(0L) / 1_048_576.0)
