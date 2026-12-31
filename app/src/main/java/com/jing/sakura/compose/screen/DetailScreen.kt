@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.jing.sakura.compose.theme.TvDialog
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.TvAudio
import com.jing.sakura.detail.FavoriteUiState
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.rememberPosterImageRequest
import com.jing.sakura.compose.common.rememberReducedMotion
import com.jing.sakura.data.*
import com.jing.sakura.detail.DetailActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

import com.jing.sakura.detail.DetailPageViewModel
import com.jing.sakura.detail.DetailWatchState
import com.jing.sakura.detail.DetailSuggestionRow
import com.jing.sakura.detail.detailMetadata
import com.jing.sakura.detail.detailProgressNumber
import com.jing.sakura.detail.detailPlayerArg
import com.jing.sakura.detail.detailSuggestionRow
import com.jing.sakura.detail.isUpcomingStatus
import com.jing.sakura.detail.relatedAnimeKey
import com.jing.sakura.extend.showShortToast
import com.jing.sakura.player.PlaybackActivity
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.player.DetailEpisodeWarmup
import com.jing.sakura.SakuraApplication
import okhttp3.OkHttpClient
import org.koin.compose.koinInject
import org.koin.core.qualifier.qualifier
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun DetailScreen(
    viewModel: DetailPageViewModel, initialTitle: String = "", initialImageUrl: String = "",
    initialDescription: String = "", initialTags: String = "", initialEpisodeInfo: String = "",
    initialResumeEpisode: String = "", initialTitleTop: Float = -1f, fromFeatured: Boolean = false,
    initialTitleWidth: Float = -1f, initialPosterAlternates: List<String>? = null
) {
    val context = LocalContext.current
    var returnCount by remember { mutableIntStateOf(0) }
    val playerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            returnCount++
        }
    }
    val state by viewModel.detailPageData.collectAsState()
    val watch by viewModel.watchState.collectAsState()
    val fav by viewModel.favoriteUiState.collectAsState()
    val rating by viewModel.ratingState.collectAsState()
    val active = interactive()
    LaunchedEffect(viewModel) {
        viewModel.favoriteErrors.collect {
            val lang = com.jing.sakura.compose.common.TvLanguagePreferences.get(context).language.value
            context.showShortToast(com.jing.sakura.compose.common.ChineseText.convert(it, lang))
        }
    }
    var visited by remember(viewModel) { mutableStateOf(false) }
    LaunchedEffect(viewModel, active) {
        if (active) {
            if (visited) viewModel.fetchHistory()
            visited = true
            viewModel.loadRating(cacheOnly = true)
        }
    }
    val data = state.getOrNull()
    LaunchedEffect(viewModel, active, data?.animeId) {
        if (active && data != null) viewModel.observeSeriesStatus()
    }
    val english = if (LocalTvLanguage.current == TvLanguage.English) LocalEnglishCatalog.current.display(
        id = if (viewModel.sourceId == CycaniSource.SOURCE_ID) viewModel.animeId else "",
        title = data?.animeName ?: initialTitle, summary = data?.description ?: initialDescription
    ) else null
    val homeWidth = initialTitleWidth.takeIf { it > 0f }?.dp
    var copyWidth by remember(initialImageUrl, homeWidth) { mutableStateOf(homeWidth ?: 362.dp) }
    val focus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    var showEpisodes by remember { mutableStateOf(false) }
    var reverse by remember { mutableStateOf(false) }
    val picks by viewModel.detailPicks.collectAsState()
    var browsing by remember(viewModel) { mutableStateOf<DetailSuggestionRow?>(null) }
    val suggestions = detailSuggestionRow(data?.otherAnimeList.orEmpty(), picks, browsing)
    val related = suggestions.selected
    val preview by viewModel.relatedPreviewState.collectAsState()
    val summaries by viewModel.relatedDescriptions.collectAsState()
    val expansion = remember(data?.animeId) { DetailExpansion() }
    val armed = PreviewRequest(related?.takeIf { !showEpisodes && !expansion.active }, viewModel::prepareRelatedPreview, viewModel::cancelRelatedPreview)
    LaunchedEffect(related, active) { if (active) { delay(160); related?.let(viewModel::loadRelatedDescription) } }
    // No resume choice is needed to read an announcement or save it.
    val history = watch ?: if (data?.hasEpisodes == false) remember { DetailWatchState() } else null
    if (data == null || history == null) {
        if (state is Resource.Error || initialTitle.isBlank()) ProgressScreen(state is Resource.Error, retry = viewModel::loadData)
        else Box(Modifier.fillMaxSize().background(Ink)) {
            CinematicArt(initialImageUrl, Modifier.fillMaxSize(), posterAlternates = initialPosterAlternates) { copyWidth = it }
            val accent = artworkColor(initialImageUrl)
            val initialMeta = remember(initialEpisodeInfo, initialTags) {
                listOf(detailMetadata(emptyList(), initialEpisodeInfo, null), initialTags)
                    .filter(String::isNotBlank).joinToString("   ·   ")
            }
            DetailHeading(english?.title ?: initialTitle, initialMeta,
                english?.summary ?: initialDescription, accent, initialTitleTop, copyWidth, fromFeatured = fromFeatured, homeWidth = homeWidth)
        }
        return
    }
    val returning = returnCount > 0
    val durationMs = motion(if (returning) 460 else 500)
    val entrance = remember(data.animeId, returnCount) { mutableFloatStateOf(if (durationMs == 0) 1f else 0f) }
    LaunchedEffect(entrance) {
        if (durationMs == 0) return@LaunchedEffect
        if (!returning) {
            animate(0f, 1f, animationSpec = tween(durationMs, easing = LinearEasing)) { p, _ ->
                entrance.floatValue = p
            }
            return@LaunchedEffect
        }
        // A slow decoder teardown must not spend the whole entrance off-screen.
        var previous = withFrameNanos { it }
        while (entrance.floatValue < 1f) {
            val now = withFrameNanos { it }
            val stepMs = ((now - previous) / 1_000_000f).coerceIn(0f, 32f)
            entrance.floatValue = (entrance.floatValue + stepMs / durationMs).coerceAtMost(1f)
            previous = now
        }
    }
    fun Modifier.arrive(row: Int) = graphicsLayer {
        val p = LinearOutSlowInEasing.transform(((entrance.value - .39f - row * .09f) / .34f).coerceIn(0f, 1f))
        if (row <= 1) compositingStrategy = CompositingStrategy.ModulateAlpha
        translationY = (1f - p) * 14.dp.toPx()
        alpha = p
    }
    val lines = data.playLists
    var chosen by remember(data.animeId) { mutableIntStateOf(-1) }
    val preference = TvOptions.playbackLineFor(viewModel.sourceId)
    val selection = remember(lines, data.defaultPlayListIndex, chosen, preference, history, initialResumeEpisode) {
        history.selection(data, preference, chosen, initialResumeEpisode)
    }
    val line = selection?.playlistIndex ?: 0
    val episodes = selection?.playlist.orEmpty()
    val resume = selection?.playIndex ?: 0
    val singleMovie = viewModel.sourceId == EnglishSource.ID && episodes.singleOrNull()?.episode == "Movie"
    val mediaClient = koinInject<OkHttpClient>(qualifier(SakuraApplication.KoinOkHttpClient.MEDIA))
    var playFocused by remember { mutableStateOf(false) }
    var railFocused by remember { mutableStateOf(false) }
    var tile by remember(line, reverse, resume) { mutableIntStateOf(resume) }
    var gridTile by remember(showEpisodes, line, resume) { mutableIntStateOf(-1) }
    val candidate = when {
        !active || expansion.active || related != null -> -1
        showEpisodes -> gridTile
        playFocused -> resume
        railFocused -> tile
        else -> -1
    }
    fun playerArg(index: Int) = selection?.takeIf { index in episodes.indices }
        ?.detailPlayerArg(data, viewModel.sourceId, initialImageUrl, index)
    val target = episodes.getOrNull(candidate)
    val start = playerArg(candidate)?.resumePositionMs?.takeIf { it >= 0L }
    val warmup = remember(viewModel, line, target, start) { DetailEpisodeWarmup(context.applicationContext, mediaClient) }
    LaunchedEffect(warmup) {
        if (target != null && viewModel.sourceId != EnglishSource.ID) warmup.watch(line) {
            val resolved = viewModel.resolveForWarmup(data.animeId, target)
            if (start != null) resolved?.copy(lastPlayPosition = start) else resolved
        }
    }
    fun play(index: Int) {
        if (!viewModel.samePlaybackOwner()) return
        val ticket = warmup.take(playerArg(index) ?: return)
        try {
            PlaybackActivity.startFromDetail(context, ticket, playerLauncher)
        } catch (error: RuntimeException) {
            PlaybackActivity.discardPreviewContinuation(ticket)
            throw error
        }
    }
    // Key only the drawing clocks: the rail cursors, focus and chosen source survive a return.
    val episodeEntrance = remember(entrance, episodes.isNotEmpty()) {
        if (durationMs == 0 || episodes.isEmpty()) null else PosterEntrance(
            minOf(10, episodes.size), delayMs = if (returning) 0 else 240, stepMs = 41, duration = 260
        )
    }
    LaunchedEffect(episodeEntrance) {
        if (episodeEntrance == null) return@LaunchedEffect
        if (returning) snapshotFlow { entrance.floatValue }.first { it >= .46f }
        episodeEntrance.play()
        episodeEntrance.finish()
    }
    val recommendations = suggestions.items
    val rail = remember { FocusRequester() }
    val more = remember { FocusRequester() }
    val showing = related != null && recommendations.isNotEmpty()
    val rel = animateFloatAsState(if (showing) 1f else 0f, tween(motion(290)), label = "related")
    var actionsFocused by remember { mutableStateOf(false) }
    val actionOpacity = animateFloatAsState(if (actionsFocused) 1f else .72f,
        tween(motion(160)), label = "detail actions")
    val image = data.imageUrl.ifBlank { initialImageUrl }
    val accent = artworkColor(image)
    val meta = remember(data.infoList, initialEpisodeInfo, data.seriesFinished) {
        detailMetadata(data.infoList, initialEpisodeInfo.takeUnless(::isUpcomingStatus).orEmpty(), data.seriesFinished)
    }
    val description = english?.summary ?: data.description.ifBlank { initialDescription }
    val pick = related
    fun returnToEpisodes() {
        browsing = null
        if (episodes.isNotEmpty()) rail.requestFocus() else focus.requestFocus()
    }
    LaunchedEffect(browsing != null && related == null) {
        if (browsing != null && related == null) returnToEpisodes()
    }
    BackHandler(showing && !showEpisodes && !expansion.active) { returnToEpisodes() }
    val revealRelated = Modifier.onPreviewKeyEvent { event ->
        if (event.key == Key.DirectionDown && recommendations.isNotEmpty()) {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) more.requestFocus()
            true
        } else false
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
        val reveal = CinematicArt(pick?.imageUrl ?: image, Modifier.fillMaxSize(), preview, pick?.id.orEmpty(), armed,
            posterAlternates = if (pick != null) pick.posterAlternates
                else data.posterAlternates ?: initialPosterAlternates.takeIf { initialImageUrl == image },
            nearby = remember(recommendations, pick) {
                if (pick != null) recommendations.nearbyCovers(pick) else listOfNotNull(recommendations.firstOrNull()?.imageUrl)
            }) {
            if (pick == null) copyWidth = it
        }
        val playingPreview by remember(reveal) { derivedStateOf { reveal.value > .02f } }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - reveal.value }.background(Brush.verticalGradient(
            .54f to Color.Transparent, .82f to Ink.copy(.53f), 1f to Ink)))
        Column(Modifier.fillMaxSize().graphicsLayer {
            translationY = -rel.value * 195.dp.toPx()
            alpha = 1f - rel.value
        }) {
            DetailHeading(english?.title ?: data.animeName, meta, description, accent, initialTitleTop, copyWidth, entrance,
                fromFeatured = fromFeatured, expansion = expansion, homeWidth = homeWidth)
            Row(Modifier.padding(start = Margin).arrive(0).belowExpansion(expansion).graphicsLayer {
                alpha = actionOpacity.value
            }.onFocusChanged { actionsFocused = it.hasFocus }
                .then(if (episodes.isEmpty()) revealRelated else Modifier).focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (episodes.isNotEmpty()) {
                    val playing = (selection?.startPositionMs ?: 0L) > 0L
                    val label = if (singleMovie) {
                        if (playing) "Resume movie" else "Play movie"
                    } else (if (playing) words("繼續觀看","繼續睇", en = "Resume") else words("播放", en = "Play")) + (if (LocalTvLanguage.current == TvLanguage.English) " " else "  ") + localizedText(episodes[resume].episode)
                    Action(label, Modifier.widthIn(max = 215.dp).focusRequester(focus)
                        .onFocusChanged { playFocused = it.isFocused }, Icons.Rounded.PlayArrow) { play(resume) }
                }
                FavoriteAction(fav, if (episodes.isEmpty()) Modifier.focusRequester(focus) else Modifier) {
                    viewModel.toggleFavorite(data)
                }
                DetailTriggers(expansion, rating)
            }
            Spacer(Modifier.height(19.dp))
            if (episodes.isEmpty()) {
                Caption(if (data.upcoming) words("即將放送", "即將開播", "即将放送", en = "Coming soon")
                    else words("暫無可播放集數", "暫時未有得播", "暂无可播放集数", en = "No episodes available"),
                    Modifier.padding(start = Margin).arrive(1).belowExpansion(expansion))
            } else {
                SlidingRow(Modifier.padding(start = Margin).arrive(1).belowExpansion(expansion)
                    .focusGroup(), verticalAlignment = Alignment.CenterVertically) {
                    Action(lines[line].name, Modifier.focusRequester(expansion.line).focusProperties {
                        up = focus
                        down = rail
                    }, Icons.Rounded.ExpandMore, compact = true) { expansion.show(DetailPane.Lines) }
                    if (!singleMovie) {
                        Action(if (reverse) words("倒序", en = "Newest first") else words("正序", en = "Oldest first"), icon = Icons.Rounded.SwapVert, compact = true) { reverse = !reverse }
                        Action(words("全部集數  ${episodes.size}", en = "Episodes (${episodes.size})"), compact = true) { showEpisodes = true }
                    }
                }
            }
            Spacer(Modifier.height(5.dp))
            if (episodes.isNotEmpty()) key(line) {
                val duration = motion(255)
                AnimatedContent(reverse, modifier = Modifier.arrive(2).belowExpansion(expansion),
                    transitionSpec = {
                        val direction = if (targetState) 1 else -1
                        (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { it / 7 * direction })
                            .togetherWith(fadeOut(tween(duration)) + slideOutHorizontally(tween(duration)) { -it / 7 * direction })
                    }, label = "episode order") { reversed ->
                    fun index(i: Int) = if (reversed) episodes.lastIndex - i else i
                    val destination = if (reversed == reverse) Modifier.focusRequester(rail)
                        .focusProperties { up = expansion.line }
                    else Modifier.focusProperties { canFocus = false }
                    AnchoredRail(episodes.size, index(resume), 102.dp, 44.dp, 9.dp,
                        destination.then(revealRelated).onFocusChanged { if (reversed == reverse) railFocused = it.isFocused },
                        false, { episodes[index(it)].episode }, { tile = index(it) },
                        { play(index(it)) }, entrance = episodeEntrance?.takeUnless { it.finished }) { i, distance, focused, idle, m ->
                        val idx = index(i)
                        val ep = episodes[idx]
                        val current = focused && distance == 0
                        val fraction = history.progress[detailProgressNumber(viewModel.sourceId, ep.episode)] ?: 0f
                        val opacity = animateFloatAsState(
                            if (distance < 3 || (focused && !idle)) 1f else (1f - (distance - 2) * .16f).coerceAtLeast(.26f),
                            tween(motion(if (idle) 430 else 115)), label = "episode light")
                        val emphasis = animateFloatAsState(if (current) 1f else 0f,
                            tween(motion(if (current) 130 else 95)), label = "episode selection")
                        Box(m.graphicsLayer {
                            alpha = opacity.value
                            scaleX = 1f + .035f * emphasis.value
                            scaleY = scaleX
                        }.clip(RoundedCornerShape(50))
                            .then(if (fraction > 0f) Modifier.progressSemantics(fraction) else Modifier)
                            .drawBehind {
                                drawRect(lerp(Tile, accent, emphasis.value))
                                drawEpisodeProgress(fraction, if (current) Ink.copy(.6f) else accent)
                            }
                            .clickable(remember { MutableInteractionSource() }, null) { play(idx) }) {
                            Caption(ep.episode, Modifier.align(Alignment.Center).padding(horizontal = 6.dp),
                                color = lerp(if (idx == resume) accent else Color.White, Ink, emphasis.value))
                        }
                    }
                }
            }
        }
        if (pick != null) HeroText(pick, summaries[relatedAnimeKey(pick, viewModel.sourceId)] ?: pick.description,
            Modifier.padding(start = Margin, top = 28.dp).width(421.dp).height(218.dp)
                .graphicsLayer { alpha = rel.value; translationY = 18.dp.toPx() * (1f - rel.value) })
        if (recommendations.isNotEmpty()) {
            val rowVisible by remember(entrance) { derivedStateOf { entrance.value >= .66f } }
            val posterEntrance = key(returnCount) {
                rememberPosterEntrance(minOf(6, recommendations.size), rowVisible)
            }
            Column(Modifier.align(Alignment.BottomStart).arrive(3).belowExpansion(expansion).graphicsLayer {
                translationY = (1f - rel.value) * (size.height - 78.dp.toPx())
            }.padding(bottom = 20.dp)) {
                Row(Modifier.padding(start = Margin).focusProperties { canFocus = false }
                    .clickable(remember { MutableInteractionSource() }, null) {
                        if (showing) returnToEpisodes() else more.requestFocus()
                    }, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = 180f * rel.value }, tint = accent)
                    val title = if (suggestions.forYou) words("為你推介", cn = "为你推荐", en = "For you")
                        else words("相關作品", en = "Related titles")
                    Heading(title, 20, Modifier.padding(start = 5.dp))
                }
                PosterRail(recommendations, RailPosterWidth, RailPosterHeight, Modifier.focusRequester(more).onPreviewKeyEvent { e ->
                    if (e.key == Key.DirectionUp) {
                        if (e.type == KeyEventType.KeyDown) returnToEpisodes()
                        true
                    } else false
                }, preview = playingPreview, entrance = posterEntrance, focus = { browsing = suggestions.copy(selected = it) }) { anime ->
                    if (!suggestions.forYou || viewModel.samePlaybackOwner()) {
                        DetailActivity.startActivity(context, anime, anime.sourceId.ifBlank { viewModel.sourceId })
                    }
                }
            }
        }
        TakeFocus(focus, data.animeId)
        DetailExpansionContent(expansion, rating, focus, lines, line, accent, { chosen = it }) {
            viewModel.saveRating(data, it)
        }
    }
    fun close() { showEpisodes = false }
    if (showEpisodes && episodes.isNotEmpty()) TvDialog(::close) {
        ClearVideoDim()
        Column(Modifier.fillMaxSize().cardOpening().background(Ink.copy(.97f)).padding(Margin)) {
            Heading(english?.title ?: data.animeName, 24, scroll = true, color = accent)
            Spacer(Modifier.height(18.dp))
            val gridState = key(line, resume, reverse) {
                rememberLazyGridState(if (reverse) episodes.lastIndex - resume else resume)
            }
            LazyVerticalGrid(GridCells.Fixed(7), state = gridState,
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                items(episodes.size) { i ->
                    val idx = if (reverse) episodes.lastIndex-i else i
                    Action(episodes[idx].episode, if (idx == resume) Modifier.focusRequester(panelFocus) else Modifier,
                        selected = idx == resume, onFocus = { gridTile = idx }) { play(idx); close() }
                    if (idx == resume) TakeFocus(panelFocus)
                }
            }
        }
    }
}

private fun bookmark(saved: Boolean) = ImageVector.Builder("Bookmark", 24.dp, 24.dp, 24f, 24f).apply {
    val ink = SolidColor(Color.White)
    path(fill = if (saved) ink else null, stroke = ink, strokeLineWidth = 2f,
        strokeLineJoin = StrokeJoin.Round, strokeLineCap = StrokeCap.Round) {
        moveTo(7f, 3f)
        horizontalLineTo(17f)
        quadTo(19f, 3f, 19f, 5f)
        verticalLineTo(20f)
        quadTo(19f, 21.7f, 17.5f, 20.86f)
        lineTo(13f, 18.3f)
        quadTo(12f, 17.7f, 11f, 18.3f)
        lineTo(6.5f, 20.86f)
        quadTo(5f, 21.7f, 5f, 20f)
        verticalLineTo(5f)
        quadTo(5f, 3f, 7f, 3f)
        close()
    }
}.build()

@Composable
internal fun FavoriteAction(state: FavoriteUiState, modifier: Modifier, onToggle: () -> Unit) {
    val pop = remember { Animatable(1f) }
    val duration = motion(420)
    var requested by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state.isFavorite, state.isUpdating) {
        if (state.isUpdating) return@LaunchedEffect
        val success = requested == state.isFavorite
        requested = null
        if (!success) return@LaunchedEffect
        TvAudio.effect(if (state.isFavorite) R.raw.tv_favorite else R.raw.tv_turn)
        if (duration > 0) {
            pop.snapTo(0f)
            pop.animateTo(1f, tween(duration, easing = LinearEasing))
        }
    }
    Action(if (state.isFavorite) words("已收藏", en = "Saved") else words("收藏", en = "Save"),
        modifier.graphicsLayer {
            val p = pop.value
            scaleX = 1f + .11f * sin(2f * PI.toFloat() * p) * (1f - p)
            scaleY = scaleX
        }.drawBehind {
            val p = pop.value
            if (state.isFavorite && p < 1f) {
                val radius = size.height / 2 + 14.dp.toPx() * LinearOutSlowInEasing.transform(p)
                repeat(8) { i ->
                    val angle = (i + .5f) * PI.toFloat() / 4f
                    val dx = cos(angle)
                    val dy = sin(angle)
                    val x = if (dx > 0f) size.width - size.height / 2 else size.height / 2
                    drawCircle(if (i % 2 == 0) Rose else Gold, 2.7.dp.toPx() * (1f - p),
                        Offset(x + radius * dx, center.y + radius * dy))
                }
            }
        }, remember(state.isFavorite) { bookmark(state.isFavorite) }, selected = state.isFavorite,
        selectedColor = Color(0xffffb8d0), idleColor = if (state.isFavorite) Color(0x32f082ab) else null,
        // animateContentSize clips its child. Only the changing label needs that constraint.
        labelModifier = Modifier.animateContentSize(tween(motion(160)))) {
        if (!state.isLoading && !state.isUpdating) {
            requested = !state.isFavorite
            onToggle()
        }
    }
}

internal val DetailHeaderHeight = 300.dp

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun DetailHeading(title: String, meta: String, description: String, accent: Color,
                          initialTop: Float, copyWidth: Dp, entrance: State<Float>? = null,
                          fromFeatured: Boolean = false, expansion: DetailExpansion? = null, homeWidth: Dp? = null) {
    val language = LocalTvLanguage.current
    val text = localizedText(title)
    val profile = remember(text) { DetailTitleLayoutPolicy.forTitle(text) }
    val measure = rememberTextMeasurer(cacheSize = 6)
    val tracking = artworkTitleLetterSpacing(language)
    val style = LocalTextStyle.current.copy(
        fontWeight = FontWeight.Black,
        letterSpacing = if (tracking != TextUnit.Unspecified) tracking else LocalTextStyle.current.letterSpacing
    )
    val widthPx = with(LocalDensity.current) { copyWidth.roundToPx() }
    val homeSpan = homeWidth ?: copyWidth.takeIf { fromFeatured }
    val homePx = with(LocalDensity.current) { homeSpan?.roundToPx() }
    val minHomeSp = homeTitleMinSp(language)
    val (font, lines) = remember(text, style, widthPx, homePx, minHomeSp, measure) {
        // Measure actual line breaks: punctuation and CJK word wrapping can move
        // a final character to an extra line even when a character count fits.
        fun lineCount(size: Int) = measure.measure(text,
            style.copy(fontSize = size.sp, lineHeight = (size + 6).sp),
            constraints = Constraints(maxWidth = widthPx), maxLines = 5).lineCount
        // Only keep the single-line home treatment if the entire title fits without scrolling.
        val fitsHome = homePx != null && measure.measure(text,
            style.copy(fontSize = minHomeSp.sp), softWrap = false).let {
                it.lineCount == 1 && it.size.width <= homePx
            }
        if (fitsHome) return@remember minHomeSp to 1
        var low = 22
        var high = if (homePx != null) minOf(profile.fontSizeSp, HomeTitleMinSp) else profile.fontSizeSp
        val targetLines = when {
            lineCount(HomeTitleMinSp) == 1 -> 1
            lineCount(low) <= 2 -> 2
            else -> profile.maxLines
        }
        if (lineCount(high) > targetLines) {
            while (low < high) {
                val candidate = (low + high + 1) / 2
                if (lineCount(candidate) <= targetLines) low = candidate else high = candidate - 1
            }
        }
        high to lineCount(high)
    }
    val facts = remember(meta) {
        meta.split('·', '、', '，', '|').map { it.substringAfter('：').trim() }
            .filter { it.isNotBlank() }.distinct()
    }
    val motionMs = motion()
    val isInteractive = interactive()
    val flowing = lines > 4 && motionMs > 0 && isInteractive
    val reading = expansion?.reading == true
    var compactTop by remember { mutableIntStateOf(0) }
    var compactText by remember { mutableIntStateOf(0) }
    LaunchedEffect(description) { if (description.isBlank()) expansion?.truncated = false }
    // Center the reading group including Back, but reserve only the usual header for the rails.
    Box(Modifier.padding(start = Margin).width(copyWidth).layout { measurable, constraints ->
        val header = DetailHeaderHeight.roundToPx().coerceAtMost(constraints.maxHeight)
        val gap = 20.dp.roundToPx()
        val space = if (reading) constraints.maxHeight - gap - DetailBackHeight.roundToPx() else header
        val inset = if (reading) 27.dp.roundToPx() else 14.dp.roundToPx()
        val heading = measurable.measure(constraints.copy(minHeight = 0, maxHeight = (space - 2 * inset).coerceAtLeast(0)))
        val top = (space - heading.height) / 2
        if (reading) expansion!!.backTop = top + heading.height + gap else compactTop = top
        layout(heading.width, header) {
            heading.placeRelativeWithLayer(0, top) {
                translationY = if (reading) (compactTop - top) * (1f - expansion!!.amount.value) else {
                    val start = if (initialTop >= 0f) initialTop.dp.toPx() else (540.dp.toPx() - size.height) / 2f
                    val p = FastOutSlowInEasing.transform(((entrance?.value ?: 0f) / .68f).coerceIn(0f, 1f))
                    (start - top) * (1f - p)
                }
            }
        }
    }) {
        Column {
            if (homeSpan != null && lines == 1) {
                HomeArtworkTitle(title, homeSpan, accent, fromFeatured)
            } else if (flowing) ArtworkTitle(title, copyWidth, accent, large = font, small = font)
            else Text(text, Modifier.fillMaxWidth(), style = style.copy(brush = remember(accent) { artworkBrush(accent) }),
                fontSize = font.sp, lineHeight = (font + 6).sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(13.dp), maxLines = 3) {
                    facts.forEach { EpisodeCaption(it, size = 14, color = lerp(accent, Color.White, .67f)) }
                }
            }
            if (description.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                val body = localizedText(description.trim().replace('\n', ' '))
                val viewport = if (!reading) Modifier else Modifier.drawWithContent {
                    clipRect(bottom = compactText + (size.height - compactText) * expansion!!.amount.value) {
                        this@drawWithContent.drawContent()
                    }
                }.verticalScroll(expansion!!.scroll)
                Text(body, Modifier.fillMaxWidth().then(viewport),
                    maxLines = if (reading) Int.MAX_VALUE else maxOf(4, profile.descriptionMaxLines + 2),
                    overflow = TextOverflow.Ellipsis, color = lerp(accent, Fog, .80f), fontSize = 15.sp, lineHeight = 22.5.sp,
                    onTextLayout = { layout ->
                        if (!reading) {
                            compactText = layout.size.height
                            expansion?.truncated = layout.hasVisualOverflow ||
                                (layout.lineCount > 0 && layout.isLineEllipsized(layout.lineCount - 1))
                        }
                    })
            }
            if (entrance == null) {
                Spacer(Modifier.height(20.dp))
                val tint = remember(accent) {
                    val hsv = FloatArray(3)
                    android.graphics.Color.colorToHSV(accent.toArgb(), hsv)
                    // Keep a visible transition on artwork with a nearly neutral palette.
                    val hue = if (hsv[1] < .06f) 212f else hsv[0]
                    fun tone(shift: Float, saturation: Float) =
                        Color.hsv((hue + shift + 360f) % 360f, hsv[1].coerceIn(.36f, .82f) * saturation, 1f)
                    Brush.horizontalGradient(
                        0f to tone(-46f, 1f), .38f to accent,
                        .66f to tone(15f, .58f), 1f to tone(42f, 1f)
                    )
                }
                val bar = Modifier.width(134.dp).height(4.dp)
                if (motion() == 0) Spacer(bar.progressSemantics().background(tint, RoundedCornerShape(50)))
                else LinearProgressIndicator(
                    bar.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                        drawContent()
                        drawRect(tint, blendMode = BlendMode.SrcIn)
                    }, color = Color.White, trackColor = Color.White.copy(.2f)
                )
            }
        }
    }
}

internal fun playableLines(playlists: List<AnimePlayList>) =
    playlists.withIndex().filter { it.value.episodeList.isNotEmpty() }

internal fun DrawScope.drawEpisodeProgress(fraction: Float, color: Color) {
    if (fraction <= 0f) return
    // Map progress along the visible chord halfway up the band, inside the parent pill's clip.
    val band = 4.dp.toPx()
    val half = band / 2f
    val inset = size.height / 2f - sqrt(half * (size.height - half))
    val tip = inset + half
    val end = if (fraction >= 1f) size.width else tip + (size.width - 2 * tip) * fraction
    drawRoundRect(color, Offset(0f, size.height - band), Size(end, band), CornerRadius(half))
}
