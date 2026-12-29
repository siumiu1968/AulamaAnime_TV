package com.jing.sakura.compose.common

// Keep server labels intact for episode matching, saved preferences and history.
private val episodeLabel = Regex("""(?:更新至\s*)?第\s*(\d+(?:\.\d+)?)\s*[集話话]""")
private val totalLabel = Regex("""全\s*(\d+)\s*[集話话]""")
private val failedRequest = Regex("""(.+失敗)（(\d{3})）""")
private val watchDateLabel = Regex("""(\d{4})年(\d{1,2})月(?:(\d{1,2})日)?""")
private val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val airTime = Regex("""(?:星期|周|週)([一二三四五六日天])\s*(\d{1,2}:\d{2})?(?:後|后)?""")
private val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun", "Sun")
private val englishLabels = mapOf(
    "日本" to "Japan", "中國" to "China", "中国" to "China", "美國" to "US", "美国" to "US",
    "韓國" to "Korea", "韩国" to "Korea", "其他" to "Other", "原創" to "Original", "原创" to "Original",
    "漫畫改" to "Manga", "漫画改" to "Manga", "小說改" to "Novel", "小说改" to "Novel",
    "遊戲改" to "Game", "游戏改" to "Game", "輕小說改" to "Light novel", "轻小说改" to "Light novel",
    "異世界" to "Isekai", "异世界" to "Isekai", "特攝" to "Tokusatsu", "特摄" to "Tokusatsu",
    "熱血" to "Shonen", "热血" to "Shonen", "穿越" to "Time travel", "奇幻" to "Fantasy",
    "戰鬥" to "Action", "战斗" to "Action", "搞笑" to "Comedy", "日常" to "Slice of life",
    "科幻" to "Sci-fi", "治癒" to "Feel-good", "治愈" to "Feel-good", "校園" to "School", "校园" to "School",
    "泡麵" to "Shorts", "泡面" to "Shorts", "戀愛" to "Romance", "恋爱" to "Romance",
    "後宮" to "Harem", "后宫" to "Harem", "懸疑" to "Mystery", "悬疑" to "Mystery",
    "冒險" to "Adventure", "冒险" to "Adventure", "音樂" to "Music", "音乐" to "Music",
    "運動" to "Sports", "运动" to "Sports", "競技" to "Competition", "竞技" to "Competition",
    "推理" to "Detective", "魔法" to "Magic", "偶像" to "Idols", "恐怖" to "Horror",
    "機戰" to "Mecha", "机战" to "Mecha", "百合" to "Yuri", "劇情" to "Drama", "剧情" to "Drama",
    "即將放送" to "Coming soon", "即将放送" to "Coming soon", "待定" to "TBA", "尚未播出" to "Upcoming",
    "彈幕" to "Chat", "選擇集數" to "Episodes", "切換線路" to "Switch source", "繼續播放" to "Resume",
    "集數" to "Episodes", "線路" to "Source", "畫質" to "Quality", "省電" to "Eco", "Mac 已連接" to "Mac ready",
    "暫時未能載入" to "Unable to load", "暫時無法預覽" to "Preview unavailable",
    "分類資源不代表全部資源" to "Partial catalog", "分类资源不代表全部资源" to "Partial catalog",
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
    "彈幕暫時無法載入" to "Comments unavailable", "本集暫無彈幕" to "No timed comments for this episode",
    "重試" to "Retry", "特別篇" to "Special", "特别篇" to "Special",
    "目前已是最新版本" to "You're on the latest version.",
    "檢查更新失敗，請稍後再試" to "Could not check for updates. Try again later.",
    "網絡連線失敗，請稍後再試" to "Couldn't connect. Check your internet connection and try again.",
    "登入代碼格式不正確" to "Couldn't read the sign-in code. Try again.",
    "登入回應格式不正確" to "Couldn't confirm sign-in. Try again.",
    "Aulama 帳戶" to "Aulama account",
    "請求失敗" to "Request failed",
    "播放地址請求失敗" to "Couldn't load the video",
    "同步請求失敗" to "Couldn't sync your library",
    "搜尋紀錄同步失敗" to "Couldn't sync recent searches",
    "時間表請求失敗" to "Couldn't load the schedule",
    "劇場版目錄請求失敗" to "Couldn't load movies",
    "目前網絡區域未能使用時間表" to "The schedule is unavailable in your region.",
    "此線路暫時無法播放，請切換其他線路" to "This source is unavailable. Try another source.",
    "此線路暫時未能提供本集" to "This episode is unavailable on this source.",
    "未能同步片庫" to "Could not sync library",
    "收藏更新失敗，請稍後再試" to "Could not update favorites. Try again later.",
    "未能將收藏儲存到此裝置，請稍後再試" to "Could not save favorite on this TV. Try again later.",
    "未能讀取收藏狀態，請稍後再試" to "Could not load favorites. Try again later.",
    "未能讀取收藏，請稍後再試" to "Could not load favorites. Try again later.",
    "未有可播放集數" to "No episodes available",
    "未有可預覽集數" to "No preview available",
    "預覽影片尚未準備好" to "Preview unavailable",
    "預覽影片載入失敗" to "Preview unavailable",
    "預覽載入失敗" to "Preview unavailable",
    "暫時未能載入發現頁內容" to "Unable to load Discover",
    "播放器載入失敗" to "Could not load video",
    "播放器開啟失敗" to "Could not open player",
    "设备不支持语音识别" to "Voice search is unavailable on this TV."
)

// The bundled CJK rounded font renders typographic curly quotes as full-width East Asian glyphs.
private fun normalizeEnglishPunctuation(value: String): String = value
    .replace('\u2019', '\'')
    .replace('\u2018', '\'')
    .replace('\u201c', '"')
    .replace('\u201d', '"')

internal fun englishLabel(text: String): String {
    englishLabels[text]?.let { return it }
    if (text.none { it in '\u3400'..'\u9fff' }) return normalizeEnglishPunctuation(text)
    if (text.endsWith('）')) failedRequest.matchEntire(text)?.let {
        val (error, code) = it.destructured
        englishLabels[error]?.let { label -> return "$label ($code)" }
    }
    airTime.matchEntire(text)?.let {
        val day = days["一二三四五六日天".indexOf(it.groupValues[1])]
        return day + it.groupValues[2].let { time -> if (time.isEmpty()) "" else " $time" }
    }
    watchDateLabel.matchEntire(text)?.let {
        val (year, month, day) = it.destructured
        val name = monthNames.getOrNull(month.toInt() - 1) ?: return text
        return if (day.isBlank()) "$name $year" else "$name $day, $year"
    }
    if (text.endsWith("年") && text.dropLast(1).toIntOrNull() != null) return text.dropLast(1)
    if (text.endsWith("月")) text.dropLast(1).toIntOrNull()?.let { return monthNames.getOrNull(it - 1) ?: text }
    if ('·' in text) return text.split('·').joinToString(" · ") { englishLabel(it.trim()) }
    if ('、' in text) return text.split('、').joinToString(", ") { englishLabel(it.trim()) }
    if ("    " in text) return text.split("    ").joinToString("    ") { englishLabel(it.trim()) }
    episodeLabel.matchEntire(text)?.let { return "Ep " + it.groupValues[1] }
    totalLabel.matchEntire(text)?.let {
        val count = it.groupValues[1]
        return if (count == "1") "1 episode" else "$count episodes"
    }
    return normalizeEnglishPunctuation(text)
}
