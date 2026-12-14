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

import com.jing.sakura.detail.DetailPageViewModel
import com.jing.sakura.detail.relatedAnimeKey
import com.jing.sakura.extend.showShortToast
import com.jing.sakura.auth.favoriteEpisodeNumber
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.player.PlaybackActivity
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid

@Composable
fun DetailScreen(
    viewModel: DetailPageViewModel, initialTitle: String = "", initialImageUrl: String = "",
    initialDescription: String = "", initialTags: String = "", initialEpisodeInfo: String = "",
    initialResumeEpisode: String = ""
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val state by viewModel.detailPageData.collectAsState()
    val history = viewModel.latestProgress.collectAsState().value.getOrNull()
    val fav by viewModel.favoriteUiState.collectAsState()
    val progress by viewModel.episodeProgress.collectAsState()
    val rating by viewModel.ratingState.collectAsState()
    val active = interactive()
    LaunchedEffect(viewModel) { viewModel.favoriteErrors.collect(context::showShortToast) }
    LaunchedEffect(active) { if (active) viewModel.fetchHistory() }
    val data = state.getOrNull()
    val focus = remember { FocusRequester() }
    val selector = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    var dialog by remember { mutableStateOf("") }
    var reverse by remember { mutableStateOf(false) }
    var related by remember { mutableStateOf<AnimeData?>(null) }
    val preview by viewModel.relatedPreviewState.collectAsState()
    val summaries by viewModel.relatedDescriptions.collectAsState()
    PreviewRequest(related?.takeIf { dialog.isEmpty() }, viewModel::prepareRelatedPreview, viewModel::cancelRelatedPreview)
    LaunchedEffect(related, active) { if (active) { delay(160); related?.let(viewModel::loadRelatedDescription) } }
    BackHandler(related != null && dialog.isEmpty()) { related = null; focus.requestFocus() }
    if (data == null) {
        if (state is Resource.Error || initialTitle.isBlank()) ProgressScreen(state is Resource.Error, viewModel::loadData)
        else Box(Modifier.fillMaxSize().background(Ink)) {
            CinematicArt(initialImageUrl, Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.CenterStart).padding(start = Margin).width(475.dp)) {
                Heading(initialTitle, 30)
                Caption(initialDescription.ifBlank { initialTags }, lines = 3)
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(Modifier.width(134.dp), color = Rose, trackColor = Tile)
            }
        }
        return
    }
    val lines = data.playLists
    var chosen by remember(data.animeId) { mutableIntStateOf(-1) }
    val line = chosen.takeIf { it in lines.indices } ?: lines.indexOfFirst { p ->
        p.episodeList.any { it.episodeId == history?.episodeId }
    }.takeIf { it >= 0 } ?: data.defaultPlayListIndex.takeIf { lines.getOrNull(it)?.episodeList?.isNotEmpty() == true }
        ?: lines.indexOfFirst { it.episodeList.isNotEmpty() }.coerceAtLeast(0)
    val episodes = lines.getOrNull(line)?.episodeList.orEmpty()
    val resume = episodes.indexOfFirst { it.episodeId == history?.episodeId }.takeIf { it >= 0 }
        ?: episodes.indexOfFirst { it.episode == initialResumeEpisode && it.episode.isNotBlank() }.takeIf { it >= 0 }
        ?: data.lastPlayEpisodePosition.takeIf { it.first == line && it.second in episodes.indices }?.second ?: 0
    fun play(index: Int) {
        if (index in episodes.indices) PlaybackActivity.startActivity(context, NavigateToPlayerArg(
            data.animeName, data.animeId, data.imageUrl, index, episodes, viewModel.sourceId,
            playlists = lines, playlistIndex = line
        ))
    }
    val pick = related
    Box(Modifier.fillMaxSize().background(Ink)) {
        CinematicArt(pick?.imageUrl ?: data.imageUrl, Modifier.fillMaxWidth().height(408.dp), preview, pick?.id.orEmpty())
        Column(Modifier.fillMaxSize().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Column(Modifier.padding(start = Margin).width(397.dp).height(151.dp), verticalArrangement = Arrangement.Center) {
                if (pick == null) {
                    Caption(data.infoList.filter { it.length < 22 }.distinct().take(6).joinToString("    ").ifBlank { initialEpisodeInfo })
                    Spacer(Modifier.height(8.dp))
                    Heading(data.animeName, 31, Modifier.fillMaxWidth(), true, artworkColor(data.imageUrl))
                    Spacer(Modifier.height(8.dp))
                    Caption(data.description.ifBlank { initialDescription }, Modifier.width(446.dp), 3)
                } else HeroText(pick, summaries[relatedAnimeKey(pick, viewModel.sourceId)] ?: pick.description, Modifier.fillMaxWidth())
            }
            Row(Modifier.padding(start = Margin).onFocusChanged { if (it.hasFocus) related = null }.focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (episodes.isNotEmpty()) {
                    val playing = history?.episodeId == episodes[resume].episodeId
                    val label = (if (playing) words("繼續觀看","繼續睇") else words("播放")) + "  " + episodes[resume].episode
                    Action(label, Modifier.widthIn(max = 215.dp).focusRequester(focus), Icons.Rounded.PlayArrow) { play(resume) }
                }
                Action(if (fav.isFavorite) words("已收藏") else words("收藏"),
                    if (episodes.isEmpty()) Modifier.focusRequester(focus) else Modifier,
                    if (fav.isFavorite) Icons.Rounded.Check else Icons.Rounded.Add, selected = fav.isFavorite) {
                    if (!fav.isUpdating && !fav.isLoading) viewModel.toggleFavorite(data)
                }
                Action(words("簡介"), icon = Icons.Rounded.Info) { dialog = "about" }
                if (rating.available) Action(if (rating.score > 0) "${rating.score} / 5" else words("評分"), icon = Icons.Rounded.Star) { dialog = "rate" }
            }
            Row(Modifier.padding(start = Margin).onFocusChanged { if (it.hasFocus) related = null }.focusGroup(), verticalAlignment = Alignment.CenterVertically) {
                if (lines.isNotEmpty()) Action(lines[line].name, Modifier.focusRequester(selector).widthIn(max = 210.dp), Icons.Rounded.ExpandMore, compact = true) { dialog = "line" }
                if (episodes.isNotEmpty()) {
                    Action(if (reverse) words("倒序") else words("正序"), icon = Icons.Rounded.SwapVert, compact = true) { reverse = !reverse }
                    Action(words("全部集數") + "  ${episodes.size}", compact = true) { dialog = "episodes" }
                } else Caption(words("暫無可播放集數","未有得播"))
            }
            if (episodes.isNotEmpty()) key(line, reverse, resume) {
                val position = if (reverse) episodes.lastIndex - resume else resume
                LazyRow(Modifier.onFocusChanged { if (it.hasFocus) related = null }.focusGroup(),
                    state = rememberLazyListState(position), horizontalArrangement = Arrangement.spacedBy(9.dp),
                    contentPadding = PaddingValues(horizontal = Margin, vertical = 4.dp)) {
                    items(episodes.size) { i ->
                        val idx = if (reverse) episodes.lastIndex-i else i
                        val ep = episodes[idx]
                        Frame(Modifier.size(102.dp, 44.dp), {}, { play(idx) }) { focused ->
                            val fraction = progress[favoriteEpisodeNumber(ep.episode)]?.coerceIn(0f,1f) ?: 0f
                            if (focused) Box(Modifier.fillMaxSize().background(Color.White))
                            Caption(ep.episode, Modifier.align(Alignment.Center).padding(horizontal = 5.dp),
                                color = if (focused) Ink else if (idx == resume) Rose else Color.White)
                            if (fraction > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(fraction).height(4.dp).background(Rose))
                        }
                    }
                }
            }
            if (data.otherAnimeList.isNotEmpty()) {
                Heading(words("相關作品","你可能都鍾意"), 18, Modifier.padding(start = Margin))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = Margin, vertical = 5.dp)) {
                    items(data.otherAnimeList) { anime ->
                        Poster(anime, Modifier.size(111.dp, 156.dp), onFocus = { related = anime }) {
                            DetailActivity.startActivity(context, anime, anime.sourceId.ifBlank { viewModel.sourceId })
                        }
                    }
                }
            }
        }
        TakeFocus(focus, data.animeId)
    }
    fun close() { dialog = "" }
    if (dialog == "episodes") Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Ink.copy(.98f)).padding(Margin)) {
            Heading(data.animeName, 24, scroll = true)
            Spacer(Modifier.height(18.dp))
            LazyVerticalGrid(GridCells.Fixed(7), state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(if (reverse) episodes.lastIndex-resume else resume),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                items(episodes.size) { i ->
                    val idx = if (reverse) episodes.lastIndex-i else i
                    Action(episodes[idx].episode, if (idx == resume) Modifier.focusRequester(panelFocus) else Modifier,
                        selected = idx == resume) { close(); play(idx) }
                    if (idx == resume) TakeFocus(panelFocus)
                }
            }
        }
    }
    if (dialog == "line") Panel(words("播放線路"), ::close) {
        lines.forEachIndexed { index, p ->
            Action(p.name + "    " + (if (p.episodeList.isEmpty()) words("暫不可用") else "${p.episodeList.size} 集"),
                if (index == line) Modifier.fillMaxWidth().focusRequester(panelFocus) else Modifier.fillMaxWidth(),
                if (index == line) Icons.Rounded.Check else null) { if (p.episodeList.isNotEmpty()) { chosen = index; close() } }
        }
        TakeFocus(panelFocus)
    }
    if (dialog == "rate") Panel(words("為作品評分"), ::close) {
        for (n in 5 downTo 1) Action("★".repeat(n), if (n == rating.score.coerceIn(1,5)) Modifier.fillMaxWidth().focusRequester(panelFocus) else Modifier.fillMaxWidth(),
            selected = n == rating.score) { scope.launch { viewModel.saveRating(data, n) }; close() }
        TakeFocus(panelFocus)
    }
    if (dialog == "about") Panel(words("作品簡介"), ::close) {
        Action(words("返回"), Modifier.focusRequester(panelFocus), onClick = ::close)
        Caption(data.animeName, lines = 4, size = 19, color = Color.White)
        Caption(data.infoList.joinToString("    "), lines = 12)
        Caption(data.description, Modifier.focusable(), Int.MAX_VALUE, 16, Color.White)
        TakeFocus(panelFocus)
    }
}
internal fun playbackLineAvailabilityText(playlist: AnimePlayList): String =
    if (playlist.episodeList.isEmpty()) "不可用 · 未有可播放集數"
    else "可用 · ${playlist.episodeList.size} 集"
