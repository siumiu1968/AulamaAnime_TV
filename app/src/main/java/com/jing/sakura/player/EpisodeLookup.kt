package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.data.Resource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.VideoHistoryDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Reading the resume point doesn't depend on the network. Never write history while preloading. */
internal suspend fun WebPageRepository.resolveEpisode(
    dao: VideoHistoryDao, owner: String, sourceId: String, animeId: String, episode: AnimePlayListEpisode
): Resource<EpisodeUrlAndHistory> = withContext(Dispatchers.IO) {
    val history = async { dao.queryHistoryByEpisodeId(accountKey = owner, animeId = animeId, episodeId = episode.episodeId, sourceId = sourceId) }
    when (val result = fetchVideoUrl(episode.episodeId, sourceId, animeId)) {
        is Resource.Error -> result
        is Resource.Loading -> result
        is Resource.Success -> {
            val resume = history.await()
            Resource.Success(EpisodeUrlAndHistory(
                videoUrl = result.data.url,
                videoDuration = resume?.videoDuration ?: 0L,
                lastPlayPosition = resume?.lastPlayTime ?: 0L,
                headers = result.data.headers,
                danmakuTrack = result.data.danmakuTrack,
                fallbackUrls = result.data.fallbackUrls,
                englishCaptions = result.data.englishCaptions,
                englishSegments = result.data.englishSegments,
                subtitleTracks = result.data.subtitleTracks,
                episode = episode
            ))
        }
    }
}

internal val EpisodeUrlAndHistory.startMs: Long get() =
    if (sourceSwitchPlaying != null) lastPlayPosition
    else PlaybackCompletionPolicy.resumePosition(lastPlayPosition, videoDuration)
