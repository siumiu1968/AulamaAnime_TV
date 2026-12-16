package com.jing.sakura.player

import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.data.AnimeData

/**
 * When to show the end-of-season sheet (rating + what to watch next). Mirrors the web's
 * `postWatchPolicy`: only after the final episode of a season that has actually finished airing,
 * never after every episode, and never on the newest episode of a show that is still airing.
 */
internal object SeasonFinalePolicy {
    const val RECOMMENDATION_LIMIT = 6

    private val unfinished = Regex(
        """未完|未播|待播|即將|即将|停播|休播|延期|連載|连载|更新中|更新至|預計|预计|預定|预定|not.?(?:finished|completed)|ongoing|airing""",
        RegexOption.IGNORE_CASE
    )
    private val finishedStatus = Regex(
        """已完[結结]|已完成|全\s*\d+\s*[集話话]|完[結结]|全集|\bcompleted\b|\bfinished\b""",
        RegexOption.IGNORE_CASE
    )
    private val statedTotal = Regex("""全\s*(\d+)\s*[集話话]""")

    fun seriesHasFinished(completion: SeriesCompletion): Boolean {
        val status = completion.sourceStatus.trim()
        return !unfinished.containsMatchIn(status) &&
            (completion.finished || finishedStatus.containsMatchIn(status))
    }

    fun shouldOffer(
        completion: SeriesCompletion,
        playIndex: Int,
        episodeCount: Int,
        playbackEnded: Boolean
    ): Boolean {
        if (!playbackEnded || episodeCount <= 0 || playIndex != episodeCount - 1) return false
        val stated = statedTotal.find(completion.sourceStatus)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return seriesHasFinished(completion) && maxOf(stated, completion.expectedEpisodes) <= episodeCount
    }

    /** Related titles (sequels, same franchise) first, then personal recommendations. */
    fun nextWatchCandidates(
        selfId: String,
        related: List<AnimeData>,
        recommendations: List<AnimeData>,
        limit: Int = RECOMMENDATION_LIMIT
    ): List<AnimeData> {
        val seen = hashSetOf(identity(selfId))
        return (related + recommendations)
            .filter { it.id.isNotBlank() && it.imageUrl.isNotBlank() && seen.add(identity(it.id)) }
            .take(limit)
    }

    private fun identity(id: String): String = id.trim().lowercase().removePrefix("cycani:")
}
