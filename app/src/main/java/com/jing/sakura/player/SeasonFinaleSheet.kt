package com.jing.sakura.player

import androidx.compose.animation.core.tween
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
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
    Box(Modifier.fillMaxSize()) {
        CinematicArt(content.posterUrl, Modifier.fillMaxSize())
        Crossfade(stage, animationSpec = tween(motion(180)), label = "finale") { current ->
            val first = remember { FocusRequester() }
            Column(Modifier.fillMaxSize().padding(horizontal = 45.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp, Alignment.CenterVertically)) {
                Caption(words("已看完", en = "Finished"), color = accent)
                ArtworkTitle(content.catalogItem?.englishEntry()?.title ?: content.title, 414.dp, accent, Modifier.width(414.dp), large = 31, small = 24)
                when (current) {
                    SeasonFinaleStage.Rating -> {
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
                            if (!saving) stage = SeasonFinaleStage.NextWatch
                        }
                    }
                    SeasonFinaleStage.NextWatch -> {
                        if (score in 1..5) Caption("★".repeat(score), color = Color(0xffffcf59))
                        if (content.nextWatch.isNotEmpty()) {
                            Heading(words("接下來想看甚麼？", "下一套，想睇啲咩？", "接下来想看什么？", en = "What's next?"), 25)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(13.dp), contentPadding = PaddingValues(6.dp)) {
                                items(content.nextWatch.size) { i ->
                                    val item = content.nextWatch[i]
                                    Poster(item, Modifier.size(111.dp, 156.dp)
                                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { onOpenAnime(item) }
                                }
                            }
                        }
                        Action(words("返回首頁", en = "Go home"), if (content.nextWatch.isEmpty()) Modifier.focusRequester(first) else Modifier,
                            Icons.Rounded.Home, onClick = onHome)
                    }
                }
            }
            if (current == stage) TakeFocus(first, current)
        }
    }
}
