package com.jing.sakura.compose.screen

import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.room.SakuraDatabase
import com.jing.sakura.room.SearchHistoryEntity
import com.jing.sakura.search.SearchViewModel
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

class SearchFocusTest {
    @get:Rule val compose = createComposeRule()

    private fun open(count: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SakuraDatabase::class.java).build()
        val dao = db.searchHistoryDao()
        for (i in 1..count) dao.saveHistory(SearchHistoryEntity("guest", "show$i", "Show $i", 100L - i))
        val koin = GlobalContext.get()
        val auth = koin.get<AulamaAuthRepository>()
        check(auth.session.value == null)
        val vm = compose.runOnUiThread { SearchViewModel(dao, auth, koin.get(), CycaniSource.SOURCE_ID) }
        compose.setContent {
            androidx.compose.runtime.DisposableEffect(db) { onDispose { db.close() } }
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                SearchOverlayContent(vm, null) {}
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Show 1").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1250)
        compose.waitForIdle()
    }

    private fun step(key: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(key)
        compose.waitForIdle()
    }
    private fun focus(label: String) = compose.onNode(isFocused()).assert(hasText(label) or hasAnyDescendant(hasText(label)))
    private fun enter() {
        focus("輸入作品名稱")
        step(KeyEvent.KEYCODE_DPAD_DOWN)
        focus("搜尋")
        step(KeyEvent.KEYCODE_DPAD_DOWN)
        focus("全部清除")
        step(KeyEvent.KEYCODE_DPAD_DOWN)
    }

    @Test fun returnFromBothHistoryColumns() {
        open(5)
        enter()
        focus("Show 1")
        step(KeyEvent.KEYCODE_DPAD_DOWN)
        focus("Show 3")
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("Show 1")
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("全部清除")
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("語音搜尋")
        step(KeyEvent.KEYCODE_DPAD_LEFT)
        focus("搜尋")
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("輸入作品名稱")
        enter()
        step(KeyEvent.KEYCODE_DPAD_RIGHT)
        focus("刪除")
        step(KeyEvent.KEYCODE_DPAD_RIGHT)
        focus("Show 2")
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("全部清除")
    }

    @Test fun leaveDeleteButtonAndCancelClear() {
        open(1)
        enter()
        focus("Show 1")
        step(KeyEvent.KEYCODE_DPAD_RIGHT)
        focus("刪除")
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("全部清除")
        step(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("取消").assertIsFocused()
        step(KeyEvent.KEYCODE_DPAD_CENTER)
        focus("全部清除")
        step(KeyEvent.KEYCODE_DPAD_UP)
        step(KeyEvent.KEYCODE_DPAD_UP)
        focus("輸入作品名稱")
    }
}
