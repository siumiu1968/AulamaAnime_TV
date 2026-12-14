package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.filters.SdkSuppress
import com.jing.sakura.auth.AulamaAccount
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class HomeToolsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun guestToolsKeepAccessibleNamesWithoutExpandingOnFocus() {
        val actions = mutableListOf<String>()
        compose.setContent {
            Row { HomeTools(null, onSearch = { actions.add("search") }, onSettings = { actions.add("settings") }) }
        }
        val search = compose.onNodeWithContentDescription("搜尋")
        val settings = compose.onNodeWithContentDescription("設定")
        search.performSemanticsAction(SemanticsActions.RequestFocus)
        search.assertIsFocused()
        compose.onNodeWithText("搜尋", useUnmergedTree = true).assertDoesNotExist()
        search.performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionRight) }
        settings.assertIsFocused()
        compose.onNodeWithText("設定", useUnmergedTree = true).assertDoesNotExist()
        settings.performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionLeft) }
        search.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        settings.assertIsFocused().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("search", "settings", "settings"), actions) }
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    fun accountPhotoReplacesGuestAndClearsOnLogout() {
        val bytes = ByteArrayOutputStream()
        Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.RED)
            compress(Bitmap.CompressFormat.PNG, 100, bytes)
            recycle()
        }
        val photo = "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        val account = mutableStateOf<AulamaAccount?>(null)
        var opens = 0
        compose.setContent {
            Row { HomeTools(account.value, onSearch = {}, onSettings = { opens++ }) }
        }
        val settings = compose.onNodeWithContentDescription("設定")
        fun middle() = settings.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        val guest = middle()
        compose.runOnIdle { account.value = AulamaAccount("小明", "user", photoUrl = photo) }
        compose.waitUntil(5000) { middle().let { it.red > .9f && it.green < .1f && it.blue < .1f } }
        settings.performClick()
        compose.runOnIdle {
            assertEquals(1, opens)
            account.value = AulamaAccount("小明", "user")
        }
        compose.onNodeWithText("小", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { account.value = null }
        compose.onNodeWithText("小", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(guest, middle())
    }
}
