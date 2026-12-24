package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.data.EnglishEntry

// The embed takes a season-specific ID and a regular episode number. Never infer either
// from a translated title, a playlist position, a movie or a special.
internal class EnglishStream private constructor(
    private val path: String,
    val line: AnimePlayList
) {
    fun url(episode: AnimePlayListEpisode): String? {
        if (episode !in line.episodeList) return null
        val number = episodeNumber(episode.episode) ?: return null
        return "https://megaplay.buzz/stream/$path/$number/sub"
    }

    companion object {
        private val regular = Regex("""(?:第\s*([0-9]{1,4})\s*[集話话]|(?:ep(?:isode)?\.?\s*)?([0-9]{1,4}))""", RegexOption.IGNORE_CASE)
        private fun episodeNumber(label: String): Int? = regular.matchEntire(label.trim())?.let {
            it.groupValues[1].ifEmpty { it.groupValues[2] }.toIntOrNull()?.takeIf { n -> n > 0 }
        }

        fun match(entry: EnglishEntry?, lists: List<AnimePlayList>): EnglishStream? {
            entry ?: return null
            val path = entry.malId?.takeIf { it > 0 }?.let { "mal/$it" }
                ?: entry.aniId?.takeIf { it > 0 }?.let { "ani/$it" } ?: return null
            for (list in lists) {
                val numbered = list.episodeList.mapNotNull { ep -> episodeNumber(ep.episode)?.let { it to ep } }
                if (numbered.isEmpty() || numbered.size > (entry.episodes ?: Int.MAX_VALUE)) continue
                if (numbered.map { it.first }.sorted() != (1..numbered.size).toList()) continue
                val episodes = numbered.sortedBy { it.first }.map { it.second }
                return EnglishStream(path, AnimePlayList("English subs · Beta", episodes))
            }
            return null
        }
    }
}
