package com.jing.sakura.home

import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeCatalogCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val item = AnimeData("10", "unused", "作品", sourceId = "cycani", rating = "8.7",
        newEpisodeBadge = "新集", favoriteAddedAtEpochMs = 10)
    private val data = HomePageData("cycani", listOf(NamedValue("週二", listOf(item))))

    @Test fun welcomeStartsFromPublicTitlesAndCoversOnlyWhileTheScheduleIsFresh() {
        val cache = HomeCatalogCache(temp.root)
        val cover = "https://img1.cycapp.org/pic/cover/l/55/e2/568244_e64dA.jpg"
        val first = item.copy(imageUrl = cover)
        cache.save(data)
        cache.saveWelcome(listOf(first, item.copy(imageUrl = "$cover?token=opaque")))
        cache.saveWelcome(emptyList())
        val now = temp.root.listFiles()!!.single { "welcome" in it.name }.lastModified()
        val restored = HomeCatalogCache(temp.root).readWelcome(now).single()
        assertEquals(AnimeData(item.id, "", item.title, imageUrl = cover, sourceId = item.sourceId), restored)
        assertTrue(cache.readWelcome(now + WELCOME_CONTENT_REFRESH_INTERVAL_MS).isEmpty())
        assertTrue(cache.readWelcome(now - 1L).isEmpty())
        assertNotNull(cache.read("cycani"))
    }

    @Test fun onlyPublicFieldsAreRestoredDuringRefresh() {
        val cache = HomeCatalogCache(temp.root)
        cache.save(data)
        cache.save(data.copy(seriesList = emptyList()))
        val restored = HomeCatalogCache(temp.root).read("cycani")!!.seriesList.single().value.single()
        assertEquals(item.copy(url = "", favoriteAddedAtEpochMs = 0, newEpisodeBadge = ""), restored)
        assertNull(cache.read("other"))
    }

    @Test fun offlineWeekIsNotShiftedTruncatedOrMixedWithOtherShelves() {
        val cache = HomeCatalogCache(temp.root)
        val catalog = NamedValue("最新劇場版", listOf(item))
        cache.save(data.copy(seriesList = listOf(catalog)))
        assertNull(cache.readTimeline("cycani"))
        val shows = List(32) { item.copy(id = it.toString()) }
        cache.save(data.copy(seriesList = listOf(catalog, NamedValue("週日", shows), data.seriesList.single())))
        val now = temp.root.listFiles()!!.single().lastModified()
        val week = cache.readTimeline("cycani", now)!!
        assertTrue(week.fromCache)
        assertEquals(7, week.timeline.size)
        assertTrue(week.timeline.first().second.isEmpty())
        assertEquals("週二", week.timeline[1].first)
        assertEquals(item.id, week.timeline[1].second.single().id)
        assertEquals(shows.map { it.id }, week.timeline.last().second.map { it.id })
        assertNull(cache.readTimeline("other", now))
        assertNull(cache.readTimeline("cycani", now + 6 * 60 * 60 * 1000))
    }

    @Test fun aBrokenOrOutdatedCacheNeverBlocksStartup() {
        val cache = HomeCatalogCache(temp.root)
        assertNull(cache.read("cycani"))
        cache.save(data)
        val file = temp.root.listFiles()!!.single()
        assertNull(cache.read("cycani", file.lastModified() - 1))
        assertNull(cache.read("cycani", file.lastModified() + 6 * 60 * 60 * 1000))
        file.writeText("{")
        assertNull(cache.read("cycani"))
    }
}
