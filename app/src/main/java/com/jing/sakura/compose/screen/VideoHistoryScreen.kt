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

import androidx.paging.compose.collectAsLazyPagingItems
import com.jing.sakura.history.*
import com.jing.sakura.player.PlaybackActivity
import com.jing.sakura.room.VideoHistoryEntity
import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.home.lastWatchedLookup
import com.jing.sakura.compose.common.boundedVirtualCarouselMove

@Composable fun VideoHistoryScreen(viewModel: HistoryViewModel) {
    val context = LocalContext.current
    val library by viewModel.library.collectAsState()
    val loading by viewModel.libraryLoading.collectAsState()
    val error by viewModel.libraryError.collectAsState()
    val details by viewModel.animeDetails.collectAsState()
    val local = viewModel.pager.collectAsLazyPagingItems().itemSnapshotList.items
    val history = remember(library, local) {
        (local + library.historyItems.map { it.toVideoHistoryEntity() }).sortedBy { it.updateTime }.associateBy { it.sourceId+":"+it.animeId }
    }
    val rows = remember(library,history) {
        buildLibraryShelves(library.continueWatching, library.completedWatching, library.favorites,
            lastWatchedLookup(emptyList(), history.values.toList())).filter { it.videos.isNotEmpty() }.map { NamedValue(it.title, it.videos) }
    }
    val enter = remember { FocusRequester() }
    val refresh = remember { FocusRequester() }
    var selected by remember { mutableStateOf<AnimeData?>(null) }
    val actions = remember { FocusRequester() }
    val guest by viewModel.guestMode.collectAsState()
    val scope = rememberCoroutineScope()
    var submitting by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val a = remember(rows,selected) {
        selected?.takeIf { item -> rows.any { row -> row.value.any { it.sourceId == item.sourceId && it.id == item.id } } }
            ?: rows.firstOrNull()?.value?.firstOrNull()
    }
    val top = interactive()
    LaunchedEffect(top) { if (top) viewModel.refreshLibrary() }
    LaunchedEffect(a, top) {
        if (a == null || !top) return@LaunchedEffect
        delay(160)
        viewModel.loadAnimeDetail(a)
        try { kotlinx.coroutines.awaitCancellation() } finally { viewModel.cancelAnimeDetailLoad(a.sourceId+":"+a.id) }
    }
    if (a == null && (loading || error != null)) { ProgressScreen(!loading, viewModel::refreshLibrary); return }
    Box(Modifier.fillMaxSize().background(Ink)) {
        if (a != null) {
            val id = a.sourceId+":"+a.id
            val info = details[id] ?: a
            CinematicArt(info.imageUrl, Modifier.fillMaxWidth().height(367.dp))
            val h = history[id]
            val accent = artworkColor(info.imageUrl)
            val detail = { DetailActivity.startActivity(context, a, resumeEpisode = h?.lastEpisodeName.orEmpty()) }
            val completed = h != null && h.videoDuration > 0 && h.lastPlayTime > 0 &&
                h.videoDuration - h.lastPlayTime < 10000
            val record = library.historyItems.firstOrNull { it.animeId == a.id }
            Column(Modifier.padding(start = Margin, top = 74.dp).width(422.dp).height(215.dp),
                verticalArrangement = Arrangement.Center) {
                Caption(if (h != null) words("上次觀看","上次睇到") + "    " + h.lastEpisodeName else words("我的收藏","我嘅收藏"))
                Spacer(Modifier.height(5.dp))
                Heading(info.title, 30, Modifier.fillMaxWidth(), true, accent)
                val summary = info.description.ifBlank { listOf(info.year, info.tags).joinToString("  ") }
                Caption(summary.replace('\n',' '), Modifier.height(45.dp), lines = 2)
                if (h != null && h.videoDuration > 0) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(progress = { (h.lastPlayTime.toFloat()/h.videoDuration).coerceIn(0f,1f) },
                        modifier = Modifier.width(275.dp), color = accent, trackColor = Tile)
                }
                Spacer(Modifier.height(17.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier.focusProperties { down = enter; up = refresh }.focusGroup()) {
                    val label = when {
                        submitting -> words("載入中…")
                        completed && record != null && record.episodeIndex + 1 < record.episodeCount -> words("播放下一集")
                        completed -> words("播放")
                        else -> words("繼續觀看","繼續睇")
                    }
                    if (h != null) Action(label, Modifier.focusRequester(actions), Icons.Rounded.PlayArrow) {
                        if (!submitting) {
                            submitting = true
                            scope.launch {
                                try {
                                    val video = try { viewModel.resume(a, h) }
                                        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                                        catch (_: Exception) { null }
                                    if (TvSession.awake.value && TvSession.foreground.value === context) {
                                        if (video != null) PlaybackActivity.startActivity(context, video) else detail()
                                    }
                                } finally { submitting = false }
                            }
                        }
                    }
                    Action(words("詳情"), if (h == null) Modifier.focusRequester(actions) else Modifier,
                        Icons.Rounded.Info) { detail() }
                    if (guest && h != null) Action(words("移除"), icon = Icons.Rounded.Delete) { confirm = true }
                }
            }
            if (confirm) ConfirmChoice(words("移除這筆觀看記錄？","移除呢筆觀看記錄？"), { confirm = false }) {
                confirm = false
                selected = null
                viewModel.deleteHistoryByAnimeId(a.id, a.sourceId)
                refresh.requestFocus()
            }
            Shelves(rows, Modifier.padding(top = 303.dp).fillMaxSize(), enter, actions, { selected = it }) {
                DetailActivity.startActivity(context, it, resumeEpisode = history[it.sourceId+":"+it.id]?.lastEpisodeName.orEmpty())
            }
        } else Caption(words("收藏和觀看記錄會顯示在這裡。","收藏同睇過嘅作品會喺呢度顯示。"), Modifier.align(Alignment.Center), size = 18)
        Row(Modifier.fillMaxWidth().height(78.dp).padding(horizontal = Margin), verticalAlignment = Alignment.CenterVertically) {
            Heading(words("我的片庫","我嘅片庫"))
            Spacer(Modifier.weight(1f))
            Action(words("重新整理","重新載入"), Modifier.focusRequester(refresh), Icons.Rounded.Refresh, compact = true, onClick = viewModel::refreshLibrary)
        }
        TakeFocus(if (a == null) refresh else actions, a == null)
    }
}
internal fun nextLibraryRowIndex(currentIndex: Int, delta: Int, rowCount: Int): Int? {
    if (rowCount <= 0 || delta == 0) return null
    val target = currentIndex + delta
    return target.takeIf { it in 0 until rowCount }
}

internal fun moveLibraryRowIndex(
    currentIndex: Int,
    delta: Int,
    itemCount: Int,
    loopEnabled: Boolean
): Int {
    if (itemCount <= 0) return 0
    return if (loopEnabled) {
        boundedVirtualCarouselMove(
            currentIndex = currentIndex,
            delta = delta,
            itemCount = itemCount
        ).targetIndex
    } else {
        (currentIndex + delta).coerceIn(0, itemCount - 1)
    }
}

internal fun restoredLibraryIdentityIndex(
    selectedKey: String?,
    availableKeys: List<String>
): Int {
    if (availableKeys.isEmpty()) return 0
    return selectedKey
        ?.let(availableKeys::indexOf)
        ?.takeIf { it >= 0 }
        ?: 0
}

private fun TvHistoryItem.toVideoHistoryEntity(): VideoHistoryEntity = VideoHistoryEntity(
    animeId = animeId.ifBlank { anime.id },
    animeName = anime.title,
    episodeId = episodeId.ifBlank { "cloud:$episodeIndex" },
    lastEpisodeName = episodeLabel.ifBlank { anime.currentEpisode },
    updateTime = updatedAtEpochMs.coerceAtLeast(1L),
    lastPlayTime = currentTimeSeconds.toPositionMs(),
    videoDuration = durationSeconds.toPositionMs(),
    coverUrl = anime.imageUrl,
    sourceId = sourceTypeId.ifBlank { anime.sourceId }
)

private fun Double.toPositionMs(): Long =
    takeIf { it.isFinite() && it > 0.0 }
        ?.times(1_000.0)
        ?.coerceAtMost(Long.MAX_VALUE.toDouble())
        ?.toLong()
        ?: 0L
