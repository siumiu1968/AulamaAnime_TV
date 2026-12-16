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

import androidx.compose.runtime.saveable.rememberSaveable
import com.jing.sakura.history.*
import com.jing.sakura.player.PlaybackActivity
import com.jing.sakura.player.PlaybackCompletionPolicy
import com.jing.sakura.home.lastWatchedLookup
import com.jing.sakura.compose.common.boundedVirtualCarouselMove

@Composable fun VideoHistoryScreen(viewModel: HistoryViewModel, favoritesOnly: Boolean = false) {
    val context = LocalContext.current
    val library by viewModel.library.collectAsState()
    val loading by viewModel.libraryLoading.collectAsState()
    val error by viewModel.libraryError.collectAsState()
    val details by viewModel.animeDetails.collectAsState()
    val local by viewModel.records.collectAsState()
    val guest by viewModel.guestMode.collectAsState()
    val top = interactive()
    val preview by viewModel.preview.collectAsState()
    var railFocused by remember { mutableStateOf(false) }
    val calendar = remember(top, loading) { WatchCalendar(System.currentTimeMillis()) }
    var filter by rememberSaveable { mutableStateOf<Int?>(null) }
    var picking by remember { mutableStateOf(false) }
    val picker = remember { FocusRequester() }
    val byDate = remember(calendar, library, guest, local) {
        val remote = library.historyItems.map { it.toVideoHistoryEntity() }
        val ids = remote.mapTo(mutableSetOf()) { it.sourceId to it.animeId }
        calendar.byDate(remote + if (guest) local else local.filter { it.sourceId to it.animeId in ids })
    }
    val history = remember(byDate, filter) {
        (filter?.let { byDate[it].orEmpty() } ?: byDate.values.flatten().sortedByDescending { it.updateTime }).latestPerShow()
    }
    val today = words("今日", "今日", "今天")
    val yesterday = words("昨日", "尋日", "昨天")
    val dateName = when (filter) {
        null -> words("月曆", cn = "日历")
        calendar.today -> today
        calendar.yesterday -> yesterday
        else -> watchDate(checkNotNull(filter))
    }
    val rows = remember(library, history, filter, favoritesOnly, dateName) {
        val watched = lastWatchedLookup(emptyList(), history.values.toList())
        if (favoritesOnly) {
            favoriteMonthShelves(library.favorites, watched).map { NamedValue(it.title, it.videos) }
        } else {
            val lookup = (library.continueWatching + library.completedWatching).associateBy { it.sourceId + ":" + it.id }
            val finished = library.completedWatching.mapTo(mutableSetOf()) { it.sourceId + ":" + it.id }
            val shows = history.map { (key, item) -> lookup[key] ?: item.toGuestAnimeData() }
            if (filter != null) listOfNotNull(shows.takeIf { it.isNotEmpty() }?.let { NamedValue(dateName, it) })
            else {
                val (complete, continuing) = shows.partition { it.sourceId + ":" + it.id in finished }
                buildLibraryShelves(continuing, complete, emptyList(), watched).map { NamedValue(it.title, it.videos) }
            }
        }
    }
    val enter = remember { FocusRequester() }
    val refresh = remember { FocusRequester() }
    var selected by remember { mutableStateOf<AnimeData?>(null) }
    val actions = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var submitting by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val a = remember(rows, selected) {
        selected?.let { item ->
            rows.firstNotNullOfOrNull { row -> row.value.firstOrNull { it.sourceId == item.sourceId && it.id == item.id } }
        } ?: rows.firstOrNull()?.value?.firstOrNull()
    }
    fun refreshPage() = viewModel.refreshLibrary(favoritesOnly)
    LaunchedEffect(top, favoritesOnly) { if (top) refreshPage() }
    LaunchedEffect(a, top) {
        if (a == null || !top) return@LaunchedEffect
        delay(105)
        viewModel.loadAnimeDetail(a)
        try { kotlinx.coroutines.awaitCancellation() } finally { viewModel.cancelAnimeDetailLoad(a.sourceId+":"+a.id) }
    }
    val title = if (favoritesOnly) words("收藏") else words("紀錄", cn = "记录")
    if (a == null && filter == null && (loading || error != null)) {
        if (loading) CatalogWaiting(title) else ProgressScreen(true, retry = ::refreshPage)
        return
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
        if (a != null) {
            val id = a.sourceId+":"+a.id
            val info = details[id] ?: a
            val h = history[id]
            var copyWidth by remember(info.imageUrl) { mutableStateOf(362.dp) }
            val previewItem = a.takeIf { railFocused && !picking && !confirm && !submitting }
            val armed = key(h?.episodeId, h?.updateTime) {
                PreviewRequest(previewItem, { viewModel.preparePreview(it, h) }, viewModel::cancelPreview)
            }
            val nearby = remember(rows, a) {
                rows.firstOrNull { row -> row.value.any { it === a } }?.value?.nearbyCovers(a).orEmpty()
            }
            val reveal = CinematicArt(info.imageUrl, Modifier.fillMaxSize(), preview, info.id, armed,
                hasHeader = true, nearby = nearby) { copyWidth = it }
            val watching by remember(reveal) { derivedStateOf { reveal.value > .02f } }
            val accent = artworkColor(info.imageUrl)
            val detail = { DetailActivity.startActivity(context, info, resumeEpisode = h?.lastEpisodeName.orEmpty()) }
            val record = h?.let { library.historyItems.matchingRecord(it) }
            val completed = record?.completed == true ||
                (h != null && PlaybackCompletionPolicy.isComplete(h.lastPlayTime, h.videoDuration))
            Column(Modifier.padding(start = Margin, top = 74.dp).width(516.dp).height(188.dp),
                verticalArrangement = Arrangement.Center) {
                Caption(if (h != null) words("上次觀看","上次睇到") + "    " + h.lastEpisodeName else words("我的收藏","我嘅收藏"))
                Spacer(Modifier.height(5.dp))
                ArtworkTitle(info.title, copyWidth, accent, Modifier.width(copyWidth), large = 32)
                val summary = info.description.ifBlank { listOf(info.year, info.tags).joinToString("  ") }
                Caption(summary.replace('\n', ' '), Modifier.width(copyWidth).height(45.dp)
                    .graphicsLayer { alpha = 1f - reveal.value }, lines = 2)
                if (h != null && h.videoDuration > 0) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { (h.lastPlayTime.toFloat()/h.videoDuration).coerceIn(0f,1f) },
                        modifier = Modifier.width(275.dp), color = accent, trackColor = Tile)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier.focusProperties { down = enter; up = if (favoritesOnly) refresh else picker }.focusGroup()) {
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
                    if (!favoritesOnly && guest && h != null) Action(words("移除"), icon = Icons.Rounded.Delete) { confirm = true }
                }
            }
            if (confirm) ConfirmChoice(words("移除這筆觀看記錄？","移除呢筆觀看記錄？"), { confirm = false }) {
                confirm = false
                selected = null
                viewModel.deleteHistoryByAnimeId(a.id, a.sourceId)
                refresh.requestFocus()
            }
            Shelves(rows, Modifier.padding(top = 540.dp - HomeShelfHeight).fillMaxSize().onFocusChanged { railFocused = it.hasFocus },
                enter, actions, { selected = it }, previewActive = watching) {
                val key = it.sourceId + ":" + it.id
                DetailActivity.startActivity(context, details[key] ?: it, resumeEpisode = history[key]?.lastEpisodeName.orEmpty())
            }
        } else {
            val empty = when {
                favoritesOnly -> words("尚未收藏作品", "仲未收藏作品")
                filter != null -> words("當天沒有觀看紀錄", "嗰日冇睇過動畫")
                else -> words("尚無觀看紀錄", "仲未睇過動畫")
            }
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(if (favoritesOnly) Icons.Rounded.BookmarkBorder else Icons.Rounded.History, null,
                    Modifier.size(46.dp), tint = Fog)
                Spacer(Modifier.height(14.dp))
                Heading(empty, 20, color = Fog)
            }
        }
        SlidingRow(Modifier.fillMaxWidth().height(80.dp).padding(horizontal = Margin), large = true,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageTitle(title)
            if (!favoritesOnly) {
                Spacer(Modifier.width(16.dp))
                Action(words("全部"), compact = true, selected = filter == null) { filter = null; selected = null }
                Action(today, compact = true, selected = filter == calendar.today) { filter = calendar.today; selected = null }
                Action(yesterday, compact = true, selected = filter == calendar.yesterday) { filter = calendar.yesterday; selected = null }
                Action(if (filter == null || filter == calendar.today || filter == calendar.yesterday) words("月曆", cn = "日历") else dateName,
                    Modifier.focusRequester(picker), Icons.Rounded.CalendarMonth, compact = true,
                    selected = filter != null && filter != calendar.today && filter != calendar.yesterday) { picking = true }
            }
            Spacer(Modifier.weight(1f))
            Action(words("重新整理","重新載入"), Modifier.focusRequester(refresh), Icons.Rounded.Refresh, compact = true,
                onClick = ::refreshPage)
        }
        if (picking) HistoryCalendar(calendar, filter, byDate.keys, { picking = false }) { day ->
            filter = day
            selected = null
            picking = false
        }
        BackHandler(!picking && !confirm && filter != null) { filter = null; selected = null }
        TakeFocus(if (a != null) actions else if (favoritesOnly) refresh else picker,
            token = favoritesOnly && a == null)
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
