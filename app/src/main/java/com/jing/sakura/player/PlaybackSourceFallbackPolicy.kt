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
    fun choices(
        playlists: List<AnimePlayList>,
        currentPlaylistIndex: Int,
        currentEpisodeIndex: Int
    ): List<PlaybackSourceFallback> {
        val playlist = playlists.getOrNull(currentPlaylistIndex) ?: return emptyList()
        val episode = playlist.episodeList.getOrNull(currentEpisodeIndex) ?: return emptyList()
        val active = PlaybackSourceFallback(currentPlaylistIndex, playlist.name, currentEpisodeIndex)
        return (candidates(playlists, currentPlaylistIndex, episode) + active)
            .sortedBy { it.playlistIndex }
            .map { it.copy(sourceName = it.sourceName.ifBlank { "線路 ${it.playlistIndex + 1}" }) }
    }

    fun candidates(
        playlists: List<AnimePlayList>,
        currentPlaylistIndex: Int,
        currentEpisode: AnimePlayListEpisode,
        excludedPlaylistIndexes: Set<Int> = emptySet()
    ): List<PlaybackSourceFallback> {
        val episodeKey = episodeKey(currentEpisode.episode)
        if (episodeKey.isBlank()) return emptyList()
        return playlists.mapIndexedNotNull { playlistIndex, playlist ->
            if (playlistIndex == currentPlaylistIndex || playlistIndex in excludedPlaylistIndexes) {
                return@mapIndexedNotNull null
            }
            val episodeIndex = playlist.episodeList.indexOfFirst {
                episodeKey(it.episode) == episodeKey
            }
            episodeIndex.takeIf { it >= 0 }?.let {
                PlaybackSourceFallback(playlistIndex, playlist.name, it)
            }
        }
    }

    private fun episodeKey(label: String): String {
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
