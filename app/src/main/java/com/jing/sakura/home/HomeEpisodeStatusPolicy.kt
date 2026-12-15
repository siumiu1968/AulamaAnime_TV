package com.jing.sakura.home

import com.jing.sakura.data.AnimeData

internal fun withCurrentScheduleStatus(items: List<AnimeData>, schedule: List<AnimeData>): List<AnimeData> {
    val latest = schedule.associateBy { it.sourceId to it.id.removePrefix("cycani:") }
    return items.map { item ->
        val match = latest[item.sourceId to item.id.removePrefix("cycani:")] ?: return@map item
        item.copy(
            currentEpisode = match.currentEpisode.ifBlank { item.currentEpisode },
            rating = item.rating.ifBlank { match.rating }
        )
    }
}
