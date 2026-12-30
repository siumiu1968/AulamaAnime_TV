package com.jing.sakura.history

import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.home.HeroPreviewHistory
import com.jing.sakura.player.PlaybackCompletionPolicy
import com.jing.sakura.room.VideoHistoryEntity

private val TvHistoryItem.recordId get() = episodeId.ifBlank { "cloud:$episodeIndex" }

// A date selected in the calendar can refer to an older watch of the same episode.
internal fun List<TvHistoryItem>.matchingRecord(entry: VideoHistoryEntity) = firstOrNull {
    it.animeId.ifBlank { it.anime.id } == entry.animeId && it.playbackSourceId == entry.sourceId &&
        it.recordId == entry.episodeId && it.updatedAtEpochMs.coerceAtLeast(1L) == entry.updateTime
}

internal fun TvHistoryItem.toVideoHistoryEntity(): VideoHistoryEntity = VideoHistoryEntity(
    animeId = animeId.ifBlank { anime.id },
    animeName = anime.title,
    episodeId = recordId,
    lastEpisodeName = episodeLabel.ifBlank { "第${episodeIndex + 1}集" },
    updateTime = updatedAtEpochMs.coerceAtLeast(1L),
    lastPlayTime = PlaybackCompletionPolicy.mappedCloudPosition(
        currentTimeSeconds.toPositionMs(), durationSeconds.toPositionMs(), completed
    ),
    videoDuration = durationSeconds.toPositionMs(),
    coverUrl = anime.imageUrl,
    sourceId = playbackSourceId,
    episodeIndex = episodeIndex,
    episodeCount = episodeCount
)

internal fun TvHistoryItem.toPreviewHistory(minimumTime: Long = 1L): HeroPreviewHistory {
    val position = currentTimeSeconds.toPositionMs()
    return HeroPreviewHistory(
        animeId = animeId.ifBlank { anime.id },
        sourceId = playbackSourceId,
        episodeId = episodeId,
        episodeLabel = episodeLabel,
        episodeIndex = episodeIndex,
        positionMs = position,
        updatedAtMs = updatedAtEpochMs.coerceAtLeast(minimumTime),
        completed = completed || PlaybackCompletionPolicy.isComplete(position, durationSeconds.toPositionMs()),
        route = route,
        pairedNext = pairedNext,
        guardedNext = guardedNext,
        playbackProvider = playbackProvider
    )
}

private fun Double.toPositionMs(): Long =
    takeIf { it.isFinite() && it > 0.0 }
        ?.times(1_000.0)
        ?.coerceAtMost(Long.MAX_VALUE.toDouble())
        ?.toLong()
        ?: 0L
