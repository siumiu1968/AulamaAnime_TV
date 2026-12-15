package com.jing.sakura.compose.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jing.sakura.compose.common.rememberCarouselGlide
import com.jing.sakura.compose.common.PosterShape
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.compose.common.virtualCarouselCenterIndex
import com.jing.sakura.compose.common.virtualCarouselItemCount
import com.jing.sakura.data.AnimeData
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.home.homeRowShouldLoop
import com.jing.sakura.home.previewDimDelayMs
import kotlinx.coroutines.delay

/** One focus target per row. The frame stays put even when key repeats outrun rendering. */
@Composable
internal fun AnchoredRail(
    count: Int, initial: Int, width: Dp, height: Dp, gap: Dp, modifier: Modifier,
    loop: Boolean, label: (Int) -> String, accent: @Composable (Int) -> Color,
    select: (Int) -> Unit, open: (Int) -> Unit, itemKeys: List<String>? = null, entrance: PosterEntrance? = null,
    idleDelayMs: Long = 900L,
    card: @Composable (index: Int, distance: Int, focused: Boolean, idle: Boolean, modifier: Modifier) -> Unit
) {
    if (count == 0) return
    val copies = if (loop) 10001 else 1
    val total = virtualCarouselItemCount(count, copies)
    // Rows may be re-ranked by a late network response while the viewer is browsing.
    // Save the show's identity, not its position in a previous copy of the carousel.
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var cursor by if (itemKeys == null) {
        rememberSaveable(count, initial, loop) {
            mutableIntStateOf(virtualCarouselCenterIndex(count, initial.coerceIn(0, count - 1), copies))
        }
    } else remember(itemKeys, loop) {
        mutableIntStateOf(virtualCarouselCenterIndex(count, restoredLibraryIdentityIndex(selectedKey, itemKeys), copies))
    }
    fun highlight() {
        val index = cursor % count
        selectedKey = itemKeys?.get(index)
        select(index)
    }
    var focused by remember { mutableStateOf(false) }
    var idle by remember(focused, cursor, idleDelayMs) { mutableStateOf(false) }
    val reduced = motion() == 0
    val state = rememberLazyListState(cursor)
    val glide = key(itemKeys) { rememberCarouselGlide(state, width, gap) }
    val current = cursor % count
    val startSlot = remember(entrance) { cursor }
    LaunchedEffect(count, initial, loop, itemKeys) {
        if (focused && itemKeys != null) highlight()
        if (state.firstVisibleItemIndex != cursor || state.firstVisibleItemScrollOffset != 0)
            state.scrollToItem(cursor)
    }
    LaunchedEffect(focused, cursor, idleDelayMs) {
        if (focused) {
            delay(idleDelayMs)
            idle = true
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().height(height + 16.dp)
        .semantics { contentDescription = label(current) }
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
                            cursor = next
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
                    Modifier.size(width, height).enterPoster(entrance, slot - startSlot).focusProperties { canFocus = false })
            }
        }
        if (focused) {
            val tint = accent(current)
            val shape = if (height < width) CircleShape else PosterShape
            // Measure at the actual card size. Both strokes share the card's corner centres.
            Canvas(Modifier.padding(start = Margin).size(width, height).enterPoster(entrance, cursor - startSlot)) {
                val radius = shape.topStart.toPx(size, this)
                fun ring(color: Color, thickness: Dp, overlap: Float = 0f) {
                    val stroke = thickness.toPx()
                    val outset = stroke / 2 - overlap
                    drawRoundRect(color, Offset(-outset, -outset),
                        Size(size.width + 2 * outset, size.height + 2 * outset),
                        CornerRadius(radius + outset), style = Stroke(stroke))
                }
                ring(tint.copy(.19f), 5.dp)
                // Cover the antialiased edge even at fractional screen densities.
                ring(tint, 2.5.dp, overlap = .5.dp.toPx().coerceAtLeast(1f))
            }
        }
    }
}

@Composable
internal fun PosterRail(
    items: List<AnimeData>, width: Dp, height: Dp, modifier: Modifier = Modifier,
    unfocused: Float = .76f, preview: Boolean = false, loop: Boolean = homeRowShouldLoop(items.size),
    entrance: PosterEntrance? = null, focus: (AnimeData) -> Unit, open: (AnimeData) -> Unit
) {
    val dwell by TvPreviewPreferences.get(LocalContext.current).timing(PreviewTimer.Focus).collectAsState()
    AnchoredRail(items.size, 0, width, height, 13.dp, modifier, loop, { items[it].title },
        { artworkColor(items[it].imageUrl) }, { focus(items[it]) }, { open(items[it]) },
        itemKeys = remember(items) { items.map { it.sourceId + ":" + it.id } }, entrance = entrance,
        idleDelayMs = previewDimDelayMs(dwell)
    ) { index, distance, focused, idle, m ->
        val current = distance == 0 && focused
        val target = when {
            current -> 1f
            preview -> .10f
            !focused -> unfocused
            idle -> .34f
            else -> .91f
        }
        val opacity = animateFloatAsState(target, tween(motion(if (current) 75 else if (idle) 490 else 180)), label = "shelf light")
        val anime = items[index]
        Poster(anime, m.graphicsLayer { alpha = opacity.value }, marquee = current) { open(anime) }
    }
}
