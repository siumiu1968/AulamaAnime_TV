package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.repo.EnglishSource

/** Stored independently of the order in which a title's providers happen to arrive. */
internal enum class PlaybackLinePreference(val key: String, val label: String, val subtitleServer: Int? = null) {
    AUTO("auto", "自動"),
    CYC("cycani", "cyc線路"),
    GG_TRADITIONAL("girigiri_cht", "gg線路（繁中）"),
    GG_SIMPLIFIED("girigiri_chs", "gg線路（簡中）"),
    XF("xifan", "xf線路"),
    BACKUP_A("sakura", "後備 A"),
    BACKUP_B("age", "後備 B"),
    ENGLISH_SUB("en1", "English Sub", 1),
    ENGLISH_BACKUP("en2", "Backup", 2);

    val shortLabel get() = when (this) {
        GG_TRADITIONAL -> "gg 繁中"
        GG_SIMPLIFIED -> "gg 簡中"
        else -> label
    }

    fun matches(name: String) = this != AUTO && (name == label || this == CYC && name.startsWith("cyc線路（"))

    // Rank only same-episode candidates. Compare released regular numbers, never list length
    // (a provider may also include PVs, OVAs, recaps or episode zero).
    fun <T> order(candidates: List<T>, lines: List<AnimePlayList>, index: (T) -> Int): List<T> {
        if (this == AUTO || subtitleServer != null || candidates.size < 2) return candidates
        fun latest(provider: PlaybackLinePreference) = candidates.asSequence().map { lines[index(it)] }
            .filter { provider.matches(it.name) }.flatMap { it.episodeList.asSequence() }
            .filter { it.episodeId.isNotBlank() }
            .mapNotNull { PlaybackSourceFallbackPolicy.episodeKey(it.episode).toIntOrNull()?.takeIf { n -> n in 1..9999 } }
            .maxOrNull() ?: 0
        val preferCyc = this == GG_TRADITIONAL && latest(CYC) > latest(GG_SIMPLIFIED)
        return candidates.sortedBy {
            val name = lines[index(it)].name
            when {
                matches(name) -> 0
                this == GG_TRADITIONAL && GG_SIMPLIFIED.matches(name) -> if (preferCyc) 2 else 1
                this == GG_TRADITIONAL && CYC.matches(name) -> if (preferCyc) 1 else 2
                else -> 3
            }
        }
    }

    /** For a resume, a matching episode is required. Never transfer a position by list index. */
    fun pick(
        lines: List<AnimePlayList>, episode: AnimePlayListEpisode? = null, animeId: String? = null
    ): PlaybackSourceFallback? {
        if (this == AUTO) return null
        if (subtitleServer != null) {
            // Fresh playback starts at the chosen server's first release, including episode zero.
            // A resume must instead match the same cut, even when it lives in a separate playlist.
            val wanted = if (episode == null) {
                val (ani, mal) = EnglishSource.pair(animeId ?: return null) ?: return null
                EnglishEpisode(ani, mal, 1, server = subtitleServer)
            } else EnglishStream.decode(episode.episodeId)?.subtitleOn(subtitleServer)
            if (wanted == null || (animeId != null && wanted.showId != animeId)) return null
            val id = wanted.id
            var match: PlaybackSourceFallback? = null
            for ((lineIndex, line) in lines.withIndex()) {
                for ((index, candidate) in line.episodeList.withIndex()) {
                    if (candidate.episodeId != id) continue
                    if (match != null) return null
                    match = PlaybackSourceFallback(lineIndex, line.name, index)
                }
            }
            return match
        }
        val preferred = lines.indexOfFirst {
            it.episodeList.isNotEmpty() && matches(it.name)
        }
        if (preferred < 0) return null
        val line = lines[preferred]
        val index = if (episode == null) 0 else PlaybackSourceFallbackPolicy.matchingEpisode(line, episode) ?: return null
        return PlaybackSourceFallback(preferred, line.name, index)
    }

    companion object {
        val chineseChoices = entries.filter { it.subtitleServer == null }
        val englishChoices = listOf(AUTO, ENGLISH_SUB, ENGLISH_BACKUP)

        fun fromKey(key: String?, english: Boolean = false): PlaybackLinePreference =
            (if (english) englishChoices else chineseChoices).firstOrNull { it.key == key } ?: AUTO
    }
}
