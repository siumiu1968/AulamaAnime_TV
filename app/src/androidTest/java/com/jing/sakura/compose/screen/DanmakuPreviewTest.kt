package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DanmakuPreviewTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(ExperimentalTestApi::class)
    @Test fun backupCreditIsReachableByRemoteOnlyForTheEpisodeThatUsesIt() {
        val credited = mutableStateOf<String?>(null)
        var opened = 0
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                CommentControls(true, {}, episodeCommentsEmpty = false,
                    creditLabel = credited.value, openCredit = { opened++ }) {}
            }
        }
        val link = compose.onNodeWithText("Comments from Taizen")
        link.assertDoesNotExist()
        compose.runOnIdle { credited.value = "Comments from Taizen" }
        repeat(4) { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) } }
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            compose.onNodeWithText("About translation").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionDown) }
        }
        link.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, opened); credited.value = "Comments from BoarChat" }
        link.assertDoesNotExist()
        val archive = compose.onNodeWithText("Comments from BoarChat")
        archive.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(2, opened); credited.value = null }
        archive.assertDoesNotExist()
    }

    @Test fun previewOnlyAppearsAfterAnEmptyResponse() {
        val before = TvOptions.comments
        val items = mutableStateOf<List<String>?>(null)
        try {
            TvOptions.comments = true
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    CommentControls(true, {}, episodeCommentsEmpty = items.value?.isEmpty() == true) {}
                }
            }
            val preview = compose.onNodeWithContentDescription("彈幕預覽")
            preview.assertDoesNotExist()
            compose.runOnIdle { items.value = listOf("一條彈幕") }
            preview.assertDoesNotExist()
            compose.runOnIdle { items.value = emptyList() }
            preview.assertExists()
            compose.runOnIdle { items.value = null }
            preview.assertDoesNotExist()
        } finally {
            TvOptions.comments = before
        }
    }
}
