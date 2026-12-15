package com.jing.sakura.auth

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.room.GUEST_HISTORY
import com.jing.sakura.room.SakuraDatabase
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class GuestLibraryTransferTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = app.getSharedPreferences("test-guest-import", Context.MODE_PRIVATE)
    private val local = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int) = prefs
    }
    private val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
    private val dao = db.getVideoHistoryDao()
    private val storage = object : AulamaAuthStorage {
        var current: AuthSession? = null
        override fun loadSession() = current
        override fun saveSession(session: AuthSession) { current = session }
        override fun clearSession() { current = null }
        override fun stableDeviceId() = "test-tv"
    }
    private val posts = mutableListOf<String>()
    private var failedPath = ""
    private var afterSend: () -> Unit = {}
    private var duringLogout: () -> Unit = {}
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val path = request.url.pathSegments.last()
        if (request.method == "DELETE") duringLogout()
        val body = if (request.method == "POST") {
            posts.add(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
            afterSend()
            if (path == failedPath) """{"ok":false}""" else """{"ok":true,"item":{"id":"show","animeId":"show"}}"""
        } else """{"ok":true,"items":[{"id":"existing"}]}"""
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
            .message("OK").body(body.toResponseBody()).build()
    }.build()
    private val auth = AulamaAuthRepository(client, storage)
    private val guest = GuestLibraryStore(local)
    private val transfer = GuestLibraryTransfer(auth, dao, guest)
    private val row = VideoHistoryEntity("e4", "cycani", "作品", "show", "第04集", 500, 20_000, 60_000)
    private val favorite = FavoritePayload("show", "作品", sourceTypeId = "cycani")

    @After fun close() {
        db.close()
        prefs.edit().clear().commit()
    }

    private fun signIn(name: String): String {
        auth.authorize(DeviceTokenPollResult.Authorized("local-$name", "Bearer", 3600,
            AulamaAccount(name, "free", "$name@example.test")), System.currentTimeMillis())
        return auth.session.value.historyKey
    }

    @Test fun migratingOwnerlessHistoryNeverOffersAPreviousAccountToAGuest() {
        listOf(true, false).forEach { paired ->
            val name = "test-legacy-history-$paired"
            app.deleteDatabase(name)
            try {
                SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath(name), null).use { old ->
                    old.execSQL("""CREATE TABLE video_history (episodeId TEXT NOT NULL, sourceId TEXT NOT NULL,
                        animeName TEXT NOT NULL, animeId TEXT NOT NULL, lastEpisodeName TEXT NOT NULL,
                        updateTime INTEGER NOT NULL, lastPlayTime INTEGER NOT NULL, videoDuration INTEGER NOT NULL,
                        coverUrl TEXT NOT NULL, PRIMARY KEY(animeId,episodeId,sourceId))""")
                    old.execSQL("""CREATE TABLE search_history (accountKey TEXT NOT NULL, keywordKey TEXT NOT NULL,
                        keyword TEXT NOT NULL, searchTime INTEGER NOT NULL, PRIMARY KEY(accountKey, keywordKey))""")
                    old.execSQL("INSERT INTO video_history VALUES ('e4','cycani','作品','show','第04集',500,20000,60000,'')")
                    old.version = 5
                }
                val migrated = Room.databaseBuilder(app, SakuraDatabase::class.java, name)
                    .addMigrations(SakuraDatabase.migration5To6(paired)).build()
                try {
                    val scoped = migrated.getVideoHistoryDao()
                    val expected = if (paired) "legacy" else GUEST_HISTORY
                    assertEquals(20_000L, scoped.queryAllHistoryRecords(expected).single().lastPlayTime)
                    if (paired) assertTrue(scoped.queryAllHistoryRecords(GUEST_HISTORY).isEmpty())
                    assertTrue(scoped.queryAllHistoryRecords(signIn("one")).isEmpty())
                } finally {
                    migrated.close()
                }
            } finally {
                app.deleteDatabase(name)
            }
        }
    }

    @Test fun separationSurvivesLogoutAndOnlyNewGuestActivityPromptsAgain() = runBlocking {
        dao.saveHistory(row)
        guest.save(favorite)
        val a = signIn("one")
        dao.saveHistory(row.copy(accountKey = a, lastPlayTime = 40_000, updateTime = 999))
        val first = transfer.pending()!!
        assertEquals(2, first.size)
        assertTrue(transfer.keepSeparate(first))
        auth.logout()
        assertNull(transfer.pending())
        assertEquals(20_000L, dao.queryLatestForPreview(GUEST_HISTORY, "show", "other", "cycani")!!.lastPlayTime)
        signIn("one")
        assertNull(GuestLibraryTransfer(auth, dao, GuestLibraryStore(local)).pending())
        assertEquals(40_000L, dao.queryRecentHistory(a, 1).single().lastPlayTime)
        auth.logout()
        dao.saveHistory(row.copy(updateTime = 800))
        signIn("one")
        assertEquals(1, transfer.pending()!!.size)
        val b = signIn("two")
        assertTrue(dao.queryAllHistoryRecords(b).isEmpty())
        assertEquals(2, transfer.pending()!!.size)
        assertTrue(posts.isEmpty())
        assertFalse(auth.syncPlaybackHistory(row.toImportPayload(), "one@example.test"))
        assertFalse(auth.saveFavorite(favorite, a))
        assertTrue(posts.isEmpty())
    }

    @Test fun partialImportOnlyRemovesReceiptsAndDoesNotReplaceNewerAccountProgress() = runBlocking {
        dao.saveHistory(row)
        guest.save(favorite)
        val a = signIn("one")
        dao.saveHistory(row.copy(accountKey = a, updateTime = 600))
        failedPath = "favorites"
        val remaining = transfer.move(transfer.pending()!!) {}!!
        assertEquals(1, remaining.size)
        assertEquals(600L, dao.queryAllHistoryRecords(a).single().updateTime)
        assertTrue(dao.queryAllHistoryRecords(GUEST_HISTORY).isEmpty())
        assertTrue(posts.first().contains(""""episodeIndex":3"""))
        assertTrue(posts.first().contains(""""currentTime":20.0"""))
        failedPath = ""
        assertNull(transfer.move(remaining) {})
        assertEquals(3, posts.size)
        auth.logout()
        assertTrue(GuestLibraryStore(local).favorites.value.isEmpty())
        val b = signIn("two")
        assertTrue(dao.queryAllHistoryRecords(b).isEmpty())
        assertNull(transfer.pending())
        dao.deleteAll(GUEST_HISTORY)
        assertEquals(1, dao.queryAllHistoryRecords(a).size)
    }

    @Test fun neverMovesAnUpdatedGuestRowOrUploadsAnExistingFavoriteTwice() = runBlocking {
        dao.saveHistory(row)
        guest.save(favorite.copy(id = "existing"))
        val a = signIn("one")
        val pending = transfer.pending()!!
        afterSend = { dao.saveHistory(row.copy(updateTime = 800)) }
        assertNull(transfer.move(pending) {})
        assertEquals(1, posts.size)
        assertTrue(guest.favorites.value.isEmpty())
        assertEquals(500L, dao.queryAllHistoryRecords(a).single().updateTime)
        assertEquals(800L, transfer.pending()!!.records.single().updateTime)
    }

    @Test fun logoutClearsLocalSessionBeforeNetworkAndKeepsANewLogin() = runBlocking {
        signIn("one")
        var cleared = false
        var owner = ""
        duringLogout = {
            cleared = storage.loadSession() == null && auth.session.value == null
            owner = signIn("two")
        }
        auth.logout()
        assertTrue(cleared)
        assertEquals(owner, auth.session.value.historyKey)
    }

    @Test fun changedAccountDuringUploadKeepsGuestRowsAndStopsTheBatch() = runBlocking {
        dao.saveHistory(row)
        dao.saveHistory(row.copy(episodeId = "e5", updateTime = 600))
        signIn("one")
        afterSend = { signIn("two") }
        val batch = transfer.pending()!!
        assertEquals(batch, transfer.move(batch) {})
        assertEquals(2, dao.queryAllHistoryRecords(GUEST_HISTORY).size)
        assertEquals(1, posts.size)
        assertEquals(batch, transfer.move(batch) {})
        assertEquals(1, posts.size)
    }
}
