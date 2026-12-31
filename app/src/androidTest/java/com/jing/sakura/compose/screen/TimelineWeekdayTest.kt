package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.AulamaAuthStorage
import com.jing.sakura.auth.AuthSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.timeline.TimelineViewModel
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TimelineWeekdayTest {
    @get:Rule val compose = createComposeRule()

    @Test fun weekdaysWrapAndReopeningResetsTheSelection() {
        val days = (1..7).joinToString { """{"day":$it,"items":[{"id":"$it","title":"Show $it"}]}""" }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("""{"days":[$days]}""".toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession(): AuthSession? = null
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "test"
        })
        val model = TimelineViewModel(WebPageRepository(client, auth), CycaniSource.SOURCE_ID)
        val entry = mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                key(entry.intValue) { TimelineScreen(model) }
            }
        }
        compose.waitUntil(5_000) { model.timelines.value.getOrNull() != null }
        val week = requireNotNull(model.timelines.value.getOrNull())
        val yesterday = (week.current + 6) % 7
        fun tab(index: Int) = compose.onNode(hasText(week.timeline[index].first) and hasClickAction())
        fun rail(index: Int) = compose.onNodeWithContentDescription("Show ${index + 1}")
        tab(yesterday).assertIsFocused()
        repeat(8) { step ->
            val day = (yesterday + step) % 7
            tab(day).performKeyInput { pressKey(Key.DirectionRight) }
            val next = (day + 1) % 7
            tab(next).assertIsFocused()
            rail(next).assertExists()
        }
        repeat(7) { step ->
            val day = (yesterday + 8 - step) % 7
            tab(day).performKeyInput { pressKey(Key.DirectionLeft) }
            tab((day + 6) % 7).assertIsFocused()
        }
        tab(week.current).performKeyInput {
            repeat(14) { pressKey(Key.DirectionLeft) }
            repeat(14) { pressKey(Key.DirectionRight) }
        }
        tab(week.current).assertIsFocused()
        compose.onNodeWithText("今日更新").assertExists()
        tab(week.current).performKeyInput { pressKey(Key.DirectionDown) }
        rail(week.current).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        tab(week.current).assertIsFocused()
        compose.runOnIdle { entry.intValue++ }
        tab(yesterday).assertIsFocused()
    }
}
