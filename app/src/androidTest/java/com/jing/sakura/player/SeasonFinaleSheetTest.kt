package com.jing.sakura.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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

    private fun show(save: suspend (Int) -> Boolean) {
        val content = SeasonFinaleContent("1", "作品", "", SeriesCompletion(), 0, emptyList(), null)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                SeasonFinaleSheet(content, save, onOpenAnime = {}, onHome = {})
            }
        }
    }

    @Test fun offlineSaveKeepsFocusAndCanRetry() {
        var attempts = 0
        show { if (++attempts == 1) throw IOException("offline") else true }
        val star = compose.onNodeWithContentDescription("1 星")
        star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("未能儲存評分，請再試一次。").assertIsDisplayed()
        star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("★").assertIsDisplayed()
    }

    @Test fun offlineSaveCanBeSkipped() {
        show { throw IOException("offline") }
        compose.onNodeWithContentDescription("1 星").performClick()
        compose.onNodeWithText("稍後評分").performClick()
        compose.onNodeWithText("返回首頁").assertIsDisplayed()
        compose.onNodeWithText("★").assertDoesNotExist()
    }

    @Test fun cancellationDoesNotShowAFailureOrLeaveSavingLocked() {
        show { throw CancellationException() }
        compose.onNodeWithContentDescription("1 星").performClick()
        compose.onNodeWithText("未能儲存評分，請再試一次。").assertDoesNotExist()
        compose.onNodeWithText("稍後評分").assertIsDisplayed()
    }
}
