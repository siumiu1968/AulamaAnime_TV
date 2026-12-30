package com.jing.sakura.update

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TvUpdateDialogTest {
    @get:Rule val compose = createComposeRule()
    private var state by mutableStateOf<TvUpdateDownloadState>(TvUpdateDownloadState.Idle)
    private var language by mutableStateOf(TvLanguage.Traditional)
    private var visible by mutableStateOf(true)
    private var downloads = 0

    private fun open(notes: String = "## 新增功能", translations: Map<String, String> = emptyMap()) {
        val update = TvUpdate("5.0", null, "", "", notes, translations)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides language) {
                if (visible) TvUpdateDialog(update, state, onDownload = {
                    downloads++
                    state = TvUpdateDownloadState.Starting
                }, onLater = { visible = false })
            }
        }
        compose.waitForIdle()
    }

    @Test fun releaseNotesFollowInterfaceLanguageWhileDialogIsOpen() {
        val translations = mapOf(
            "zh-Hant" to "更新內容。", "zh-Hans" to "更新内容。",
            "yue-HK" to "加咗英文版。", "en" to "Added English support."
        )
        open("Default", translations)
        for (selected in TvLanguage.entries) {
            compose.runOnIdle { language = selected }
            val text = translations.getValue(selected.storageValue)
            compose.onNodeWithText(text).assertIsDisplayed()
            (translations.values + "Default").filter { it != text }.forEach {
                compose.onNodeWithText(it).assertDoesNotExist()
            }
        }
        compose.onNodeWithText("Download update").assertIsFocused()
    }

    @Test fun fullButtonReturnsToInstallAndLaterWithoutStartingAnotherDownload() {
        open()
        val download = compose.onNodeWithText("下載更新")
        val original = download.assertIsFocused().fetchSemanticsNode().boundsInRoot.width
        download.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { state = TvUpdateDownloadState.Downloading(64, 100, 64) }
        val bar = compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(.64f, 0f..1f)))
        check(bar.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width > original)
        compose.onNodeWithText("稍後").assertDoesNotExist()
        bar.performKeyInput { repeat(3) { pressKey(Key.DirectionCenter) } }
        compose.runOnIdle { state = TvUpdateDownloadState.ReadyToInstall() }
        compose.onNodeWithText("安裝更新").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("稍後").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("安裝更新").assertDoesNotExist()
        assertEquals(1, downloads)
    }

    @Test fun longNotesScrollWithoutMovingActionsAndLabelsFollowLanguage() {
        open((1..32).joinToString("\n") { "- 更新項目 $it" })
        val primary = compose.onNodeWithText("下載更新")
        val y = primary.fetchSemanticsNode().boundsInRoot.top
        primary.performKeyInput { repeat(24) { pressKey(Key.DirectionDown) } }
        compose.onNodeWithText("更新項目 32").assertIsDisplayed()
        assertEquals(y, primary.fetchSemanticsNode().boundsInRoot.top, 1f)
        primary.performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithText("稍後").assertIsFocused()
        compose.runOnIdle { language = TvLanguage.Simplified }
        compose.onNodeWithText("稍后").assertIsDisplayed()
        compose.runOnIdle { language = TvLanguage.Cantonese }
        compose.onNodeWithText("遲啲再講").assertIsDisplayed().performTouchInput { click() }
        primary.assertDoesNotExist()
        assertEquals(0, downloads)
    }

    @Test fun unknownSizeAndErrorKeepBackAndRetryAvailable() {
        open()
        compose.onNodeWithText("下載更新").performTouchInput { click() }
        compose.runOnIdle { state = TvUpdateDownloadState.Downloading(1_048_576, 0, null) }
        compose.onNodeWithText("1.0 MB", substring = true).assertIsDisplayed()
        compose.runOnIdle { state = TvUpdateDownloadState.Failed("下載失敗") }
        compose.onNodeWithText("重新下載").assertIsDisplayed().performTouchInput { click() }
        Espresso.pressBack()
        compose.onNodeWithText("發現新版本").assertDoesNotExist()
        assertEquals(2, downloads)
    }
}
