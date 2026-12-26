package com.jing.sakura.compose.screen

import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import com.jing.sakura.compose.common.AulamaMotion
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.detail.DetailRatingState
import com.jing.sakura.extend.showShortToast
import kotlinx.coroutines.launch

internal enum class DetailPane { Synopsis, Stars, Lines }
internal val DetailBackHeight = 40.dp

@Stable
internal class DetailExpansion {
    val amount = Animatable(0f)
    val scroll = ScrollState(0)
    val synopsis = FocusRequester()
    val stars = FocusRequester()
    val line = FocusRequester()
    var truncated by mutableStateOf(false)
    var backTop by mutableIntStateOf(0)
    var pane by mutableStateOf<DetailPane?>(null)
        private set
    var open by mutableStateOf(false)
        private set
    val reading get() = pane == DetailPane.Synopsis
    val active get() = pane != null
    var originX = 0f
        private set

    fun show(which: DetailPane, start: Float = 0f) {
        if (active) return
        originX = start
        pane = which
        open = true
    }
    fun close() { open = false }
    fun finish() { pane = null }
}

// The rails stay mounted so closing restores the exact scroll position and focus.
internal fun Modifier.belowExpansion(state: DetailExpansion): Modifier {
    if (!state.active) return this
    return graphicsLayer {
        translationY = 262.dp.toPx() * state.amount.value
        alpha = 1f - state.amount.value
    }.clearAndSetSemantics { }.onPreviewKeyEvent { true }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

@Composable
internal fun DetailTriggers(state: DetailExpansion, rating: DetailRatingState) {
    @Composable fun trigger(pane: DetailPane, label: String, target: FocusRequester) {
        var start by remember { mutableFloatStateOf(0f) }
        Action(label, Modifier.focusRequester(target).onGloballyPositioned {
            if (!state.active) start = it.positionInRoot().x
        }.graphicsLayer {
            if (state.pane == pane) {
                translationY = -262.dp.toPx() * state.amount.value
                alpha = (1f - 5f * state.amount.value).coerceAtLeast(0f)
            }
        }, if (pane == DetailPane.Synopsis) Icons.Rounded.Info else Icons.Rounded.Star) {
            state.show(pane, start)
        }
    }
    if (state.truncated) trigger(DetailPane.Synopsis, words("簡介", en = "Synopsis"), state.synopsis)
    if (rating.available) trigger(DetailPane.Stars, if (rating.score > 0) "${rating.score} / 5" else words("評分", en = "Rating"), state.stars)
}

@Composable
internal fun DetailExpansionContent(
    state: DetailExpansion, rating: DetailRatingState, fallback: FocusRequester,
    lines: List<AnimePlayList>, current: Int, accent: Color, choose: (Int) -> Unit,
    save: suspend (Int) -> Boolean
) {
    val duration = motion(if (state.open) 350 else 270)
    LaunchedEffect(state, state.open) {
        val pane = state.pane ?: return@LaunchedEffect
        if (state.open) {
            state.amount.animateTo(1f, tween(duration, easing = LinearOutSlowInEasing))
        } else {
            if (state.reading) launch { state.scroll.animateScrollTo(0, tween(duration)) }
            state.amount.animateTo(0f, tween(duration))
            state.finish()
            withFrameNanos { }
            val target = when {
                pane == DetailPane.Synopsis && state.truncated -> state.synopsis
                pane == DetailPane.Stars && rating.available -> state.stars
                pane == DetailPane.Lines && lines.any { it.episodeList.isNotEmpty() } -> state.line
                else -> fallback
            }
            target.requestFocus()
        }
    }
    if (!state.active) return
    BackHandler { state.close() }
    val initial = remember { FocusRequester() }
    TakeFocus(initial)
    Box(Modifier.padding(start = Margin, top = DetailHeaderHeight).onPreviewKeyEvent { !state.open }) {
        if (state.reading) {
            val scope = rememberCoroutineScope()
            val step = with(LocalDensity.current) { 90.dp.toPx().toInt() }
            val scrollDuration = motion(165)
            Action(words("返回", en = "Back"), Modifier.height(DetailBackHeight).focusRequester(initial).graphicsLayer {
                val t = state.amount.value
                translationX = (state.originX - Margin.toPx()) * (1f - t)
                translationY = (state.backTop - DetailHeaderHeight.roundToPx()) * t
                alpha = (t * 5f).coerceAtMost(1f)
            }.onPreviewKeyEvent { e ->
                when (e.key) {
                    Key.DirectionUp, Key.DirectionDown -> {
                        if (e.type == KeyEventType.KeyDown) {
                            val next = state.scroll.value + if (e.key == Key.DirectionDown) step else -step
                            scope.launch { state.scroll.animateScrollTo(next, tween(scrollDuration)) }
                        }
                        true
                    }
                    Key.DirectionLeft, Key.DirectionRight -> true
                    else -> false
                }
            }, Icons.Rounded.ArrowBack, onClick = state::close)
        } else if (state.pane == DetailPane.Lines) {
            DetailLines(state, lines, current, accent, initial, choose)
        } else DetailStars(state, rating, initial, save)
    }
}

internal fun episodeCountLabel(text: String, count: Int, range: IntRange, light: Boolean) =
    buildAnnotatedString {
        append(text)
        addStyle(SpanStyle(color = episodeCountColor(count, range, light)), text.lastIndexOf(count.toString()).coerceAtLeast(0), text.length)
    }

internal fun episodeCountColor(count: Int, range: IntRange, onLightBackground: Boolean): Color {
    val green = if (onLightBackground) Color(0xff087044) else Color(0xff69edaa)
    if (count == range.last) return green
    val red = if (onLightBackground) Color(0xffb52635) else Color(0xffff8585)
    val amber = if (onLightBackground) Color(0xff895000) else Color(0xffffd264)
    val fraction = (count - range.first).toFloat() / (range.last - range.first)
    return if (fraction <= .5f) lerp(red, amber, fraction * 2)
    else lerp(amber, green, fraction * 2 - 1)
}

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
private fun DetailLines(
    state: DetailExpansion, playlists: List<AnimePlayList>, current: Int, accent: Color,
    initial: FocusRequester, choose: (Int) -> Unit
) {
    // Navigation uses adjacent visible cells. Playback still uses the original playlist index.
    val lines = remember(playlists) { playableLines(playlists) }
    if (lines.isEmpty()) {
        LaunchedEffect(Unit) { state.close() }
        return
    }
    val focused = lines.indexOfFirst { it.index == current }.coerceAtLeast(0)
    val targets = remember(lines.size, focused) {
        List(lines.size) { if (it == focused) initial else FocusRequester() }
    }
    val countRange = remember(lines) {
        val counts = lines.map { it.value.episodeList.size }
        counts.min()..counts.max()
    }
    Column(Modifier.padding(end = Margin, bottom = 18.dp).graphicsLayer {
        val t = state.amount.value
        translationY = (1f - t) * 59.dp.toPx()
        alpha = t
    }.verticalScroll(rememberScrollState()).padding(vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val english = LocalTvLanguage.current == TvLanguage.English
        Heading(words("播放線路", en = "Subtitle source"), 18, color = accent)
        for (start in lines.indices step 2) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (index in start..minOf(start + 1, lines.lastIndex)) {
                    val (playlistIndex, item) = lines[index]
                    val selected = playlistIndex == current
                    // The English catalog reports aired episodes, not verified coverage for each source.
                    val info = if (english) "" else "   ${item.episodeList.size} 集"
                    val destination = targets[index]
                    Action(localizedText(item.name) + info, Modifier
                        .focusRequester(destination).focusProperties {
                            left = if (index > start) targets[index - 1] else FocusRequester.Cancel
                            right = if (index == start) targets.getOrNull(index + 1) ?: FocusRequester.Cancel else FocusRequester.Cancel
                            up = targets.getOrNull(index - 2) ?: FocusRequester.Cancel
                            down = if (start + 2 < lines.size) targets[minOf(index + 2, lines.lastIndex)] else FocusRequester.Cancel
                        }.semantics {
                            this.selected = selected
                        }.graphicsLayer {
                            val delay = .07f * minOf(index, 4)
                            val t = ((state.amount.value - delay) / (1f - delay)).coerceIn(0f, 1f)
                            translationY = (1f - t) * 14.dp.toPx()
                            alpha = t
                        }, if (selected) Icons.Rounded.Check else null, selected = selected,
                        // Reserve the checkmark's width even before the user selects the line.
                        labelModifier = if (selected) Modifier else Modifier.padding(horizontal = 12.dp),
                        styleLabel = if (english) null else { text, light ->
                            episodeCountLabel(text, item.episodeList.size, countRange, light)
                        },
                        selectedColor = accent) {
                        if (state.open) {
                            choose(playlistIndex)
                            state.close()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailStars(
    state: DetailExpansion, rating: DetailRatingState, initial: FocusRequester, save: suspend (Int) -> Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    val below = remember { FocusRequester() }
    val failure = words("未能更新評分，請稍後再試", en = "Could not update your rating. Try again later.")
    fun submit(score: Int) {
        if (pending || rating.saving || !state.open) return
        pending = true
        scope.launch {
            if (save(score)) state.close() else {
                pending = false
                context.showShortToast(failure)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RatingStars(initial, below, rating.score, !pending && !rating.saving, state, ::submit)
        Action(words("移除", en = "Remove"),
            Modifier.focusRequester(below).graphicsLayer {
                alpha = ((state.amount.value - .35f) / .65f).coerceIn(0f, 1f)
                translationY = (1f - alpha) * 12.dp.toPx()
            }.onPreviewKeyEvent { e ->
                when (e.key) {
                    Key.DirectionUp -> { if (e.type == KeyEventType.KeyDown) initial.requestFocus(); true }
                    Key.DirectionLeft, Key.DirectionRight, Key.DirectionDown -> true
                    else -> false
                }
            }, Icons.Rounded.Close) {
            if (rating.score > 0) submit(0) else state.close()
        }
    }
}

@Composable
internal fun RatingStars(
    initial: FocusRequester,
    below: FocusRequester,
    score: Int = 0,
    enabled: Boolean = true,
    state: DetailExpansion? = null,
    submit: (Int) -> Unit
) {
    var chosen by remember { mutableIntStateOf(score.coerceIn(1, 5)) }
    var edited by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val label = words("為作品評分", en = "Rate this title")
    val fillTime = motion(180)
    val reduced = fillTime == 0
    // One moving edge can reverse mid-star without queuing remote key repeats.
    val level = animateFloatAsState(chosen.toFloat(), tween(fillTime, easing = AulamaMotion.EaseInOut), label = "rating fill")
    LaunchedEffect(score) {
        if (!edited && enabled) chosen = score.coerceIn(1, 5)
    }
    Row(Modifier.focusRequester(initial).onFocusChanged { focused = it.isFocused }
        .semantics {
            contentDescription = label
            stateDescription = "$chosen / 5"
            onClick { if (enabled) submit(chosen); enabled }
        }.onPreviewKeyEvent { e ->
            val down = e.type == KeyEventType.KeyDown && enabled
            when (e.key) {
                Key.DirectionLeft, Key.DirectionRight -> {
                    if (down) {
                        edited = true
                        chosen = (chosen + if (e.key == Key.DirectionRight) 1 else -1).coerceIn(1, 5)
                    }
                    true
                }
                Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar -> {
                    if (down && e.nativeKeyEvent.repeatCount == 0) submit(chosen)
                    true
                }
                Key.DirectionDown -> { if (down) below.requestFocus(); true }
                Key.DirectionUp -> true
                else -> false
            }
        }.focusable(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (n in 1..5) {
            val active = focused && n == chosen
            val pop = animateFloatAsState(if (active) 1.18f else 1f, AulamaMotion.focusSpring(reduced), label = "star")
            val lift = remember { Animatable(0f) }
            LaunchedEffect(active, reduced) {
                if (reduced) lift.snapTo(0f) else {
                    if (active && edited) lift.animateTo(1f, tween(90, easing = LinearOutSlowInEasing))
                    if (lift.value > 0f) lift.animateTo(0f, tween(150))
                }
            }
            Box(Modifier.size(48.dp).graphicsLayer {
                    val t = (((state?.amount?.value ?: 1f) - .055f * (n - 1)) / .78f).coerceIn(0f, 1f)
                    val x = if (state == null) 0f else state.originX - Margin.toPx() - (54 * (n - 1)).dp.toPx()
                    translationX = (1f - t) * x
                    translationY = (1f - t) * 12.dp.toPx() - lift.value * 6.dp.toPx()
                    alpha = t * if (focused) 1f else .72f
                    scaleX = (.38f + t * .62f) * pop.value
                    scaleY = scaleX
                }.semantics { contentDescription = "$n / 5" }.focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null, enabled = enabled, role = Role.Button) { submit(n) }) {
                Icon(Icons.Rounded.StarBorder, null, Modifier.fillMaxSize().drawWithContent {
                    val fill = (level.value - (n - 1)).coerceIn(0f, 1f)
                    if (fill < 1f) clipRect(left = size.width * fill) { this@drawWithContent.drawContent() }
                }, tint = Fog)
                Icon(Icons.Rounded.Star, null, Modifier.fillMaxSize().drawWithContent {
                    val fill = (level.value - (n - 1)).coerceIn(0f, 1f)
                    if (fill > 0f) clipRect(right = size.width * fill) { this@drawWithContent.drawContent() }
                }, tint = Color(0xffffd264))
            }
        }
    }
}
