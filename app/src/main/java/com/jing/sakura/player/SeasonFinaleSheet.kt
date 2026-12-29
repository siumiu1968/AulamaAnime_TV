@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.jing.sakura.player

import androidx.compose.animation.core.tween
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.compose.screen.*
import com.jing.sakura.data.AnimeData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Everything the end-of-season sheet needs, prepared while the final episode plays. */
data class SeasonFinaleContent(
    val animeId: String,
    val title: String,
    val posterUrl: String,
    val completion: SeriesCompletion,
    val savedRating: Int?,
    val nextWatch: List<AnimeData>,
    val catalogItem: AnimeData?
)

internal enum class SeasonFinaleStage { Rating, NextWatch }

/** Viewers who already rated the title go straight to the recommendations, as on the web. */
internal fun initialSeasonFinaleStage(savedRating: Int?): SeasonFinaleStage =
    if (savedRating == 0) SeasonFinaleStage.Rating else SeasonFinaleStage.NextWatch

@Composable
internal fun SeasonFinaleSheet(
    content: SeasonFinaleContent,
    onSaveRating: suspend (Int) -> Boolean,
    onOpenAnime: (AnimeData) -> Unit,
    onHome: () -> Unit
) {
    var stage by remember(content.animeId) { mutableStateOf(initialSeasonFinaleStage(content.savedRating)) }
    var score by remember(content.animeId) { mutableIntStateOf(content.savedRating ?: 0) }
    val scope = rememberCoroutineScope()
    val accent = artworkColor(content.posterUrl)
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(stage) { inputMode.requestInputMode(InputMode.Keyboard) }
    Box(Modifier.fillMaxSize().focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()) {
        CinematicArt(content.posterUrl, Modifier.fillMaxSize())
        Crossfade(stage, animationSpec = tween(motion(180)), label = "finale") { current ->
            val input = when {
                stage != current -> Modifier.onPreviewKeyEvent { true }
                current == SeasonFinaleStage.NextWatch -> Modifier.guardRatingRelease()
                else -> Modifier
            }
            Column(Modifier.fillMaxSize().padding(horizontal = 45.dp).then(input),
                verticalArrangement = Arrangement.spacedBy(15.dp, Alignment.CenterVertically)) {
                Caption(words("已看完", en = "Finished"), color = accent)
                ArtworkTitle(content.catalogItem?.englishEntry()?.title ?: content.title, 414.dp, accent, Modifier.width(414.dp), large = 31, small = 24)
                when (current) {
                    SeasonFinaleStage.Rating -> {
                        val first = remember { FocusRequester() }
                        val later = remember { FocusRequester() }
                        var saving by remember { mutableStateOf(false) }
                        var failed by remember { mutableStateOf(false) }
                        Heading(words("你會給這部作品幾顆星？", "睇完呢套，你俾幾多粒星？", en = "How would you rate this title?"), 22)
                        RatingStars(first, later, enabled = !saving && stage == current) { value ->
                            if (saving || stage != current) return@RatingStars
                            saving = true
                            failed = false
                            scope.launch {
                                val saved = try {
                                    onSaveRating(value)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    false
                                } finally {
                                    saving = false
                                }
                                if (saved) {
                                    score = value
                                    stage = SeasonFinaleStage.NextWatch
                                } else failed = true
                            }
                        }
                        if (failed) Caption(words("未能儲存評分，請再試一次。", en = "Could not save your rating. Try again."))
                        Action(
                            if (saving) words("儲存中…", en = "Saving…") else words("稍後評分", "暫時唔評分", en = "Rate later"),
                            Modifier.focusRequester(later).focusProperties { up = first },
                            Icons.Rounded.Schedule
                        ) {
                            if (!saving && stage == current) stage = SeasonFinaleStage.NextWatch
                        }
                        if (current == stage) TakeFocus(first)
                    }
                    SeasonFinaleStage.NextWatch -> {
                        if (score in 1..5) Caption("★".repeat(score), color = Color(0xffffcf59))
                        key(content.animeId) { NextWatchOptions(content.nextWatch, onOpenAnime, onHome) }
                    }
                }
            }
        }
    }
}

// Rating submits on key down. A quick save can move focus before that same OK
// is released, and a clickable would treat the release as a second confirmation.
@Composable
private fun Modifier.guardRatingRelease(): Modifier {
    val pressed = remember { mutableSetOf<Key>() }
    return onPreviewKeyEvent { event ->
        when (event.key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> when {
                event.type == KeyEventType.KeyUp -> !pressed.remove(event.key)
                event.nativeKeyEvent.repeatCount > 0 -> event.key !in pressed
                else -> { pressed.add(event.key); false }
            }
            else -> false
        }
    }
}

@Composable
private fun NextWatchOptions(items: List<AnimeData>, open: (AnimeData) -> Unit, home: () -> Unit) {
    val homeButton = remember { FocusRequester() }
    val posters = remember(items.size) { List(items.size) { FocusRequester() } }
    var selected by remember(posters) { mutableIntStateOf(0) }
    if (items.isNotEmpty()) {
        Heading(words("接下來想看甚麼？", "下一套，想睇啲咩？", "接下来想看什么？", en = "What's next?"), 25)
        val entrance = rememberPosterEntrance(items.size)
        // All six covers fit the TV viewport. Attach their focus targets together,
        // independently of the entrance animation and image requests.
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            items.forEachIndexed { i, item ->
                key(item.sourceId, item.id) {
                    Poster(item, Modifier.size(111.dp, 156.dp)
                        .focusRequester(posters[i]).focusProperties {
                            left = posters.getOrNull(i - 1) ?: FocusRequester.Cancel
                            right = posters.getOrNull(i + 1) ?: FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = homeButton
                        }
                        .enterPoster(entrance, i),
                        onFocus = { selected = i }, fadeOnLoad = true) { open(item) }
                }
            }
        }
    }
    Action(words("返回首頁", en = "Go home"), Modifier.focusRequester(homeButton).focusProperties {
        up = posters.getOrNull(selected) ?: FocusRequester.Cancel
        left = FocusRequester.Cancel
        right = FocusRequester.Cancel
        down = FocusRequester.Cancel
    }, Icons.Rounded.Home, onClick = home)
    val first = posters.firstOrNull() ?: homeButton
    TakeFocus(first, first)
}
