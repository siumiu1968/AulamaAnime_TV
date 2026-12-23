package com.jing.sakura.history

import com.jing.sakura.home.animeIdentity
import com.jing.sakura.room.VideoHistoryEntity
import java.util.Calendar
import java.util.TimeZone

// Local civil dates, without midnight + 24h arithmetic across DST changes.
internal class WatchCalendar(now: Long, zone: TimeZone = TimeZone.getDefault()) {
    private val calendar = Calendar.getInstance(zone)
    private fun day() = calendar.get(Calendar.YEAR) * 10000 +
        (calendar.get(Calendar.MONTH) + 1) * 100 + calendar.get(Calendar.DAY_OF_MONTH)
    fun at(time: Long): Int {
        if (time <= 1L) return 0
        calendar.timeInMillis = time
        return day()
    }
    val today = at(now)
    val yesterday = run { calendar.add(Calendar.DAY_OF_MONTH, -1); day() }

    fun month(base: Int, offset: Int = 0): WatchMonth {
        calendar.clear()
        calendar.set(base / 100, base % 100 - 1, 1, 12, 0)
        calendar.add(Calendar.MONTH, offset)
        return WatchMonth(day() / 100, (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7,
            calendar.getActualMaximum(Calendar.DAY_OF_MONTH))
    }

    fun byDate(entries: List<VideoHistoryEntity>): Map<Int, List<VideoHistoryEntity>> =
        entries.sortedByDescending { it.updateTime }.groupBy { at(it.updateTime) }
}

internal data class WatchMonth(val key: Int, val offset: Int, val days: Int)

// Match one unambiguous catalogue/legacy pair only. Preserve the winner's real key
// so that its episode and timestamp still select the correct resume record.
internal fun List<VideoHistoryEntity>.latestPerShow(): Map<String, VideoHistoryEntity> {
    val latest = sortedByDescending { it.updateTime }.distinctBy { it.sourceId to animeIdentity(it.animeId) }
    val aliases = latest.filter { it.animeName.isNotBlank() && it.coverUrl.isNotBlank() }
        .groupBy { Triple(it.sourceId, it.animeName.trim(), it.coverUrl) }
        .values.mapNotNullTo(hashSetOf()) { matches ->
            if (matches.size != 2) return@mapNotNullTo null
            val (first, second) = matches
            val ids = matches.map { animeIdentity(it.animeId) }
            if (ids.none { it.toLongOrNull() != null } ||
                ids.none { it.startsWith("cw:") && it.drop(3).toLongOrNull() != null }) return@mapNotNullTo null
            if (first.episodeCount > 0 && second.episodeCount > 0 && first.episodeCount != second.episodeCount)
                return@mapNotNullTo null
            second
        }
    return latest.filterNot { it in aliases }.associateBy { it.sourceId + ":" + it.animeId }
}
