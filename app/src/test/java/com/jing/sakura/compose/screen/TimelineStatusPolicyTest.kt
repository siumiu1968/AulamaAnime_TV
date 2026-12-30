package com.jing.sakura.compose.screen

import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimeData
import com.jing.sakura.detail.detailExpectedEpisodeCount
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TimelineStatusPolicyTest {
    @Test
    fun englishAiringTimesRespectClockPreferenceWithoutMovingTheEpisode() {
        assertEquals("Ep 1 · 12:05 AM", englishAiringLabel("Ep 1 · 00:05", false))
        assertEquals("Ep 2 · 12:00 PM", englishAiringLabel("Ep 2 · 12:00", false))
        assertEquals("Ep 3 · 9:30 PM", englishAiringLabel("Ep 3 · 21:30", false))
        assertEquals("Ep 3 · 21:30", englishAiringLabel("Ep 3 · 21:30", true))
        assertEquals("Ep 2 · Fri 5:00 PM", englishAiringLabel("Ep 2 · Fri 17:00", false))
        assertEquals("Mon 12:30 AM", englishAiringLabel("Mon 00:30", false))
        assertEquals("Coming soon · Wed 11:10 PM", englishAiringLabel("Coming soon · Wed 23:10", false))
        assertEquals("Ep 2 · Fri 17:00 HKT", englishAiringLabel("Ep 2 · Fri 17:00 HKT", false))
        assertEquals("Ep 4", englishAiringLabel("Ep 4", false))
        assertEquals("週三25:30後", englishAiringLabel("週三25:30後", false))
    }

    @Test fun localScheduleFormattingNeverChangesTheReleaseCountPassedToDetails() {
        val show = AnimeData("en:21087:30276", "", "Show", "Ep 2 · Fri 17:00", sourceId = "english")
        for (label in listOf("Ep 3 scheduled", "Ep 1")) {
            val displayed = show.copy(scheduledLabel = "$label · Fri 17:00").withLocalAiringLabel(false)
            assertEquals("$label · Fri 5:00 PM", displayed.scheduledLabel)
            assertEquals(2, detailExpectedEpisodeCount(displayed.currentEpisode))
        }
        val pending = show.copy(currentEpisode = "Fri 17:00", scheduledLabel = "Ep 1 scheduled · Fri 17:00")
        assertEquals(0, detailExpectedEpisodeCount(pending.withLocalAiringLabel(true).currentEpisode))
    }

    @Test
    fun refreshesOnDeviceZoneOrLocalDateChangesOnly() {
        val clock = Calendar.getInstance(TimeZone.getTimeZone("Europe/London")).apply {
            clear()
            set(2026, Calendar.DECEMBER, 31, 23, 55)
        }
        val before = scheduleClockKey(clock)
        clock.add(Calendar.MINUTE, 4)
        assertEquals(before, scheduleClockKey(clock))
        clock.timeZone = TimeZone.getTimeZone("America/New_York")
        assertEquals(false, before == scheduleClockKey(clock))
        clock.timeZone = TimeZone.getTimeZone("Europe/London")
        clock.add(Calendar.MINUTE, 1)
        assertEquals(false, before == scheduleClockKey(clock))
    }

    @Test
    fun weekdayTabsAreShortOnlyInEnglish() {
        val week = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
            week.map { weekdayTabLabel(it, TvLanguage.English) })
        assertEquals("星期三", weekdayTabLabel("星期三", TvLanguage.Traditional))
    }

    @Test
    fun marksBlankAndCompletedAliasesAsCompleted() {
        assertEquals("已完結", timelineDisplayStatus(""))
        assertEquals("已完結", timelineDisplayStatus("已收錄 | 全 12 集"))
        assertEquals("已完結", timelineTimeBadge("全集"))
    }

    @Test
    fun keepsCurrentScheduleAndExtractsTime() {
        assertEquals("07 · 週四24:05後", timelineDisplayStatus("07|週四24:05後", "2026", 2026))
        assertEquals("24:05", timelineTimeBadge("07|週四24:05後", "2026", 2026))
    }

    @Test
    fun treatsOldSeasonOngoingMarkerAsCompleted() {
        assertEquals("已完結", timelineDisplayStatus("更新中", "2025", 2026))
    }

    @Test
    fun treatsEpisodeOnlyStatusWithoutScheduleTimeAsCompleted() {
        assertEquals("已完結", timelineDisplayStatus("07", "2026", 2026))
        assertEquals("已完結", timelineTimeBadge("07", "2026", 2026))
    }

    @Test
    fun keepsCurrentSeasonPendingMarker() {
        assertEquals("即將放送", timelineDisplayStatus("即將放送", "2026", 2026))
        assertEquals("待定", timelineTimeBadge("即將放送", "2026", 2026))
    }
}
