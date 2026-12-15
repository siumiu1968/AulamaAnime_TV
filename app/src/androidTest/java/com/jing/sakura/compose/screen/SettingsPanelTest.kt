package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import com.jing.sakura.TvOptions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SettingsPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingGroupsAndReopeningStarRestoresFocus() {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Cantonese) {
                Preferences(null, false, {}, {}, {}, {}, {}, null, {})
            }
        }
        val account = compose.onNodeWithText("帳戶")
        val star = compose.onNodeWithText("GitHub Star")
        val sound = compose.onNodeWithText("介面同音效")
        val back = compose.onNodeWithText("返回設定")
        account.assertIsFocused().performKeyInput { repeat(6) { pressKey(Key.DirectionDown) } }
        repeat(2) {
            star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            back.assertIsFocused()
            back.performTouchInput { click() }
        }
        star.assertIsFocused().performKeyInput { repeat(6) { pressKey(Key.DirectionUp) } }
        account.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        sound.assertIsFocused().performTouchInput { click() }
        compose.onNodeWithText("介面音效", substring = true).assertIsDisplayed()
        compose.onNodeWithText("背景音樂", substring = true).assertDoesNotExist()
        back.performTouchInput { click() }
        sound.assertIsFocused()
        for (label in listOf("預覽同播放", "彈幕", "系統同更新", "網頁版同 Android App", "帳戶")) {
            val group = compose.onNodeWithText(label)
            group.performTouchInput { click() }
            if (label == "網頁版同 Android App") {
                compose.onNodeWithText("網頁版").assertIsDisplayed()
                compose.onNodeWithText("下載中心").assertIsDisplayed()
            }
            back.assertIsDisplayed().performTouchInput { click() }
            group.assertIsFocused()
        }
    }

    @Test fun hidingStarRemovesOnlyItsEntryAfterReopening() {
        val original = TvOptions.hideStarEntry
        try {
            TvOptions.hideStarEntry = false
            val visible = mutableStateOf(true)
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    if (visible.value) Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            val star = compose.onNodeWithText("GitHub Star")
            star.performTouchInput { click() }
            compose.onNodeWithText("返回設定").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("不再顯示").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            star.assertDoesNotExist()
            compose.onNodeWithText("帳戶").assertIsFocused()
            compose.runOnIdle { visible.value = false }
            compose.runOnIdle { visible.value = true }
            star.assertDoesNotExist()
            compose.onNodeWithText("網頁版與 Android App").assertIsDisplayed()
        } finally {
            compose.runOnIdle { TvOptions.hideStarEntry = original }
        }
    }
}
