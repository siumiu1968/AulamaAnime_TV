package com.jing.sakura.detail

import com.jing.sakura.auth.SeriesCompletion
import org.junit.Assert.*
import org.junit.Test

class DetailSeriesStatusTest {
    @Test fun onlyAiringStatusCanCompleteTheShow() {
        assertNull(SeriesCompletion(expectedEpisodes = 12).detailFinished())
        for (label in listOf("12", "12 eps", "Episode 12", "未完結", "Not completed", "更新至12集", "RELEASING")) {
            assertEquals(label, false, SeriesCompletion(label, expectedEpisodes = 12).detailFinished())
        }
        for (label in listOf("已完結", "已完结", "全集", "已收錄", "Completed", "FINISHED")) {
            assertEquals(label, true, SeriesCompletion(label).detailFinished())
        }
        assertEquals(true, SeriesCompletion("Episode 12", finished = true).detailFinished())
    }

    @Test fun metadataUsesNewStatusBeforeLongCreditsAndDiscardsStaleCardState() {
        val facts = listOf("年份：2026", "類型：劇情", "狀態：連載中", "導演：A")
        assertEquals("已完結   ·   年份：2026   ·   類型：劇情   ·   導演：A",
            detailMetadata(facts, "12", true))
        assertEquals("年份：2026", detailMetadata(listOf("年份：2026", "狀態：已完結"), "Completed", false))
        assertEquals("已完結   ·   年份：2026", detailMetadata(listOf("年份：2026"), "Completed", null))
        assertEquals("Ep 12", detailMetadata(emptyList(), "Ep 12", false))
        assertEquals("", detailMetadata(emptyList(), "已完結", false))
    }
}
