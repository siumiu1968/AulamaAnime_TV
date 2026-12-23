package com.jing.sakura.history

import com.jing.sakura.room.VideoHistoryEntity
import java.time.ZonedDateTime
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchCalendarTest {
    private fun stamp(value: String) = ZonedDateTime.parse(value).toInstant().toEpochMilli()

    @Test fun datesFollowLocalMidnightAcrossDaylightSavingAndLeapYears() {
        val days = WatchCalendar(stamp("2024-03-11T00:15:00-04:00"), TimeZone.getTimeZone("America/New_York"))
        assertEquals(20240311, days.today)
        assertEquals(20240310, days.yesterday)
        assertEquals(20240310, days.at(stamp("2024-03-11T03:59:00Z")))
        assertEquals(WatchMonth(202402, 3, 29), days.month(202403, -1))
        assertEquals(202312, days.month(202401, -1).key)
    }

    @Test fun dateFilterKeepsEarlierEpisodesBeforeChoosingLatestRecordPerShow() {
        val first = VideoHistoryEntity("01", "tv", "Series", "7", "01", stamp("2026-12-14T15:59:00Z"))
        val next = first.copy(episodeId = "02", updateTime = first.updateTime + 60_000)
        val latest = next.copy(episodeId = "03", updateTime = next.updateTime + 60_000)
        val days = WatchCalendar(latest.updateTime, TimeZone.getTimeZone("Asia/Hong_Kong"))
        val grouped = days.byDate(listOf(next, first, latest))
        assertEquals(first, grouped.getValue(days.yesterday).latestPerShow()["tv:7"])
        assertEquals(latest, grouped.getValue(days.today).latestPerShow()["tv:7"])
    }

    @Test fun catalogueAndLegacyCardsShareLatestProgressWithoutMergingDifferentShows() {
        val old = VideoHistoryEntity("a", "tv", "Film", "35", "Movie", 100, 40, 100,
            coverUrl = "poster.jpg", episodeCount = 1)
        val newer = old.copy(animeId = "cw:29", episodeId = "b", updateTime = 200, lastPlayTime = 20)
        assertEquals(mapOf("tv:cw:29" to newer), listOf(old, newer).latestPerShow())
        assertEquals(listOf(newer), listOf(old.copy(animeId = "cycani:35"), newer).latestPerShow().values.toList())
        assertEquals(2, listOf(old, newer.copy(coverUrl = "")).latestPerShow().size)
        assertEquals(2, listOf(old, newer.copy(episodeCount = 12)).latestPerShow().size)
        assertEquals(2, listOf(old, newer.copy(sourceId = "other")).latestPerShow().size)
        assertEquals(3, listOf(old, newer, old.copy(animeId = "36")).latestPerShow().size)
    }
}
