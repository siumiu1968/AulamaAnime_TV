package com.jing.sakura.auth

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class GuestDiscoveryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = app.getSharedPreferences("test-trial-discovery", Context.MODE_PRIVATE)
    private val guest = GuestModeStorage(object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int) = prefs
    })
    private val storage = object : AulamaAuthStorage {
        override fun loadSession(): AuthSession? = null
        override fun saveSession(session: AuthSession) = Unit
        override fun clearSession() = Unit
        override fun stableDeviceId() = "test"
    }

    @After fun clear() { prefs.edit().clear().commit() }

    @Test fun translationSourceUsesOnlyTheActiveTvTrial() = runBlocking {
        guest.setEnabled(true)
        val seen = ConcurrentLinkedQueue<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            seen.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("test")
                .code(200).body("""{"ok":true,"items":[]}""".toResponseBody()).build()
        }.build()
        val repo = AulamaAuthRepository(client, storage, guest = guest)
        assertNotNull(repo.chineseDanmakuForTranslation("en:21087:30276", 0, "en1"))
        assertNull(seen.single().header("Authorization"))
        assertFalse(seen.single().header("X-Aulama-TV-Trial").isNullOrBlank())
        guest.setEnabled(false)
        assertNull(repo.chineseDanmakuForTranslation("en:21087:30276", 0, "en1"))
        assertEquals(1, seen.size)
    }

    @Test fun retryKeepsTheGuestIdentityAndStopsIfItChanges() = runBlocking {
        for (change in listOf("none", "leave", "login")) {
            guest.setEnabled(true)
            val seen = ConcurrentLinkedQueue<Request>()
            lateinit var repo: AulamaAuthRepository
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                seen.add(request)
                if (change == "leave") guest.setEnabled(false)
                if (change == "login") repo.authorize(DeviceTokenPollResult.Authorized("a", "Bearer", 3600,
                    AulamaAccount("Member", "free", "member@example.test")), System.currentTimeMillis())
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                    .code(if (seen.size == 1) 503 else 200)
                    .body("""{"total":1,"items":[{"id":"cw:12","title":"Series"}]}""".toResponseBody()).build()
            }.build()
            repo = AulamaAuthRepository(client, storage, guest = guest)
            val page = repo.fetchCatalogPage(mapOf("type_id" to "20"), 1, 20, forDiscovery = true)
            if (change == "none") assertEquals("cw:12", page?.animeList?.single()?.id) else assertNull(page)
            assertEquals(if (change == "none") 2 else 1, seen.size)
            assertTrue(seen.all { it.header("Authorization") == null })
            assertFalse(seen.map { it.header("X-Aulama-TV-Trial") }.distinct().single().isNullOrBlank())
        }
    }
}
