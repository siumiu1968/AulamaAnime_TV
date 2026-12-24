package com.jing.sakura.compose.common

// Keep server labels intact for episode matching, saved preferences and history.
private val episodeLabel = Regex("""(?:更新至\s*)?第\s*(\d+(?:\.\d+)?)\s*[集話话]""")
private val totalLabel = Regex("""全\s*(\d+)\s*[集話话]""")
private val watchDateLabel = Regex("""(\d{4})年(\d{1,2})月(?:(\d{1,2})日)?""")
private val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val englishLabels = mapOf(
    "已完結" to "Completed", "已完结" to "Completed", "連載中" to "Airing", "更新中" to "Airing",
    "今日更新" to "Today", "最新更新" to "Latest updates", "最近更新" to "Recently updated",
    "為你推薦" to "For you", "為你推介" to "For you", "熱門推薦" to "Popular",
    "繼續觀看" to "Continue watching", "我的收藏" to "My favorites",
    "劇場版" to "Movies", "TV番組" to "TV series", "劇場番組" to "Movies",
    "週一" to "Mon", "週二" to "Tue", "週三" to "Wed", "週四" to "Thu",
    "週五" to "Fri", "週六" to "Sat", "週日" to "Sun",
    "觀看紀錄" to "Watch history", "最近觀看" to "Recently watched", "一個月前" to "Over a month ago",
    "已看完" to "Finished", "全部收藏" to "All favorites", "未有觀看紀錄" to "Unwatched",
    "TV 番組" to "TV series", "更新時間表" to "Schedule",
    "全部" to "All", "年份" to "Year", "類型" to "Genre", "頻道" to "Channel", "字母" to "Initial",
    "自動" to "Auto", "cyc線路" to "CYC", "gg線路（繁中）" to "GG (Traditional)",
    "gg線路（簡中）" to "GG (Simplified)", "gg 繁中" to "GG Traditional", "gg 簡中" to "GG Simplified",
    "xf線路" to "XF", "後備 A" to "Backup A", "後備 B" to "Backup B",
    "播放速度" to "Speed", "已自動恢復 Mac 運算" to "Mac assistance resumed",
    "Mac 已轉為其他電視運算，繼續播放原片" to "Mac is busy. Playing original video.",
    "MacBook 協作中斷，已切回原片" to "Mac disconnected. Playing original video.",
    "彈幕暫時無法載入" to "Comments unavailable", "本集暫無彈幕" to "No comments yet"
)

internal fun englishLabel(text: String): String {
    englishLabels[text]?.let { return it }
    if (text.none { it in '\u3400'..'\u9fff' }) return text
    watchDateLabel.matchEntire(text)?.let {
        val (year, month, day) = it.destructured
        val name = monthNames.getOrNull(month.toInt() - 1) ?: return text
        return if (day.isBlank()) "$name $year" else "$name $day, $year"
    }
    if (text.endsWith("年") && text.dropLast(1).toIntOrNull() != null) return text.dropLast(1)
    if (text.endsWith("月")) text.dropLast(1).toIntOrNull()?.let { return monthNames.getOrNull(it - 1) ?: text }
    if (" · " in text) return text.split(" · ").joinToString(" · ", transform = ::englishLabel)
    episodeLabel.matchEntire(text)?.let { return "Ep " + it.groupValues[1] }
    totalLabel.matchEntire(text)?.let { return it.groupValues[1] + " episodes" }
    return text
}
