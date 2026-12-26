package com.jing.sakura.compose.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.assertIsDisplayed
import com.jing.sakura.TvSession
import com.jing.sakura.auth.RegionAccessProbeResult
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.compose.common.AulamaActionButton
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class RegionBlockedFocusTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun japaneseNoticeShowsRetryResultAndRestoresFocusIfPermissionIsLost() {
        val result = mutableStateOf<RegionAccessProbeResult?>(null)
        val canSkip = mutableStateOf(true)
        val skipping = mutableStateOf(false)
        var tries = 0
        compose.setContent {
            AulamaTvRoot {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    RegionBlockedScreen("JP", false, onRetry = {
                        tries++
                        result.value = if (tries == 1) RegionAccessProbeResult.Blocked else RegionAccessProbeResult.Unavailable
                    }, onExit = {}, canSkip = canSkip.value, onSkip = {
                        skipping.value = true
                        canSkip.value = false
                        result.value = RegionAccessProbeResult.Blocked
                    }, skipping = skipping.value, result = result.value)
                }
            }
        }
        compose.onNodeWithText("接続制限 403").assertIsDisplayed()
        compose.onNodeWithText("連線提示").assertIsDisplayed()
        compose.onNodeWithText("VPN", substring = true).assertIsDisplayed()
        compose.onNodeWithText("再試行").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("目前的連線地區仍未開放", substring = true).assertIsDisplayed()
        compose.onNodeWithText("再試行").performTouchInput { click() }
        compose.onNodeWithText("暫時無法連線至伺服器", substring = true).assertIsDisplayed()
        compose.onNodeWithText("再試行").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("跳過限制").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("伺服器未授權", substring = true).assertIsDisplayed()
        compose.onNodeWithText("跳過限制").assertDoesNotExist()
        compose.onNodeWithText("再試行").assertIsFocused()
    }

    @Test
    fun skipIsHiddenUntilAuthorizedAndFocusStaysInsideAuthorizedActions() {
        val canSkip = mutableStateOf(false)
        var skips = 0
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                RegionBlockedScreen(
                    countryCode = "US", retrying = false, onRetry = {}, onExit = {},
                    canSkip = canSkip.value, onSkip = { skips++ }
                )
            }
        }
        compose.waitForIdle()
        // This host represents both server responses locally. A live probe must
        // not replace it with MainActivity based on the test runner's country.
        compose.runOnIdle { assertNull(TvSession.foreground.value) }
        compose.onNodeWithText("跳過限制").assertDoesNotExist()
        compose.runOnIdle { canSkip.value = true }
        compose.waitForIdle()
        compose.onNodeWithText("重新嘗試").assertIsFocused()
        repeat(10) {
            compose.onNodeWithText("重新嘗試").performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("跳過限制").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("跳過限制").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithText("重新嘗試").assertIsFocused()
        }
        compose.onNodeWithText("重新嘗試").assertIsDisplayed()
        compose.onNodeWithText("跳過限制").assertIsDisplayed()
        compose.onNodeWithText("重新嘗試").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("跳過限制").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, skips)
            canSkip.value = false
        }
        compose.waitForIdle()
        compose.onNodeWithText("跳過限制").assertDoesNotExist()
        compose.onNodeWithText("重新嘗試").assertIsFocused()
    }

    @Test
    fun englishSelectionTakesPriorityOverConnectionRegion() {
        val region = mutableStateOf("JP")
        compose.setContent {
            AulamaTvRoot {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                    RegionBlockedScreen(region.value, false, onRetry = {}, onExit = {}, canSkip = true)
                }
            }
        }
        for (country in listOf("JP", "US")) {
            compose.runOnIdle { region.value = country }
            compose.onNodeWithText("Error 403").assertIsDisplayed()
            compose.onNodeWithText("Unavailable in your region").assertIsDisplayed()
            compose.onNodeWithText("Aulama Anime is not available in your current location.").assertIsDisplayed()
            compose.onNodeWithText("Connection notice").assertIsDisplayed()
            compose.onNodeWithText("If you use a VPN or proxy", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Try again").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("Request access").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            compose.onNodeWithText("Try again").assertIsFocused()
            compose.onNodeWithText("再試行").assertDoesNotExist()
        }
    }

    @Test
    fun directionalKeysCannotLeaveRetryBeforeDuringOrAfterRetry() {
        val retrying = mutableStateOf(false)
        var retries = 0
        var behindClicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                Box {
                    AulamaActionButton(label = "Behind", onClick = { behindClicks++ })
                    RegionBlockedScreen(
                        countryCode = "US",
                        retrying = retrying.value,
                        onRetry = { retries++; retrying.value = true },
                        onExit = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        fun pressDirections(label: String) {
            val button = compose.onNodeWithText(label)
            button.assertIsFocused()
            repeat(10) {
                listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Tab).forEach { key ->
                    button.performKeyInput { pressKey(key) }
                    button.assertIsFocused()
                }
            }
        }
        pressDirections("重新嘗試")
        compose.onNodeWithText("重新嘗試").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, retries) }
        pressDirections("…")
        compose.onNodeWithText("…").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, retries)
            retrying.value = false
        }
        compose.waitForIdle()
        pressDirections("重新嘗試")
        compose.onNodeWithText("重新嘗試").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(2, retries)
            assertEquals(0, behindClicks)
        }
    }
}
