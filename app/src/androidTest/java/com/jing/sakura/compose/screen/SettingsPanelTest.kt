package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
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
        val star = compose.onNodeWithText("去 GitHub 畀粒 Star")
        val sound = compose.onNodeWithText("介面同音效")
        val back = compose.onNodeWithText("返回設定")
        account.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        repeat(2) {
            star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("去 GitHub").assertIsFocused()
            back.performTouchInput { click() }
        }
        star.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        sound.assertIsFocused().performTouchInput { click() }
        compose.onNodeWithText("介面音效", substring = true).assertIsDisplayed()
        compose.onNodeWithText("背景音樂", substring = true).assertDoesNotExist()
        back.performTouchInput { click() }
        sound.assertIsFocused()
        for (label in listOf("預覽同播放", "彈幕", "系統同更新", "帳戶")) {
            val group = compose.onNodeWithText(label)
            group.performTouchInput { click() }
            back.assertIsDisplayed().performTouchInput { click() }
            group.assertIsFocused()
        }
    }
}
