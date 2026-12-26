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
import com.jing.sakura.TvAudio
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

import com.jing.sakura.search.SearchResultViewModel
import com.jing.sakura.search.searchResultTitle
import androidx.compose.foundation.lazy.grid.*
import androidx.paging.LoadState
import androidx.paging.compose.*

@Composable fun SearchResultScreen(viewModel: SearchResultViewModel) {
    val context = LocalContext.current
    val results = viewModel.pager.collectAsLazyPagingItems()
    val saved by viewModel.favoriteIds.collectAsState()
    val ready by viewModel.favoritesReady.collectAsState()
    val error by viewModel.favoriteError.collectAsState()
    val busy by viewModel.busyIds.collectAsState()
    var remove by remember { mutableStateOf<AnimeData?>(null) }
    val live = interactive()
    LaunchedEffect(live) { if (live) viewModel.refreshFavorites() }
    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Margin,vertical = 25.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            Heading(searchResultTitle(viewModel.keyword, LocalTvLanguage.current),25,Modifier.weight(1f),true)
            if (error.isNotEmpty()) Caption(localizedText(error), color = Rose)
            else if (ready) Caption(words("長按 OK 收藏或移除","撳實 OK 收藏或移除", en = "Hold OK to save or remove"))
        }
        CatalogGrid(results,saved,hold = { a ->
            if (ready && a.id !in busy) {
                if (a.id in saved) remove = a else viewModel.toggleFavorite(a)
            }
        }) { DetailActivity.startActivity(context,it,viewModel.sourceId) }
    }
    remove?.let { a -> ConfirmChoice(words("移除收藏？", en = "Remove from favorites?"),{remove = null}) { viewModel.toggleFavorite(a); remove = null } }
}

@Composable internal fun CatalogGrid(data: LazyPagingItems<AnimeData>, saved: Set<String> = emptySet(),
    header: DiscoverFilter? = null,
    hold: ((AnimeData)->Unit)? = null, open: (AnimeData)->Unit) {
    val refresh = data.loadState.refresh
    val first = remember { FocusRequester() }
    if (data.itemCount == 0) {
        if (refresh is LoadState.NotLoading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Caption(words("找不到符合的作品","搵唔到相符嘅作品", en = "No matching titles"),size = 19)
        } else if (refresh is LoadState.Error) ProgressScreen(true) { data.retry() }
        else CatalogWaiting()
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        // The grid distributes leftover pixels between columns. Use one shared height
        // so changing column never changes the vertical focus target.
        val gap = 15.dp
        val cardHeight = (maxWidth - Margin * 2 - gap * (CatalogColumns - 1)) / CatalogColumns / .71f
        val state = rememberLazyGridState()
        // Track actual focus transfers. Some remotes deliver key-up before the grid settles.
        var focusedPoster by remember(state) { mutableIntStateOf(-1) }
        val mounted = remember(state) { mutableMapOf<Int, FocusRequester>() }
        val scope = rememberCoroutineScope()
        var moving by remember(state) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        val firstVisible by remember(state) {
            derivedStateOf { state.layoutInfo.visibleItemsInfo.isNotEmpty() }
        }
        val entrance = rememberPosterEntrance(minOf(2 * CatalogColumns, data.itemCount), firstVisible, CatalogColumns)
        val start = remember(state, entrance, firstVisible) { state.firstVisibleItemIndex }
        val top = if (header != null) DiscoverHeaderHeight else 0.dp
        val grid = if (header != null) Modifier.discoverHeaderFade(state, header) else Modifier
        LazyVerticalGrid(GridCells.Fixed(CatalogColumns), grid.fillMaxSize()
            .onFocusChanged { if (!it.hasFocus) focusedPoster = -1 }, state = state,
            contentPadding = PaddingValues(start = Margin, end = Margin, top = top + 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            items(data.itemCount) { i ->
                data[i]?.let { item ->
                    val requester = when {
                        header != null && i < CatalogColumns -> header.firstRow[i]
                        header != null -> remember(i) { FocusRequester() }
                        i == 0 -> first
                        else -> null
                    }
                    val m = if (requester != null) Modifier.focusRequester(requester) else Modifier
                    if (header != null && requester != null) {
                        DisposableEffect(i, requester) {
                            mounted[i] = requester
                            onDispose { mounted.remove(i) }
                        }
                    }
                    Poster(item, m.height(cardHeight).enterPoster(entrance, i - start)
                        .focusProperties { if (i < CatalogColumns && header != null) up = header.button }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            entrance?.finish()
                            if (header == null) return@onPreviewKeyEvent false
                            val step = when (event.key) {
                                Key.DirectionDown -> 1
                                Key.DirectionUp -> -1
                                else -> {
                                    moving?.cancel()
                                    return@onPreviewKeyEvent false
                                }
                            }
                            if (moving?.isActive == true) return@onPreviewKeyEvent true
                            val rowStart = (i / CatalogColumns + step) * CatalogColumns
                            if (rowStart < 0) return@onPreviewKeyEvent false // filter button
                            val last = data.itemCount - 1
                            if (rowStart + header.column > last && !data.loadState.append.endOfPaginationReached) {
                                if (data.loadState.append is LoadState.Error) return@onPreviewKeyEvent false
                                if (last >= 0) data[last] // request the next page without sliding sideways
                                return@onPreviewKeyEvent true
                            }
                            if (rowStart > last) return@onPreviewKeyEvent true
                            val target = minOf(rowStart + header.column, last)
                            // Keep a logical column while the focused card scales and the grid scrolls.
                            val next = mounted[target]
                            if (next != null) next.requestFocus()
                            else moving = scope.launch {
                                withFrameNanos { }
                                if (focusedPoster != i || target >= data.itemCount) return@launch
                                if (mounted[target] == null) state.scrollToItem(target)
                                if (focusedPoster == i) mounted[target]?.requestFocus()
                            }
                            true
                        },
                        onFocus = {
                            val previous = focusedPoster
                            focusedPoster = i
                            if (previous >= 0 && previous != i)
                                TvAudio.movePoster(i - previous)
                            if (header != null && (previous < 0 || previous / CatalogColumns == i / CatalogColumns))
                                header.column = i % CatalogColumns
                        },
                        showYear = header == null && item.sourceId == com.jing.sakura.repo.EnglishSource.ID,
                        badge = if (item.id in saved) words("已收藏", en = "Saved") else item.newEpisodeBadge,
                        onLongClick = hold?.let { { it(item) } }) { open(item) }
                }
            }
            if (data.loadState.append is LoadState.Error) item {
                Action(words("重新嘗試", en = "Retry"),onClick = { data.retry() })
            } else if (data.loadState.append is LoadState.Loading) item { Caption(words("載入中…", en = "Loading…")) }
        }
        if (header==null) TakeFocus(first)
    }
}
