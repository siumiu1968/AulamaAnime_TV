package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import java.io.Serializable

data class NavigateToPlayerArg(
    val animeName: String,
    val animeId: String,
    val coverUrl: String,
    val playIndex: Int,
    val playlist: List<AnimePlayListEpisode>,
    val sourceId: String,
    val resumePositionMs: Long = NO_REMOTE_RESUME_POSITION,
    val playlists: List<AnimePlayList> = emptyList(),
    val playlistIndex: Int = 0,
    val previewHandoffId: String? = null,
    val detailWarm: Boolean = false,
    val castSender: String? = null,
    // The server whose timeline supplied the raw resume position, before fallback.
    val resumeSourceEpisodeId: String? = null,
    // A verified cross-edition checkpoint belongs to this exact episode on this line.
    val pinResumeLine: Boolean = false
) : Serializable {
    internal fun allowsLineTransfer(fromLine: Int, fromIndex: Int, to: PlaybackSourceFallback): Boolean =
        !pinResumeLine || (fromLine != playlistIndex || fromIndex != playIndex) &&
            (to.playlistIndex != playlistIndex || to.episodeIndex != playIndex)

    companion object {
        const val NO_REMOTE_RESUME_POSITION = -1L
    }
}
