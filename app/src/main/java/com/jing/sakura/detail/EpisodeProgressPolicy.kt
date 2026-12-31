package com.jing.sakura.detail

import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.auth.favoriteEpisodeNumber
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.room.VideoHistoryEntity

/** An episode this close to its end reads as watched, like the web's full episode battery. */
internal const val EPISODE_WATCHED_RATIO = 0.9f

// English feature films have a single playback slot with no number in the label.
internal fun detailProgressNumber(sourceId: String, label: String): Int =
    if (sourceId == EnglishSource.ID && label == "Movie") 1 else favoriteEpisodeNumber(label)

/**
 * Watched fraction for each episode number, merged from this TV's per-episode history and the
 * account's cloud history. Keyed by episode number so every playback line shares the progress.
 */
internal fun buildEpisodeProgress(
    localHistory: List<VideoHistoryEntity>,
    remoteHistory: TvHistoryItem?
): Map<Int, Float> {
    val progress = HashMap<Int, Float>()
    val viewedAt = HashMap<Int, Long>()
    fun record(episodeNumber: Int, ratio: Float, time: Long = 0L) {
        if (episodeNumber <= 0) return
        val normalized = ratio.coerceIn(0f, 1f).let { if (it >= EPISODE_WATCHED_RATIO) 1f else it }
        val previous = viewedAt[episodeNumber] ?: 0L
        // A newer pause can be a rewatch. Legacy, undated entries only show how much was seen.
        if (previous > 0L && time in 1L until previous) return
        if (time > 0L || normalized > (progress[episodeNumber] ?: 0f)) {
            progress[episodeNumber] = normalized
            if (time > 0L) viewedAt[episodeNumber] = time
        }
    }
    localHistory.forEach { row ->
        val ratio = if (row.videoDuration > 0L) row.lastPlayTime.toFloat() / row.videoDuration else 0f
        if (row.videoDuration > 0L) record(detailProgressNumber(row.sourceId, row.lastEpisodeName), ratio, row.updateTime)
    }
    val dated = mutableSetOf<Int>()
    fun checkpoint(item: TvHistoryItem) {
        if (!item.completed && item.durationSeconds <= 0.0) return
        val label = item.route?.label?.takeIf { it.isNotBlank() } ?: item.episodeLabel
        val current = if (label.isBlank()) item.episodeIndex + 1 else detailProgressNumber(item.playbackSourceId, label)
        if (item.updatedAtEpochMs > 0L) dated.add(current)
        val ratio = when {
            item.completed -> 1f
            item.durationSeconds > 0.0 -> (item.currentTimeSeconds / item.durationSeconds).toFloat()
            else -> 0f
        }
        record(current, ratio, item.updatedAtEpochMs)
    }
    remoteHistory?.let { item ->
        item.calendarEpisodes.forEach(::checkpoint)
        checkpoint(item)
        item.episodeProgress.forEach { (index, ratio) ->
            val time = item.episodeWatchedAt[index] ?: 0L
            if (time > 0L || index + 1 !in dated) record(index + 1, ratio, time)
        }
    }
    return progress
}
