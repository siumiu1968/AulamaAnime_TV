package com.jing.sakura.history

import com.jing.sakura.auth.TvLibraryParser
import com.jing.sakura.detail.buildEpisodeProgress
import com.jing.sakura.room.VideoHistoryEntity
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class LocalEpisodeLinksTest {
    private fun chinese(n: Int, owner: String = "guest") = VideoHistoryEntity(
        "cycapi:" + """{"ws":"84560","url":"sensitive"}""".encodeUtf8().base64(),
        "cycani", "動畫", "cycani:cw:345", "第$n"+"集", 200L + n,
        lastPlayTime = 31_725L, videoDuration = 125_000L, accountKey = owner, episodeIndex = n - 1
    )
    private fun english(n: Int) = VideoHistoryEntity("en1:200:300:$n", "english", "Show", "en:200:300",
        "Ep $n", 100L + n, 80_000L, 125_000L, episodeIndex = n-1)

    @Test fun interruptedConnectionsAndExplicitTimingRefusalsAreNotRetriedForEveryRecomposition() = runBlocking {
        var requests = 0
        val repo = LocalEpisodeLinks(null) { url ->
            requests++
            if (url.queryParameter("episodeIndex") == "0") throw java.io.IOException("offline")
            """{"ok":true,"animeId":"en:200:300","provider":"en1","episodeIndex":1,"episodeId":"en1:200:300:2","transferTime":false}"""
        }
        repeat(4) {
            assertNull(repo.project(chinese(1)))
            assertNull(repo.project(chinese(2)))
        }
        assertEquals(2, requests)
    }

    @Test fun onlyTheOwnersConfirmedEpisodesCrossEditionsAndOnlyPublicIdsLeaveTheApp() = runBlocking {
        val queries = mutableListOf<String>()
        val repo = LocalEpisodeLinks(null) { url ->
            queries += url.toString()
            check(url.queryParameterNames == setOf("animeId", "episodeIndex", "provider", "label"))
            assertEquals("cw:345", url.queryParameter("animeId"))
            assertEquals("cycani", url.queryParameter("provider"))
            when (url.queryParameter("episodeIndex")) {
                "0" -> """{"ok":true,"animeId":"en:200:300","provider":"en1","episodeIndex":0,"episodeId":"en1:200:300:1"}"""
                "1" -> """{"ok":true,"animeId":"en:200:300"}"""
                else -> """{"ok":true,"animeId":"en:200:300","provider":"en1","episodeIndex":2,"episodeId":"en1:200:301:3"}"""
            }
        }
        val records = listOf(chinese(1), chinese(2), chinese(3), chinese(4, "private"), english(4),
            chinese(5).copy(lastEpisodeName = "第4.5集"), chinese(6).copy(lastEpisodeName = "OVA01"))
        val result = mutableListOf<LinkedWatch>()
        repo.resolve(records, "guest", "english", "en:200:300") { result.addAll(it) }
        assertEquals(3, queries.size)
        assertTrue(queries.none { "sensitive" in it || "31725" in it || "84560" in it })
        val translated = result.single().displayed
        assertEquals("guest", translated.accountKey)
        assertEquals("en1:200:300:1", translated.episodeId)
        assertEquals("Ep 1", translated.lastEpisodeName)
        assertEquals(31_725L, translated.lastPlayTime)
        assertEquals("cycani:cw:345", result.single().original.animeId)
        assertEquals(0.2538f, buildEpisodeProgress(listOf(translated), null).getValue(1), 0.0001f)
    }

    @Test fun recapAndAliasAreValidatedAndCacheSurvivesAnOfflineRestartWithoutACopyOfTheWatch() = runBlocking {
        val directory = Files.createTempDirectory("private-app-cache").toFile()
        try {
            val repo = LocalEpisodeLinks(directory) { url ->
                if (url.encodedPath.contains("preview")) {
                    """{"ok":true,"item":{"id":"77","canonicalId":"77","requestedAlias":"cw:345","title":"動畫"}}"""
                } else {
                    assertEquals("en1:200:300:3", url.queryParameter("episodeId"))
                    """{"ok":true,"animeId":"77","provider":"girigiri_cht","episodeIndex":3,"pairedNumber":"03"}"""
                }
            }
            val row = english(3)
            val first = repo.project(row, "cw:345")!!.displayed
            assertEquals("cw:345", first.animeId)
            assertEquals("第3集", first.lastEpisodeName)
            assertEquals(3, first.episodeIndex)
            assertEquals(setOf(3), buildEpisodeProgress(listOf(first), null).keys)
            val restarted = LocalEpisodeLinks(directory) { error("Unexpected network lookup") }
            val replay = row.copy(accountKey = "second-account", lastPlayTime = 10_000L, updateTime = 99001)
            assertEquals(10_000L, restarted.project(replay, "cw:345")!!.displayed.lastPlayTime)
            assertTrue(directory.walk().filter { it.isFile }.none {
                val raw = it.readText()
                "second-account" in raw || "99001" in raw || "80000" in raw || "10000" in raw
            })
            assertNull(repo.project(row.copy(episodeId = "en1:200:301:3")))
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun aNewerUnmatchedExtraDoesNotHideAReturnedRegularEpisodeOrCreateADuplicateDiaryEntry() {
        val body = """{"items":[{"animeId":"77","title":"動畫","episodeLabel":"OVA",
            "detailProjection":{"animeId":"en:200:300","title":"Show","episodeId":"en1:200:300:2",
            "episodeLabel":"Ep 2","episodeIndex":1,"duration":100,"currentTime":41,
            "episodeProgress":{"0":{"completed":true},"1":{"duration":100,"currentTime":41}}}}]}"""
        val target = TvLibraryParser.parseHistoryItems(body, targetSource = "english").single()
        assertEquals("en:200:300", target.animeId)
        assertEquals(mapOf(1 to 1f, 2 to .41f), buildEpisodeProgress(emptyList(), target))
        assertEquals("77", TvLibraryParser.parseHistoryItems(body, targetSource = "cycani").single().animeId)
        assertTrue(TvLibraryParser.parseHistoryItems(body, onlyAnimeId = "en:200:301").isEmpty())
    }

    @Test fun anInsertedRecapCannotInheritTheNextEpisodesProgressOrOverrideANewerRewatch() {
        val body = """{"items":[{"animeId":"77","title":"動畫","episodeLabel":"2.5","episodeIndex":2,
            "duration":100,"currentTime":65,"episodeProgress":{"2":{"episodeLabel":"2.5","duration":100,"currentTime":65}},
            "providerProgress":{"from":2,"lines":{"cycani":{"2":{"episodeLabel":"第03集","duration":100,
            "currentTime":36,"clientUpdatedAt":"2026-01-01T00:00:00Z"}},"girigiri_cht":{
            "2":{"episodeLabel":"第2.5集","completed":true},"3":{"episodeLabel":"第3集","duration":100,
            "currentTime":82,"clientUpdatedAt":"2025-12-01T00:00:00Z"}}}}}]}"""
        val item = TvLibraryParser.parseHistoryItems(body).single()
        assertEquals(mapOf(3 to .36f), buildEpisodeProgress(emptyList(), item))
        val newer = chinese(3).copy(updateTime = 1_800_000_000_000, lastPlayTime = 10_000L, videoDuration = 100_000L)
        assertEquals(mapOf(3 to .1f), buildEpisodeProgress(listOf(newer), item))
    }
}
