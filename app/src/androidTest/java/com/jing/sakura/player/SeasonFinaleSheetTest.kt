package com.jing.sakura.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimeData
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalTestApi::class)
class SeasonFinaleSheetTest {
    @get:Rule val compose = createComposeRule()

    private fun recommendations(): List<AnimeData> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val art = "android.resource://${app.packageName}/${R.drawable.aulama_anime_wordmark}"
        return (1..SeasonFinalePolicy.RECOMMENDATION_LIMIT).map {
            AnimeData("next-$it", "", "Title $it", imageUrl = art, sourceId = "test")
        }
    }

    private fun show(
        rating: Int? = 0, nextWatch: List<AnimeData> = emptyList(),
        open: (AnimeData) -> Unit = {}, home: () -> Unit = {}, save: suspend (Int) -> Boolean
    ) {
        val content = SeasonFinaleContent("1", "作品", "", SeriesCompletion(finished = true), rating, nextWatch, null)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                SeasonFinaleSheet(content, save, onOpenAnime = open, onHome = home)
            }
        }
    }

    @Test fun ratedSeriesOpensSelectedPosterAndRestoresItAfterVisitingHome() {
        val items = recommendations()
        val opened = mutableListOf<AnimeData>()
        show(4, items, open = { opened.add(it) }, home = { error("unexpected home") }) { error("unexpected rating") }
        compose.onNodeWithText(items.first().title).assertIsFocused().performKeyInput {
            pressKey(Key.DirectionLeft)
            repeat(items.size) { pressKey(Key.DirectionRight) }
        }
        compose.onNodeWithText(items.last().title).assertIsFocused().performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionDown)
        }
        compose.onNodeWithText("返回首頁").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        val selected = items[items.lastIndex - 1]
        compose.onNodeWithText(selected.title).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(selected), opened) }
    }

    @Test fun savingRatingTransfersFocusToRecommendationsWithoutOpeningOne() {
        val items = recommendations()
        val opened = mutableListOf<AnimeData>()
        val saves = mutableListOf<Int>()
        show(nextWatch = items, open = { opened.add(it) }) { saves.add(it) }
        compose.onNodeWithContentDescription("為作品評分").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionRight)
            keyDown(Key.DirectionCenter)
        }
        compose.onNodeWithText(items.first().title).assertIsFocused().performKeyInput {
            keyUp(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        compose.runOnIdle { assertEquals(listOf(2), saves); assertEquals(emptyList<AnimeData>(), opened) }
        compose.onNodeWithText(items[1].title).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(listOf(items[1]), opened) }
    }

    @Test fun lateArtworkKeepsThePosterSelectedDuringEntrance() {
        val items = recommendations()
        val content = SeasonFinaleContent("1", "Series", "", SeriesCompletion(finished = true), null, emptyList(), null)
        val picks = mutableStateOf(emptyList<AnimeData>())
        val opened = mutableListOf<AnimeData>()
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                SeasonFinaleSheet(content.copy(nextWatch = picks.value), { error("unexpected rating") },
                    onOpenAnime = { opened.add(it) }, onHome = { error("unexpected home") })
            }
        }
        compose.onNodeWithText("Go home").assertIsFocused()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { picks.value = items.map { it.copy(imageUrl = "") } }
            compose.mainClock.advanceTimeBy(160)
            compose.onNodeWithText(items.first().title).assertIsFocused().performKeyInput {
                repeat(2) { pressKey(Key.DirectionRight) }
            }
            compose.mainClock.advanceTimeBy(950)
            compose.onNodeWithText(items[2].title).assertIsFocused()
            compose.runOnIdle { picks.value = items }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithText(items[2].title).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(items[2]), opened) }
    }

    @Test fun skippingRatingWithReducedMotionStillAllowsOpeningAPoster() {
        val previous = TvOptions.simpleMotion
        val items = recommendations()
        val opened = mutableListOf<AnimeData>()
        try {
            TvOptions.simpleMotion = true
            show(nextWatch = items, open = { opened.add(it) }) { error("unexpected rating") }
            compose.onNodeWithContentDescription("為作品評分").performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("稍後評分").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText(items.first().title).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals(listOf(items.first()), opened) }
        } finally {
            compose.runOnIdle { TvOptions.simpleMotion = previous }
        }
    }

    @Test fun noRecommendationsKeepsHomeReachable() {
        var visits = 0
        show(rating = null, home = { visits++ }) { error("unexpected rating") }
        compose.onNodeWithText("接下來想看甚麼？").assertDoesNotExist()
        compose.onNodeWithText("返回首頁").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionCenter)
        }
        compose.runOnIdle { assertEquals(1, visits) }
    }

    @Test fun offlineSaveKeepsFocusAndCanRetry() {
        var attempts = 0
        show { if (++attempts == 1) throw IOException("offline") else true }
        val star = compose.onNodeWithContentDescription("為作品評分")
        star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("未能儲存評分，請再試一次。").assertIsDisplayed()
        star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("★").assertIsDisplayed()
    }

    @Test fun offlineSaveCanBeSkipped() {
        show { throw IOException("offline") }
        compose.onNodeWithContentDescription("為作品評分").performClick()
        compose.onNodeWithText("稍後評分").performClick()
        compose.onNodeWithText("返回首頁").assertIsDisplayed()
        compose.onNodeWithText("★").assertDoesNotExist()
    }

    @Test fun cancellationDoesNotShowAFailureOrLeaveSavingLocked() {
        show { throw CancellationException() }
        compose.onNodeWithContentDescription("為作品評分").performClick()
        compose.onNodeWithText("未能儲存評分，請再試一次。").assertDoesNotExist()
        compose.onNodeWithText("稍後評分").assertIsDisplayed()
    }

    @Test fun previouslyRatedSkipsTheStars() {
        show(4) { error("unexpected rating") }
        compose.onNodeWithContentDescription("為作品評分").assertDoesNotExist()
        compose.onNodeWithText("★★★★").assertIsDisplayed()
        compose.onNodeWithText("返回首頁").assertIsDisplayed()
    }

    @Test fun unavailableRatingDoesNotAskAgain() {
        show(null) { error("unexpected rating") }
        compose.onNodeWithContentDescription("為作品評分").assertDoesNotExist()
        compose.onNodeWithText("返回首頁").assertIsDisplayed()
    }

    @Test fun directionalInputPreviewsStarsUntilOneConfirmation() {
        val saves = mutableListOf<Int>()
        show { saves.add(it) }
        val stars = compose.onNodeWithContentDescription("為作品評分")
        stars.assertIsFocused().performKeyInput {
            repeat(3) { pressKey(Key.DirectionRight) }
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionDown)
        }
        compose.onNodeWithText("稍後評分").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.runOnIdle { check(saves.isEmpty()) }
        stars.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("★★★").assertIsDisplayed()
        compose.runOnIdle { check(saves == listOf(3)) }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun realEndEventOnCompletedSeriesAsksOnceAndAllowsSkipping() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val bytes = inst.context.assets.open("preview-prepared.mp4").use { it.readBytes() }
        val source = ProgressiveMediaSource.Factory { ByteArrayDataSource(bytes) }
            .createMediaSource(MediaItem.fromUri("memory:///preview-prepared.mp4"))
        val content = SeasonFinaleContent("1", "作品", "", SeriesCompletion(finished = true), 0, emptyList(), null)
        val show = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                if (show.value) SeasonFinaleSheet(content, { error("unexpected save") }, {}, {})
            }
        }
        lateinit var player: ExoPlayer
        compose.runOnIdle {
            player = ExoPlayer.Builder(inst.targetContext).build().apply {
                volume = 0f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (SeasonFinalePolicy.shouldOffer(content.completion, 11, 12, playbackState == Player.STATE_ENDED)) {
                            show.value = true
                        }
                    }
                })
                setMediaSource(source)
                prepare()
            }
        }
        try {
            compose.onNodeWithContentDescription("為作品評分").assertDoesNotExist()
            compose.runOnIdle { player.play() }
            compose.waitUntil(10_000L) { show.value }
            compose.onNodeWithContentDescription("為作品評分").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("稍後評分").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("返回首頁").assertIsDisplayed()
        } finally {
            inst.runOnMainSync { player.release() }
        }
    }
}
