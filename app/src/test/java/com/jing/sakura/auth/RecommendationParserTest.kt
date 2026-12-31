package com.jing.sakura.auth

import com.jing.sakura.repo.CycaniSource
import org.junit.Assert.assertEquals
import org.junit.Test

class RecommendationParserTest {
    @Test fun releasedAlternativeLineSupersedesStaleAnnouncementOnCardsAndDetail() {
        val card = com.google.gson.JsonParser.parseString("""
            {"id":"3939","title":"拜託請穿上，鷹峯同學","currentEpisode":"即將放送",
             "completion":{"sourceStatus":"即将放送","expectedEpisodes":12,"finished":false},
             "cycaniAvailabilityPending":true,"providerEpisodeCounts":{"cycani":0,"girigiri_chs":12},
             "providerEpisodeLabels":{"girigiri_chs":["01","02","03","04","05","06","07","08","09","10","11","12"]}}
        """).asJsonObject
        assertEquals("第12集", RecommendationParser.mapItem(card)?.currentEpisode)
        assertEquals("第12集", TvLibraryParser.seriesCompletion(card, "").sourceStatus)
        assertEquals(false, TvLibraryParser.seriesCompletion(card, "").finished)
        assertEquals("第12集", chineseDetailPicks("""{"ok":true,"recommendations":[$card]}""", "1").single().currentEpisode)
        card.remove("providerEpisodeLabels")
        assertEquals("即將放送", RecommendationParser.mapItem(card)?.currentEpisode)
    }

    @Test fun pendingDatesDoNotChangeForTrailersUnsupportedLinesOrUnreleasedSlots() {
        for (extra in listOf(
            """"providerEpisodeLabels":{"girigiri_chs":["PV","OVA01","00","預告"]}""",
            """"providerEpisodeLabels":{"other":["01"]}""",
            """"providerEpisodeLabels":{"age":["01"]},"providerEpisodeCounts":{"age":0}""",
            """"catalogOnly":true,"episodes":[{"label":"1","id":"slot"}]""",
            """"catalogEpisodeCount":12"""
        )) {
            val json = """{"recommendations":[{"id":"42","title":"A","status":"即將放送",$extra}]}"""
            assertEquals("即將放送", RecommendationParser.parse(json).single().currentEpisode)
        }
    }

    @Test
    fun mapsHomeRecommendationsToCycaniAnimeData() {
        val items = RecommendationParser.parse(
            """
            {
              "ok": true,
              "recommendations": [
                {
                  "id": "42",
                  "title": "推薦動畫",
                  "poster": "/anime/api/image?url=https%3A%2F%2Fimg.example.com%2F42.jpg",
                  "currentEpisode": "更新至第 8 集",
                  "summary": "簡介",
                  "tags": ["奇幻", "冒險"]
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals(1, items.size)
        assertEquals("42", items.single().id)
        assertEquals("推薦動畫", items.single().title)
        assertEquals("https://img.example.com/42.jpg", items.single().imageUrl)
        assertEquals("奇幻、冒險", items.single().tags)
        assertEquals(CycaniSource.SOURCE_ID, items.single().sourceId)
    }

    @Test
    fun parsesWebsiteSearchResultsWithoutAddingRecommendationSections() {
        val page = RecommendationParser.parseSearchPage(
            """
            {
              "ok": true,
              "total": 1,
              "identifiedAnimeId": "12756",
              "items": [
                {
                  "id": "12756",
                  "title": "無職轉生 第三季 ～到了異世界就拿出真本事～",
                  "poster": "/anime/api/image?url=https%3A%2F%2Fimg.example.com%2Fmushoku.jpg",
                  "currentEpisode": "08 · 週日23:05後",
                  "year": "2026"
                }
              ],
              "related": [{"id": "other", "title": "相關作品"}],
              "recommendations": [{"id": "personal", "title": "為你推薦"}]
            }
            """.trimIndent(),
            requestedPage = 1
        )

        assertEquals(1, page.page)
        assertEquals(false, page.hasNextPage)
        assertEquals(listOf("12756"), page.animeList.map { it.id })
        assertEquals(
            "無職轉生 第三季 ～到了異世界就拿出真本事～",
            page.animeList.single().title
        )
    }
    @Test
    fun includesCachedBangumiScoreInInitialHomeCards() {
        val items = RecommendationParser.parse("""{"recommendations":[
          {"id":"42","title":"作品","bangumiRating":7.8},
          {"id":"43","title":"另一作品","bangumiRating":0,"anilistRating":6.4}
        ]}""")
        assertEquals(listOf("7.8", "6.4"), items.map { it.rating })
    }

}
