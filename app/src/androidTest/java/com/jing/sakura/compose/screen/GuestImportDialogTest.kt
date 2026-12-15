package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jing.sakura.auth.GuestImportPrompt
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class GuestImportDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun uploadRequiresAnExplicitChoiceAndCanBePaused() {
        var accepted: Boolean? = null
        val state = mutableStateOf(GuestImportPrompt(16, 3))
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                GuestImportDialog("測試帳戶", state.value,
                    decide = { accepted = it; if (it) state.value = state.value.copy(progress = 0) },
                    pause = { state.value = GuestImportPrompt(3, 2, interrupted = true) })
            }
        }
        compose.onNodeWithText("分開保留").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertNull(accepted) }
        compose.onNodeWithText("匯入帳戶").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("暫停匯入").assertIsFocused().performTouchInput { click() }
        compose.runOnIdle { assertEquals(true, accepted) }
        compose.onNodeWithText("繼續匯入").assertExists()
        compose.onNodeWithText("分開保留").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(false, accepted) }
    }
}
