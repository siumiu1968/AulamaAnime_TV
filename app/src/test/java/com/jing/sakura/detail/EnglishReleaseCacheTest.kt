package com.jing.sakura.detail

import com.jing.sakura.data.EnglishRelease
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.EnglishWebCatalog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EnglishReleaseCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = "en:205907:59637"
    private val directory by lazy { folder.newFolder("public-details") }
    private fun cache() = DetailPageCache(directory, usableSpace = { 200_000_000L })

    private fun item(a: Int, b: Int, preferred: Int, gaps: String = "{}", guest: Boolean = false): String {
        val n = maxOf(a, b)
        val menu = (1..n).joinToString(",") {
            val label = "Episode " + it.toString().padStart(2, '0')
            if (guest) """{"id":"guest:${it - 1}","title":"$label","label":"$label"}"""
            else {
                val server = if (it <= a) 1 else 2
                val alternate = if (it <= minOf(a, b)) ""","alternateId":"en2:205907:59637:$it" """ else ""
                """{"episodeIndex":${it - 1},"id":"en$server:205907:59637:$it"$alternate}"""
            }
        }
        return """{"id":"$id","anilistId":205907,"malId":59637,"title":"Huo Wang","format":"ONA",
            "catalogOnly":${n == 0},"status":"${if (n > 0) "Airing" else "Awaiting English release"}",
            "catalogEpisodeCount":$n,"completion":{"finished":false,"expectedEpisodes":18},
            "providerEpisodeCounts":{"en1":$a,"en2":$b},"unavailableSlots":$gaps,
            "defaultPlaybackProvider":"en$preferred","episodes":[$menu]}"""
    }

    private fun preview(row: String) = """{"ok":true,"item":${row.substringBefore("\"episodes\":")} "episodes":[]}}"""

    @Test fun additionalPrimaryEpisodesInvalidateTheDiskMenuBeforeTheBadgeChanges() = runBlocking {
        var row = item(2, 6, 2, guest = true)
        var coreRequests = 0
        val catalog = EnglishWebCatalog { url ->
            if (url.encodedPath.endsWith("/list")) """{"ok":true,"page":1,"items":[$row]}"""
            else {
                coreRequests++
                """{"ok":true,"item":$row}"""
            }
        }
        val source = EnglishSource(catalog = catalog)
        cache().put("english", source.fetchDetailPage(id))
        val stored = cache().get("english", id)!!
        assertEquals(listOf(2, 6), stored.detail.playLists.map { it.episodeList.size })
        assertFalse(stored.isBehind(6, source.knownRelease(id)))
        assertFalse(directory.listFiles()!!.single().readText().contains("guest:"))
        row = item(6, 6, 1)
        val badge = catalog.page(1, 24)!!.animeList.single().currentEpisode
        assertEquals("Ep 6", badge)
        assertTrue(stored.isBehind(detailExpectedEpisodeCount(badge), source.knownRelease(id)))
        assertFalse(catalog.allows(EnglishEpisode(205907, 59637, 6)))
        val updated = source.fetchDetailPage(id)
        assertTrue(catalog.allows(EnglishEpisode(205907, 59637, 6)))
        assertEquals(listOf(6, 6), updated.playLists.map { it.episodeList.size })
        assertEquals(0, updated.defaultPlayListIndex)
        cache().put("english", updated)
        assertFalse(cache().get("english", id)!!.isBehind(6, source.knownRelease(id)))
        assertEquals(2, coreRequests)
    }

    @Test fun lightweightPreviewIdentifiesDefaultOnlyAndSameSizeGapChangesWithoutGrantingPlayback() = runBlocking {
        var row = item(6, 6, 1, """{"en1":[1]}""")
        var coreRequests = 0
        val catalog = EnglishWebCatalog { url ->
            if (url.encodedPath.contains("/preview/")) preview(row) else {
                coreRequests++
                """{"ok":true,"item":$row}"""
            }
        }
        val stored = DetailPageCache.Entry(catalog.detail(id)!!, 1, 1)
        assertEquals(5, stored.detail.playLists.first().episodeList.size)
        assertFalse(stored.isBehind(6, catalog.knownRelease(id)))
        assertTrue(stored.isBehind(7, catalog.knownRelease(id)))
        for ((candidate, changed) in listOf(
            row to false, item(6, 6, 2, """{"en1":[1]}""") to true,
            item(6, 6, 1, """{"en1":[2]}""") to true, item(0, 6, 2) to true, item(6, 0, 1) to true
        )) {
            row = candidate
            assertEquals(18, catalog.refreshRelease(id)!!.expectedEpisodes)
            assertEquals(changed, stored.isBehind(6, catalog.knownRelease(id)))
            assertFalse(catalog.allows(EnglishEpisode(205907, 59637, 2)))
        }
        assertEquals(1, coreRequests)
    }

    @Test fun withdrawnMenusAndLegacyFilesNeedEvidenceToRefreshAndNeverUseTheAnnouncedTotal() = runBlocking {
        var row: String? = item(0, 3, 2)
        val catalog = EnglishWebCatalog { url ->
            row?.let { if (url.encodedPath.contains("/preview/")) preview(it) else """{"ok":true,"item":$it}""" }
        }
        val previous = catalog.detail(id)!!
        cache().put("english", previous.copy(englishRelease = null))
        val legacy = cache().get("english", id)!!
        assertFalse(legacy.isBehind(3, null))
        assertTrue(legacy.isBehind(3, catalog.knownRelease(id)))
        row = null
        assertNull(catalog.refreshRelease(id))
        assertFalse(previous.releaseChanged(catalog.knownRelease(id)))
        row = item(0, 3, 2).replace("providerEpisodeCounts", "missingCounts")
        assertNull(catalog.refreshRelease(id))
        assertFalse(previous.releaseChanged(catalog.knownRelease(id)))
        assertTrue(catalog.allows(EnglishEpisode(205907, 59637, 3, server = 2)))
        row = item(0, 0, 0).replace(id, "en:206272:61563")
        assertNull(catalog.refreshRelease(id))
        assertFalse(previous.releaseChanged(catalog.knownRelease(id)))
        row = item(0, 0, 0)
        assertNotNull(catalog.refreshRelease(id))
        assertEquals(EnglishRelease.Pending, catalog.knownRelease(id))
        assertTrue(previous.releaseChanged(catalog.knownRelease(id)))
        assertFalse(catalog.allows(EnglishEpisode(205907, 59637, 1, server = 2)))
        val pending = catalog.detail(id)!!
        assertFalse(pending.hasEpisodes)
        cache().put("english", pending)
        assertNull(cache().get("english", id))
        row = item(0, 3, 2)
        assertNotNull(catalog.refreshRelease(id))
        assertTrue(pending.releaseChanged(catalog.knownRelease(id)))
        assertEquals(3, catalog.detail(id)!!.playLists.single().episodeList.size)
    }
}
