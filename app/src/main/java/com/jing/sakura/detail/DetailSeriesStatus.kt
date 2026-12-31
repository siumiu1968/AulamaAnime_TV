package com.jing.sakura.detail

import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.player.SeasonFinalePolicy

private val upcomingStatuses = setOf("即將放送", "即将放送", "尚未播出", "待播", "即將上線", "即将上线",
    "即將開播", "即将开播", "coming soon", "upcoming", "not_yet_released")

internal fun isUpcomingStatus(status: String) = status.trim().lowercase() in upcomingStatuses

/** Use the catalogue flag or an explicit status. Episode totals and watch progress are unrelated. */
internal fun SeriesCompletion.detailFinished(): Boolean? = when {
    finished -> true
    sourceStatus.isBlank() -> null
    sourceStatus == "已收錄" || sourceStatus == "已收录" -> true
    else -> SeasonFinalePolicy.seriesHasFinished(this)
}

internal fun detailMetadata(infoList: List<String>, cardStatus: String, seriesFinished: Boolean?): String {
    val facts = infoList.map(String::trim).filter(String::isNotBlank)
    val cardFinished = SeriesCompletion(cardStatus).detailFinished() == true
    val status = facts.firstOrNull { it.startsWith("狀態：") || it.startsWith("状态：") }
    val oldFinished = status?.let { SeriesCompletion(it.substringAfter('：')).detailFinished() }
    val finished = seriesFinished ?: oldFinished ?: cardFinished
    return buildList {
        // A long cast or genre list can otherwise push the label past the last visible row.
        if (finished) add("已完結")
        addAll(facts.filterNot { it == status && (finished || oldFinished == true) })
        if (isEmpty() && !cardFinished) add(cardStatus)
    }.distinct().joinToString("   ·   ")
}
