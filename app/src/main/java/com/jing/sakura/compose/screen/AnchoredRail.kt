package com.jing.sakura.compose.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.jing.sakura.TvAudio
import com.jing.sakura.TvOptions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jing.sakura.compose.common.rememberCarouselGlide
import com.jing.sakura.compose.common.PosterShape
import com.jing.sakura.compose.common.selectionRing
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.compose.common.virtualCarouselCenterIndex
import com.jing.sakura.compose.common.virtualCarouselItemCount
import com.jing.sakura.data.AnimeData
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.home.homeRowShouldLoop
import com.jing.sakura.home.previewCardAlpha
import com.jing.sakura.home.previewDimDelayMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal val RailPosterWidth = 149.dp
internal val RailPosterHeight = 212.dp

private class RailWindow(val keys: List<String>, val loop: Boolean, val state: LazyListState)
private class RailChange(val start: Int, val motion: PosterEntrance)

// Compare what is actually on screen, including the end of a looping row.
// A title inserted before the first selection must not end up off the left edge.
private fun RailWindow.reflow(keysNow: List<String>, cursor: Int, loopNow: Boolean): RailChange? {
    if (keys == keysNow) return null
    val first = state.firstVisibleItemIndex % keys.size
    val advance = (cursor % keysNow.size - first).takeIf { it in 1..2 } ?: 0
    val start = cursor - advance
    fun window(ids: List<String>, offset: Int, repeats: Boolean) =
        List(minOf(6, if (repeats) ids.size else ids.size - offset)) { ids[(offset + it) % ids.size] }
    val before = window(keys, first, loop)
    val after = window(keysNow, start % keysNow.size, loopNow)
    if (before == after) return null
    val slots = after.map { before.indexOf(it) }
    return RailChange(start, PosterEntrance(after.size, previousSlots = slots,
        delayMs = 0, stepMs = 22, duration = 310, arrivalDelayMs = 85))
}

/** Keep remote input on the row, but draw the highlight on the moving card itself. */
@Composable
internal fun AnchoredRail(
    count: Int, initial: Int, width: Dp, height: Dp, gap: Dp, modifier: Modifier,
    loop: Boolean, label: (Int) -> String,
    select: (Int) -> Unit, open: (Int) -> Unit, itemKeys: List<String>? = null, entrance: PosterEntrance? = null,
    idleDelayMs: Long = 900L, onMove: ((Int) -> Unit)? = null, animateChanges: Boolean = false,
    card: @Composable (index: Int, distance: Int, focused: Boolean, idle: Boolean, modifier: Modifier) -> Unit
) {
    if (count == 0) return
    val copies = if (loop) 10001 else 1
    val total = virtualCarouselItemCount(count, copies)
    // Rows may be re-ranked by a late network response while the viewer is browsing.
    // Save the show's identity, not its position in a previous copy of the carousel.
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val cursorState = if (itemKeys == null) {
        rememberSaveable(count, initial, loop) {
            mutableIntStateOf(virtualCarouselCenterIndex(count, initial.coerceIn(0, count - 1), copies))
        }
    } else remember(itemKeys, loop) {
        mutableIntStateOf(virtualCarouselCenterIndex(count, restoredLibraryIdentityIndex(selectedKey, itemKeys), copies))
    }
    var cursor by cursorState
    fun highlight() {
        val index = cursor % count
        selectedKey = itemKeys?.get(index)
        select(index)
    }
    var focused by remember { mutableStateOf(false) }
    var idle by remember(focused, cursorState, idleDelayMs) { mutableStateOf(false) }
    val reduced = motion() == 0
    var previous by remember { mutableStateOf<RailWindow?>(null) }
    val change = remember(itemKeys, loop, animateChanges, reduced) {
        if (animateChanges && !reduced && itemKeys != null) previous?.reflow(itemKeys, cursor, loop) else null
    }
    val initialSlot = remember(cursorState) { change?.start ?: cursor }
    // Rebase the virtual list before its first layout. The parent keeps D-pad focus.
    val state = key(if (animateChanges) itemKeys else null) { rememberLazyListState(initialSlot) }
    if (animateChanges && itemKeys != null) {
        val window = remember(itemKeys, loop, state) { RailWindow(itemKeys, loop, state) }
        SideEffect { previous = window }
    }
    if (change != null) LaunchedEffect(change) {
        change.motion.play()
        change.motion.finish()
    }
    val glide = key(itemKeys) { rememberCarouselGlide(state, width, gap) }
    val transition = if (change == null) entrance else change.motion.takeUnless { it.finished }
    val startSlot = remember(transition) { change?.start ?: cursor }
    val cardModifier = remember(width, height) {
        Modifier.size(width, height).focusProperties { canFocus = false }
    }
    LaunchedEffect(count, initial, loop, itemKeys) {
        if (focused && itemKeys != null) highlight()
        if (state.firstVisibleItemIndex != initialSlot || state.firstVisibleItemScrollOffset != 0)
            state.scrollToItem(initialSlot)
    }
    LaunchedEffect(focused, cursorState, idleDelayMs) {
        // Include the dimmed state so a fast reversal back to the same slot still rearms the timer.
        if (focused) snapshotFlow { if (idle) null else cursor }.collectLatest { slot ->
            if (slot == null) return@collectLatest
            delay(idleDelayMs)
            if (cursor == slot) idle = true
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().height(height + 16.dp)
        .semantics { contentDescription = label(cursor % count) }
        .onFocusChanged {
            if (it.isFocused && !focused) highlight()
            focused = it.isFocused
        }
        .onPreviewKeyEvent { event ->
            when (event.key) {
                Key.DirectionLeft, Key.DirectionRight -> {
                    if (event.type == KeyEventType.KeyDown) {
                        val delta = if (event.key == Key.DirectionRight) 1 else -1
                        val next = (cursor + delta).coerceIn(0, total - 1)
                        if (next != cursor) {
                            transition?.finish()
                            idle = false
                            cursor = next
                            if (count > 1) onMove?.invoke(delta)
                            glide.glideTo(next, reduced)
                            highlight()
                        }
                    }
                    true
                }
                Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar -> {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) open(cursor % count)
                    true
                }
                else -> false
            }
        }.focusable(), contentAlignment = Alignment.CenterStart) {
        LazyRow(Modifier.fillMaxWidth(), state, userScrollEnabled = false,
            horizontalArrangement = Arrangement.spacedBy(gap),
            contentPadding = PaddingValues(start = Margin, end = (maxWidth - Margin - width).coerceAtLeast(0.dp))) {
            items(total) { slot ->
                card(slot % count, slot - cursor, focused, idle,
                    cardModifier.enterPoster(transition, slot - startSlot, width + gap))
            }
        }
    }
}

@Composable
internal fun PosterRail(
    items: List<AnimeData>, width: Dp, height: Dp, modifier: Modifier = Modifier,
    unfocused: Float = .66f, preview: Boolean = false, loop: Boolean = homeRowShouldLoop(items.size),
    entrance: PosterEntrance? = null, animateChanges: Boolean = false,
    playMove: (Int) -> Unit = TvAudio::movePoster,
    focus: (AnimeData) -> Unit, open: (AnimeData) -> Unit
) {
    val preferences = TvPreviewPreferences.get(LocalContext.current)
    val dwell by preferences.timing(PreviewTimer.Focus).collectAsState()
    val previewEnabled by preferences.previewEnabled.collectAsState()
    val latestOpen = rememberUpdatedState(open)
    AnchoredRail(items.size, 0, width, height, 13.dp, modifier, loop, { items[it].title },
        { focus(items[it]) }, { open(items[it]) },
        itemKeys = remember(items) { items.map { it.sourceId + ":" + it.id } }, entrance = entrance,
        idleDelayMs = previewDimDelayMs(dwell), onMove = { if (TvOptions.effects) playMove(it) },
        animateChanges = animateChanges
    ) { index, distance, focused, idle, m ->
        val current = distance == 0 && focused
        val target = previewCardAlpha(focused, current, idle, preview, previewEnabled, unfocused)
        RailPoster(items[index], m, current, idle, target, latestOpen)
    }
}

// Distance changes for every visible slot, but only the old and new selections need new animations.
@Composable
private fun RailPoster(
    anime: AnimeData, modifier: Modifier, current: Boolean, idle: Boolean, target: Float,
    open: State<(AnimeData) -> Unit>
) {
    val opacity = animateFloatAsState(target, tween(motion(if (current) 75 else if (idle) 490 else 180)), label = "shelf light")
    val emphasis = animateFloatAsState(if (current) 1f else 0f,
        tween(motion(if (current) 115 else 85)), label = "poster selection")
    val lit by remember { derivedStateOf { emphasis.value > 0f } }
    val rim = if (lit || current) Modifier.selectionRing(artworkColorState(anime.imageUrl), PosterShape, emphasis)
        else Modifier
    // Keep the image and its slot mounted for instant D-pad navigation. Alpha alone
    // doesn't remove a hidden poster's touch or accessibility action.
    val card = if (target == 0f) modifier.clearAndSetSemantics { } else modifier
    Poster(anime, card.then(rim).graphicsLayer { alpha = opacity.value }, marquee = current) {
        if (target > 0f && opacity.value > 0f) open.value(anime)
    }
}
