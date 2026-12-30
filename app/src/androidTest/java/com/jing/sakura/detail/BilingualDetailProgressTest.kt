package com.jing.sakura.detail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.*
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.screen.DetailScreen
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.GUEST_HISTORY
import com.jing.sakura.room.SakuraDatabase
import com.jing.sakura.room.VideoHistoryEntity
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BilingualDetailProgressTest {
    @get:Rule val compose = createComposeRule()

    @Test fun guestChineseToEnglish() = checkProgress(english = true, signedIn = false)
    @Test fun guestEnglishToChinese() = checkProgress(english = false, signedIn = false)
    @Test fun accountChineseToEnglish() = checkProgress(english = true, signedIn = true)
    @Test fun accountEnglishToChinese() = checkProgress(english = false, signedIn = true)

    private fun checkProgress(english: Boolean, signedIn: Boolean) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val language = if (english) TvLanguage.English else TvLanguage.Traditional
        fun source(en: Boolean) = if (en) EnglishSource.ID else CycaniSource.SOURCE_ID
        fun titleId(en: Boolean) = if (en) "en:200:300" else "77"
        fun label(en: Boolean, n: Int) = if (en) "Ep $n" else "第0${n}集"
        fun episodeId(en: Boolean, n: Int) = if (en) "en2:200:300:$n"
            else "cycapi:" + """{"ws":"500$n"}""".encodeUtf8().base64()
        val target = titleId(english)
        val episodes = (1..6).map { AnimePlayListEpisode(label(english, it), episodeId(english, it)) }
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            requests += url
            val body = when {
                url.encodedPath == "/anime/api/en/counterpart" -> {
                    val slot = url.queryParameter("episodeIndex")?.toIntOrNull() ?: -1
                    val number = slot + 1
                    if (english) """{"ok":true,"animeId":"$target","episodeIndex":$slot,
                        "provider":"en2","episodeId":"en2:200:300:$number"}"""
                    else """{"ok":true,"animeId":"$target","episodeIndex":$slot,
                        "provider":"cycani","pairedNumber":"$number"}"""
                }
                url.pathSegments.last() == "history" -> {
                    // A newer, unpaired special must not displace the regular episode in this edition.
                    val id = if (english) episodeId(true, 5) else "5005"
                    val provider = if (english) "en2" else "cycani"
                    """{"ok":true,"items":[{"animeId":"${titleId(!english)}","title":"Other edition",
                        "episodeLabel":"OVA","updatedAt":"2026-01-04T00:00:00Z",
                        "detailProjection":{"animeId":"$target","title":"Test",
                        "episodeId":"$id","provider":"$provider","episodeLabel":"${label(english, 5)}",
                        "episodeIndex":4,"duration":1200,"currentTime":900,"updatedAt":"2026-01-01T00:00:00Z"}}]}"""
                }
                else -> """{"ok":true,"items":[],"recommendations":[]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        val viewer = AuthSession("fixture", "Bearer", Long.MAX_VALUE, AulamaAccount("test", "free", "viewer@example.test"))
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession() = viewer.takeIf { signedIn }
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "fixture"
        })
        val owner = auth.session.value.historyKey
        val other = viewer.copy(account = viewer.account.copy(email = "other@example.test")).historyKey
        val repo = WebPageRepository(client, auth) { language }
        assertEquals(source(english), repo.activeSourceId)
        val directory = File(app.cacheDir, "bilingual-detail-${UUID.randomUUID()}")
        val cache = DetailPageCache(directory, usableSpace = { 0L })
        val detail = AnimeDetailPageData(target, "Test", "", "",
            playLists = listOf(AnimePlayList(if (english) "English Sub (Backup)" else "cyc線路", episodes)))
        cache.put(source(english), detail)
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val dao = db.getVideoHistoryDao()
        val time = CloudTimestamp.parseEpochMs("2026-01-03T00:00:00Z")
        fun row(en: Boolean, n: Int, position: Long, offset: Long, account: String = owner) =
            VideoHistoryEntity(episodeId(en, n), source(en), "Test", if (en) titleId(true) else "cycani:77",
                label(en, n), time + offset, position, 1_200_000L, accountKey = account, episodeIndex = n - 1)
        // The newer pause on the other edition supersedes an old completion on this TV.
        val original = listOf(row(!english, 1, 600_000, 3), row(!english, 2, 1_200_000, 2),
            row(english, 3, 300_000, 1), row(english, 1, 1_200_000, 0))
        original.forEach(dao::saveHistory)
        dao.saveHistory(row(english, 4, 1_200_000, 5, other))
        dao.saveHistory(row(!english, 4, 1_200_000, 6, other))
        dao.saveHistory(row(!english, 4, 1_200_000, 7, if (signedIn) GUEST_HISTORY else viewer.historyKey))
        val model = DetailPageViewModel(target, repo, dao, auth, GuestLibraryStore(app), source(english), cache)
        try {
            compose.setContent {
                AulamaTvRoot {
                    CompositionLocalProvider(LocalTvLanguage provides language) { DetailScreen(model) }
                }
            }
            compose.waitUntil(8_000L) {
                val state = model.watchState.value ?: return@waitUntil false
                state.local?.lastPlayTime == 600_000L && (!signedIn || state.remote?.episodeIndex == 4)
            }
            val state = requireNotNull(model.watchState.value)
            assertEquals(source(english), state.local?.sourceId)
            assertEquals(target, state.local?.animeId)
            // Projected IDs are private markers. The actual player must receive
            // a real episode, on the verified line, with the exact checkpoint.
            val pick = requireNotNull(state.selection(detail, PlaybackLinePreference.AUTO))
            val player = pick.detailPlayerArg(detail, source(english), "", pick.playIndex)
            assertEquals(episodeId(english, 1), player.playlist[player.playIndex].episodeId)
            assertEquals(600_000L, player.resumePositionMs)
            assertTrue(player.pinResumeLine)
            if (signedIn) assertEquals(source(english), state.remote?.sourceId) else assertNull(state.remote)
            val resume = if (english) "Resume  Ep 1" else "繼續觀看  第01集"
            compose.onNodeWithText(resume).assertIsDisplayed()
            fun checkBar(n: Int, expected: Float?) {
                val tile = compose.onNodeWithText(label(english, n)).assertIsDisplayed()
                if (expected == null) {
                    assertFalse("Unexpected progress on episode $n",
                        SemanticsProperties.ProgressBarRangeInfo in tile.fetchSemanticsNode().config)
                } else tile.assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(expected, 0f..1f)))
            }
            checkBar(1, .5f)
            checkBar(2, 1f)
            checkBar(3, .25f)
            checkBar(4, null) // Watched only under the other identity, in both editions.
            checkBar(5, if (signedIn) .75f else null)
            checkBar(6, null)

            if (android.os.Build.VERSION.SDK_INT >= 26) {
                // The fill touches the bottom and follows the pill's curve, including the far end at 100%.
                for (n in 1..2) {
                    val pixels = compose.onNodeWithText(label(english, n)).captureToImage().toPixelMap()
                    fun sample(x: Float, y: Float) = pixels[(pixels.width * x).toInt(), (pixels.height * y).toInt()]
                    val fill = sample(.30f, .96f)
                    assertNotEquals(sample(.30f, .82f), fill)
                    assertEquals(fill, sample(.14f, .93f))
                    assertNotEquals(fill, sample(.04f, .96f))
                    assertEquals(n == 2, sample(.86f, .93f) == fill)
                    assertNotEquals(fill, sample(.96f, .96f))
                }
            }

            val links = requests.filter { it.pathSegments.last() == "counterpart" }
            assertEquals(setOf("0", "1"), links.map { it.queryParameter("episodeIndex") }.toSet())
            for (url in links) {
                val number = requireNotNull(url.queryParameter("episodeIndex")).toInt() + 1
                assertEquals(titleId(!english), url.queryParameter("animeId"))
                assertEquals(if (english) "cycani" else "en2", url.queryParameter("provider"))
                assertEquals(if (english) label(false, number) else null, url.queryParameter("label"))
                assertEquals(if (english) null else episodeId(true, number), url.queryParameter("episodeId"))
            }
            val history = requests.filter { it.pathSegments.last() == "history" }
            if (signedIn) {
                assertTrue(history.isNotEmpty())
                history.forEach {
                    assertEquals(if (english) "/anime/api/en/history" else "/anime/api/history", it.encodedPath)
                    assertEquals(if (english) null else "zh", it.queryParameter("edition"))
                }
            } else assertTrue(history.isEmpty())
            assertEquals(original.toSet(), dao.queryAllHistoryRecords(owner).toSet())
        } finally {
            runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
            db.close()
            directory.delete()
        }
    }
}
