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
        return playlists.mapIndexedNotNull { playlistIndex, playlist ->
            if (playlistIndex == currentPlaylistIndex || playlistIndex in excludedPlaylistIndexes) {
                return@mapIndexedNotNull null
            }
            matchingEpisode(playlist, currentEpisode)?.let { episodeIndex ->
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

    // English history from older previews can still identify a Dub stream. Match the
    // same show and episode on a subtitled server, never by a stale row index or label.
    fun subtitleSelection(
        playlists: List<AnimePlayList>, saved: EnglishEpisode, selectedLine: Int? = null
    ): PlaybackSourceFallback? {
        val preferredId = saved.copy(dub = false).id
        var alternative: PlaybackSourceFallback? = null
        for ((line, playlist) in playlists.withIndex()) {
            if (selectedLine != null && line != selectedLine) continue
            val index = subtitleIndex(playlist, saved) ?: continue
            val match = PlaybackSourceFallback(line, playlist.name, index)
            if (playlist.episodeList[index].episodeId == preferredId) return match
            alternative = match
        }
        return alternative
    }

    private fun subtitleIndex(playlist: AnimePlayList, episode: EnglishEpisode): Int? {
        val primary = episode.copy(dub = false, server = 1).id
        val backup = episode.copy(dub = false, server = 2).id
        return playlist.episodeList.indices.asSequence().filter {
            val id = playlist.episodeList[it].episodeId
            id == primary || id == backup
        }.singleOrNull()
    }

    fun matchingEpisode(playlist: AnimePlayList, episode: AnimePlayListEpisode): Int? {
        EnglishStream.decode(episode.episodeId)?.let { return subtitleIndex(playlist, it) }
        if (playlist.episodeList.any { EnglishStream.decode(it.episodeId) != null }) return null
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
