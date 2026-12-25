package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import java.text.Normalizer
import java.util.Locale

internal data class PlaybackSourceFallback(
    val playlistIndex: Int,
    val sourceName: String,
    val episodeIndex: Int
)

internal object PlaybackSourceFallbackPolicy {
    fun candidates(
        playlists: List<AnimePlayList>,
        currentPlaylistIndex: Int,
        currentEpisode: AnimePlayListEpisode,
        excludedPlaylistIndexes: Set<Int> = emptySet()
    ): List<PlaybackSourceFallback> {
        val currentEnglish = EnglishStream.decode(currentEpisode.episodeId)
        return playlists.mapIndexedNotNull { playlistIndex, playlist ->
            if (playlistIndex == currentPlaylistIndex || playlistIndex in excludedPlaylistIndexes) {
                return@mapIndexedNotNull null
            }
            matchingEpisode(playlist, currentEpisode)?.let { episodeIndex ->
                // Never auto-switch between English Sub and English Dub on playback failure.
                if (currentEnglish != null) {
                    val targetEnglish = playlist.episodeList.getOrNull(episodeIndex)
                        ?.let { EnglishStream.decode(it.episodeId) }
                    if (targetEnglish == null || targetEnglish.dub != currentEnglish.dub) {
                        return@mapIndexedNotNull null
                    }
                }
                PlaybackSourceFallback(playlistIndex, playlist.name, episodeIndex)
            }
        }.sortedBy { candidate ->
            // Provider order can vary between catalogues. Never spend a backup before a primary.
            when (candidate.sourceName) {
                PlaybackLinePreference.BACKUP_A.label -> 1
                PlaybackLinePreference.BACKUP_B.label -> 2
                else -> 0
            }
        }
    }

    fun matchingEpisode(playlist: AnimePlayList, episode: AnimePlayListEpisode): Int? {
        val key = episodeKey(episode.episode)
        if (key.isBlank()) return null
        return playlist.episodeList.indexOfFirst { episodeKey(it.episode) == key }.takeIf { it >= 0 }
    }

    fun episodeKey(label: String): String {
        val normalized = Normalizer.normalize(label, Normalizer.Form.NFKC).trim()
        val number = EPISODE_NUMBER.matchEntire(normalized)?.groupValues?.getOrNull(1)
        return number?.trimStart('0')?.ifEmpty { "0" }
            ?: normalized.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
    }

    private val EPISODE_NUMBER = Regex(
        "^(?:ep(?:isode)?\\s*[:#._-]?\\s*|第\\s*)?0*(\\d+(?:\\.\\d+)?)\\s*(?:集|話|话)?$",
        RegexOption.IGNORE_CASE
    )
}
