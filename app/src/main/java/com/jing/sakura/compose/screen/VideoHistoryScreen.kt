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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
    val content by viewModel.content.collectAsState()
    val library = content.library
    val loading by viewModel.libraryLoading.collectAsState()
    val error by viewModel.libraryError.collectAsState()
    val details by viewModel.animeDetails.collectAsState()
    val local = content.records
    val guest by viewModel.guestMode.collectAsState()
    val top = interactive()
    if (favoritesOnly && LocalTvLanguage.current == TvLanguage.English) {
        OnEnglishScheduleClockChange(top) { viewModel.refreshLibrary(favoritesOnly = true, scheduleChanged = true) }
    }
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
    val today = words("今日", "今日", "今天", en = "Today")
    val yesterday = words("昨日", "尋日", "昨天", en = "Yesterday")
    val dateName = when (filter) {
        null -> words("月曆", cn = "日历", en = "Calendar")
        calendar.today -> today
        calendar.yesterday -> yesterday
        else -> watchDate(checkNotNull(filter))
    }
    val watched = remember(history) { lastWatchedLookup(emptyList(), history.values.toList()) }
    val months = remember(library.favorites, watched, favoritesOnly) {
        if (favoritesOnly) favoriteMonthShelves(library.favorites, watched) else emptyList()
    }
    val canJump = months.size > 1
    val rows = remember(library, history, filter, favoritesOnly, dateName) {
        if (favoritesOnly) {
            months.map { NamedValue(it.title, it.videos) }
        } else {
            val lookup = (library.continueWatching + library.completedWatching).associateBy { it.sourceId + ":" + it.id }
            val finished = library.completedWatching.mapTo(mutableSetOf()) { it.sourceId + ":" + it.id }
            val shows = history.map { (key, item) ->
                val show = lookup[key] ?: item.toGuestAnimeData()
                if (filter != null) show.copy(currentEpisode = item.lastEpisodeName) else show
            }
            if (filter != null) listOfNotNull(shows.takeIf { it.isNotEmpty() }?.let { NamedValue(dateName, it) })
            else {
                val (complete, continuing) = shows.partition { it.sourceId + ":" + it.id in finished }
                buildLibraryShelves(continuing, complete, emptyList(), watched).map { NamedValue(it.title, it.videos) }
            }
        }
    }
    val enter = remember { FocusRequester() }
    val refresh = remember { FocusRequester() }
    var refreshFocused by remember { mutableStateOf(false) }
    var refreshingFrom by remember { mutableStateOf<List<NamedValue<List<AnimeData>>>?>(null) }
    var feedback by remember { mutableStateOf<RefreshFeedback?>(null) }
    val refreshing = refreshingFrom != null
    // Only restart the shelves if the user has stayed on the refresh control.
    val previousRows = remember(rows) { refreshingFrom?.takeIf { refreshFocused } }
    val shelfState = key(previousRows, filter) { rememberLazyListState() }
    var jumpTo by remember { mutableStateOf<String?>(null) }
    var selected by remember(previousRows) { mutableStateOf<AnimeData?>(null) }
    val actions = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var submitting by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val a = remember(rows, selected) {
        selected?.let { item ->
            rows.firstNotNullOfOrNull { row -> row.value.firstOrNull { it.sourceId == item.sourceId && it.id == item.id } }
        } ?: rows.firstOrNull()?.value?.firstOrNull()
    }
    fun refreshPage() { viewModel.refreshLibrary(favoritesOnly) }
    fun refreshManually() {
        if (refreshingFrom != null) return
        refresh.requestFocus()
        refreshingFrom = rows
        feedback = null
        scope.launch {
            val before = viewModel.content.value
            val request = viewModel.refreshLibrary(favoritesOnly)
            delay(550)
            request.join()
            val after = viewModel.content.value
            feedback = when {
                request.isCancelled || viewModel.libraryError.value != null || viewModel.libraryLoading.value -> RefreshFeedback.Failed
                before == after -> RefreshFeedback.Current
                else -> RefreshFeedback.Updated
            }
            refreshingFrom = null
        }
    }
    LaunchedEffect(feedback) {
        if (feedback != null) { delay(2100); feedback = null }
    }
    // A return to the foreground during the manual refresh must not start a second request.
    LaunchedEffect(top, favoritesOnly) {
        if (top && !refreshing) viewModel.refreshLibrary(favoritesOnly, returning = true)
    }
    LaunchedEffect(a, top) {
        if (a == null || !top) return@LaunchedEffect
        delay(105)
        viewModel.loadAnimeDetail(a)
        try { kotlinx.coroutines.awaitCancellation() } finally { viewModel.cancelAnimeDetailLoad(a.sourceId+":"+a.id) }
    }
    val title = if (favoritesOnly) words("收藏", en = "Favorites") else words("紀錄", cn = "记录", en = "History")
    if (a == null && filter == null && !refreshing && (loading || error != null && feedback == null)) {
        if (loading) CatalogWaiting(title) else ProgressScreen(true, retry = ::refreshPage)
        return
    }
    LaunchedEffect(jumpTo, rows) {
        val target = jumpTo ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.name == target }
        if (index >= 0) {
            shelfState.scrollToItem(index)
            withFrameNanos { }
            enter.requestFocus()
        }
        jumpTo = null
    }
    LaunchedEffect(canJump) { if (favoritesOnly && !canJump) picking = false }
    Box(Modifier.fillMaxSize().background(Ink).onPreviewKeyEvent {
        if (canJump && !picking && it.key == Key.Menu) {
            if (it.type == KeyEventType.KeyUp) picking = true
            true
        } else false
    }) {
        if (a != null) {
            val id = a.sourceId+":"+a.id
            val info = details[id] ?: a
            val h = history[id]
            var copyWidth by remember(info.imageUrl) { mutableStateOf(362.dp) }
            val previewItem = a.takeIf { railFocused && !picking && !confirm && !submitting }
            val armed = key(h?.episodeId, h?.updateTime, filter) {
                PreviewRequest(previewItem, { viewModel.preparePreview(it, h, filter) }, viewModel::cancelPreview)
            }
            val nearby = remember(rows, a) {
                rows.firstOrNull { row -> row.value.any { it === a } }?.value?.nearbyCovers(a).orEmpty()
            }
            val reveal = CinematicArt(info.imageUrl, Modifier.fillMaxSize(), preview, info.id, armed,
                hasHeader = true, nearby = nearby, posterAlternates = info.posterAlternates) { copyWidth = it }
            val watching by remember(reveal) { derivedStateOf { reveal.value > .02f } }
            val accent = artworkColor(info.imageUrl)
            val detail = { DetailActivity.startActivity(context, info, resumeEpisode = h?.lastEpisodeName.orEmpty()) }
            val record = h?.let { library.historyItems.matchingRecord(it) }
            val completed = record?.completed == true ||
                (h != null && PlaybackCompletionPolicy.isComplete(h.lastPlayTime, h.videoDuration))
            Column(Modifier.padding(start = Margin, top = 74.dp).width(516.dp).height(188.dp),
                verticalArrangement = Arrangement.Center) {
                Caption(if (h != null) words("上次觀看","上次睇到", en = "Last watched") + "    " + h.lastEpisodeName else words("我的收藏","我嘅收藏", en = "My favorites"))
                Spacer(Modifier.height(5.dp))
                // Directional navigation stays immediate. Only a replacement under
                // the same selection (e.g. a new first title on return) transitions.
                val duration = motion(240)
                key(filter, selected?.sourceId, selected?.id) {
                    AnimatedContent(info, contentKey = { it.sourceId to it.id }, transitionSpec = {
                        (fadeIn(tween(duration)) + slideInVertically(tween(duration)) { it / 10 })
                            .togetherWith(fadeOut(tween(duration / 2))).using(null)
                    }, label = "library title") { show ->
                        Column {
                            val english = show.englishEntry()
                            ArtworkTitle(english?.title ?: show.title, copyWidth, accent, Modifier.width(copyWidth), large = 32)
                            val summary = english?.summary ?: show.description.ifBlank { listOf(show.year, show.tags).joinToString("  ") }
                            Caption(summary.replace('\n', ' '), Modifier.width(copyWidth).height(45.dp), lines = 2)
                        }
                    }
                }
                if (h != null && h.videoDuration > 0) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { (h.lastPlayTime.toFloat()/h.videoDuration).coerceIn(0f,1f) },
                        modifier = Modifier.width(275.dp), color = accent, trackColor = Tile, drawStopIndicator = {})
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier.focusProperties { down = enter; up = if (favoritesOnly && !canJump) refresh else picker }.focusGroup()) {
                    val label = when {
                        submitting -> words("載入中…", en = "Loading…")
                        completed && record != null && (record.pairedNext != null ||
                            !record.guardedNext && record.episodeIndex + 1 < record.episodeCount) -> words("播放下一集", en = "Play next")
                        completed -> words("播放", en = "Play")
                        else -> words("繼續觀看","繼續睇", en = "Resume")
                    }
                    if (h != null) Action(label, Modifier.focusRequester(actions), Icons.Rounded.PlayArrow) {
                        if (!submitting) {
                            submitting = true
                            scope.launch {
                                try {
                                    val video = try { viewModel.resume(a, h, filter) }
                                        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                                        catch (_: Exception) { null }
                                    if (TvSession.awake.value && TvSession.foreground.value === context) {
                                        if (video != null) PlaybackActivity.startActivity(context, video) else detail()
                                    }
                                } finally { submitting = false }
                            }
                        }
                    }
                    Action(words("詳情", en = "Details"), if (h == null) Modifier.focusRequester(actions) else Modifier,
                        Icons.Rounded.Info) { detail() }
                    if (!favoritesOnly && guest && h != null) Action(words("移除", en = "Remove"), icon = Icons.Rounded.Delete) { confirm = true }
                }
            }
            if (confirm) ConfirmChoice(words("移除這筆觀看記錄？","移除呢筆觀看記錄？", en = "Remove from history?"), { confirm = false }) {
                confirm = false
                selected = null
                viewModel.deleteHistoryByAnimeId(a.id, a.sourceId)
                refresh.requestFocus()
            }
            key(previousRows) {
                Shelves(rows, Modifier.padding(top = 540.dp - HomeShelfHeight).fillMaxSize().onFocusChanged { railFocused = it.hasFocus },
                    enter, actions, { selected = it }, previewActive = watching, previousRows = previousRows, state = shelfState) {
                    val key = it.sourceId + ":" + it.id
                    DetailActivity.startActivity(context, details[key] ?: it, resumeEpisode = history[key]?.lastEpisodeName.orEmpty())
                }
            }
        } else {
            val empty = when {
                favoritesOnly -> words("尚未收藏作品", "仲未收藏作品", en = "No favorites yet")
                filter != null -> words("當天沒有觀看紀錄", "嗰日冇睇過動畫", en = "Nothing watched on this day")
                else -> words("尚無觀看紀錄", "仲未睇過動畫", en = "No watch history yet")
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
            if (canJump) {
                Spacer(Modifier.width(16.dp))
                Action(words("跳至月份", en = "Go to month"), Modifier.focusRequester(picker), Icons.Rounded.CalendarMonth, compact = true) {
                    picking = true
                }
            } else if (!favoritesOnly) {
                Spacer(Modifier.width(16.dp))
                Action(words("全部", en = "All"), compact = true, selected = filter == null) { filter = null; selected = null }
                Action(today, compact = true, selected = filter == calendar.today) { filter = calendar.today; selected = null }
                Action(yesterday, compact = true, selected = filter == calendar.yesterday) { filter = calendar.yesterday; selected = null }
                Action(if (filter == null || filter == calendar.today || filter == calendar.yesterday) words("月曆", cn = "日历", en = "Calendar") else dateName,
                    Modifier.focusRequester(picker), Icons.Rounded.CalendarMonth, compact = true,
                    selected = filter != null && filter != calendar.today && filter != calendar.yesterday) { picking = true }
            }
            Spacer(Modifier.weight(1f))
            LibraryRefresh(Modifier.focusRequester(refresh).onFocusChanged { refreshFocused = it.isFocused },
                refreshing, feedback, ::refreshManually)
        }
        if (picking && canJump) FavoriteMonthPicker(months, shelfState.firstVisibleItemIndex, { picking = false }) {
            picking = false
            jumpTo = it.title
        }
        if (picking && !favoritesOnly) HistoryCalendar(calendar, filter, byDate.keys, { picking = false }) { day ->
            filter = day
            selected = null
            picking = false
        }
        BackHandler(!picking && !confirm && filter != null) { filter = null; selected = null }
        BackHandler(canJump && railFocused && !picking && shelfState.canScrollBackward) { picker.requestFocus() }
        TakeFocus(if (a != null) actions else if (favoritesOnly) refresh else picker)
    }
}

internal enum class RefreshFeedback { Updated, Current, Failed }

@Composable
internal fun LibraryRefresh(
    modifier: Modifier, refreshing: Boolean, feedback: RefreshFeedback?, onClick: () -> Unit
) {
    val label = words("重新整理", "重新載入", "刷新", en = "Refresh")
    val message = when {
        refreshing -> words("更新中…", en = "Updating…")
        feedback == RefreshFeedback.Current -> words("已是最新", "已經係最新", en = "Up to date")
        feedback == RefreshFeedback.Updated -> words("已更新", en = "Updated")
        feedback == RefreshFeedback.Failed -> words("更新失敗，請重試", "更新失敗，請再試", en = "Update failed. Try again.")
        else -> null
    }
    val fade = motion(140)
    AnimatedContent(message, transitionSpec = {
        fadeIn(tween(fade)) togetherWith fadeOut(tween(fade))
    }, contentAlignment = Alignment.CenterEnd, label = "refresh result") { text ->
        if (text != null) Caption(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 14)
    }
    val rotation = remember { Animatable(0f) }
    val duration = motion(550)
    LaunchedEffect(refreshing, duration) {
        if (refreshing && duration > 0) {
            rotation.animateTo(360f, infiniteRepeatable(tween(duration, easing = LinearEasing)))
        } else rotation.snapTo(0f)
    }
    Box(modifier.size(40.dp).trackPill(LocalPillTrack.current) {}
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Refresh, label, Modifier.size(24.dp).graphicsLayer { rotationZ = rotation.value }, tint = Color.White)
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
