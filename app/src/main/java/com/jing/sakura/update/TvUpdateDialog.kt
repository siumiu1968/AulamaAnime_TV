package com.jing.sakura.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.jing.sakura.R
import com.jing.sakura.TvSession
import com.jing.sakura.compose.screen.Action
import com.jing.sakura.compose.screen.Heading
import com.jing.sakura.compose.screen.Caption
import com.jing.sakura.compose.screen.TakeFocus
import com.jing.sakura.compose.screen.floatingPanel
import com.jing.sakura.compose.common.AulamaTvColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvUpdateDialog(
    update: TvUpdate,
    downloadState: TvUpdateDownloadState,
    onDownload: () -> Unit,
    onLater: () -> Unit
) {
    val downloadFocus = remember { FocusRequester() }
    val laterFocus = remember { FocusRequester() }
    val notesScrollState = rememberScrollState()
    val scrollScope = rememberCoroutineScope()
    val scrollStepPx = with(LocalDensity.current) { 132.dp.toPx() }
    val isBusy = downloadState is TvUpdateDownloadState.Starting ||
        downloadState is TvUpdateDownloadState.Downloading ||
        downloadState is TvUpdateDownloadState.PreparingInstall ||
        downloadState is TvUpdateDownloadState.Installing
    Dialog(
        onDismissRequest = { if (!isBusy) onLater() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isBusy,
            dismissOnClickOutside = false
        )
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 460.dp, max = 620.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    TvSession.interact()
                    val direction = when (event.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> return@onPreviewKeyEvent false
                    }
                    val delta = releaseNotesScrollDelta(
                        direction = direction,
                        canScrollBackward = notesScrollState.canScrollBackward,
                        canScrollForward = notesScrollState.canScrollForward,
                        stepPx = scrollStepPx
                    )
                    if (delta != 0f) {
                        scrollScope.launch { notesScrollState.scrollBy(delta) }
                    }
                    delta != 0f
                }.floatingPanel().padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Heading(stringResource(R.string.update_title, update.version), 23)
            val notes = update.notes.ifBlank { stringResource(R.string.update_body) }
            val items = remember(notes) { parseTvReleaseNotes(notes) }
            Column(Modifier.fillMaxWidth().heightIn(max = 206.dp).verticalScroll(notesScrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEach { item ->
                    if (item.kind == TvReleaseNoteKind.Heading) Heading(item.text, 17)
                    else Caption(item.text, lines = Int.MAX_VALUE)
                }
            }
            DownloadProgress(downloadState)
            if (!isBusy) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action(downloadButtonLabel(downloadState), Modifier.weight(1f).focusRequester(downloadFocus)
                        .focusProperties { right = laterFocus }, Icons.Default.Download, onClick = onDownload)
                    Action(stringResource(R.string.update_later), Modifier.weight(.7f).focusRequester(laterFocus)
                        .focusProperties { left = downloadFocus }, onClick = onLater)
                }
                TakeFocus(downloadFocus, update.version)
            }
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

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DownloadProgress(state: TvUpdateDownloadState) {
    when (state) {
        TvUpdateDownloadState.Idle -> Unit
        TvUpdateDownloadState.Starting -> ProgressBlock(
            message = "正在準備下載",
            progress = null
        )

        is TvUpdateDownloadState.Downloading -> {
            val sizeLabel = if (state.totalBytes > 0L) {
                "${formatMegabytes(state.downloadedBytes)} / ${formatMegabytes(state.totalBytes)}"
            } else {
                "已下載 ${formatMegabytes(state.downloadedBytes)}"
            }
            ProgressBlock(
                message = state.percent?.let { "正在下載 $it%  ·  $sizeLabel" }
                    ?: "正在下載  ·  $sizeLabel",
                progress = state.percent?.div(100f)
            )
        }

        TvUpdateDownloadState.PreparingInstall -> ProgressBlock(
            message = "下載完成，正在準備安裝",
            progress = 1f
        )

        TvUpdateDownloadState.Installing -> ProgressBlock(
            message = "正在開啟系統安裝程式",
            progress = 1f
        )

        is TvUpdateDownloadState.Failed -> Text(
            text = state.message,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color(0xFFFF8A80)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ProgressBlock(message: String, progress: Float?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (progress == null) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = AulamaTvColors.Cyan,
                trackColor = AulamaTvColors.Outline
            )
        } else {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = AulamaTvColors.Cyan,
                trackColor = AulamaTvColors.Outline
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = AulamaTvColors.TextSecondary
        )
    }
}

@Composable
private fun downloadButtonLabel(state: TvUpdateDownloadState): String = when (state) {
    TvUpdateDownloadState.Idle -> stringResource(R.string.update_download)
    TvUpdateDownloadState.Starting -> "準備下載"
    is TvUpdateDownloadState.Downloading -> state.percent?.let { "下載中 $it%" } ?: "下載中"
    TvUpdateDownloadState.PreparingInstall -> "準備安裝"
    TvUpdateDownloadState.Installing -> "開啟安裝程式"
    is TvUpdateDownloadState.Failed -> "重新下載"
}

private fun formatMegabytes(bytes: Long): String =
    String.format("%.1f MB", bytes.coerceAtLeast(0L) / 1_048_576.0)
