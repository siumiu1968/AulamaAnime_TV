@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.TvAudio
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.AulamaAccountAvatar
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.rememberPosterImageRequest
import com.jing.sakura.compose.common.rememberReducedMotion
import com.jing.sakura.data.*
import com.jing.sakura.detail.DetailActivity
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.home.*
import com.jing.sakura.history.HistoryActivity
import com.jing.sakura.timeline.UpdateTimelineActivity
import com.jing.sakura.search.SearchActivity
import com.jing.sakura.category.AnimeCategoryActivity
import com.jing.sakura.compose.common.TvPreviewPreferences
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation

internal const val HomeLogoWidth = 128
internal val HomeToolSize = 44.dp
internal val HomeShelfHeight = 268.dp

// One clock for the first home reveal. The logo has already arrived and stays put.
internal enum class HomeLayer(val startMs: Int, val offsetDp: Float) {
    Navigation(0, -6f), Feature(50, 7f), Title(100, 10f), Metadata(165, 9f),
    Synopsis(225, 9f), Actions(300, 11f), Shelf(380, 14f);

    fun amount(time: Float): Float = LinearOutSlowInEasing.transform(progress(time, startMs, DURATION))

    companion object { const val DURATION = 340 }
}

private fun Modifier.enterHome(clock: (() -> Float)?, layer: HomeLayer): Modifier =
    if (clock == null) this else graphicsLayer {
        // Text and icons can fade directly. Keep overlapping controls and covers grouped.
        if (layer != HomeLayer.Actions && layer != HomeLayer.Shelf) {
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        val visible = layer.amount(clock())
        alpha = visible
        translationY = layer.offsetDp.dp.toPx() * (1f - visible)
    }

@Composable
private fun HeroTextContrast(overMascot: Boolean, content: @Composable () -> Unit) {
    val style = LocalTextStyle.current
    val shadow = with(LocalDensity.current) { Shadow(Color.Black, Offset(0f, 1.dp.toPx()), 3.dp.toPx()) }
    ProvideTextStyle(if (overMascot) style.copy(shadow = shadow) else style, content)
}

// The carousel can replace a short synopsis with a wide one mid-push.
// Feather its moving right edge in the draw phase instead of rewrapping every frame.
internal fun Modifier.clearPalms(visit: HomeVisit?): Modifier {
    if (visit == null || !visit.guiding) return this
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val feather = 15.dp.toPx()
        val mask = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), endX = feather)
        onDrawWithContent {
            drawContent()
            val edge = (visit.palmEdge - Margin.value - visit.copyShift).dp.toPx()
            translate(left = edge - feather) {
                drawRect(mask, alpha = smooth(visit.entrance.value, 0, 95), blendMode = BlendMode.DstOut)
            }
        }
    }
}

// Fade the moving edges only. At rest even the first heading and the last outline stay sharp.
private fun Modifier.shelfEdges(state: LazyListState, stride: Int) = graphicsLayer {
    compositingStrategy = if (state.firstVisibleItemScrollOffset == 0) CompositingStrategy.Auto
        else CompositingStrategy.Offscreen
}.drawWithCache {
    val edge = 61.dp.toPx()
    val band = Size(size.width, edge)
    val mask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = edge)
    onDrawWithContent {
        drawContent()
        val offset = state.firstVisibleItemScrollOffset
        val fraction = (minOf(offset, stride - offset) * 1.6f / edge).coerceIn(0f, 1f)
        if (fraction > 0f) {
            scale(1f, fraction, Offset.Zero) { drawRect(mask, size = band, blendMode = BlendMode.DstOut) }
            translate(top = size.height) {
                scale(1f, -fraction, Offset.Zero) { drawRect(mask, size = band, blendMode = BlendMode.DstOut) }
            }
        }
    }
}

// Keep the marks in the text gutter even as the shelf below moves. Long archives
// show a window around the current month, with faded ends where more rows follow.
@Composable
private fun ShelfPosition(
    state: LazyListState, stride: Int, count: Int, home: Boolean, preview: Boolean, shown: Boolean
) {
    if (count < 2) return
    val visible = minOf(7, count)
    // One reversible sweep. Only the marks redraw as focus moves to or from the hero.
    val slideMs = 150
    val staggerMs = 24
    val totalMs = slideMs + (visible - 1) * staggerMs
    val animate = home && motion() > 0
    val progress = animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (animate) tween(totalMs, easing = LinearEasing) else snap(),
        label = "home shelf marks"
    )
    val visibleNow by remember(progress, animate, shown) {
        derivedStateOf { if (animate) progress.value > 0f else shown }
    }
    if (!visibleNow) return
    val sweep = if (animate) progress else null
    val current by remember(state, stride, count) {
        derivedStateOf {
            (state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset * 2 >= stride) 1 else 0)
                .coerceIn(0, count - 1)
        }
    }
    val start = (current - visible / 2).coerceIn(0, count - visible)
    val label = words("第${current + 1}層，共${count}層", cn = "第${current + 1}层，共${count}层", en = "Row ${current + 1} of ${count}")
    val duration = motion(155)
    val opacity by animateFloatAsState(if (preview) .38f else 1f, tween(duration), label = "shelf marks")
    Column(Modifier.padding(start = 14.dp, top = if (home) 90.dp else 73.dp)
        .height(146.dp).graphicsLayer { alpha = opacity }.semantics { contentDescription = label },
        verticalArrangement = Arrangement.Center) {
        repeat(visible) { slot ->
            val index = start + slot
            val more = (slot == 0 && start > 0) || (slot == visible - 1 && index < count - 1)
            val amount by animateFloatAsState(if (index == current) 1f else 0f, tween(duration), label = "shelf position")
            Canvas(Modifier.size(19.dp, 20.dp)) {
                val length = (8f + 10f * amount).dp.toPx()
                val stroke = (2f + 1.5f * amount).dp.toPx()
                val left = if (sweep == null) 0f else {
                    val t = ((sweep.value * totalMs - slot * staggerMs) / slideMs).coerceIn(0f, 1f)
                    if (t == 0f) return@Canvas
                    (LinearOutSlowInEasing.transform(t) - 1f) * (14.dp.toPx() + size.width)
                }
                drawLine(lerp(Color.White.copy(if (more) .24f else .5f), Color(0xff139aff), amount),
                    Offset(left + stroke / 2, center.y), Offset(left + length - stroke / 2, center.y), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable internal fun Shelves(
    rows: List<NamedValue<List<AnimeData>>>, modifier: Modifier,
    enter: FocusRequester, up: FocusRequester, focus: (AnimeData) -> Unit,
    previewActive: Boolean = false, home: Boolean = false, showFirst: Boolean = false, ready: Boolean = true,
    previousRows: List<NamedValue<List<AnimeData>>>? = null, state: LazyListState = rememberLazyListState(),
    open: (AnimeData) -> Unit
) {
    val density = LocalDensity.current
    val height = HomeShelfHeight
    val stride = with(density) { height.roundToPx() }
    val reduced = motion() == 0
    val anchor = remember(density, reduced) {
        val heading = with(density) { 26.dp.roundToPx().toFloat() }
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> =
                if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 390f)
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - heading
        }
    }
    if (ready) ShelfPosition(state, stride, rows.size, home, previewActive, shown = !showFirst)
    LaunchedEffect(showFirst) {
        if (showFirst && state.canScrollBackward) {
            if (reduced) state.scrollToItem(0) else state.animateScrollToItem(0)
        }
    }
    val edges = if (reduced || TvOptions.constrained) Modifier else Modifier.shelfEdges(state, stride)
    CompositionLocalProvider(LocalBringIntoViewSpec provides anchor) {
        LazyColumn(modifier.then(edges).focusRequester(enter).focusGroup(), state = state) {
            itemsIndexed(rows, key = { _, row -> row.name }) { index, row ->
                Column(Modifier.height(height).graphicsLayer {
                    // Use actual scroll position so rapid reversals never restart a timed fade.
                    val position = index - state.firstVisibleItemIndex - state.firstVisibleItemScrollOffset.toFloat() / stride
                    val distance = kotlin.math.abs(position).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = if (reduced) 1f else 1f - distance * distance * distance
                }) {
                    HeroTextContrast(home && showFirst && index == 0) {
                        Heading(row.name, 18, Modifier.padding(start = Margin).height(26.dp)
                            .graphicsLayer { alpha = if (previewActive) .38f else 1f })
                    }
                    val entrance = if (home) null else {
                        val visible by remember(state, index, stride) {
                            derivedStateOf {
                                state.layoutInfo.visibleItemsInfo.any {
                                    it.index == index && it.offset < state.layoutInfo.viewportEndOffset - stride / 8
                                }
                            }
                        }
                        val previousSlots = remember(previousRows, row) {
                            val old = previousRows?.firstOrNull { it.name == row.name }?.value?.take(6)
                            if (old == null) emptyList() else row.value.take(6).map { item ->
                                old.indexOfFirst { it.sourceId == item.sourceId && it.id == item.id }
                            }
                        }
                        rememberPosterEntrance(minOf(6, row.value.size), ready && visible, previousSlots = previousSlots)
                    }
                    PosterRail(row.value, RailPosterWidth, RailPosterHeight,
                        Modifier.focusProperties { if (index == 0) this.up = up },
                        unfocused = if (home) .15f else .70f, preview = previewActive, entrance = entrance,
                        animateChanges = !home, focus = focus, open = open)
                }
            }
        }
    }
}

// Bind the text layout to the displayed artwork, including while a shelf pick settles.
private data class HomeHero(val item: AnimeData, val featured: Boolean, val compact: Boolean = false)

@Composable
internal fun rememberHeroRotation(
    position: Int, count: Int, manual: Boolean, enabled: Boolean, englishFeatureId: String?,
    onAdvance: () -> Unit
): MutableState<Boolean>? {
    val advance by rememberUpdatedState(onAdvance)
    val reading = if (enabled && englishFeatureId != null) {
        remember(position, englishFeatureId) { mutableStateOf(false) }
    } else null
    LaunchedEffect(position, enabled, count, manual, reading) {
        if (!enabled) return@LaunchedEffect
        if (manual) delay(HERO_MANUAL_RESUME_DELAY_MS)
        delay(HERO_ROTATION_INTERVAL_MS)
        // Wait for the actual final frame and reading pause, with a guard for an interrupted layout.
        if (reading?.value == true) withTimeoutOrNull(HERO_TITLE_MAX_SCROLL_MS + HERO_TITLE_END_PAUSE_MS) {
            snapshotFlow { reading.value }.first { !it }
        }
        advance()
    }
    return reading
}

@Composable fun HomeScreen(
    viewModel: HomeViewModel, account: AulamaAccount?, isCheckingForUpdate: Boolean,
    onCheckForUpdate: () -> Unit, onLogin: () -> Unit, onLogout: () -> Unit, onReload: () -> Unit,
    onExit: () -> Unit = {},
    onLeaveHome: () -> Unit,
    overlaysAllowed: Boolean = true, opening: Boolean = false, drawHome: Boolean = true,
    onReadyChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val state by viewModel.homePageData.collectAsState()
    val page = ((state as? Resource.Success)?.data ?: viewModel.lastHomePageData)
        ?.takeIf { it.sourceId == viewModel.currentSourceId }
    val updates by viewModel.todayUpdates.collectAsState()
    val rec by viewModel.recommendations.collectAsState()
    val movies by viewModel.theaterItems.collectAsState()
    val synced by viewModel.syncedRows.collectAsState()
    val completedIds by viewModel.completedAnimeIds.collectAsState()
    val descriptions by viewModel.heroDescriptions.collectAsState()
    val preview by viewModel.heroPreviewState.collectAsState()
    val picks = words("為你推介","為你推介","为你推荐", en = "For you")
    val catalog = page?.seriesList.orEmpty()
    val pool = remember(catalog,rec,updates,movies) {
        val sets = catalog.map { it.value }.filter { it.isNotEmpty() }
        val daily = (0 until 4).flatMap { i -> sets.mapNotNull { it.getOrNull(i) } }
        (rec+updates+movies+daily).distinctBy { it.id }
    }
    val featured = remember(pool, rec, updates, movies, completedIds) {
        featuredHomeItems(rec, updates, movies, pool, completedIds)
    }
    val englishSource = viewModel.currentSourceId == com.jing.sakura.repo.EnglishSource.ID
    val rows = remember(pool, synced, picks, rec, updates, movies, catalog, englishSource) {
        homeShelves(picks, rec, updates, movies, synced, catalog, pool, englishSource)
    }
    val root = remember { FocusRequester() }
    val rail = remember { FocusRequester() }
    val heroButton = remember { FocusRequester() }
    val searchButtonFocus = remember { FocusRequester() }
    var settings by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val searchButton = remember { CardOrigin() }
    val overlayOpen = settings || searching
    var restoreSearchFocus by remember { mutableStateOf(false) }
    val searchToolLit = searching || restoreSearchFocus
    LaunchedEffect(searching, restoreSearchFocus) {
        if (!searching && restoreSearchFocus) {
            runCatching { searchButtonFocus.requestFocus() }
            withFrameNanos { }
            withFrameNanos { }
            restoreSearchFocus = false
        }
    }
    var selected by remember(viewModel.currentSourceId, account) { mutableStateOf<AnimeData?>(null) }
    var homeFocused by remember { mutableStateOf(false) }
    var hero by remember(viewModel.currentSourceId, account) { mutableStateOf<HomeHero?>(null) }
    val top = interactive()
    var notice by remember { mutableStateOf<TvNotice?>(null) }
    LaunchedEffect(top, overlayOpen, overlaysAllowed) {
        if (!top || overlayOpen || !overlaysAllowed) return@LaunchedEffect
        delay(1500)
        while (true) {
            notice = viewModel.nextNotice()
            delay(300_000)
        }
    }
    var featuredIndex by remember { mutableIntStateOf(0) }
    val position = featuredIndex.coerceIn(0,featured.lastIndex.coerceAtLeast(0))
    var direction by remember { mutableIntStateOf(1) }
    var manual by remember { mutableStateOf(false) }
    fun rotate(delta: Int, byUser: Boolean = true) {
        direction = delta
        manual = byUser
        val next = nextHeroIndex(position, delta, featured.size)
        if (byUser && next != position) TvAudio.movePoster(delta)
        featuredIndex = next
    }
    val motionEnabled = motion() > 0
    val rotateOn = top && !overlayOpen && notice == null && overlaysAllowed && selected == null && featured.size > 1 && motionEnabled
    val feature = featured.getOrNull(position)
    val expanded = selected == null
    val target = (selected ?: feature)?.let { HomeHero(it, expanded) }
    val nearby = remember(rows, featured, target) {
        when {
            target == null -> emptyList()
            target.featured -> featured.nearbyCovers(target.item, loop = true)
            else -> rows.firstOrNull { row -> row.value.any { it === target.item } }
                ?.value?.nearbyCovers(target.item) ?: listOf(target.item.imageUrl)
        }
    }
    val displayed = hero ?: target
    val item = displayed?.item
    val ready = item != null || state is Resource.Error
    var heroArtReady by remember(item?.imageUrl) { mutableStateOf(item?.imageUrl.isNullOrBlank()) }
    val destinationReady = ready && (!opening || heroArtReady || state is Resource.Error)
    LaunchedEffect(destinationReady) { onReadyChanged(destinationReady) }
    LaunchedEffect(top) { if (top) viewModel.refreshSyncedContent() }
    LaunchedEffect(target, top) {
        if (!top || target == null) return@LaunchedEffect
        if (hero != null && !target.featured) delay(115)
        hero = target
        viewModel.loadHeroDescription(target.item)
    }
    val previews by TvPreviewPreferences.get(context).previewEnabled.collectAsState()
    val canPreview = previews && top && !overlayOpen && overlaysAllowed && notice == null && selected != null
    val armed = PreviewRequest(selected?.takeIf { canPreview }, { viewModel.prepareHeroPreview(it) }, viewModel::cancelHeroPreview)
    val handleHomeBack = top && !overlayOpen && overlaysAllowed && notice == null
    var exitUntil by remember(handleHomeBack, homeFocused) { mutableLongStateOf(0L) }
    LaunchedEffect(exitUntil) {
        if (exitUntil > 0L) {
            delay((exitUntil - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
            exitUntil = 0L
        }
    }
    BackHandler(handleHomeBack) {
        val now = android.os.SystemClock.uptimeMillis()
        if (!homeFocused && ready) {
            selected = null
            root.requestFocus()
        } else if (now < exitUntil) {
            exitUntil = 0L
            onLeaveHome()
        } else {
            exitUntil = now + 2_500L
        }
    }
    val density = LocalDensity.current
    var titleTop by remember { mutableFloatStateOf(-1f) }
    var titleWidth by remember { mutableFloatStateOf(-1f) }
    fun detail(anime: AnimeData) = DetailActivity.startActivity(
        context, anime.copy(description = anime.homeSynopsis(descriptions[homeDescriptionKey(anime)])),
        titleTop = titleTop, featured = expanded, titleWidth = titleWidth
    )
    var heroFocused by remember { mutableStateOf(false) }
    var input by remember { mutableIntStateOf(0) }
    var entering by remember { mutableStateOf(opening && motionEnabled) }
    val carouselReady = drawHome && !opening && !entering
    val canRotate = rotateOn && (!englishSource ||
        carouselReady && displayed?.featured == true && item?.id == feature?.id)
    val reading = rememberHeroRotation(position, featured.size, manual, canRotate, feature?.id.takeIf { englishSource }) {
        rotate(1, byUser = false)
    }
    val visit = if (top && carouselReady && overlaysAllowed && !overlayOpen && notice == null && item != null) {
        rememberHomeVisit(heroFocused && expanded, input)
    } else null
    val arrival = if (entering) {
        val elapsed = remember { mutableFloatStateOf(0f) }
        LaunchedEffect(top, opening, ready, motionEnabled) {
            if (!top || opening || !ready) return@LaunchedEffect
            if (motionEnabled) {
                var last = withFrameNanos { it }
                while (elapsed.floatValue < HomeLayer.Shelf.startMs + HomeLayer.DURATION) {
                    withFrameNanos { now ->
                        // A slow first layout must not swallow two or more layers in one frame.
                        elapsed.floatValue += ((now - last) / 1_000_000f).coerceIn(0f, 40f)
                        last = now
                    }
                }
            }
            entering = false
        }
        remember { { elapsed.floatValue } }
    } else null
    // Prepare the visible cover first. Neighbours and carousel animations can
    // wait until the opening no longer covers the screen.
    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown) {
            if (it.key != Key.Back) exitUntil = 0L
            entering = false
            if (heroFocused) input++
        }
        false
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.pressed }) entering = false
                if (heroFocused && event.changes.any { it.pressed || it.position != it.previousPosition }) input++
            }
        }
    }.graphicsLayer { alpha = if (drawHome) 1f else 0f }.background(Ink)) {
        var copyWidth by remember(item?.imageUrl) {
            mutableStateOf(artworkCopyWidth(960.dp, 532.dp))
        }
        val reveal = if (item != null) CinematicArt(item.imageUrl, Modifier.fillMaxSize(),
            preview.takeIf { canPreview && selected == item }, item.id, armed, hasHeader = true,
            nearby = if (carouselReady) nearby else emptyList(), posterAlternates = item.posterAlternates) {
            copyWidth = it
            heroArtReady = true
        } else null
        if (item != null && reveal != null) {
            val active by remember(reveal) { derivedStateOf { reveal.value > .02f } }
            val expansion by animateFloatAsState(if (expanded) 1f else 0f,
                tween(motion(235),easing=FastOutSlowInEasing), label="feature")
            // Read the changing colour only in the title and indicators, never across the shelves.
            val accent = artworkColorState(item.imageUrl, animate = carouselReady)
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - expansion) * (1f - reveal.value) }.background(
                Brush.verticalGradient(.44f to Color.Transparent,.59f to Ink.copy(.55f), .79f to Ink)))
            // Keep the greeting outside the carousel so title changes do not restart it.
            // Step in front of the dim shelf and slip behind it when the user browses.
            val posing = visit != null && !visit.leaving
            if (visit != null) Box(Modifier.zIndex(if (posing) 1f else 0f)) { HomeTraveller(visit) }
            val current = if (visit?.compact == true) displayed.copy(compact = true) else displayed
            // Bind hidden artwork at its final colour and position before the logo docks.
            val slideDuration = motion(if (TvOptions.constrained) 180 else 280)
            val exitDuration = motion(165)
            val slide = if (carouselReady) slideDuration else 0
            val exit = if (carouselReady) exitDuration else 0
            Column(Modifier.zIndex(if (posing) 2f else 0f).padding(start = Margin, top = 75.dp).width(516.dp)
                .graphicsLayer {
                    translationX = (visit?.copyShift ?: 0f).dp.toPx()
                    translationY = (expansion * 40f - 16f) * 1.dp.toPx()
                }) {
                AnimatedContent(
                    modifier = Modifier.clearPalms(visit),
                    targetState = current, contentKey = { Triple(it.item.sourceId, it.item.id, it.featured to it.compact) },
                    transitionSpec = {
                        if (initialState.featured != targetState.featured || initialState.compact != targetState.compact) {
                            // The whole column already moves when travelling between rows.
                            return@AnimatedContent fadeIn(tween(exit)) togetherWith fadeOut(tween(exit))
                        }
                        val sign = if (expanded) direction else 1
                        (slideInHorizontally(tween(slide, easing = FastOutSlowInEasing)) { sign * it / 12 } +
                            fadeIn(tween(slide))).togetherWith(
                            slideOutHorizontally(tween(slide, easing = FastOutSlowInEasing)) { -sign * it / 16 } +
                                fadeOut(tween(exit)))
                    }, label = "featured title"
                ) { frame ->
                    val shown = frame.item
                    val frameAccent = if (shown == item) accent else artworkColorState(shown.imageUrl)
                    val english = shown.englishEntry()
                    val info = shown.homeSynopsis(descriptions[homeDescriptionKey(shown)], english?.summary)
                    val synopsis = remember(info, shown.tags) { info.ifBlank { shown.tags }.replace('\n', ' ') }
                    val meta = remember(shown) { buildHeroMetadata(shown.year, shown.currentEpisode, shown.tags) }
                    val span = remember(shown.imageUrl) { mutableStateOf(copyWidth) }
                    if (frame == current) SideEffect { span.value = copyWidth }
                    val width = if (frame.compact) minOf(span.value, 288.dp) else span.value
                    HeroTextContrast(frame.featured) {
                        val tint = frameAccent.value
                        val isEnglishUi = LocalTvLanguage.current == TvLanguage.English
                        Column(Modifier.width(516.dp)) {
                            Row(Modifier.height(25.dp).enterHome(arrival, HomeLayer.Feature).graphicsLayer { alpha = expansion }, verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(21.dp, 3.dp).background(tint, RoundedCornerShape(50)))
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    words("精選推介", cn = "精选推荐", en = "Featured"),
                                    color = tint,
                                    fontSize = if (isEnglishUi) 14.sp else 15.sp,
                                    lineHeight = if (isEnglishUi) 21.sp else 22.5.sp,
                                    letterSpacing = if (isEnglishUi) 0.35.sp else 0.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(9.dp))
                            HomeArtworkTitle(english?.title ?: shown.title, width, tint, frame.featured,
                                Modifier.width(width).enterHome(arrival, HomeLayer.Title).onGloballyPositioned {
                                    if (frame == current) {
                                        titleTop = it.boundsInWindow().top / density.density
                                        titleWidth = width.value
                                    }
                                }, moving = carouselReady && frame == current,
                                featuredReading = reading.takeIf { frame == current && frame.featured })
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.height(23.dp).enterHome(arrival, HomeLayer.Metadata),
                                horizontalArrangement = Arrangement.spacedBy(if (isEnglishUi) 9.dp else 17.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                meta.forEachIndexed { i, value ->
                                    if (isEnglishUi && i > 0) {
                                        Text("·", color = Color.White.copy(alpha = 0.42f), fontSize = 14.sp, maxLines = 1)
                                    }
                                    EpisodeCaption(value, color = if (i == 0) tint else Color.White)
                                }
                                if (shown.rating.isNotBlank()) {
                                    if (isEnglishUi && meta.isNotEmpty()) {
                                        Text("·", color = Color.White.copy(alpha = 0.42f), fontSize = 14.sp, maxLines = 1)
                                    }
                                    Caption((if (isEnglishUi) "★ " else "★  ") + shown.rating, color = Color(0xfff6cb65))
                                }
                            }
                            Spacer(Modifier.height(11.dp))
                            HomeArtworkSynopsis(synopsis, Modifier.width(width)
                                .enterHome(arrival, HomeLayer.Synopsis))
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.enterHome(arrival, HomeLayer.Actions).graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    // The shelf travels 88 dp farther than this row. Let its heading clear
                    // the button before fading it in, also when a key reverses the motion.
                    alpha = ((expansion - .45f) / .55f).coerceIn(0f, 1f)
                },verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(words("查看詳情","睇詳情", en = "View details"), Modifier.focusRequester(heroButton).onFocusChanged { heroFocused = it.isFocused }.focusProperties {
                        up = root; down = rail
                    }.onPreviewKeyEvent { event ->
                        when (event.key) {
                            Key.DirectionLeft, Key.DirectionRight -> {
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount%4 == 0) {
                                    rotate(if (event.key == Key.DirectionRight) 1 else -1)
                                }
                                true
                            }
                            Key.MediaPlay, Key.MediaPlayPause -> {
                                if (event.type == KeyEventType.KeyUp) {
                                    val spec = (preview as? HeroPreviewState.Ready)?.spec?.navigateToPlayerArg
                                    if (spec?.animeId == item.id) com.jing.sakura.player.PlaybackActivity.startActivity(context, spec)
                                    else detail(item)
                                }
                                true
                            }
                            else -> false
                        }
                    },Icons.Rounded.PlayArrow,onFocus = { selected = null }) { detail(feature ?: item) }
                    Spacer(Modifier.width(6.dp))
                    if (drawHome) FeatureDots(featured.size, position, accent)
                }
            }
            Shelves(rows, Modifier.fillMaxWidth().padding(top = 540.dp - HomeShelfHeight).height(HomeShelfHeight)
                .enterHome(arrival, HomeLayer.Shelf).graphicsLayer { translationY=expansion*128.dp.toPx() }, rail,heroButton,
                { selected = it }, active, home = true, showFirst = expanded,
                ready = carouselReady, open = ::detail)
        } else if (!opening) {
            // Keep a path to Settings and the support address even if the catalogue is offline.
            ProgressScreen(state is Resource.Error, Modifier.focusRequester(heroButton).focusProperties {
                up = root
            }) { viewModel.loadData() }
        }
        if (item != null || (ready && !opening)) Row(Modifier.fillMaxWidth().graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = 1f - .72f * (reveal?.value ?: 0f)
        }.padding(horizontal = Margin).height(68.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NavigationGap)) {
            Box(Modifier.graphicsLayer { alpha = if (opening) 0f else 1f }) { Logo(HomeLogoWidth) }
            val navigation = Modifier.enterHome(arrival, HomeLayer.Navigation).focusProperties { down = heroButton }
            HomeNavigation(navigation, Modifier.focusRequester(root).onFocusChanged { homeFocused = it.isFocused },
                onHome = {
                    selected = null
                    heroButton.requestFocus()
                },
                onDiscover = { AnimeCategoryActivity.startActivity(context, viewModel.currentSourceId) },
                onSchedule = { UpdateTimelineActivity.startActivity(context, viewModel.currentSourceId) },
                onHistory = { HistoryActivity.startActivity(context) },
                onFavorites = { HistoryActivity.startActivity(context, favoritesOnly = true) })
            Spacer(Modifier.weight(1f))
            val toolsOpacity by animateFloatAsState(if (settings) 0f else 1f, tween(motion(155)), label = "avatar")
            HomeTools(account, navigation.graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = toolsOpacity
            },
                searchOrigin = searchButton,
                searchFocus = searchButtonFocus,
                searchActive = searchToolLit,
                searchHidden = searching,
                onSearch = { searching = true },
                onSettings = { settings = true })
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = exitUntil > 0L,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
            enter = fadeIn(tween(motion(120))), exit = fadeOut(tween(motion(140)))
        ) {
            Text(words("再按一次返回鍵即可退出", "再撳一次返回掣就退出", "再按一次返回键即可退出", en = "Press Back again to exit"),
                Modifier.background(Color(0xee191922), RoundedCornerShape(50))
                    .padding(horizontal = 22.dp, vertical = 11.dp)
                    .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        // Focus the action while it is still covered so the navigation pill never flashes.
        if (item != null && drawHome) TakeFocus(heroButton)
        if (searching && overlaysAllowed) {
            SearchOverlay(
                sourceId = viewModel.currentSourceId,
                accountKey = account?.email.orEmpty(),
                origin = searchButton.bounds,
                onClose = {
                    restoreSearchFocus = true
                    searching = false
                }
            )
        }
    }
    if (top && overlaysAllowed && !overlayOpen) notice?.let { n ->
        key(n.id) {
            val focus = remember { FocusRequester() }
            val close = {
                viewModel.dismissNotice(n)
                notice = viewModel.nextPendingNotice()
            }
            val scroll = rememberScrollState()
            val scope = rememberCoroutineScope()
            val step = with(LocalDensity.current) { 112.dp.toPx() }
            val scrollMs = motion(140)
            val key: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { e ->
                val sign = when (e.key) {
                    Key.DirectionDown, Key.PageDown -> 1
                    Key.DirectionUp, Key.PageUp -> -1
                    else -> 0
                }
                if (sign != 0 && e.type == KeyEventType.KeyDown && scroll.maxValue > 0) {
                    val target = (scroll.value + sign * step).toInt().coerceIn(0, scroll.maxValue)
                    scope.launch { scroll.animateScrollTo(target, tween(scrollMs)) }
                }
                sign != 0
            }
            Panel(words("公告", en = "News"), close, width = 368.dp) {
                Caption(n.title, lines = 3, size = 21, color = Color.White)
                val scrollable = scroll.maxValue > 0
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 216.dp)
                        .drawWithContent {
                            drawContent()
                            if (scroll.maxValue > 0) {
                                val fade = 26.dp.toPx()
                                if (scroll.canScrollBackward) {
                                    drawRect(
                                        Brush.verticalGradient(listOf(Color(0xe60e101a), Color.Transparent), 0f, fade),
                                        size = Size(size.width, fade)
                                    )
                                }
                                if (scroll.canScrollForward) {
                                    drawRect(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, Color(0xe60e101a)),
                                            size.height - fade,
                                            size.height
                                        ),
                                        topLeft = Offset(0f, size.height - fade),
                                        size = Size(size.width, fade)
                                    )
                                }
                                val barW = 3.dp.toPx()
                                val barX = size.width - barW
                                val trackH = size.height
                                val thumbH = (trackH * (trackH / (trackH + scroll.maxValue))).coerceIn(28.dp.toPx(), trackH)
                                val frac = scroll.value.toFloat() / scroll.maxValue.toFloat()
                                val thumbY = (trackH - thumbH) * frac
                                drawRoundRect(
                                    Color.White.copy(.14f),
                                    topLeft = Offset(barX, 0f),
                                    size = Size(barW, trackH),
                                    cornerRadius = CornerRadius(barW / 2f)
                                )
                                drawRoundRect(
                                    Color.White.copy(.62f),
                                    topLeft = Offset(barX, thumbY),
                                    size = Size(barW, thumbH),
                                    cornerRadius = CornerRadius(barW / 2f)
                                )
                            }
                        }
                ) {
                    Caption(
                        n.body,
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(scroll)
                            .padding(end = if (scrollable) 12.dp else 0.dp),
                        lines = Int.MAX_VALUE,
                        size = 16
                    )
                }
                if (scrollable) {
                    Caption(
                        if (scroll.canScrollForward) words("按上下鍵捲動閱讀全文", "撳上下鍵捲動睇晒全文", "按上下键滚动阅读全文", en = "Press Up or Down to scroll")
                        else words("已捲動至底部", "已經拉到最底", "已滚动至底部", en = "End of announcement"),
                        size = 13,
                        color = Fog.copy(.82f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Action(words("知道了", "知道喇", en = "Got it"), Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent(key), onClick = close)
                TakeFocus(focus)
            }
        }
    }
    if (settings && overlaysAllowed) {
        val sources = viewModel.getAllSources()
        val index = sources.indexOfFirst { it.sourceId == viewModel.currentSourceId }.coerceAtLeast(0)
        Preferences(account, isCheckingForUpdate, onCheckForUpdate, { settings = false }, onLogin, onLogout,
            refresh = onReload,
            exit = onExit,
            source = if (sources.size > 1) sources[index].name else null,
            nextSource = { viewModel.changeSource(sources[(index + 1) % sources.size].sourceId) })
    }
}

@Composable internal fun HomeTools(
    account: AulamaAccount?, modifier: Modifier = Modifier, searchOrigin: CardOrigin? = null,
    searchFocus: FocusRequester? = null, searchActive: Boolean = false, searchHidden: Boolean = false,
    onSearch: () -> Unit, onSettings: () -> Unit
) {
    HomeTool(
        words("搜尋", en = "Search"),
        modifier
            .then(if (searchFocus != null) Modifier.focusRequester(searchFocus) else Modifier)
            .onGloballyPositioned { searchOrigin?.bounds = it.boundsInWindow() },
        forceFocused = searchActive,
        hidden = searchHidden,
        onClick = onSearch
    ) { tint ->
        Icon(Icons.Rounded.Search, null, Modifier.size(25.dp), tint = tint)
    }
    HomeTool(words("設定", en = "Settings"), modifier, onClick = onSettings) { tint ->
        if (account == null) {
            Icon(Icons.Rounded.Person, null, Modifier.size(25.dp), tint = tint)
        } else {
            AulamaAccountAvatar(account, Modifier.size(if (account.avatarTier != null) 42.dp else 39.dp).clearAndSetSemantics {})
        }
    }
}

@Composable private fun HomeTool(
    label: String, modifier: Modifier, forceFocused: Boolean = false, hidden: Boolean = false,
    onClick: () -> Unit, content: @Composable (Color) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val lit = focused || forceFocused
    val amount by animateFloatAsState(if (lit) 1f else 0f, tween(motion(130)), label = "tool focus")
    Box(modifier.size(HomeToolSize)
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer {
            alpha = if (hidden) 0f else 1f
            scaleX = 1f + .08f * amount
            scaleY = scaleX
        }
        .clip(CircleShape)
        .background(lerp(Color.Black.copy(.32f), Color.White, amount))
        .border(1.dp, Ink.copy(.5f * amount), CircleShape)
        .semantics { contentDescription = label }
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content(lerp(Color.White, Ink, amount))
    }
}

private val NavigationColors = listOf(Color(0xffbd205e), Color(0xff942375))
private val NavigationEasing = CubicBezierEasing(.3f, .12f, .4f, 1f)
private val NavigationInset = 12.dp
private val NavigationIcon = 26.dp
private val NavigationGap = 6.dp

private fun Density.navigationStep() =
    NavigationIcon.roundToPx() + 2 * NavigationInset.roundToPx() + NavigationGap.roundToPx()

private class HomeTab(val name: String, val icon: ImageVector, val open: () -> Unit)

@Composable internal fun HomeNavigation(
    button: Modifier, home: Modifier, onHome: () -> Unit, onDiscover: () -> Unit,
    onSchedule: () -> Unit, onHistory: () -> Unit, onFavorites: () -> Unit
) {
    val tabs = listOf(
        HomeTab(words("首頁", en = "Home"), Icons.Rounded.Home, onHome),
        HomeTab(words("發現", "探索", en = "Discover"), Icons.Rounded.Explore, onDiscover),
        HomeTab(words("時間表", en = "Schedule"), Icons.Rounded.CalendarMonth, onSchedule),
        HomeTab(words("紀錄", cn = "记录", en = "History"), Icons.Rounded.History, onHistory),
        HomeTab(words("收藏", en = "Favorites"), Icons.Rounded.Bookmark, onFavorites)
    )
    var focused by remember { mutableIntStateOf(-1) }
    val reveal = remember { List(tabs.size) { mutableFloatStateOf(0f) } }
    val position = remember { mutableFloatStateOf(-1f) }
    val duration = motion(210)
    // When a key repeats, interpolate from the visible frame, including partially open labels.
    // The destination is a collapsed icon slot, never the moving edge of an outgoing label.
    val target = focused
    LaunchedEffect(target, duration) {
        val from = if (position.floatValue < 0f || target < 0) target.toFloat() else position.floatValue
        val initial = FloatArray(tabs.size) { reveal[it].floatValue }
        fun frame(t: Float) {
            position.floatValue = from + (target - from) * t
            for (i in initial.indices) {
                val end = if (i == target) 1f else 0f
                reveal[i].floatValue = initial[i] + (end - initial[i]) * t
            }
        }
        if (duration == 0 || (target < 0 && position.floatValue < 0f)) frame(1f)
        else animate(0f, 1f, animationSpec = tween(duration, easing = NavigationEasing)) { t, _ -> frame(t) }
    }
    Row(Modifier.drawBehind {
        if (position.floatValue < 0f) return@drawBehind
        val step = navigationStep()
        val left = position.floatValue * step
        // The row has one icon per slot. All extra width belongs to the expanding label.
        val width = size.width - (tabs.size - 1) * step
        drawRoundRect(Brush.horizontalGradient(NavigationColors, left, left + width),
            Offset(left, 0f), Size(width, size.height), CornerRadius(size.height / 2))
    }, horizontalArrangement = Arrangement.spacedBy(NavigationGap)) {
        tabs.forEachIndexed { i, tab ->
            val modifier = if (i == 0) button.then(home) else button
            NavDestination(tab, modifier.onFocusChanged {
                if (it.isFocused) {
                    if (focused >= 0 && focused != i) TvAudio.tick()
                    focused = i
                } else if (focused == i) focused = -1
            }, i, position, reveal[i])
        }
    }
}

@Composable private fun NavDestination(
    tab: HomeTab, modifier: Modifier, index: Int, position: FloatState, amount: FloatState
) {
    val name = localizedText(tab.name)
    Row(modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = tab.open)
        .height(45.dp).padding(horizontal = NavigationInset), verticalAlignment = Alignment.CenterVertically) {
        Icon(tab.icon, name, Modifier.size(NavigationIcon).graphicsLayer {
            scaleX = 1f + amount.floatValue * .08f
            scaleY = scaleX
        }, tint = if (index == 0) lerp(Rose, Color.White, amount.floatValue) else Color.White)
        // Measure the full text once. Only its reveal window moves, so glyphs never reflow.
        Text(name, Modifier.clearAndSetSemantics {}
            .drawWithContent {
                // A tab on the right travels left as the previous label closes.
                // Keep its lettering inside the moving cap, even during key repeats.
                val ahead = (index - position.floatValue).coerceAtLeast(0f) * navigationStep()
                val end = size.width + NavigationInset.toPx() / 2 - ahead
                if (end > 0f) clipRect(right = end) { this@drawWithContent.drawContent() }
            }
            .layout { measurable, constraints ->
                val text = measurable.measure(constraints.copy(maxWidth = Constraints.Infinity))
                val width = (text.width * amount.floatValue).roundToInt()
                layout(width, text.height) { if (width > 0) text.placeRelative(0, 0) }
            }.graphicsLayer {
                alpha = ((amount.floatValue - .55f) / .45f).coerceIn(0f, 1f)
                translationX = (amount.floatValue - 1f) * 5.dp.toPx()
            }.padding(start = 7.dp, end = 2.dp),
            color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
    }
}

/** Only the indicator redraws while moving. The row and the detail button stay still. */
@Composable private fun FeatureDots(count: Int, index: Int, tint: State<Color>) {
    if (count < 2) return
    val duration = motion(if (TvOptions.constrained) 150 else 235)
    val color = animateColorAsState(tint.value, tween(duration), label = "feature color")
    val weights = List(count) { n ->
        key(n) {
            animateFloatAsState(if (n == index) 1f else 0f, tween(duration, easing = FastOutSlowInEasing),
                label = "dot")
        }
    }
    Canvas(Modifier.size((count * 17 + 8).dp, 10.dp)) {
        // Give the active capsule its own width, keeping the gap identical on both sides.
        var x = 1.dp.toPx()
        weights.forEach { weight ->
            val phase = weight.value
            val r = (2.7f + .55f * phase).dp.toPx()
            val width = (6f + 15f * phase).dp.toPx()
            drawLine(lerp(Fog.copy(.45f), color.value, phase),
                androidx.compose.ui.geometry.Offset(x + r, center.y),
                androidx.compose.ui.geometry.Offset(x + width - r, center.y),
                r * 2f, StrokeCap.Round)
            x += width + 11.dp.toPx()
        }
    }
}
