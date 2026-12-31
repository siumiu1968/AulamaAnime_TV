@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.TvDialog
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.player.PlaybackSourceFallbackPolicy
import com.jing.sakura.player.PlaybackSourceFallback

private val EpisodeEdge = 20.dp

// Mask only the scrolling rows so the video and the pinned source button stay untouched.
private fun Modifier.episodeEdges() = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val edge = (EpisodeEdge.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(.5f)
    val mask = Brush.verticalGradient(
        0f to Color.Transparent, edge to Color.Black,
        1f - edge to Color.Black, 1f to Color.Transparent
    )
    onDrawWithContent {
        drawContent()
        drawRect(mask, blendMode = BlendMode.DstIn)
    }
}

@Composable
internal fun PlayerChoices(
    title: String, labels: List<String>, chosen: Int, close: () -> Unit,
    sources: List<AnimePlayList> = emptyList(), currentSource: Int = -1,
    switch: (PlaybackSourceFallback) -> Unit = {}, showControls: () -> Unit = {},
    onPanelWidth: (Int) -> Unit = {}, onLeft: Boolean = false, choose: (Int) -> Unit
) {
    val lines = remember(sources) { playableLines(sources) }
    val counts = remember(lines) { lines.map { it.value.episodeList.size } }
    val range = remember(counts) { (counts.minOrNull() ?: 0)..(counts.maxOrNull() ?: 0) }
    val canSwitch = lines.size > 1 && lines.any { it.index == currentSource }
    val english = LocalTvLanguage.current == TvLanguage.English
    val movieSources = english && canSwitch && labels.singleOrNull() == "Movie"
    // Previewing a route must not change the playing episode, history or position.
    var preview by remember(sources, currentSource, chosen) { mutableStateOf(currentSource) }
    val current = lines.indexOfFirst { it.index == preview }
    val previewLine = sources.getOrNull(preview)
    val episode = sources.getOrNull(currentSource)?.episodeList?.getOrNull(chosen)
    val previewLabels = remember(previewLine, labels, preview, currentSource) {
        if (preview == currentSource || previewLine == null) labels else previewLine.episodeList.map { it.episode }
    }
    val selectedEpisode = remember(previewLine, episode, chosen, preview, currentSource) {
        if (preview == currentSource) chosen
        else if (previewLine != null && episode != null) PlaybackSourceFallbackPolicy.matchingEpisode(previewLine, episode) ?: -1
        else -1
    }
    var selectingSource by remember(canSwitch, movieSources) { mutableStateOf(movieSources) }
    var returnToSource by remember { mutableStateOf(false) }
    val backToEpisodes = {
        selectingSource = false
        returnToSource = true
    }
    PlayerPanel(close, showControls, if (selectingSource && !movieSources) backToEpisodes else null,
        onPanelWidth = onPanelWidth, onLeft = onLeft,
        width = if (!canSwitch) 250.dp else if (english) 324.dp else 292.dp) { finish ->
        val move = motion(280)
        AnimatedContent(
            targetState = selectingSource,
            transitionSpec = {
                val sign = if (targetState) 1 else -1
                // Keep the panel moving, but never draw the two sets of labels
                // on top of each other. The short slide stays inside the gutter.
                val handoff = move * 5 / 14
                val enter = fadeIn(tween(move - handoff, handoff, LinearOutSlowInEasing)) +
                    slideInHorizontally(tween(move - handoff, handoff, LinearOutSlowInEasing)) { it * sign / 18 }
                val exit = fadeOut(tween(handoff, easing = LinearEasing)) +
                    slideOutHorizontally(tween(handoff)) { -it * sign / 18 }
                (enter togetherWith exit).using(SizeTransform(clip = false) { _, _ -> tween(move) })
            },
            label = "Episode and source selection"
        ) { sourcePage ->
            val sourceFocus = remember { FocusRequester() }
            val first = remember { FocusRequester() }
            val isCurrent = sourcePage == selectingSource
            Column(Modifier.fillMaxWidth().focusProperties { if (!isCurrent) canFocus = false }
                .padding(horizontal = 16.dp, vertical = 18.dp)) {
                Heading(if (sourcePage) words("選擇線路", en = "Subtitle source") else title, 21, Modifier.padding(start = 10.dp))
                Spacer(Modifier.height(12.dp))
                if (!sourcePage && canSwitch) {
                    Action(lines[current].value.name, Modifier.padding(horizontal = 6.dp)
                        .fillMaxWidth().focusRequester(sourceFocus), Icons.Rounded.SwapHoriz) {
                        if (isCurrent) {
                            returnToSource = false
                            selectingSource = true
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                val rows = if (sourcePage) lines.map { line ->
                    val name = com.jing.sakura.compose.common.localizedText(line.value.name)
                    if (english) name else "$name   ${line.value.episodeList.size} 集"
                } else previewLabels
                val active = if (sourcePage) current else selectedEpisode
                val focusIndex = active.coerceAtLeast(0)
                val list = rememberLazyListState((focusIndex - 2).coerceAtLeast(0))
                val episodes = !sourcePage && sources.isNotEmpty()
                LazyColumn(state = list,
                    modifier = if (episodes) Modifier.episodeEdges() else Modifier,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = if (episodes) EpisodeEdge else 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rows.size) { i ->
                        val entry = if (i == focusIndex) Modifier.focusRequester(first) else Modifier
                        Action(rows[i], Modifier.fillMaxWidth().then(entry).then(
                            if (!sourcePage && canSwitch) Modifier.focusProperties { left = sourceFocus }
                            else Modifier
                        ), selected = i == active, showCheck = true,
                            styleLabel = if (!sourcePage || english) null else { text, light ->
                                episodeCountLabel(text, counts[i], range, light)
                            }
                        ) {
                            if (isCurrent) when {
                                movieSources -> {
                                    val line = lines[i]
                                    if (line.index == currentSource) finish { choose(chosen) }
                                    else finish { switch(PlaybackSourceFallback(line.index, line.value.name, 0)) }
                                }
                                sourcePage -> {
                                    preview = lines[i].index
                                    returnToSource = false
                                    selectingSource = false
                                }
                                preview == currentSource -> finish { choose(i) }
                                previewLine != null -> finish { switch(PlaybackSourceFallback(preview, previewLine.name, i)) }
                            }
                        }
                    }
                }
                if (isCurrent) TakeFocus(if (!sourcePage && returnToSource) sourceFocus else first)
            }
        }
    }
}

@Composable
internal fun SubtitleChoices(
    labels: List<String>,
    selectedIndex: Int,
    close: () -> Unit,
    showControls: () -> Unit = {},
    onPanelWidth: (Int) -> Unit = {},
    onSelect: (Int) -> Unit
) {
    val first = remember { FocusRequester() }
    val active = selectedIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
    val list = rememberLazyListState((active - 2).coerceAtLeast(0))
    PlayerPanel(close, showControls, onPanelWidth = onPanelWidth, width = 310.dp) { finish ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp)) {
            Heading("Subtitles", 21, Modifier.padding(start = 10.dp))
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                state = list,
                modifier = if (labels.size > 6) Modifier.episodeEdges() else Modifier,
                contentPadding = PaddingValues(
                    horizontal = 6.dp,
                    vertical = if (labels.size > 6) EpisodeEdge else 6.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(labels.size) { i ->
                    val entry = if (i == active) Modifier.focusRequester(first) else Modifier
                    Action(
                        labels[i],
                        Modifier.fillMaxWidth().then(entry),
                        selected = i == active,
                        showCheck = true
                    ) {
                        finish { onSelect(i) }
                    }
                }
            }
            TakeFocus(first)
        }
    }
}

@Composable internal fun CommentControls(
    allowComments: Boolean, close: () -> Unit, showControls: () -> Unit = {},
    episodeCommentsEmpty: Boolean, creditLabel: String? = null, openCredit: () -> Unit = {},
    translationNotice: String? = null, changed: () -> Unit
) {
    val first = remember { FocusRequester() }
    PlayerPanel(close, showControls, previewComments = allowComments && episodeCommentsEmpty) { finish ->
        Column(Modifier.padding(horizontal = 19.dp, vertical = 20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(words("彈幕", en = "Comments"), 21, Modifier.padding(start = 7.dp))
            Spacer(Modifier.height(2.dp))
            if (allowComments) {
                CommentChoices(first, changed, translationNotice)
                if (creditLabel != null) {
                    Action(creditLabel, Modifier.fillMaxWidth()) { openCredit() }
                }
            } else Caption(words("登入 Aulama ID 即可開啟彈幕。","登入 Aulama ID 就可以睇彈幕。", en = "Sign in with Aulama ID to enable comments."), lines = 2)
            Action(words("返回播放", en = "Back to playback"), Modifier.fillMaxWidth().then(if (!allowComments) Modifier.focusRequester(first) else Modifier)) {
                finish {}
            }
            TakeFocus(first)
        }
    }
}

private typealias FinishPanel = (() -> Unit) -> Unit

// The panel keeps its focus during the return animation, but held keys must stop immediately.
internal val LocalPlayerPanelActive = staticCompositionLocalOf<() -> Boolean> { { true } }

@Composable
internal fun PlayerPanel(
    close: () -> Unit,
    showControls: () -> Unit,
    popPage: (() -> Unit)? = null,
    previewComments: Boolean = false,
    inPlayerWindow: Boolean = false,
    registerBack: (((() -> Unit)?) -> Unit)? = null,
    onPanelWidth: (Int) -> Unit = {},
    width: Dp = 250.dp,
    onLeft: Boolean = false,
    surface: Modifier = Modifier.floatingPanel(outline = false),
    content: @Composable (FinishPanel) -> Unit
) {
    // Keep the panel alive until the return flight ends. A second press must not
    // run a second selection or pass through to the playback controls underneath.
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val active = remember { { pending == null } }
    val finish: FinishPanel = { action ->
        if (pending == null) {
            pending = action
            showControls()
        }
    }
    val back = { if (pending == null) { if (popPage != null) popPage() else finish {} } }
    val currentBack by rememberUpdatedState(back)
    DisposableEffect(Unit) {
        registerBack?.invoke { currentBack() }
        onDispose { registerBack?.invoke(null) }
    }
    val panel: @Composable () -> Unit = {
        val host = if (inPlayerWindow) Modifier.focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()
            else Modifier
        Box(host.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) TvSession.interact()
            pending != null
        }, contentAlignment = if (onLeft) Alignment.CenterStart else Alignment.CenterEnd) {
            val end = 24.dp
            if (previewComments && pending == null) DanmakuPreview(width + end)
            Box(Modifier.fillMaxSize().focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null, onClick = back))
            Box(Modifier.onSizeChanged { onPanelWidth(it.width) }
                .padding(start = if (onLeft) end else 0.dp, end = if (onLeft) 0.dp else end,
                    top = 18.dp, bottom = 18.dp).width(width)
                .playerPanelMotion(pending != null) {
                    close()
                    pending?.invoke()
                }.then(surface)) {
                CompositionLocalProvider(InPanel provides true, LocalPlayerPanelActive provides active) { content(finish) }
            }
            if (pending != null) Box(Modifier.fillMaxSize().focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null) {})
        }
    }
    if (inPlayerWindow) {
        // A second fullscreen translucent surface forces GPU composition of both UI layers
        // on every particle update. Share the existing overlay above the video instead.
        BackHandler(onBack = back)
        panel()
    } else {
        TvDialog(back) {
            ClearVideoDim()
            panel()
        }
    }
}

@Composable internal fun ClearVideoDim() {
    val window = (LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    SideEffect { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) }
}
