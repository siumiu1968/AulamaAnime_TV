package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode

/** Stored independently of the order in which a title's providers happen to arrive. */
internal enum class PlaybackLinePreference(val key: String, val label: String) {
    AUTO("auto", "自動"),
    CYC("cycani", "cyc線路"),
    GG_TRADITIONAL("girigiri_cht", "gg線路（繁中）"),
    GG_SIMPLIFIED("girigiri_chs", "gg線路（簡中）"),
    XF("xifan", "xf線路"),
    BACKUP_A("sakura", "後備 A"),
    BACKUP_B("age", "後備 B");

    val shortLabel get() = when (this) {
        GG_TRADITIONAL -> "gg 繁中"
        GG_SIMPLIFIED -> "gg 簡中"
        else -> label
    }

    /** For a resume, a matching episode is required. Never transfer a position by list index. */
    fun pick(lines: List<AnimePlayList>, episode: AnimePlayListEpisode? = null): PlaybackSourceFallback? {
        if (this == AUTO) return null
        val preferred = lines.indexOfFirst {
            it.episodeList.isNotEmpty() && (it.name == label || (this == CYC && it.name.startsWith("cyc線路（")))
        }
        if (preferred < 0) return null
        val line = lines[preferred]
        val index = if (episode == null) 0 else PlaybackSourceFallbackPolicy.matchingEpisode(line, episode) ?: return null
        return PlaybackSourceFallback(preferred, line.name, index)
    }

    companion object {
        fun fromKey(key: String?): PlaybackLinePreference = entries.firstOrNull { it.key == key } ?: AUTO
    }
}
