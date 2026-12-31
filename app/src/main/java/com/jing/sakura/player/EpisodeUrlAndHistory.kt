package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayListEpisode

data class EpisodeUrlAndHistory(
    val videoUrl: String,
    val videoDuration: Long,
    val lastPlayPosition: Long,
    val headers: Map<String, String> = emptyMap(),
    val episode: AnimePlayListEpisode,
    val previewHandoffId: String? = null,
    val sourceSwitchPlaying: Boolean? = null,
    val danmakuTrack: String? = null,
    val fallbackUrls: List<String> = emptyList(),
    val englishCaptions: String? = null,
    val englishSegments: com.jing.sakura.auth.PlaybackSegments? = null,
    val subtitleTracks: List<ExternalSubtitleTrack> = emptyList(),
    val resumeMac: Boolean = false
)
