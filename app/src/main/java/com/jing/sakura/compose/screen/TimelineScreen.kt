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

import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.timeline.TimelineViewModel
import com.jing.sakura.timeline.initialBrowseDay

internal fun weekdayTabLabel(day: String, language: TvLanguage): String =
    if (language == TvLanguage.English) day.take(3) else day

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
    var day by remember(weekdays, initialDay) { mutableIntStateOf(initialDay) }
    val use24HourClock = !english || android.text.format.DateFormat.is24HourFormat(context)
    val entries = days.timeline[day].second
    val list = remember(entries, english, use24HourClock) {
        if (!english) entries
        else entries.map { it.withLocalAiringLabel(use24HourClock) }
    }
    val tabs = remember(weekdays, initialDay) { weekdays.map { FocusRequester() } }
    val first = remember { FocusRequester() }
    var selectedId by remember(day) { mutableStateOf<String?>(null) }
    val selected = list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
    var rail by remember { mutableStateOf(false) }
    LaunchedEffect(list.isEmpty()) {
        if (rail && list.isEmpty()) tabs[day].requestFocus()
    }
    LaunchedEffect(day,top) {
        if (top) { delay(175); viewModel.prepareDay(day) }
    }
    LaunchedEffect(selected?.id,top) {
        if (top && selected != null) { delay(160); viewModel.loadSynopsis(selected) }
    }
    val armed = PreviewRequest(selected?.takeIf { rail }, viewModel::preparePreview, viewModel::cancelPreview)
    BackHandler(rail) { tabs[day].requestFocus() }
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
        SlidingRow(Modifier.padding(horizontal = Margin).height(headerHeight), large = true,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageTitle(words("時間表", en = "Schedule"), modifier = Modifier.padding(end = 12.dp))
            days.timeline.forEachIndexed { i,pair ->
                val fullDay = pair.first
                val label = weekdayTabLabel(fullDay, LocalTvLanguage.current)
                Action(label, Modifier.weight(1f).semantics {
                    if (label != fullDay) contentDescription = fullDay
                }.focusRequester(tabs[i]).focusProperties {
                    if (tabs.size > 1) {
                        if (i == 0) left = tabs.last()
                        if (i == tabs.lastIndex) right = tabs.first()
                    }
                    if (list.isNotEmpty()) down = first
                }, selected = rail && i == day, compact = true, onFocus = { day = i; rail = false }) {
                    if (list.isNotEmpty()) first.requestFocus()
                }
            }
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
                PosterRail(list, RailPosterWidth, RailPosterHeight, Modifier.focusRequester(first).focusProperties { up = tabs[day] },
                    entrance = rememberPosterEntrance(minOf(list.size, 6)),
                    preview = playingPreview, focus = { rail = true; selectedId = it.id }) { DetailActivity.startActivity(context, it, viewModel.sourceId) }
            }
        }
        TakeFocus(tabs[initialDay], tabs)
    }
}
