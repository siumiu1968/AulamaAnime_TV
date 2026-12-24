package com.jing.sakura.update

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jing.sakura.BuildConfig
import com.jing.sakura.R
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.screen.*
import com.jing.sakura.compose.theme.TvDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val Ice = Color(0xff88e6ff)
private val Lilac = Color(0xffc5afff)
private val Mint = Color(0xff79efc8)
private val Coral = Color(0xffffa2b7)
private val UpdateSurface = Brush.linearGradient(
    listOf(Color(0xff122332), Color(0xff12141f), Color(0xff1e1529))
)
private val DownloadFill = Brush.horizontalGradient(listOf(Ice, Lilac, Color(0xffff93c9)))

@Composable
fun TvUpdateDialog(
    update: TvUpdate,
    downloadState: TvUpdateDownloadState,
    onDownload: () -> Unit,
    onLater: () -> Unit
) {
    val channel by TvUpdateChannelPreferences.get(LocalContext.current).channel.collectAsState()
    val language = LocalTvLanguage.current
    val body = update.notesFor(language)
    val notes = remember(body) { parseTvReleaseNotes(body) }
    val time = motion(170)
    TvDialog(onLater, dismissOnClickOutside = false) {
        val shape = RoundedCornerShape(28.dp)
        val scroll = key(update.version, language) { rememberScrollState() }
        Box(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.width(528.dp).cardOpening().clip(shape).background(UpdateSurface)
                .border(1.dp, Color.White.copy(.12f), shape)
                .notesNavigation(scroll, time)
                .padding(horizontal = 28.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                UpdateHeader(update.version, channel == TvUpdateChannel.Preview)
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(.11f)))
                ReleaseNotes(notes, scroll, Modifier.weight(1f, fill = false).heightIn(max = 212.dp))
                UpdateActions(downloadState, onDownload, onLater)
            }
        }
    }
}

@Composable
private fun UpdateHeader(version: String, preview: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PageTitle(words("發現新版本", cn = "发现新版本", en = "Update available"), 25)
                Heading(version, 25, Modifier.weight(1f), scroll = true)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Caption(if (preview) words("搶先版", cn = "抢先版", en = "Preview") else words("正式版", en = "Stable"),
                    size = 13, color = if (preview) Lilac else Ice)
                Spacer(Modifier.width(1.dp).height(12.dp).background(Color.White.copy(.26f)))
                Heading(words("目前版本", "而家版本", "当前版本", en = "Current version") + "  " + BuildConfig.VERSION_NAME,
                    13, Modifier.weight(1f), scroll = true, color = Fog)
            }
        }
        Image(painterResource(R.drawable.aulama_anime_icon), null, Modifier.size(60.dp))
    }
}

@Composable
private fun Modifier.notesNavigation(scroll: ScrollState, duration: Int): Modifier {
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 108.dp.toPx() }
    var flight by remember(scroll) { mutableStateOf<Job?>(null) }
    var target by remember(scroll) { mutableIntStateOf(0) }
    return onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        TvSession.interact()
        val direction = when (event.key) {
            Key.DirectionUp -> -1
            Key.DirectionDown -> 1
            else -> return@onPreviewKeyEvent false
        }
        val start = if (flight?.isActive == true) target else scroll.value
        val delta = releaseNotesScrollDelta(direction, start > 0, start < scroll.maxValue,
            minOf(step, scroll.viewportSize * .72f))
        if (delta != 0f) {
            target = (start + delta).roundToInt().coerceIn(0, scroll.maxValue)
            flight?.cancel()
            flight = scope.launch { scroll.animateScrollTo(target, tween(duration)) }
        }
        true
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

private fun noteColor(title: String) = when {
    title.contains("新增") || title.contains("新功能") -> Mint
    title.contains("修正") || title.contains("修復") || title.contains("修复") -> Coral
    title.contains("改善") || title.contains("優化") || title.contains("优化") -> Ice
    else -> Lilac
}

@Composable
private fun ReleaseNotes(items: List<TvReleaseNoteItem>, scroll: ScrollState, modifier: Modifier) {
    Column(modifier.fillMaxWidth().drawBehind {
        val range = scroll.maxValue
        if (range <= 0 || range == Int.MAX_VALUE) return@drawBehind
        val w = 3.dp.toPx()
        val h = (size.height * size.height / (size.height + range)).coerceAtLeast(16.dp.toPx()).coerceAtMost(size.height)
        val y = (size.height - h) * scroll.value / range
        drawRoundRect(Color.White.copy(.12f), Offset(size.width - w, 0f), Size(w, size.height), CornerRadius(w))
        drawRoundRect(Ice, Offset(size.width - w, y), Size(w, h), CornerRadius(w))
    }.padding(end = 16.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val fade = minOf(18.dp.toPx(), size.height / 3)
            val top = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = fade)
            val bottom = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - fade)
            onDrawWithContent {
                drawContent()
                if (scroll.canScrollBackward) drawRect(top, blendMode = BlendMode.DstIn)
                if (scroll.canScrollForward) drawRect(bottom, blendMode = BlendMode.DstIn)
            }
        }.verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (items.isEmpty()) Caption(words(stringResource(R.string.update_body),
            "新版本已經準備好，下載後就可以安裝。", "新版本已准备好，下载后即可安装。", en = "A new version is ready to download and install."), lines = Int.MAX_VALUE, size = 15)
        items.forEachIndexed { index, item ->
            if (item.kind == TvReleaseNoteKind.Heading) {
                Caption(item.text, Modifier.padding(top = if (index > 0) 7.dp else 0.dp),
                    lines = Int.MAX_VALUE, size = 16, color = noteColor(item.text))
            } else Row {
                if (item.kind == TvReleaseNoteKind.Bullet) {
                    Box(Modifier.padding(top = 9.dp, end = 10.dp).size(4.dp)
                        .background(Fog, RoundedCornerShape(50)))
                }
                Caption(item.text, lines = Int.MAX_VALUE, size = 15, color = Color(0xffedeef7))
            }
        }
    }
}

@Composable
private fun UpdateActions(state: TvUpdateDownloadState, onDownload: () -> Unit, onLater: () -> Unit) {
    val primary = remember { FocusRequester() }
    val later = remember { FocusRequester() }
    val busy = state.busy
    val expansion by animateFloatAsState(if (busy) 1f else 0f, tween(motion(280)), label = "update width")
    val message = when (state) {
        is TvUpdateDownloadState.Failed -> state.message
        is TvUpdateDownloadState.ReadyToInstall -> state.message
        else -> null
    }
    if (message != null) Caption(message,
        color = if (state is TvUpdateDownloadState.Failed) Coral else Color(0xffffcf87), lines = 3)
    CompositionLocalProvider(InPanel provides true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val button = Modifier.weight(1f).focusRequester(primary)
            if (busy) {
                ProgressPill(state, expansion, button.focusable())
            } else {
                val (label, icon) = when (state) {
                    is TvUpdateDownloadState.ReadyToInstall -> words("安裝更新", cn = "安装更新", en = "Install update") to Icons.Rounded.InstallMobile
                    is TvUpdateDownloadState.Failed -> words("重新下載", cn = "重新下载", en = "Download again") to Icons.Rounded.Refresh
                    else -> words("下載更新", cn = "下载更新", en = "Download update") to Icons.Rounded.Download
                }
                Action(label, button.focusProperties { right = later }, icon, onClick = onDownload)
            }
            if (!busy || expansion < 1f) {
                // Slide the full label away instead of compressing it as the primary button grows.
                Box(Modifier.width(164.dp * (1f - expansion))
                    .wrapContentWidth(Alignment.Start, unbounded = true).padding(start = 16.dp)) {
                    Action(words("稍後", "遲啲再講", "稍后", en = "Later"), Modifier.width(148.dp).focusRequester(later)
                        .focusProperties { canFocus = !busy; left = primary }, Icons.Rounded.AccessTime,
                        opacity = (1f - expansion * 2f).coerceAtLeast(0f),
                        onClick = { if (!busy) onLater() })
                }
            }
        }
    }
    if (LocalWindowInfo.current.isWindowFocused) TakeFocus(primary, busy)
}

@Composable
private fun ProgressPill(state: TvUpdateDownloadState, expansion: Float, modifier: Modifier) {
    val download = state as? TvUpdateDownloadState.Downloading
    val target = when (state) {
        is TvUpdateDownloadState.Verified, TvUpdateDownloadState.CheckingSaved -> 100
        TvUpdateDownloadState.PreparingInstall -> 99
        is TvUpdateDownloadState.Downloading -> state.percent?.coerceIn(0, 99)
            ?: if (state.downloadedBytes == 0L) 0 else null
        else -> 0
    }
    val duration = motion(300)
    val retry = state == TvUpdateDownloadState.CheckingSaved
    val fill by animateFloatAsState(if (retry || expansion == 1f) (target ?: 0) / 100f else 0f,
        tween(duration, easing = LinearEasing), label = "downloaded fraction")
    val filled = fill == 1f
    LaunchedEffect(state, filled) {
        if (state is TvUpdateDownloadState.Verified && filled) {
            withFrameNanos { }
            if (duration > 0) delay(200)
            state.onFilled()
        }
    }
    val label = when {
        retry || state is TvUpdateDownloadState.PreparingInstall ->
            words("正在驗證安裝檔", "驗證緊安裝檔", "正在验证安装包", en = "Verifying update")
        filled -> words("下載完成", "下載好喇", "下载完成", en = "Download complete")
        else -> words("正在下載", "下載緊", "正在下载", en = "Downloading")
    }
    val detail = if (target == null && download != null) formatMegabytes(download.downloadedBytes)
        else (fill * 100f).roundToInt().coerceAtMost(if (filled) 100 else 99).toString() + "%"
    Box(modifier.height(40.dp).graphicsLayer {
        scaleX = 1f + .035f * (1f - expansion)
        scaleY = scaleX
    }.pillFill(DownloadFill) { fill }.semantics {
        progressBarRangeInfo = if (target == null) ProgressBarRangeInfo.Indeterminate
            else ProgressBarRangeInfo(target / 100f, 0f..1f)
    }, contentAlignment = Alignment.Center) {
        Heading(if (retry) label else "$label   $detail", 15, color = Ink)
    }
}

private fun formatMegabytes(bytes: Long): String =
    String.format(Locale.ROOT, "%.1f MB", bytes.coerceAtLeast(0L) / 1_048_576.0)
