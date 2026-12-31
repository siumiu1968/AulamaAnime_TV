package com.jing.sakura.auth

import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.detail.buildEpisodeProgress
import com.jing.sakura.history.toPreviewHistory
import com.jing.sakura.history.toVideoHistoryEntity
import com.jing.sakura.home.previewCandidates
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class SharedTvLibraryTest {
    private val first = "2026-12-20T10:00:00.000Z"
    private val latest = "2026-12-21T10:00:00.000Z"
    private val receipt = "2026-12-22T10:00:00.000Z"
    private val en = "en:154587:52991"

    private fun encoded(fields: String) = "cycapi:" + fields.encodeUtf8().base64()
    private fun gg(index: Int, id: String = "3017") =
        encoded("""{"xp":"girigiri_chs","xa":"$id","xi":$index}""")

    private fun fixture(response: (Request) -> String): AulamaAuthRepository {
        val storage = object : AulamaAuthStorage {
            override fun loadSession() = AuthSession("a", "Bearer", Long.MAX_VALUE,
                AulamaAccount("Test", "free", "test@example.test"))
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "test"
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(response(chain.request()).toResponseBody()).build()
        }.build()
        return AulamaAuthRepository(client, storage)
    }

    @Test fun sameAccountReadsTheWebEditionsAcrossARecapWithoutLosingProgressOrFavorites() = runBlocking {
        // The web listing inserts 12.5 before GG 13. The English list skips that recap.
        val englishId = "en:203490:63061"
        val requests = mutableSetOf<String>()
        val repository = fixture { request ->
            assertEquals("Bearer a", request.header("Authorization"))
            val path = request.url.encodedPath.removePrefix("/anime/api") +
                (request.url.encodedQuery?.let { "?$it" } ?: "")
            synchronized(requests) { requests.add(path) }
            val english = path.startsWith("/en/")
            val id = if (english) englishId else "12737"
            val title = if (english) "Series" else "作品"
            val fields = if (english) {
                """"episodeIndex":12,"episodeId":"en1:203490:63061:13","episodeLabel":"Episode 13","provider":"en1""""
            } else {
                """"episodeIndex":13,"episodeId":"paired:13","episodeLabel":"第13集","provider":"girigiri_cht","pairedNumber":13"""
            }
            val item = if (path.contains("favorites")) {
                """{"id":"$id","title":"$title","rating":8}"""
            } else {
                """{"animeId":"$id","animeTitle":"$title","rating":8,$fields,
                    "currentTime":307.4,"duration":1420,"updatedAt":"$latest","completed":false}"""
            }
            """{"ok":true,"items":[$item]}"""
        }
        for (source in listOf(CycaniSource.SOURCE_ID, EnglishSource.ID, CycaniSource.SOURCE_ID)) {
            val library = repository.fetchTvLibrary(sourceId = source)
            val episode = library.historyItems.single()
            assertEquals(307.4, episode.currentTimeSeconds, 0.001)
            assertEquals(episode.animeId, library.favorites.single().id)
            assertEquals(episode.animeId, library.continueWatching.single().id)
            if (source == EnglishSource.ID) {
                assertEquals(englishId, episode.animeId)
                assertEquals(12, episode.episodeIndex)
                assertEquals("en1:203490:63061:13", episode.episodeId)
            } else {
                assertEquals("12737", episode.animeId)
                assertEquals(13, episode.route?.index)
                assertEquals("13", episode.route?.label)
                assertEquals("girigiri_cht", episode.route?.provider)
            }
        }
        assertEquals(setOf("/history?edition=zh", "/favorites?edition=zh", "/en/history", "/en/favorites"), requests)
    }

    @Test fun lateUploadCannotMoveTheDiaryOrHideARewatch() {
        val rows = """{"items":[
            {"animeId":"1","title":"舊","clientUpdatedAt":"$first","updatedAt":"$receipt"},
            {"animeId":"2","title":"重播","clientUpdatedAt":"$latest","updatedAt":"$latest",
            "currentTime":20,"duration":1200,"episodeId":"paired:8","episodeIndex":8,"episodeCount":12,
            "episodeLabel":"第08集","provider":"girigiri_chs","pairedNumber":8,
            "episodeProgress":{
              "6":{"episodeId":"paired:6","episodeIndex":6,"episodeLabel":"第07集",
                "provider":"girigiri_chs","pairedNumber":7,"completed":true,"clientUpdatedAt":"$first","updatedAt":"$receipt"},
              "7":{"episodeLabel":"第7.5集","episodeIndex":7,"completed":true},
              "8":{"episodeId":"paired:8","episodeLabel":"第08集","pairedNumber":8,"episodeIndex":8,
                "currentTime":20,"duration":1200,"everCompleted":true,"updatedAt":"$latest"}}},
            {"animeId":"3","title":"隱藏","hiddenFromHistoryAt":"$latest"}]}"""
        val items = TvLibraryParser.parseHistoryItems(rows, includeCalendar = true)
        assertEquals(listOf("2","1"), items.map { it.animeId })
        val row = items.first()
        val earlier = row.calendarEpisodes.single()
        assertEquals(CloudTimestamp.parseEpochMs(first), earlier.toVideoHistoryEntity().updateTime)
        assertEquals(6, earlier.episodeIndex)
        assertEquals("第07集", earlier.episodeLabel)
        assertEquals(8, row.toVideoHistoryEntity().episodeIndex)
        assertEquals(12, row.toVideoHistoryEntity().episodeCount)
        assertEquals(20_000L, row.toVideoHistoryEntity().lastPlayTime)
        assertEquals(setOf(6, 7), row.viewedEpisodeIndexes)
        assertEquals(20f / 1200f, row.episodeProgress.getValue(7), 0.0001f)
        assertEquals(3, TvLibraryParser.parseHistoryItems(rows, includeHidden = true).size)
        assertTrue(TvLibraryParser.parseHistoryItems(rows).first().calendarEpisodes.isEmpty())
    }

    @Test fun historyKeepsTraditionalGgAfterReorderingOrInsertingARecap() {
        fun cht(slot: Int) = encoded("""{"xp":"girigiri_cht","xa":"3017","xi":$slot}""")
        val titles = listOf("01", "01.5", "02", "03")
        val traditional = AnimePlayList("gg線路（繁中）", titles.mapIndexed { i, label -> AnimePlayListEpisode(label, cht(i)) })
        val simplified = AnimePlayList("gg線路（簡中）", titles.mapIndexed { i, label -> AnimePlayListEpisode(label, gg(i)) })
        val cyc = AnimePlayList("cyc線路", (1..3).map { AnimePlayListEpisode("第0${it}集", "other-$it") })
        val detail = AnimeDetailPageData("3017", "作品", "", "", playLists = listOf(cyc, simplified, traditional))
        val row = TvLibraryParser.parseHistoryItems("""{"items":[{"animeId":"3017","title":"作品",
            "episodeIndex":1,"episodeId":"old-id","episodeLabel":"第02集","provider":"girigiri_cht",
            "currentTime":621.25,"duration":1420,"updatedAt":"$latest"}]}""").single()
        val cloud = row.toPreviewHistory()
        val device = row.toVideoHistoryEntity().copy(episodeId = cht(1))
        for ((remote, local) in listOf(cloud to null, null to device, cloud.copy(playbackProvider = null) to device)) {
            val selected = previewEpisode(detail, remote, local, PlaybackLinePreference.CYC)!!
            assertEquals(2, selected.playlistIndex)
            assertEquals(cht(2), selected.episode.episodeId)
            assertEquals(621_250L, selected.startPositionMs)
            assertEquals(selected, previewCandidates(detail, selected).first())
        }
        assertEquals(cht(3), previewEpisode(detail, cloud.copy(completed = true), null)!!.episode.episodeId)
        assertEquals("other-2", previewEpisode(detail, cloud, null, chosenLine = 0)!!.episode.episodeId)
        assertEquals(0, previewEpisode(detail, null, null, PlaybackLinePreference.CYC)!!.playlistIndex)
        assertNull(previewEpisode(detail.copy(playLists = listOf(cyc)), cloud.copy(episodeLabel = ""), null))
    }

    @Test fun pairedResumeHonorsProviderSlotAndTheVerifiedSuccessorAcrossARecap() {
        val labels = (1..7).map { "第0${it}集" } + listOf("第7.5集", "第08集")
        val gg = AnimePlayList("gg線路（簡中）", labels.mapIndexed { index, label -> AnimePlayListEpisode(label, gg(index)) })
        val other = AnimePlayList("cyc線路", (1..9).map { AnimePlayListEpisode("第0${it}集", "other-$it") })
        val detail = AnimeDetailPageData("3017", "作品", "", "", playLists = listOf(other, gg))
        val point = TvLibraryParser.parseHistoryItems("""{"items":[{"animeId":"3017","title":"作品",
            "episodeIndex":6,"episodeId":"paired:6","episodeLabel":"第07集","provider":"girigiri_chs",
            "pairedNumber":7,"currentTime":80,"duration":1200,"completed":true,
            "pairedNext":{"provider":"girigiri_chs","episodeIndex":8,"pairedNumber":8}}]}""").single().toPreviewHistory()
        val next = previewEpisode(detail, point, null, PlaybackLinePreference.CYC)!!
        assertEquals(1, next.playlistIndex)
        assertEquals(8, next.playIndex)
        assertEquals(0L, next.startPositionMs)
        assertEquals(listOf(next), previewCandidates(detail, next))
        val replay = previewEpisode(detail, point.copy(pairedNext = null), null)!!
        assertEquals(6, replay.playIndex)
        assertEquals(0L, replay.startPositionMs)
        val paused = previewEpisode(detail, point.copy(completed = false), null)!!
        assertEquals(6, paused.playIndex)
        assertEquals(80_000L, paused.startPositionMs)
        assertNull(previewEpisode(detail.copy(playLists = listOf(other)), point, null))
        assertNull(previewEpisode(detail.copy(animeId = "999"), point, null))
        assertNull(previewEpisode(detail, point.copy(route = point.route!!.copy(index = 7)), null))
        assertNull(previewEpisode(detail, point.copy(route = point.route!!.copy(label = "7.5")), null))
    }

    @Test fun englishMenuIdUsesTheActualSavedLineAndNeverGuessesFromALabel() {
        val target = "en:97767:34281"
        val point = TvLibraryParser.parseHistoryItems("""{"items":[{"animeId":"$target","title":"Season",
          "episodeId":"en1:97767:34281:1","episodeLabel":"Episode 01","episodeIndex":1,
          "provider":"en2","currentTime":22,"duration":1250}]}""").single().toPreviewHistory()
        val line = AnimePlayList("English Sub (Backup)", listOf(AnimePlayListEpisode("Ep 0","en2:97767:34281:1"),
            AnimePlayListEpisode("Ep 1","en2:97767:34281:2")))
        val detail = AnimeDetailPageData(target, "Season", "", "", playLists = listOf(line))
        assertEquals("en2:97767:34281:2", point.episodeId)
        assertEquals(1, point.episodeIndex)
        assertEquals(22_000L, previewEpisode(detail, point, null)!!.startPositionMs)
        assertNull(previewEpisode(detail, point.copy(episodeId = ""), null))
        assertNull(previewEpisode(detail, point.copy(episodeId = "unverified"), null))
    }

    @Test fun englishScheduleRetainsTheHktReleaseInsteadOfOnlyTheEpisodeCount() {
        val card = """{"id":"$en","title":"Season","anilistId":154587,"malId":52991,
          "providerEpisodeCounts":{"en1":8},"currentEpisode":"Episode 8","status":"Ep. 8 · Mon 23:35 HKT"}"""
        val days = (1..7).joinToString(",") { """{"day":$it,"items":[${if(it==1) card else ""}]}""" }
        val week = EnglishRecommendationParser.schedule("""{"ok":true,"days":[$days]}""", 0)!!
        val favorite = week.timeline[0].second.single()
        assertEquals("Ep 8 · Mon 23:35 HKT", favorite.currentEpisode)
        val badge = applyFavoriteNewEpisodeBadges(listOf(favorite), week, emptyList(), emptyList()).single()
        assertEquals("New · Ep 8", badge.newEpisodeBadge)
        val watched = TvHistoryItem(en, favorite, episodeId = "en1:154587:52991:8", episodeLabel = "Episode 08")
        assertTrue(applyFavoriteNewEpisodeBadges(listOf(favorite), week, listOf(watched), emptyList()).single().newEpisodeBadge.isEmpty())
        for (label in listOf("7.5", "Ep 7.5", "第7.5集", "Ep 7–8", "10OnAirVer")) assertEquals(0, favoriteEpisodeNumber(label))
    }

    @Test fun detailShowsTheLatestPauseEvenIfAnOlderCheckpointWasComplete() {
        val point = TvLibraryParser.parseHistoryItems("""{"items":[{"animeId":"$en","title":"Season",
            "episodeId":"en1:154587:52991:8","episodeLabel":"Episode 08","episodeIndex":7,
            "currentTime":300,"duration":1200,"clientUpdatedAt":"$latest","updatedAt":"$receipt",
            "episodeProgress":{"7":{"episodeLabel":"Episode 08","episodeIndex":7,"currentTime":300,"duration":1200}}
        }]}""").single()
        val old = point.toVideoHistoryEntity().copy(updateTime = CloudTimestamp.parseEpochMs(first), lastPlayTime = 1200000L)
        assertEquals(.25f, buildEpisodeProgress(listOf(old), point).getValue(8), .001f)
        val rewound = old.copy(updateTime = CloudTimestamp.parseEpochMs(receipt), lastPlayTime = 120000L)
        assertEquals(.1f, buildEpisodeProgress(listOf(rewound), point).getValue(8), .001f)
    }

    private val payload get() = PlaybackHistoryPayload("3017", "作品", "", gg(8), "第08集", 8, 12,
        33.0, 1350.0, false, "cycani", "", latest)

    @Test fun timeoutKeepsTheUnsentTailAndRetriesOnlyOutstandingEpisodes() = runBlocking {
        val queue = (1..3).map { QueuedPlaybackHistory("viewer", payload.copy(episodeIndex = it)) }.toMutableList()
        val sent = mutableListOf<Int>()
        val acknowledge: (PlaybackHistoryPayload) -> Unit = { point -> queue.removeAll { it.payload == point } }
        assertFalse(flushPlaybackHistory(queue.toList(), {
            sent.add(it.episodeIndex)
            if (it.episodeIndex == 2) throw java.net.SocketTimeoutException()
            true
        }, acknowledge))
        assertEquals(listOf(2, 3), queue.map { it.payload.episodeIndex })
        assertTrue(flushPlaybackHistory(queue.toList(), { sent.add(it.episodeIndex) }, acknowledge))
        assertEquals(listOf(1, 2, 2, 3), sent)
        assertTrue(queue.isEmpty())
    }

    @Test fun stoppedUploadsNeverAcknowledgeTheCheckpoint() = runBlocking {
        val pending = listOf(QueuedPlaybackHistory("viewer", payload))
        val result = runCatching { flushPlaybackHistory(pending,
            { throw kotlinx.coroutines.CancellationException("superseded") }, { error("unexpected ack") }) }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun savesTheVerifiedProviderAndPublicSectionOnlyForAnExactMatch() = runBlocking {
        val sent = mutableListOf<String>()
        val repo = fixture { request ->
            sent += Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            """{"ok":true,"item":{}}"""
        }
        assertTrue(repo.syncPlaybackHistory(payload, "test@example.test"))
        val body = JsonParser.parseString(sent.single()).asJsonObject
        assertEquals("girigiri_chs", body["provider"].asString)
        assertEquals(8, body["episodeIndex"].asInt)
        assertNull(historyRoute("3017", gg(8, "other"), 8))
        assertNull(historyRoute("3017", gg(7), 8))
        assertNull(historyRoute("3017", "cycapi:invalid", 8))
        assertNull(historyRoute(en, "en1:154587:1234:1", 0))
        val cyc = encoded("""{"ws":"51806","xp":"","u":""}""")
        assertTrue(repo.syncPlaybackHistory(payload.copy(episodeId = cyc), "test@example.test"))
        val section = JsonParser.parseString(sent.last()).asJsonObject
        assertEquals("cycani", section["provider"].asString)
        assertEquals("51806", section["episodeId"].asString)
        assertFalse(repo.syncPlaybackHistory(payload, "another@example.test"))
        assertEquals(2, sent.size)
    }

    @Test fun delayedResponsesCannotPublishAnotherAccountsHistoryOrFavorites() = runBlocking {
        lateinit var repo: AulamaAuthRepository
        fun changed() = fixture {
            repo.authorize(DeviceTokenPollResult.Authorized("b","Bearer",3600,
                AulamaAccount("Other", "free", "other@example.test")), System.currentTimeMillis())
            """{"ok":true,"items":[{"id":"$en","animeId":"$en","title":"Season"}]}"""
        }
        repo = changed()
        assertNull(repo.fetchTvHistoryItem(en))
        repo = changed()
        assertTrue(repo.fetchFavorites(EnglishSource.ID).isEmpty())
        repo = changed()
        assertFalse(repo.deleteFavorite(en))
    }

    @Test fun anExplicitRejectionCannotClearTheQueueOrConfirmAFavorite() = runBlocking {
        val repo = fixture { """{"ok":false}""" }
        assertFalse(repo.syncPlaybackHistory(payload, "test@example.test"))
        assertFalse(repo.saveFavorite(FavoritePayload(en, "Season")))
        assertFalse(repo.deleteFavorite(en))
    }

    @Test fun aWebSectionMustStillBelongToThatPhysicalSlotOnTheTv() {
        val point = TvLibraryParser.parseHistoryItems("""{"items":[{"animeId":"1","title":"作品",
          "episodeId":"51806","episodeLabel":"第01集","episodeIndex":0,"provider":"cycani",
          "currentTime":90,"duration":1200}]}""").single().toPreviewHistory()
        fun line(section: String) = AnimePlayList("cyc線路", listOf(
            AnimePlayListEpisode("第01集", encoded("""{"ws":"$section"}"""))))
        val other = line("51807")
        val detail = AnimeDetailPageData("1", "作品", "", "", playLists = listOf(other, line("51806")))
        val pick = previewEpisode(detail, point, null)!!
        assertEquals(1, pick.playlistIndex)
        assertEquals(90_000L, pick.startPositionMs)
        assertNull(previewEpisode(detail.copy(playLists = listOf(other)), point, null))
    }

    @Test fun offlineQueueKeepsEachEpisodeButNeverOverwritesANewerReplayWithAStaleSave() {
        val queue = linkedMapOf<String, QueuedPlaybackHistory>()
        fun put(row: PlaybackHistoryPayload) = queue.retainCheckpoint(QueuedPlaybackHistory("viewer", row))
        put(payload)
        put(payload.copy(updatedAt = first, currentTimeSeconds = 1340.0, completed = true))
        put(payload.copy(updatedAt = receipt, currentTimeSeconds = 0.0, durationSeconds = 0.0))
        put(payload.copy(episodeIndex = 9, episodeId = gg(9), updatedAt = receipt))
        assertEquals(2, queue.size)
        assertEquals(payload, queue.values.first().payload)
        put(payload.copy(updatedAt = receipt, currentTimeSeconds = 10.0))
        assertEquals(10.0, queue.values.first().payload.currentTimeSeconds, 0.01)
    }
}
