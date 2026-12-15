package com.jing.sakura.home
import com.jing.sakura.data.AnimeData
import org.junit.Assert.assertEquals
import org.junit.Test
class HomeEpisodeStatusPolicyTest {
    private fun anime(id: String, status: String, source: String = "cycani") = AnimeData(id=id,url="",title=id,currentEpisode=status,imageUrl="",sourceId=source)
    @Test fun scheduleCorrectsStaleHomeStatusWithoutReorderingCards() {
        val result = withCurrentScheduleStatus(listOf(anime("a","第6集"),anime("b","已完結")),listOf(anime("a","11 · 週日24:00後")))
        assertEquals(listOf("a","b"),result.map { it.id })
        assertEquals("11 · 週日24:00後",result[0].currentEpisode)
        assertEquals("已完結",result[1].currentEpisode)
    }
    @Test fun blankStatusesAndDifferentProvidersDoNotOverwrite() {
        val items=listOf(anime("a","第6集"),anime("b","第4集"))
        assertEquals(items,withCurrentScheduleStatus(items,listOf(anime("a",""),anime("b","第11集","other"))))
    }
    @Test fun scheduleOnlySuppliesMissingRatings() {
        val item = anime("cycani:a","更新中")
        val schedule = listOf(anime("a","").copy(rating = "7.1"))
        val result = withCurrentScheduleStatus(listOf(item, item.copy(rating = "8.3")), schedule)
        assertEquals(listOf("7.1", "8.3"), result.map { it.rating })
        assertEquals("更新中", result.first().currentEpisode)
    }

    @Test fun cardsShowActualScheduleOrCompletionAndDoNotInventOne() {
        for ((raw, label) in mapOf("10|週二23:35後" to "週二23:35後", "11 · 週三24:00後" to "週三24:00後",
            "已完结" to "已完結", "全12集｜已完結" to "已完結", "" to "", "06" to "第06集", "更新中" to "更新中")) {
            assertEquals(label, com.jing.sakura.compose.screen.posterStatus(raw))
        }
    }
}
