package com.jing.sakura.compose.screen

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jing.sakura.compose.common.ChineseText
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.home.SupportAudience
import com.jing.sakura.auth.AuthUiState
import com.jing.sakura.auth.DeviceCode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class FirstLanguageScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun systemLanguageSetsFocusButDoesNotRewriteTheOtherChoices() {
        val selected = mutableListOf<TvLanguage>()
        var current by mutableStateOf(TvLanguage.Traditional)
        val names = mapOf("zh-TW" to "繁體中文", "zh-CN" to "简体中文", "zh-HK" to "廣東話")
        compose.setContent {
            key(current) {
                CompositionLocalProvider(LocalTvLanguage provides current) {
                    FirstLaunchPages(true, SupportAudience.NewInstall, onDismiss = {}, animate = false) { selected.add(it) }
                }
            }
        }
        for ((tag, label) in names) {
            val language = TvLanguage.fromSystemLanguageTag(tag)
            compose.runOnIdle { current = language }
            compose.waitForIdle()
            names.values.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
            compose.onNodeWithContentDescription(when (tag) { "zh-CN" -> "请选择语言"; "zh-HK" -> "請揀語言"; else -> "請選擇語言" }).assertExists()
            compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals(language, selected.last()) }
        }
        compose.onNodeWithContentDescription("歡迎嚟到 Aulama Anime TV").assertExists()
        compose.onNodeWithText("廣東話").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("請選擇語言").assertExists()
        compose.onNodeWithText("繁體中文").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithContentDescription("请选择语言").assertExists()
        compose.onNodeWithText("简体中文").assertIsFocused()
        compose.onNodeWithText("繁體中文").performTouchInput { click() }
        compose.runOnIdle { assertEquals(TvLanguage.Traditional, selected.last()) }
    }

    @Test fun openingDoesNotAcceptKeysOrTouchBeforeTheTravellerIsReady() {
        val selected = mutableListOf<TvLanguage>()
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                FirstLaunchPages(true, SupportAudience.NewInstall, onDismiss = {}, animate = true) { selected.add(it) }
            }
        }
        compose.onNodeWithText("繁體中文").performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionCenter)
            pressKey(Key.Enter)
        }
        compose.onNodeWithText("廣東話").performTouchInput { click() }
        compose.onNodeWithText("繁體中文").assertIsFocused()
        compose.runOnIdle { assertEquals(emptyList<TvLanguage>(), selected) }
    }

    @Test fun returningFromPairingRestoresTheLoginButton() {
        var page by mutableStateOf<AuthUiState>(AuthUiState.Welcome)
        val pairing = DeviceCode("test", "TEST-ONLY", "https://example.test/device", 120000, 5)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                DeviceLoginScreen(page, { page = AuthUiState.RequestingCode }, {},
                    { page = AuthUiState.Welcome }, {}, emptyList())
            }
        }
        repeat(3) {
            compose.onNodeWithText("登入 Aulama ID").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { page = AuthUiState.Waiting(pairing, 120) }
            compose.onNodeWithText("TEST-ONLY").assertExists()
            compose.runOnIdle { page = AuthUiState.Waiting(pairing, 119, pending = true) }
            compose.onNodeWithText("返回").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        }
        compose.onNodeWithText("登入 Aulama ID").assertIsFocused()
    }

    @Test fun menuAndSearchFollowTheCurrentLanguage() {
        ChineseText.warmUpAsync()
        compose.waitUntil(15000) { ChineseText.ready.value }
        var language by mutableStateOf(TvLanguage.Traditional)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides language) {
                Row {
                    HomeTools(null, onSearch = {}, onSettings = {})
                    CommentControls(allowComments = true, close = {}, changed = {})
                }
            }
        }
        for (locale in TvLanguage.entries) {
            compose.runOnIdle { language = locale }
            val simplified = locale == TvLanguage.Simplified
            compose.onNodeWithContentDescription(if (simplified) "搜寻" else "搜尋").assertExists()
            compose.onNodeWithContentDescription(if (simplified) "设定" else "設定").assertExists()
            compose.onNodeWithText(if (simplified) "弹幕" else "彈幕").assertIsDisplayed()
            compose.onNodeWithText(if (simplified) "显示弹幕" else "顯示彈幕").assertIsToggleable()
            compose.onNodeWithText(if (simplified) "弹幕字体" else "彈幕字體", substring = true).assertExists()
        }
    }
}
