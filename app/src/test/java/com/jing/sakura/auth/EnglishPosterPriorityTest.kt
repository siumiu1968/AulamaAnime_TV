package com.jing.sakura.auth

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jing.sakura.detail.withCardPoster
import com.jing.sakura.detail.withCatalogPoster
import com.jing.sakura.http.posterBackups
import com.jing.sakura.repo.EnglishSource
import java.net.URLEncoder
import org.junit.Assert.*
import org.junit.Test

class EnglishPosterPriorityTest {
    private val chinese = "https://img1.cycapp.org/pic/cover/l/a6/a8/718694_o0TAd.jpg"
    private val english = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx219548-VaPHiy1b7U2X.jpg"
    private val mal = "https://cdn.myanimelist.net/images/anime/123/456.jpg"
    private val edited = "https://aulama.org/anime/api/image?artwork=" + "b".repeat(64) + ".webp"
    private fun proxy(url: String) = "/anime/api/image?url=" + URLEncoder.encode(url, "UTF-8")

    private fun row(poster: String, vararg alternates: String) = JsonObject().apply {
        addProperty("id", "en:219548:65323")
        addProperty("anilistId", 219548)
        addProperty("malId", 65323)
        addProperty("title", "Spirit Circle")
        addProperty("year", "2027")
        addProperty("poster", poster)
        add("providerEpisodeCounts", JsonObject().apply { addProperty("en1", 7) })
        add("posterAlternates", JsonArray().apply { alternates.forEach { add(it) } })
    }

    @Test fun crossYearCardsKeepVerifiedChineseArtAndTheEnglishEpisodeMenu() {
        val item = EnglishRecommendationParser.card(row(proxy(chinese), proxy(english), proxy(mal)))!!
        assertEquals(chinese, item.imageUrl)
        assertEquals(listOf(english, mal), item.posterAlternates)
        val detail = EnglishSource.editionDetail(item, 7, "TV", false, false)
        assertEquals(item.imageUrl, detail.imageUrl)
        assertEquals(item.posterAlternates, detail.posterAlternates)
        assertEquals("Spirit Circle", detail.animeName)
        assertEquals("en:219548:65323", detail.animeId)
        assertEquals(7, detail.playLists.first().episodeList.size)
    }

    @Test fun editorialOverrideKeepsTheReviewedOriginalThenEnglish() {
        val response = row(edited, proxy(chinese), proxy(english), proxy(english))
        response.addProperty("originalPoster", proxy(chinese))
        val item = EnglishRecommendationParser.card(response)!!
        assertEquals(edited, item.imageUrl)
        assertEquals(listOf(chinese, english), item.posterAlternates)
    }

    @Test fun missingPrimaryOrReversedOrderStillPrefersAChineseCoverForTheSameSeason() {
        for (primary in listOf("", english)) {
            val card = EnglishRecommendationParser.card(row(primary, english, proxy(chinese)))!!
            assertEquals(chinese, card.imageUrl)
            assertEquals(listOf(english), card.posterAlternates)
        }
        val englishOnly = EnglishRecommendationParser.card(row(english, proxy(mal)))!!
        assertEquals(english, englishOnly.imageUrl)
        assertEquals(listOf(mal), englishOnly.posterAlternates)
    }

    @Test fun missingAndConflictingIdsDoNotBorrowArtworkFromSameNamedShows() {
        for (field in listOf("malId", "anilistId")) {
            val response = row(english, proxy(chinese))
            response.addProperty(field, 1)
            assertNull(EnglishRecommendationParser.card(response))
            assertNull(RecommendationParser.mapItem(response)!!.posterAlternates)
            response.remove(field)
            assertEquals(english, RecommendationParser.mapItem(response)!!.imageUrl)
        }
    }

    @Test fun additionalRequestsExcludeCredentialsUnknownHostsAndSignedLinks() {
        val sources = listOf(english.replace("https://", "https://user@"), english + "?token=private",
            chinese + "#private", "https://untrusted.invalid/images/anime/1/cover.jpg", "http://localhost/cover.jpg")
        assertNull(posterBackups(chinese, sources + chinese))
        val alternates = posterBackups(edited, sources + listOf(chinese, chinese,
            chinese.replace("718694", "718695"), chinese.replace("718694", "718696"), mal))!!
        assertEquals(3, alternates.size)
        assertEquals(mal, alternates.last())
    }

    @Test fun freshSameEditionUpdatesOldEnglishArtWithoutChangingTheSeasonOrEpisode() {
        val old = EnglishRecommendationParser.card(row(english))!!
        val fresh = EnglishRecommendationParser.card(row(chinese, proxy(english)))!!
        val cached = EnglishSource.editionDetail(old, 7, "TV", false, false)
        val updated = cached.withCatalogPoster(fresh)
        assertEquals(cached.copy(imageUrl = chinese, posterAlternates = listOf(english)), updated)
        assertEquals(updated, cached.withCardPoster(chinese))
        assertEquals(updated, updated.withCardPoster(english))
        assertEquals(cached, cached.withCatalogPoster(fresh.copy(id = "en:219548:111")))
        assertEquals(cached, cached.withCatalogPoster(fresh.copy(sourceId = "cycani")))
    }
}
