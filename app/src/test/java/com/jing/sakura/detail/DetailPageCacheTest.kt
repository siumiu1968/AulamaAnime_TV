package com.jing.sakura.detail

import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DetailPageCacheTest {
    @get:Rule val temporary = TemporaryFolder()
    private var now = 1_800_000_000_000L
    private var freeBytes = 1024L * 1024L * 1024L
    private val directory by lazy { temporary.newFolder("cache") }
    private fun cache(root: File = directory) = DetailPageCache(root, { now }, { freeBytes })
    private fun detail(id: String = "cw:3963", episodes: Int = 1) = AnimeDetailPageData(
        animeId = id, animeName = "測試動畫", description = "簡介", imageUrl = "https://images.example/cover.jpg",
        playLists = listOf(AnimePlayList("cyc線路", (1..episodes).map {
            AnimePlayListEpisode("第${it}集", "section-$it")
        })),
        otherAnimeList = listOf(AnimeData("related:2", "", "相關作品", imageUrl = "cover", sourceId = "cycani", rating = "7.8")),
        infoList = listOf("評分：7.8"), lastPlayEpisodePosition = 0 to 5
    )

    @Test fun upgradeIgnoresOldFourLineEnglishCacheWithoutDroppingChineseEntries() {
        val englishId = "en:123:456"
        val stored = cache()
        stored.put("cycani", detail())
        stored.put("english", detail(englishId))
        val entry = directory.listFiles()!!.single { it.readText().contains(englishId) }
        val oldKey = "detail-v4\u0000english\u0000$englishId".encodeUtf8().sha256().hex()
        assertNotEquals("$oldKey.json", entry.name)
        assertTrue(entry.renameTo(File(directory, "$oldKey.json")))
        val restarted = cache()
        assertNull(restarted.get("english", englishId))
        assertNotNull(restarted.get("cycani", "cw:3963"))
    }

    @Test fun aNewCardUpdatesCachedArtworkWithoutInvalidatingEpisodes() {
        val first = "https://aulama.org/anime/api/image?artwork=${"d".repeat(64)}.webp"
        val second = first.replace("d".repeat(64), "e".repeat(64))
        val original = detail()
        val edited = original.withCardPoster(first)
        assertEquals(original.copy(imageUrl = first), edited)
        assertEquals(second, edited.withCardPoster(second).imageUrl)
        assertEquals(edited, edited.withCardPoster(""))
        assertEquals(original, edited.withCardPoster(original.imageUrl))
        assertEquals(original, original.withCardPoster("https://example.org/provider.jpg"))
    }

    @Test fun restartRetainsRelatedIdsRatingsAndStableEpisodeReferencesWithoutWatchProgress() {
        cache().put("cycani", detail(), now)
        val restored = cache().get("cycani", "cw:3963")!!
        assertEquals("related:2", restored.detail.otherAnimeList.single().id)
        assertEquals("7.8", restored.detail.otherAnimeList.single().rating)
        assertEquals("section-1", restored.detail.playLists.single().episodeList.single().episodeId)
        assertEquals(0 to 0, restored.detail.lastPlayEpisodePosition)
        assertFalse(restored.needsEnrichment(now))
    }

    @Test fun announcementsBypassOldPlaceholderLinesAndNeverMaskANewRelease() {
        for ((source, id) in listOf("cycani" to "cw:4039", "english" to "en:123:456")) {
            val store = cache()
            store.put(source, detail(id))
            val old = store.get(source, id)!!
            for (status in listOf("即將放送", "即将放送", "Coming soon")) {
                assertTrue(old.isBehind(detailExpectedEpisodeCount(status)))
            }
            assertFalse(old.isBehind(detailExpectedEpisodeCount("已完結")))
            store.put(source, detail(id, episodes = 0).copy(upcoming = true))
            assertNull(store.peek(source, id))
            assertNull(cache().get(source, id))
            store.put(source, detail(id).copy(playLists = emptyList(), upcoming = true))
            assertNull(cache().get(source, id))
            store.put(source, detail(id, episodes = 2))
            assertEquals(2, cache().get(source, id)!!.detail.playLists.single().episodeList.size)
        }
    }

    @Test fun emptyRecommendationsRemainRetryableAfterRestart() {
        cache().put("cycani", detail().copy(otherAnimeList = emptyList()), now)
        assertTrue(cache().get("cycani", "cw:3963")!!.needsEnrichment(now))
    }

    @Test fun completionOnlyRefreshKeepsEpisodeAndRecommendationExpiryAndIsolatesTitles() {
        val first = cache()
        val savedAt = now
        val airing = detail(episodes = 12).copy(seriesFinished = false)
        first.put("cycani", airing, now, now, "same-revision")
        first.put("cycani", detail("cw:2", 12))
        now += 5 * HOUR
        first.updateSeriesFinished("cycani", airing.animeId, true)
        val restarted = cache()
        val updated = restarted.get("cycani", airing.animeId)!!
        assertEquals(airing.copy(seriesFinished = true, lastPlayEpisodePosition = 0 to 0), updated.detail)
        assertEquals(savedAt, updated.savedAt)
        assertEquals(savedAt, updated.enrichedAt)
        assertEquals("same-revision", updated.revision)
        assertNull(restarted.get("cycani", "cw:2")!!.detail.seriesFinished)
        now += HOUR
        assertTrue(updated.needsEnrichment(now))
        now = savedAt + 7 * 24 * HOUR
        assertNull(restarted.get("cycani", airing.animeId))
    }

    @Test fun freshCoreAddsEpisodesWithoutDiscardingRelatedScoresOrRenewingTheirExpiry() {
        val cache = cache()
        cache.put("cycani", detail(), now)
        val previous = cache.get("cycani", "cw:3963")!!
        now += 5 * HOUR
        val updated = previous.mergeCore(detail(episodes = 2).copy(otherAnimeList = emptyList()), "cycani")
        cache.put("cycani", updated, previous.enrichedAt)
        assertEquals(2, cache.get("cycani", "cw:3963")!!.detail.playLists.single().episodeList.size)
        assertEquals("7.8", cache.get("cycani", "cw:3963")!!.detail.otherAnimeList.single().rating)
        now += HOUR
        assertTrue(cache.get("cycani", "cw:3963")!!.needsEnrichment(now))
    }

    @Test fun aNewerTimetableRequiresFreshEpisodesBeforeUsingCachedDetail() {
        cache().put("cycani", detail(episodes = 1), now)
        val old = cache().get("cycani", "cw:3963")!!
        assertTrue(old.isBehind(detailExpectedEpisodeCount("02 · 週六20:35後")))
        assertFalse(old.isBehind(detailExpectedEpisodeCount("01 · 週六20:35後")))
        assertFalse(old.isBehind(detailExpectedEpisodeCount("已完結")))
        cache().put("cycani", old.mergeCore(detail(episodes = 2), "cycani"), old.enrichedAt)
        assertFalse(cache().get("cycani", "cw:3963")!!.isBehind(2))
        assertEquals(12, detailExpectedEpisodeCount("全12集"))
        assertEquals(2, detailExpectedEpisodeCount("更新至第02集"))
        assertEquals(11, detailExpectedEpisodeCount("11|週三21:05後"))
        val primaryBehind = old.copy(detail = old.detail.copy(
            playLists = old.detail.playLists + detail(episodes = 2).playLists
        ))
        assertTrue(primaryBehind.isBehind(2))
    }

    @Test fun englishCardsRefreshAStoredShorterSeasonWithoutCountingTheAirtimeOrAnnouncedTotal() {
        val id = "en:205907:59637"
        fun line(server: Int, count: Int) = AnimePlayList("English $server", (1..count).map {
            AnimePlayListEpisode("Ep $it", "en$server:205907:59637:$it")
        }, defaultPlayList = server == 2)
        cache().put("english", detail(id).copy(defaultPlayListIndex = 1, playLists = listOf(line(1, 2), line(2, 6))))
        val saved = cache().get("english", id)!!
        for (badge in listOf("Ep 7", "Ep. 07 · Sun 22:00 HKT", "Episode 7", "EP 7 · Airing", "7 eps")) {
            assertEquals(7, detailExpectedEpisodeCount(badge))
            assertTrue(saved.isBehind(detailExpectedEpisodeCount(badge)))
        }
        for (badge in listOf("Ep 6", "Ep. 6 · Thu 21:30 HKT", "Episode 6 of 18")) {
            assertEquals(6, detailExpectedEpisodeCount(badge))
            assertFalse(saved.isBehind(detailExpectedEpisodeCount(badge)))
        }
        for (badge in listOf("Tue 21:30 HKT", "21:30 HKT", "Ep 6.5", "Episode 1–2", "Airing")) {
            assertEquals(0, detailExpectedEpisodeCount(badge))
        }
        for (badge in listOf("Coming soon · Wed 22:00 HKT", "Awaiting English release",
            "Awaiting English release · Mon 19:00 HKT")) {
            assertTrue(saved.isBehind(detailExpectedEpisodeCount(badge)))
        }
    }

    @Test fun titleSourcesAndViewerRatingsAreIsolatedAndRatingsExpire() {
        val cache = cache()
        cache.put("cycani", detail(), now)
        assertNull(cache.get("another-source", "cw:3963"))
        cache.putRating("A@EXAMPLE.COM", "cw:3963", 4)
        assertEquals(4, cache().rating("a@example.com", "cw:3963"))
        assertNull(cache().rating("b@example.com", "cw:3963"))
        assertNull(cache().rating("", "cw:3963"))
        now += 15 * 60_000L
        assertNull(cache().rating("a@example.com", "cw:3963"))
        assertTrue(directory.listFiles()!!.none { it.readText().contains("example.com") })
    }

    @Test fun lowSpacePurgesOnlyThisCacheAndContinuesInMemoryWithoutWriting() {
        val cache = cache()
        cache.put("cycani", detail(), now)
        val history = temporary.newFile("history.json").apply { writeText("keep") }
        freeBytes = 32L * 1024L * 1024L
        cache.put("cycani", detail("cw:2"), now)
        assertTrue(directory.listFiles()!!.isEmpty())
        assertNotNull(cache.peek("cycani", "cw:2"))
        assertNull(cache().get("cycani", "cw:2"))
        assertEquals("keep", history.readText())
    }

    @Test fun oldFilesAreActuallyRemovedAfterSevenDays() {
        cache().put("cycani", detail(), now)
        assertTrue(directory.listFiles()!!.isNotEmpty())
        now += 7 * 24 * HOUR
        assertNull(cache().get("cycani", "cw:3963"))
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun corruptOrUnavailableDiskDoesNotBreakAnOpenTitle() {
        cache().put("cycani", detail(), now)
        directory.listFiles()!!.single().writeText("{broken")
        assertNull(cache().get("cycani", "cw:3963"))
        val blocked = temporary.newFile("not-a-directory")
        val memoryOnly = cache(blocked)
        memoryOnly.put("cycani", detail(), now)
        assertNotNull(memoryOnly.peek("cycani", "cw:3963"))
    }

    @Test fun storageStaysWithinEightMegabytesAndEvictsOldestEntries() {
        val cache = cache()
        repeat(48) { index ->
            cache.put("cycani", detail("cw:$index").copy(description = "x".repeat(200_000)), now)
            now++
        }
        assertTrue(directory.listFiles()!!.sumOf(File::length) <= 8L * 1024L * 1024L)
        assertNull(cache().get("cycani", "cw:0"))
        assertNotNull(cache().get("cycani", "cw:47"))
        assertNull(cache.peek("cycani", "cw:0"))
    }

    @Test fun signedMediaUrlsAreNotPersistedButStableSectionsRemainPlayable() {
        val encoded = "cycapi:" + """{"u":"https://media.example/stream?token=private","ws":"52422"}""".encodeUtf8().base64()
        val reusable = detail().copy(playLists = listOf(AnimePlayList("cyc線路", listOf(AnimePlayListEpisode("第1集", encoded)))))
        cache().put("cycani", reusable, now)
        val stored = cache().get("cycani", reusable.animeId)!!.detail.playLists.single().episodeList.single().episodeId
        val payload = JsonParser.parseString(stored.removePrefix("cycapi:").decodeBase64()!!.utf8()).asJsonObject
        assertEquals("", payload.get("u").asString)
        assertEquals("52422", payload.get("ws").asString)
        assertFalse(directory.listFiles()!!.single().readText().contains("token=private"))
    }

    @Test fun revisionTracksStaleCacheAndIgnoresLegacyV2Entries() {
        cache().put("cycani", detail(), now, now, "rev-1")
        val restored = cache().get("cycani", "cw:3963")!!
        assertEquals("rev-1", restored.revision)
        assertFalse(restored.isStaleRevision("rev-1"))
        assertFalse(restored.isStaleRevision(null))
        assertFalse(restored.isStaleRevision(""))
        assertTrue(restored.isStaleRevision("rev-2"))

        val legacyDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("detail-v2\u0000cycani\u0000cw:old".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val legacyFile = File(directory, "$legacyDigest.json")
        legacyFile.writeText(directory.listFiles()!!.first().readText().replace("cw:3963", "cw:old"))
        legacyFile.setLastModified(now)
        assertNull(cache().get("cycani", "cw:old"))
    }

    private companion object { const val HOUR = 60L * 60L * 1_000L }
}
