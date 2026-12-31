@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.util.lerp as lerpFloat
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import org.koin.core.parameter.parametersOf
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.paging.compose.collectAsLazyPagingItems
import android.speech.RecognizerIntent
import android.content.Intent
import com.jing.sakura.http.*
import com.jing.sakura.search.*

private val SearchExpandEasing = CubicBezierEasing(0.22f, 0.0f, 0.14f, 1.0f)
private val SearchCollapseEasing = CubicBezierEasing(0.32f, 0.0f, 0.18f, 1.0f)
private val SearchStageEasing = CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f)

private fun searchStartRect(size: Size, origin: Rect?, density: Density): Rect {
    val focusedScale = 1.08f
    val fallbackRadius = with(density) { (HomeToolSize * focusedScale / 2f).toPx() }
    val fallbackCenter = with(density) {
        Offset(
            size.width - (Margin + HomeToolSize + 6.dp + HomeToolSize / 2f).toPx(),
            34.dp.toPx()
        )
    }
    val startCenter = origin?.center ?: fallbackCenter
    val startRadius = origin?.let { minOf(it.width, it.height) * focusedScale / 2f } ?: fallbackRadius
    return Rect(
        startCenter.x - startRadius,
        startCenter.y - startRadius,
        startCenter.x + startRadius,
        startCenter.y + startRadius
    )
}

private fun searchMorphBounds(size: Size, origin: Rect?, density: Density, t: Float): Pair<Rect, Float> {
    val startRect = searchStartRect(size, origin, density)
    val bounds = lerp(startRect, Rect(Offset.Zero, size), t)
    val halfMin = minOf(bounds.width, bounds.height) / 2f
    val radius = halfMin * (1f - t).pow(0.85f)
    return bounds to radius
}

private class SearchMorphShape(private val t: Float, private val origin: Rect?) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (t >= 0.999f) return Outline.Rectangle(Rect(Offset.Zero, size))
        val (bounds, radius) = searchMorphBounds(size, origin, density, t)
        return Outline.Rounded(RoundRect(bounds, CornerRadius(radius)))
    }
}

@Composable
internal fun SearchOverlay(
    sourceId: String,
    accountKey: String,
    origin: Rect?,
    onClose: () -> Unit
) {
    val viewModel = remember(sourceId, accountKey) {
        GlobalContext.get().get<SearchViewModel> { parametersOf(sourceId) }
    }
    SearchOverlayContent(viewModel, origin, onClose)
}

@Composable
internal fun SearchOverlayContent(viewModel: SearchViewModel, origin: Rect?, onClose: () -> Unit) {
    val focusTrap = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val searchPainter = rememberVectorPainter(Icons.Rounded.Search)
    val reduced = motion() == 0
    var closing by remember { mutableStateOf(false) }
    var confirmOpen by remember { mutableStateOf(false) }
    var editingActive by remember { mutableStateOf(false) }
    var readyForFocus by remember { mutableStateOf(reduced) }
    val shell = remember { Animatable(if (reduced) 1f else 0f) }
    val contentAppear = remember { Animatable(if (reduced) 1f else 0f) }
    val contentExit = remember { Animatable(1f) }
    var overlayWindowOffset by remember { mutableStateOf(Offset.Zero) }

    val requestClose: () -> Unit = {
        if (!closing) {
            if (editingActive) keyboard?.hide()
            TvAudio.effect(R.raw.tv_turn)
            closing = true
        }
    }

    val expandMs = motion(420)
    val contentDelayMs = motion(155)
    val contentDurationMs = motion(520)
    val exitFadeMs = motion(115)
    val collapseDelayMs = motion(20)
    val collapseMs = motion(420)

    BackHandler(enabled = !confirmOpen) { requestClose() }

    LaunchedEffect(closing) {
        if (closing) {
            if (reduced) {
                onClose()
            } else {
                coroutineScope {
                    launch {
                        contentExit.animateTo(0f, tween(exitFadeMs, easing = FastOutLinearInEasing))
                    }
                    launch {
                        shell.animateTo(
                            0f,
                            tween(collapseMs, delayMillis = collapseDelayMs, easing = SearchCollapseEasing)
                        )
                    }
                }
                onClose()
            }
        } else {
            TvAudio.effect()
            if (!reduced) {
                // Let initial composition and GPU layer warm-up settle while visually identical to the Search circle.
                withFrameNanos { }
                withFrameNanos { }
                coroutineScope {
                    launch {
                        shell.animateTo(1f, tween(expandMs, easing = SearchExpandEasing))
                        readyForFocus = true
                    }
                    launch {
                        contentAppear.animateTo(
                            1f,
                            tween(contentDurationMs, delayMillis = contentDelayMs, easing = LinearEasing)
                        )
                    }
                }
            } else {
                readyForFocus = true
            }
        }
    }

    val localOrigin = remember(origin, overlayWindowOffset) {
        origin?.takeUnless { it.isEmpty }?.translate(-overlayWindowOffset)
    }

    fun stage(start: Float, span: Float = 0.36f, slideDp: Float = 18f, scaleFrom: Float = 0.96f): Modifier {
        if (reduced) return Modifier
        return Modifier.graphicsLayer {
            val raw = ((contentAppear.value - start) / span).coerceIn(0f, 1f)
            val p = SearchStageEasing.transform(raw)
            alpha = p
            translationY = (1f - p) * slideDp.dp.toPx()
            val s = lerpFloat(scaleFrom, 1f, p)
            scaleX = s
            scaleY = s
        }
    }

    val exitLayer = if (reduced) Modifier else Modifier.graphicsLayer {
        val e = contentExit.value
        if (e < 1f) {
            alpha = e
            val s = lerpFloat(0.93f, 1f, e)
            scaleX = s
            scaleY = s
            translationY = (1f - e) * (-10.dp.toPx())
        }
    }

    // Outer host draws dim scrim and crisp hardware rounded-rect rim; inner layer clips via HWUI Outline.Rounded (0 FBO / 0 stencil).
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { overlayWindowOffset = it.positionInWindow() }
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) TvSession.interact()
                if (!confirmOpen && (it.key == Key.Back || it.key == Key.Escape)
                    && it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0
                ) {
                    requestClose()
                    true
                } else closing
            }
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .drawWithCache {
                val rim = Stroke(1.25.dp.toPx())
                val toolBorderWidth = 1.08.dp.toPx()
                val toolBorder = Stroke(toolBorderWidth)
                onDrawWithContent {
                    val t = shell.value.coerceIn(0f, 1f)
                    if (t < 0.999f) drawRect(Color.Black.copy(alpha = 0.45f * t))
                    drawContent()
                    if (t < 0.999f) {
                        val (bounds, radius) = searchMorphBounds(size, localOrigin, this, t)
                        val toolAlpha = (1f - t / 0.16f).coerceIn(0f, 1f)
                        if (toolAlpha > 0.004f) {
                            val half = toolBorderWidth / 2f
                            drawRoundRect(
                                color = Ink.copy(alpha = 0.5f * toolAlpha),
                                topLeft = Offset(bounds.left + half, bounds.top + half),
                                size = Size(bounds.width - toolBorderWidth, bounds.height - toolBorderWidth),
                                cornerRadius = CornerRadius((radius - half).coerceAtLeast(0f)),
                                style = toolBorder
                            )
                        }
                        val rimAlpha = (sin(t * PI).toFloat() * 0.26f).coerceIn(0f, 0.26f)
                        if (rimAlpha > 0.004f) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = rimAlpha),
                                topLeft = bounds.topLeft,
                                size = bounds.size,
                                cornerRadius = CornerRadius(radius),
                                style = rim
                            )
                        }
                    }
                }
            }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = shell.value.coerceIn(0f, 1f)
                    clip = t < 0.999f
                    if (clip) shape = SearchMorphShape(t, localOrigin)
                }
                .drawWithCache {
                    val baseIconSize = (25.dp * 1.08f).toPx()
                    val iconFilter = ColorFilter.tint(Ink)
                    onDrawWithContent {
                        val t = shell.value.coerceIn(0f, 1f)
                        val surface = if (t >= 0.28f) Ink else lerp(Color.White, Ink, (t / 0.28f).coerceIn(0f, 1f))
                        drawRect(surface)
                        drawContent()
                        if (!reduced && t < 0.28f) {
                            val iconAlpha = (1f - t / 0.24f).coerceIn(0f, 1f)
                            val (bounds, _) = searchMorphBounds(size, localOrigin, this, t)
                            val iconSize = baseIconSize * (1f + 0.14f * t)
                            translate(bounds.center.x - iconSize / 2f, bounds.center.y - iconSize / 2f) {
                                with(searchPainter) {
                                    draw(
                                        size = Size(iconSize, iconSize),
                                        alpha = iconAlpha,
                                        colorFilter = iconFilter
                                    )
                                }
                            }
                        }
                    }
                }
        ) {
            if (!readyForFocus) {
                Box(Modifier.size(1.dp).focusRequester(focusTrap).focusable())
                TakeFocus(focusTrap)
            }
            SearchScreen(
                viewModel = viewModel,
                paintBackground = false,
                autoFocusInput = readyForFocus,
                onConfirmOpenChanged = { confirmOpen = it },
                onEditingChanged = { editingActive = it },
                contentModifier = exitLayer,
                stage = ::stage
            )
        }
    }
}

@Composable fun SearchScreen(
    viewModel: SearchViewModel,
    paintBackground: Boolean = true,
    autoFocusInput: Boolean = true,
    onConfirmOpenChanged: (Boolean) -> Unit = {},
    onEditingChanged: (Boolean) -> Unit = {},
    contentModifier: Modifier = Modifier,
    stage: (start: Float, span: Float, slideDp: Float, scaleFrom: Float) -> Modifier = { _, _, _, _ -> Modifier }
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val input = remember { FocusRequester() }
    val search = remember { FocusRequester() }
    val history = viewModel.searchHistoryPager.collectAsLazyPagingItems()
    val voiceAction = remember { FocusRequester() }
    val clearAll = remember { FocusRequester() }
    val firstHistory = remember { FocusRequester() }
    fun Modifier.headerNavigation() = focusProperties {
        up = input
        down = if (history.itemCount > 0) clearAll else FocusRequester.Cancel
    }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(editing) {
        onEditingChanged(editing)
        if (editing) keyboard?.show()
    }
    var voiceMissing by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf<String?>(null) }
    val server by WebServerContext.serverUrl.collectAsState()
    val live = interactive()
    fun submit(text: String) {
        val keyword = normalizeSearchKeyword(text).take(120)
        if (keyword.isEmpty()) { input.requestFocus(); return }
        editing = false
        keyboard?.hide()
        query = keyword
        viewModel.saveHistory(keyword)
        SearchResultActivity.startActivity(context,keyword,viewModel.sourceId)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::submit)
    }
    LaunchedEffect(live) { if (live) viewModel.refreshHistory() }
    DisposableEffect(live) {
        val handler = WsMessageHandler { operation,content ->
            // WebServerContext dispatches on Main and acknowledges after this returns.
            when (operation) {
                WebsocketOperation.INPUT -> query = content.take(120)
                WebsocketOperation.SUBMIT -> {
                    val text = content.ifEmpty { query }.take(120)
                    if (normalizeSearchKeyword(text).isEmpty()) {
                        return@WsMessageHandler WebsocketResult.Error("empty")
                    }
                    submit(text)
                }
                WebsocketOperation.PING -> Unit
            }
            WebsocketResult.Success
        }
        if (live) WebServerContext.registerMessageHandler(handler)
        onDispose { if (live) WebServerContext.unregisterMessageHandler(handler) }
    }
    Row(
        Modifier
            .fillMaxSize()
            .then(if (paintBackground) Modifier.background(Ink) else Modifier)
            .then(contentModifier)
            .padding(horizontal = Margin, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column(Modifier.weight(1f)) {
            PageTitle(words("搜尋","搵動漫", en = "Search"), 32, stage(0.00f, 0.34f, 18f, 0.96f))
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                query, { query = it.take(120) },
                Modifier
                    .fillMaxWidth()
                    .then(stage(0.12f, 0.36f, 20f, 0.965f))
                    .focusRequester(input)
                    .onFocusChanged { if (!it.isFocused) editing = false }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            when (event.key) {
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                    if (!editing) {
                                        editing = true
                                        keyboard?.show()
                                        return@onPreviewKeyEvent true
                                    }
                                }
                                Key.DirectionDown -> {
                                    editing = false
                                    keyboard?.hide()
                                    search.requestFocus()
                                    return@onPreviewKeyEvent true
                                }
                                else -> {
                                    if (!editing && event.utf16CodePoint >= 32) {
                                        editing = true
                                    }
                                }
                            }
                        }
                        false
                    }
                    .focusProperties { down = search },
                readOnly = !editing,
                singleLine = true, shape = RoundedCornerShape(50),
                placeholder = { Caption(words("輸入作品名稱","輸入片名", en = "Enter a title"), size = 17) },
                textStyle = MaterialTheme.typography.titleLarge.copy(color = Color.White, fontSize = 18.sp),
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Color.White) },
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, cursorColor = Rose, unfocusedBorderColor = Fog.copy(.45f)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(query) })
            )
            Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(words("搜尋", en = "Search"), stage(0.24f, 0.34f, 18f, 0.94f).focusRequester(search).headerNavigation(), Icons.Rounded.Search) { submit(query) }
                Action(words("語音搜尋", en = "Voice search"), stage(0.33f, 0.34f, 18f, 0.94f).focusRequester(voiceAction).headerNavigation(), icon = Icons.Rounded.Mic) {
                    runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)) }
                        .onFailure { voiceMissing = true }
                }
                if (query.isNotEmpty()) Action(words("清除", en = "Clear"), stage(0.40f, 0.32f, 16f, 0.94f).headerNavigation(), icon = Icons.Rounded.Close) { query = ""; input.requestFocus() }
            }
            if (voiceMissing) Caption(words("這部電視未提供語音搜尋。","呢部電視未支援語音搜尋。", en = "Voice search is unavailable on this TV."))
            if (history.itemCount > 0) {
                Row(stage(0.42f, 0.36f, 16f, 0.97f), verticalAlignment = Alignment.CenterVertically) {
                    Heading(words("最近搜尋", en = "Recent searches"),19, Modifier.weight(1f))
                    Action(words("全部清除", en = "Clear all"),
                        Modifier.focusRequester(clearAll).focusProperties { up = voiceAction; down = firstHistory },
                        compact = true, destructive = true) { clear = "" }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(history.itemCount) { i ->
                        history[i]?.keyword?.let { text ->
                            val rowIdx = (i / 2).coerceAtMost(4)
                            Row(
                                stage(0.50f + rowIdx * 0.09f, 0.34f, 16f, 0.96f),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                val navigation = if (i < 2) Modifier.focusProperties { up = clearAll } else Modifier
                                val entry = if (i == 0) navigation.focusRequester(firstHistory) else navigation
                                Action(text, Modifier.weight(1f).then(entry), Icons.Rounded.History, compact = true,
                                    idleColor = Color.White.copy(.07f)) { submit(text) }
                                Action(words("刪除", en = "Delete"), navigation, compact = true, destructive = true) { clear = text }
                            }
                        }
                    }
                }
            }
        }
        if (server.isNotBlank()) Column(Modifier.width(248.dp).padding(top = 52.dp),horizontalAlignment = Alignment.CenterHorizontally) {
            Box(stage(0.30f, 0.38f, 26f, 0.88f)) {
                CodeImage(server, 248)
            }
            Spacer(Modifier.height(16.dp))
            Heading(words("用手機輸入", en = "Use your phone"), 19, stage(0.44f, 0.34f, 14f, 0.97f))
            Spacer(Modifier.height(9.dp))
            Caption(words("連上相同 Wi-Fi 後掃碼","連同一個 Wi-Fi 再掃碼", en = "Scan on the same Wi-Fi as your TV."),
                stage(0.52f, 0.34f, 12f, 0.98f), lines = 4)
        }
    }
    LaunchedEffect(clear) { onConfirmOpenChanged(clear != null) }
    if (autoFocusInput) TakeFocus(input)
    clear?.let { keyword ->
        ConfirmChoice(if (keyword.isEmpty()) words("清除搜尋記錄？", en = "Clear search history?") else words("刪除這次搜尋？","刪除呢次搜尋？", en = "Delete this search?"),
            { clear = null }) {
            if (keyword.isEmpty()) viewModel.deleteAllHistory() else viewModel.deleteHistory(keyword)
            clear = null
            search.requestFocus()
        }
    }
}

@Composable internal fun ConfirmChoice(title: String,close: ()->Unit,ok: ()->Unit) {
    val focus = remember { FocusRequester() }
    Panel(title,close) {
        Action(words("取消", en = "Cancel"),Modifier.fillMaxWidth().focusRequester(focus), onClick = close)
        Action(words("確認", en = "Confirm"),Modifier.fillMaxWidth(),onClick = ok)
        TakeFocus(focus)
    }
}
