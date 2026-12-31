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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.abs
import kotlin.math.roundToInt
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

import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.timeline.TimelineViewModel
import com.jing.sakura.timeline.initialBrowseDay

internal fun weekdayTabLabel(day: String, language: TvLanguage): String =
    if (language == TvLanguage.English) day.take(3) else day.replace("星期", "週").replace("周", "週")

private fun Int.wrapDay(count: Int) = ((this % count) + count) % count

// Keep one focus target and move the strip behind it. The cursor crosses Sunday in
// a single step, including when the next remote repeat interrupts a running slide.
@Composable internal fun WeekdayWheel(
    days: List<String>, cursor: Int, modifier: Modifier, move: (Int) -> Unit, enter: () -> Unit
) {
    val language = LocalTvLanguage.current
    var focused by remember { mutableStateOf(false) }
    val slide = remember { Animatable(cursor.toFloat()) }
    val duration = motion(185)
    LaunchedEffect(cursor, duration) {
        val target = cursor.toFloat()
        val gap = abs(target - slide.value)
        if (duration == 0) slide.snapTo(target)
        else slide.animateTo(target, tween(if (gap > 1.05f) 100 else duration, easing = LinearOutSlowInEasing))
    }
    val position by slide.asState()
    val centre by remember { derivedStateOf { position.roundToInt() } }
    val label = days[cursor.wrapDay(days.size)]
    fun shift(step: Int) {
        if (days.size < 2) return
        TvAudio.movePoster(step)
        move(step)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        @Composable fun arrow(step: Int) = Modifier.size(36.dp).focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, null) { shift(step) }.padding(6.dp)
        Icon(Icons.Rounded.ChevronLeft, words("上一日", en = "Previous day"), arrow(-1), tint = Color.White)
        BoxWithConstraints(Modifier.weight(1f).height(44.dp).clipToBounds()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent {
                val step = when (it.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (it.type == KeyEventType.KeyDown) shift(step)
                true
            }
            .semantics { contentDescription = label }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = enter),
            contentAlignment = Alignment.Center) {
            val step = maxWidth / 3
            val pitch = with(LocalDensity.current) { step.toPx() }
            Box(Modifier.width(step - 3.dp).height(36.dp).background(
                if (focused) Color.White else Rose.copy(.25f), RoundedCornerShape(50)))
            for (slot in centre - 1..centre + 1) key(slot) {
                val distance = abs(slot - position)
                val emphasis = (1f - distance).coerceIn(0f, 1f)
                val edge = ((1.5f - distance) * 2f).coerceIn(0f, 1f)
                Box(Modifier.width(step).graphicsLayer {
                    translationX = (slot - position) * pitch
                    alpha = edge * (1f - .19f * distance).coerceIn(0f, 1f)
                    scaleX = .91f + .09f * emphasis
                    scaleY = scaleX
                }.then(if (slot == cursor) Modifier else Modifier.clearAndSetSemantics { }),
                    contentAlignment = Alignment.Center) {
                    Caption(weekdayTabLabel(days[slot.wrapDay(days.size)], language), size = 17,
                        color = androidx.compose.ui.graphics.lerp(Color.White, if (focused) Ink else Rose, emphasis))
                }
            }
        }
        Icon(Icons.Rounded.ChevronRight, words("下一日", en = "Next day"), arrow(1), tint = Color.White)
    }
}

private val englishAiringTime = Regex("""((?:.+ · )?(?:(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun) )?)([01]\d|2[0-3]):([0-5]\d)""")

internal fun englishAiringLabel(label: String, use24HourClock: Boolean): String {
    if (use24HourClock) return label
    val (prefix, hours, minutes) = englishAiringTime.matchEntire(label)?.destructured ?: return label
    val hour = hours.toInt()
    val suffix = if (hour < 12) "AM" else "PM"
    return "$prefix${(hour + 11) % 12 + 1}:$minutes $suffix"
}

// The card opens details with the released episode count, even when it advertises a future slot.
internal fun AnimeData.withLocalAiringLabel(use24HourClock: Boolean): AnimeData =
    copy(scheduledLabel = englishAiringLabel(scheduledLabel ?: currentEpisode, use24HourClock))

@Composable fun TimelineScreen(viewModel: TimelineViewModel) {
    val top = interactive()
    val english = viewModel.sourceId == EnglishSource.ID
    if (english) {
        OnEnglishScheduleClockChange(top, viewModel::loadData)
        LaunchedEffect(viewModel, top) {
            if (top) viewModel.observeEnglishSchedule()
        }
    }
    val state by viewModel.timelines.collectAsState()
    val days = state.getOrNull()
    if (days == null || days.timeline.isEmpty()) {
        if (state is Resource.Error || days != null) ProgressScreen(true) { viewModel.loadData() }
        else CatalogWaiting(words("時間表", en = "Schedule"))
        return
    }
    val context = LocalContext.current
    val synopses by viewModel.synopses.collectAsState()
    val preview by viewModel.previewState.collectAsState()
    val initialDay = days.initialBrowseDay(viewModel.sourceId)
    val weekdays = days.timeline.map { it.first }
    var cursor by remember(weekdays, initialDay) { mutableIntStateOf(initialDay) }
    val day = cursor.wrapDay(weekdays.size)
    val use24HourClock = !english || android.text.format.DateFormat.is24HourFormat(context)
    val entries = days.timeline[day].second
    val list = remember(entries, english, use24HourClock) {
        if (!english) entries
        else entries.map { it.withLocalAiringLabel(use24HourClock) }
    }
    val wheel = remember(weekdays, initialDay) { FocusRequester() }
    val first = remember { FocusRequester() }
    var selectedId by remember(day) { mutableStateOf<String?>(null) }
    val selected = list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
    var rail by remember { mutableStateOf(false) }
    LaunchedEffect(list.isEmpty()) {
        if (rail && list.isEmpty()) wheel.requestFocus()
    }
    LaunchedEffect(day,top) {
        if (top) { delay(175); viewModel.prepareDay(day) }
    }
    LaunchedEffect(selected?.id,top) {
        if (top && selected != null) { delay(160); viewModel.loadSynopsis(selected) }
    }
    val armed = PreviewRequest(selected?.takeIf { rail }, viewModel::preparePreview, viewModel::cancelPreview)
    BackHandler(rail) { wheel.requestFocus() }
    val headerHeight = 80.dp
    val coverModifier = remember(headerHeight) { Modifier.softHeaderFade(headerHeight) }
    Box(Modifier.fillMaxSize().background(Ink)) {
        var copyWidth by remember(selected?.imageUrl) { mutableStateOf(362.dp) }
        val reveal = if (selected != null) CinematicArt(selected.imageUrl, Modifier.fillMaxSize(), preview, selected.id, armed,
            hasHeader = true, nearby = remember(list, selected) { list.nearbyCovers(selected) },
            coverModifier = coverModifier, posterAlternates = selected.posterAlternates) {
            copyWidth = it
        } else null
        val playingPreview by remember(reveal) { derivedStateOf { (reveal?.value ?: 0f) > .02f } }
        if (selected != null && reveal != null) {
            val label = selected.scheduledLabel ?: selected.currentEpisode
            HeroText(selected,synopses[selected.id].orEmpty().ifBlank { selected.description },
                Modifier.padding(start = Margin, top = 75.dp).width(copyWidth).height(188.dp),
                airing = if (label.startsWith("Ep ")) label
                    else timelineDisplayStatus(label, selected.year).substringAfter(" · "))
        } else Caption(if (days.fromCache) words("當日沒有離線資料","呢日冇離線資料", en = "No offline data for this day")
            else words("當日暫無更新","呢日暫時未有更新", en = "Nothing airing on this day"),Modifier.align(Alignment.Center),size = 19)
        Row(Modifier.padding(start = Margin).width(copyWidth.coerceAtMost(362.dp)).height(headerHeight),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PageTitle(words("時間表", en = "Schedule"))
            WeekdayWheel(weekdays, cursor, Modifier.weight(1f).focusRequester(wheel)
                .onFocusChanged { if (it.hasFocus) rail = false }
                .focusProperties { if (list.isNotEmpty()) down = first },
                move = { cursor += it }, enter = { if (list.isNotEmpty()) first.requestFocus() })
        }
        if (list.isNotEmpty()) key(day) {
            Column(Modifier.padding(top = 271.dp)) {
                val label = if (day == days.current) words("今日更新", en = "Airing today") else days.timeline[day].first
                val heading = when {
                    days.fromCache -> "$label  ·  ${words("離線資料", en = "Offline")}"
                    days.hongKongSchedule -> "$label  ·  HKT"
                    english -> "$label  ·  Local time"
                    else -> label
                }
                Heading(heading, 18, Modifier.padding(start = Margin))
                PosterRail(list, RailPosterWidth, RailPosterHeight, Modifier.focusRequester(first).focusProperties { up = wheel },
                    entrance = rememberPosterEntrance(minOf(list.size, 6)),
                    preview = playingPreview, focus = { rail = true; selectedId = it.id }) { DetailActivity.startActivity(context, it, viewModel.sourceId) }
            }
        }
        TakeFocus(wheel, wheel)
    }
}
