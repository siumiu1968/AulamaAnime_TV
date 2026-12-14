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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import com.jing.sakura.compose.common.AulamaAccountAvatar
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.rememberPosterImageRequest
import com.jing.sakura.compose.common.rememberReducedMotion
import com.jing.sakura.data.*
import com.jing.sakura.detail.DetailActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.home.*
import com.jing.sakura.history.HistoryActivity
import com.jing.sakura.timeline.UpdateTimelineActivity
import com.jing.sakura.search.SearchActivity
import com.jing.sakura.category.AnimeCategoryActivity
import com.jing.sakura.compose.common.TvLanguagePreferences
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.update.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation

private val ShelfAlignment = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - (containerSize - size).coerceAtLeast(0f) * .45f
}

@Composable internal fun Shelves(
    rows: List<NamedValue<List<AnimeData>>>, modifier: Modifier,
    enter: FocusRequester, up: FocusRequester, focus: (AnimeData) -> Unit,
    dimAfterDelay: Boolean = false, previewActive: Boolean = false, home: Boolean = false,
    open: (AnimeData) -> Unit
) {
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val horizontal = remember(density) {
        val edge = with(density) { 8.dp.toPx() }
        val inset = with(density) { 24.dp.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = when {
                offset < edge -> offset - inset
                offset + size > containerSize - edge -> offset + size - containerSize + inset
                else -> 0f
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides ShelfAlignment) {
        LazyColumn(modifier.focusRequester(enter).focusGroup(), state = list, contentPadding = PaddingValues(bottom = 36.dp)) {
            itemsIndexed(rows, key = { _, row -> row.name }) { index, row ->
                var rowFocused by remember { mutableStateOf(false) }
                var focusedCard by remember { mutableIntStateOf(-1) }
                val header by animateFloatAsState(if (previewActive) .28f else 1f, tween(motion(260)), label="row-title")
                // Leave space for the next heading, but keep its posters below the
                // viewport even after focus scaling and fractional pixel rounding.
                Column(Modifier.height(215.dp).onFocusChanged { rowFocused = it.hasFocus }.focusGroup()) {
                    Heading(row.name, 18, Modifier.graphicsLayer { alpha = header }.padding(start = Margin, bottom = 2.dp))
                    CompositionLocalProvider(LocalBringIntoViewSpec provides horizontal) {
                        LazyRow(Modifier.fillMaxWidth().focusGroup(), horizontalArrangement = Arrangement.spacedBy(13.dp),
                            contentPadding = PaddingValues(horizontal = Margin, vertical = 8.dp)) {
                            itemsIndexed(row.value, key = { i, a -> "$i:${a.id}" }) { i, anime ->
                                val selected = rowFocused && focusedCard == i
                                val target = if (home && !rowFocused) .48f else previewCardAlpha(
                                    rowFocused, selected, dimAfterDelay, previewActive, home)
                                val duration = when {
                                    selected -> 85
                                    previewActive -> 320
                                    !rowFocused || !dimAfterDelay -> 360
                                    else -> 620
                                }
                                val opacity by animateFloatAsState(target, tween(motion(duration)), label="poster-alpha")
                                Poster(anime, Modifier.size(116.dp, 163.dp).graphicsLayer { alpha = opacity }
                                    .focusProperties { if (index == 0) this.up = up },
                                    onFocus = { focusedCard = i; focus(anime) }) { open(anime) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable fun HomeScreen(
    viewModel: HomeViewModel, account: AulamaAccount?, isCheckingForUpdate: Boolean,
    onCheckForUpdate: () -> Unit, onLogin: () -> Unit, onLogout: () -> Unit, overlaysAllowed: Boolean = true
) {
    val context = LocalContext.current
    val state by viewModel.homePageData.collectAsState()
    val page = (state as? Resource.Success)?.data ?: viewModel.lastHomePageData
    val updates by viewModel.todayUpdates.collectAsState()
    val rec by viewModel.recommendations.collectAsState()
    val movies by viewModel.theaterItems.collectAsState()
    val synced by viewModel.syncedRows.collectAsState()
    val descriptions by viewModel.heroDescriptions.collectAsState()
    val preview by viewModel.heroPreviewState.collectAsState()
    val picks = words("為你推介","為你推介","为你推荐")
    val catalog = page?.seriesList.orEmpty()
    val pool = remember(catalog,rec,updates,movies) {
        val sets = catalog.map { it.value }.filter { it.isNotEmpty() }
        val daily = (0 until 4).flatMap { i -> sets.mapNotNull { it.getOrNull(i) } }
        (rec+updates+movies+daily).distinctBy { it.id }
    }
    val featured = remember(pool) {
        val count = minOf(7, maxOf(1,pool.size/2))
        (rec.take(3)+updates.take(2)+movies.take(2)+pool).distinctBy { it.id }.take(count)
    }
    val rows = remember(pool,synced,featured,picks) {
        val ids = featured.map { it.id }.toSet()
        val filtered = rec.filterNot { it.id in ids }
        val selection = filtered.ifEmpty { pool.filterNot { it.id in ids }.ifEmpty { pool } }
        buildList {
            add(NamedValue(picks, selection.take(40)))
            addAll(synced)
            if (updates.isNotEmpty()) add(NamedValue("今日更新", updates))
            if (movies.isNotEmpty()) add(NamedValue("最新劇場版", movies))
            addAll(catalog.filterNot { it.name.matches(Regex("[星期週周]{1,2}[一二三四五六日天]")) || it.name in listOf("為你推薦","為你推介","为你推荐") })
        }.filter { it.value.isNotEmpty() }.distinctBy { it.name }.distinctBy { it.value.map(AnimeData::id) }
            .map { it.copy(value = it.value.distinctBy(AnimeData::id)) }
    }
    val root = remember { FocusRequester() }
    val rail = remember { FocusRequester() }
    val heroButton = remember { FocusRequester() }
    var settings by remember { mutableStateOf(false) }
    var selected by remember(viewModel.currentSourceId) { mutableStateOf<AnimeData?>(null) }
    var browsing by remember { mutableStateOf(false) }
    var hero by remember(viewModel.currentSourceId) { mutableStateOf<AnimeData?>(null) }
    val top = interactive()
    var notice by remember { mutableStateOf<TvNotice?>(null) }
    LaunchedEffect(top, settings, overlaysAllowed) {
        if (!top || settings || !overlaysAllowed) return@LaunchedEffect
        delay(1500)
        while (true) {
            notice = viewModel.nextNotice()
            delay(300_000)
        }
    }
    var featuredIndex by remember { mutableIntStateOf(0) }
    val position = featuredIndex.coerceIn(0,featured.lastIndex.coerceAtLeast(0))
    fun rotate(delta: Int) {
        val count = featured.size.coerceAtLeast(1)
        featuredIndex = (position+delta+count)%count
    }
    val rotateOn = top && !settings && notice == null && overlaysAllowed && selected == null && featured.size > 1 && motion()>0
    LaunchedEffect(position,rotateOn) {
        if (rotateOn) { delay(20000L); rotate(1) }
    }
    val feature = featured.getOrNull(position)
    val target = selected ?: feature
    val item = hero ?: target
    LaunchedEffect(top) { if (top) viewModel.refreshSyncedContent() }
    LaunchedEffect(target, top) {
        if (!top || target == null) return@LaunchedEffect
        if (hero != null) delay(115)
        hero = target
        viewModel.loadHeroDescription(target)
    }
    val previews by TvPreviewPreferences.get(context).previewEnabled.collectAsState()
    val canPreview = previews && top && !settings && overlaysAllowed && notice == null && selected != null
    var dimOthers by remember(selected, canPreview) { mutableStateOf(false) }
    var showingVideo by remember { mutableStateOf(false) }
    val active = showingVideo && canPreview && selected == item
    LaunchedEffect(selected, canPreview) {
        if (canPreview) {
            delay(PREVIEW_DIM_DELAY_MS)
            dimOthers = true
        }
    }
    PreviewRequest(selected?.takeIf { canPreview }, { viewModel.prepareHeroPreview(it) }, viewModel::cancelHeroPreview,
        PREVIEW_DIM_DELAY_MS + PREVIEW_START_AFTER_DIM_DELAY_MS)
    val navOpacity by animateFloatAsState(if (active) .28f else 1f, tween(motion(320)), label = "navigation")
    BackHandler(browsing && !settings) { selected = null; root.requestFocus() }
    fun detail(anime: AnimeData) = DetailActivity.startActivity(context, anime)
    Box(Modifier.fillMaxSize().background(Ink)) {
        if (item != null) {
            val expanded = selected == null
            val expansion by animateFloatAsState(if (expanded) 1f else 0f,
                tween(motion(235),easing=FastOutSlowInEasing), label="feature")
            val accent = artworkColor(item.imageUrl)
            CinematicArt(item.imageUrl, Modifier.fillMaxSize(), preview.takeIf { canPreview && selected == item }, item.id) {
                showingVideo = it
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f-expansion }.background(
                Brush.verticalGradient(.44f to Color.Transparent,.59f to Ink.copy(.55f), .79f to Ink)))
            val info = resolveHeroDescription(item.description, descriptions[homeDescriptionKey(item)])
            val meta = remember(item) { buildHeroMetadata(item.year,item.currentEpisode,item.tags) }
            Column(Modifier.padding(start=Margin,top=75.dp).width(397.dp)
                .graphicsLayer { translationY = (expansion*40f-16f)*1.dp.toPx() }) {
                Row(Modifier.height(25.dp).graphicsLayer { alpha = expansion },verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(21.dp,3.dp).background(accent,RoundedCornerShape(50)))
                    Spacer(Modifier.width(9.dp))
                    Caption(words("精選推介","精選推介","精选推荐"),color=accent,size=15)
                }
                Spacer(Modifier.height(9.dp))
                Heading(item.title, if (item.title.length>14) 30 else 35,Modifier.fillMaxWidth(),true,accent)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.height(23.dp),horizontalArrangement = Arrangement.spacedBy(17.dp)) {
                    meta.forEachIndexed { i, value -> Caption(value,color=if(i==0) accent else Color.White) }
                    if (item.rating.isNotBlank()) Caption("★  "+item.rating,color=Color(0xfff6cb65))
                }
                Spacer(Modifier.height(11.dp))
                Caption(info.ifBlank { item.tags }.replace('\n',' '), Modifier.height(68.dp).fillMaxWidth(),3,15)
                Spacer(Modifier.height(18.dp))
                Row(Modifier.graphicsLayer { alpha = expansion },verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(words("查看詳情","睇詳情"), Modifier.focusRequester(heroButton).focusProperties {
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
                    },Icons.Rounded.PlayArrow,onFocus = { selected = null; browsing = true }) { detail(feature ?: item) }
                    Spacer(Modifier.width(6.dp))
                    FeatureDots(featured.size, position, accent)
                }
            }
            Shelves(rows, Modifier.fillMaxWidth().padding(top=294.dp).height(246.dp)
                .graphicsLayer { translationY=expansion*106.dp.toPx() }, rail,heroButton,
                { selected=it; browsing=true }, dimOthers, active, home = true, open = ::detail)
        } else ProgressScreen(state is Resource.Error) { viewModel.loadData() }
        if (item != null) Row(Modifier.fillMaxWidth().graphicsLayer { alpha = navOpacity }.padding(horizontal = Margin).height(68.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(102)
            Spacer(Modifier.width(19.dp))
            val navigation = Modifier.focusProperties { down = heroButton }
            NavDestination(words("首頁"), Icons.Rounded.Home, navigation.focusRequester(root),
                current = true, onFocus = { browsing = false }) {
                selected = null
                heroButton.requestFocus()
            }
            NavDestination(words("發現","探索"), Icons.Rounded.Explore, navigation) {
                AnimeCategoryActivity.startActivity(context, viewModel.currentSourceId)
            }
            NavDestination(words("時間表"), Icons.Rounded.CalendarMonth, navigation) {
                UpdateTimelineActivity.startActivity(context, viewModel.currentSourceId)
            }
            NavDestination(words("我的片庫","我嘅片庫"), Icons.Rounded.VideoLibrary, navigation) {
                HistoryActivity.startActivity(context)
            }
            Spacer(Modifier.weight(1f))
            HomeTools(account, navigation,
                onSearch = { SearchActivity.startActivity(context, viewModel.currentSourceId) },
                onSettings = { settings = true })
        }
        if (item != null) TakeFocus(heroButton)
    }
    if (top && overlaysAllowed && !settings) notice?.let { n ->
        val focus = remember { FocusRequester() }
        val close = { viewModel.dismissNotice(n); notice = null }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val step = with(LocalDensity.current) { 120.dp.toPx() }
        val key: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { e ->
            val sign = when(e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
            if (sign != 0 && e.type == KeyEventType.KeyDown) scope.launch { scroll.scrollTo((scroll.value+sign*step).toInt()) }
            sign != 0
        }
        Panel(words("公告"),close) {
            Caption(n.title,lines = 3,size = 21,color = Color.White)
            Caption(n.body,Modifier.heightIn(max=245.dp).verticalScroll(scroll), lines = Int.MAX_VALUE,size=16)
            Spacer(Modifier.height(14.dp))
            Action(words("知道了","知道喇"),Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent(key), onClick = close)
            TakeFocus(focus)
        }
    }
    if (settings && overlaysAllowed) Preferences(account, viewModel, isCheckingForUpdate, onCheckForUpdate, { settings = false }, onLogin, onLogout)
}

@Composable private fun Preferences(account: AulamaAccount?, viewModel: HomeViewModel, checking: Boolean, check: () -> Unit,
                                    close: () -> Unit, login: () -> Unit, logout: () -> Unit) {
    val context = LocalContext.current
    val languages = TvLanguagePreferences.get(context)
    val preview = TvPreviewPreferences.get(context)
    val enabled by preview.previewEnabled.collectAsState()
    val updates = TvUpdateChannelPreferences.get(context)
    val channel by updates.channel.collectAsState()
    val focus = remember { FocusRequester() }
    val lang = LocalTvLanguage.current
    var confirm by remember { mutableStateOf(false) }
    val full = Modifier.fillMaxWidth()
    Panel(words("設定"), close) {
        Caption(account?.name ?: words("訪客模式"))
        Action(if (account == null) words("登入 Aulama ID") else if (confirm) words("確認登出") else words("登出"),
            full.focusRequester(focus)) {
            if (account == null) { close(); login() } else if (!confirm) confirm = true else { close(); logout() }
        }
        val label = when (lang) {
            TvLanguage.Cantonese -> "廣東話"
            TvLanguage.Traditional -> "繁體中文"
            TvLanguage.Simplified -> "简体中文"
        }
        Action(words("介面語言") + "    " + label, full) { languages.setLanguage(TvLanguage.entries[(lang.ordinal+1)%3]) }
        Action(words("自動播放預覽") + switch(enabled), full) { preview.setPreviewEnabled(!enabled) }
        PlaybackChoices()
        Action(words("重新整理首頁","更新首頁"), full) { viewModel.loadData(); close() }
        val sources = viewModel.getAllSources()
        if (sources.size > 1) {
            val i = sources.indexOfFirst { it.sourceId == viewModel.currentSourceId }.coerceAtLeast(0)
            Action(words("片源") + "    " + sources[i].name, full) { viewModel.changeSource(sources[(i+1)%sources.size].sourceId); close() }
        }
        Action(words("更新頻道") + "    " + if (channel == TvUpdateChannel.Stable) words("正式版") else words("搶先版"), full) { updates.setChannel(channel.toggled()) }
        Action((if (checking) words("正在檢查…") else words("檢查更新")) + "    " + com.jing.sakura.BuildConfig.VERSION_NAME, full) { check() }
        Action(words("返回"), full, onClick = close)
        TakeFocus(focus)
    }
}

@Composable internal fun switch(enabled: Boolean) = "    " + if (enabled) words("開") else words("關")

@Composable internal fun PlaybackChoices(player: Boolean = false, first: FocusRequester? = null, changed: () -> Unit = {}) {
    val full = Modifier.fillMaxWidth()
    if (!player) {
        Action(words("預覽靜音") + switch(TvOptions.muted), full) { TvOptions.muted = !TvOptions.muted; changed() }
        Action(words("精簡動畫") + switch(TvOptions.simpleMotion), full) { TvOptions.simpleMotion = !TvOptions.simpleMotion; changed() }
        Action(words("閒置休眠") + "    ${TvOptions.idleMinutes} " + words("分鐘"), full) {
            TvOptions.idleMinutes = when (TvOptions.idleMinutes) { 5 -> 10; 10 -> 20; 20 -> 30; else -> 5 }; changed()
        }
    }
    Action(words("彈幕") + switch(TvOptions.comments), if (first != null) full.focusRequester(first) else full) { TvOptions.comments = !TvOptions.comments; changed() }
    Action(words("彈幕字體") + "    ${TvOptions.size}", full) { TvOptions.size = when (TvOptions.size) { 14 -> 18; 18 -> 22; else -> 14 }; changed() }
    Action(words("不透明度") + "    ${TvOptions.opacity}%", full) { TvOptions.opacity = when (TvOptions.opacity) { 60 -> 85; 85 -> 100; else -> 60 }; changed() }
    Action(words("彈幕行數") + "    ${TvOptions.lanes}", full) { TvOptions.lanes = when (TvOptions.lanes) { 3 -> 5; 5 -> 8; else -> 3 }; changed() }
}

@Composable internal fun HomeTools(
    account: AulamaAccount?, modifier: Modifier = Modifier, onSearch: () -> Unit, onSettings: () -> Unit
) {
    HomeTool(words("搜尋"), modifier, onSearch) { tint ->
        Icon(Icons.Rounded.Search, null, Modifier.size(22.dp), tint = tint)
    }
    HomeTool(words("設定"), modifier, onSettings) { tint ->
        if (account == null) {
            Icon(Icons.Rounded.Person, null, Modifier.size(22.dp), tint = tint)
        } else {
            AulamaAccountAvatar(account, Modifier.size(32.dp).clearAndSetSemantics {})
        }
    }
}

@Composable private fun HomeTool(
    label: String, modifier: Modifier, onClick: () -> Unit, content: @Composable (Color) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val amount by animateFloatAsState(if (focused) 1f else 0f, tween(motion(130)), label = "tool focus")
    Box(modifier.size(38.dp)
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer { scaleX = 1f + .08f * amount; scaleY = scaleX }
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

@Composable private fun NavDestination(
    name: String, icon: ImageVector, modifier: Modifier,
    current: Boolean = false, onFocus: () -> Unit = {}, open: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val duration = motion(190)
    val amount by animateFloatAsState(if (focused) 1f else 0f,
        tween(duration, easing = FastOutSlowInEasing), label = "nav focus")
    val tint = lerp(if (current) Rose else Color.White, Ink, amount)
    Row(modifier.onFocusChanged {
        focused = it.isFocused
        if (it.isFocused) onFocus()
    }.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = amount))
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = open)
        .height(38.dp).padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, localizedText(name), Modifier.size(20.dp).graphicsLayer {
            scaleX = 1f + amount * .08f
            scaleY = scaleX
        }, tint = tint)
        androidx.compose.animation.AnimatedVisibility(
            visible = focused,
            enter = expandHorizontally(tween(duration), expandFrom = Alignment.Start) +
                fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { -it / 5 },
            exit = shrinkHorizontally(tween(duration), shrinkTowards = Alignment.Start) +
                fadeOut(tween(duration / 2))
        ) {
            Text(localizedText(name), Modifier.clearAndSetSemantics {}.padding(start = 7.dp, end = 2.dp),
                color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
        }
    }
}

/** Only the indicator redraws while moving. The row and the detail button stay still. */
@Composable private fun FeatureDots(count: Int, index: Int, tint: Color) {
    if (count < 2) return
    val duration = motion(if (TvOptions.constrained) 155 else 285)
    val cursor = remember(count) { Animatable(index.toFloat()) }
    val color = animateColorAsState(tint, tween(duration), label = "feature color")
    LaunchedEffect(count, index, duration) {
        val delta = index - cursor.value
        val target = when {
            delta > count * .5f -> index - count
            delta < -count * .5f -> index + count
            else -> index
        }
        cursor.animateTo(target.toFloat(), tween(duration, easing = FastOutSlowInEasing))
        cursor.snapTo(index.toFloat())
    }
    Canvas(Modifier.size((count * 17 + 3).dp, 8.dp).clipToBounds()) {
        val step = 17.dp.toPx()
        val radius = 3.dp.toPx()
        val start = 10.dp.toPx()
        val pos = cursor.value
        repeat(count) { n ->
            drawCircle(Fog.copy(.42f), radius, androidx.compose.ui.geometry.Offset(start + n*step, center.y))
        }
        val stretch = kotlin.math.abs(kotlin.math.sin(pos * Math.PI)).toFloat()
        val half = (10f + 3.5f * stretch).dp.toPx()
        for (offset in -1..1) {
            // Draw a second end only while travelling across the wrap boundary.
            if (offset != 0 && pos in 0f..(count - 1).toFloat()) continue
            val beyond = when {
                pos < 0f -> pos
                pos > count - 1 -> pos - count + 1
                else -> 0f
            }
            val x = start + (pos + offset * count) * step +
                (beyond + offset) * (2f * start - step)
            if (x + half <= 0f || x - half >= size.width) continue
            drawLine(color.value, androidx.compose.ui.geometry.Offset(x - half + radius, center.y),
                androidx.compose.ui.geometry.Offset(x + half - radius, center.y),
                strokeWidth = radius * 2f, cap = StrokeCap.Round)
        }
    }
}
