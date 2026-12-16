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
import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import kotlinx.coroutines.CancellationException
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalTestApi::class)
class SeasonFinaleSheetTest {
    @get:Rule val compose = createComposeRule()

    private fun show(rating: Int? = 0, save: suspend (Int) -> Boolean) {
        val content = SeasonFinaleContent("1", "作品", "", SeriesCompletion(finished = true), rating, emptyList(), null)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                SeasonFinaleSheet(content, save, onOpenAnime = {}, onHome = {})
            }
        }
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
