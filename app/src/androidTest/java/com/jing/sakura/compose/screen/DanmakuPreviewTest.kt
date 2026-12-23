package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Rule
import org.junit.Test

class DanmakuPreviewTest {
    @get:Rule val compose = createComposeRule()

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
