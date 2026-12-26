package com.jing.sakura.player

import com.jing.sakura.auth.PlaybackSegments
import kotlin.math.abs

/** Only store timing, never a playable URL or a user's progress. Keys include the server. */
internal object EnglishPlaybackTiming {
    private const val MAX_AGE_NS = 2L * 60 * 60 * 1_000_000_000
    private const val MAX_ENTRIES = 32
    private data class Entry(val segments: PlaybackSegments, val atNs: Long)
    private val recent = LinkedHashMap<String, Entry>(MAX_ENTRIES, .75f, true)

    @Synchronized
    fun remember(episodeId: String, segments: PlaybackSegments?) {
        if (EnglishStream.decode(episodeId)?.dub != false) return
        if (segments == null) recent.remove(episodeId)
        else recent[episodeId] = Entry(segments, System.nanoTime())
        if (recent.size > MAX_ENTRIES) recent.remove(recent.keys.first())
    }

    @Synchronized
    fun cached(episodeId: String?): PlaybackSegments? {
        val entry = recent[episodeId ?: return null] ?: return null
        if (System.nanoTime() - entry.atNs < MAX_AGE_NS) return entry.segments
        recent.remove(episodeId)
        return null
    }

    fun resume(
        resolved: EpisodeUrlAndHistory,
        positionMs: Long,
        playWhenReady: Boolean?,
        sourceEpisodeId: String?,
        source: PlaybackSegments?
    ): EpisodeUrlAndHistory = resolved.copy(
        lastPlayPosition = adjustedPosition(positionMs, sourceEpisodeId, resolved.episode.episodeId,
            resolved.englishSegments, source, resolved.videoDuration),
        videoDuration = resolved.englishSegments?.episodeLengthMs?.takeIf { it > 0L } ?: resolved.videoDuration,
        sourceSwitchPlaying = playWhenReady
    )

    /** Both sets of skip boundaries are already in media time. Shift only the saved position. */
    fun adjustedPosition(
        positionMs: Long,
        sourceEpisodeId: String?,
        targetEpisodeId: String,
        target: PlaybackSegments?,
        source: PlaybackSegments? = cached(sourceEpisodeId),
        targetDurationMs: Long = 0L
    ): Long {
        if (positionMs <= 0 || source == null || target == null || sourceEpisodeId == targetEpisodeId) return positionMs
        val from = sourceEpisodeId?.let(EnglishStream::decode) ?: return positionMs
        val to = EnglishStream.decode(targetEpisodeId) ?: return positionMs
        if (from.dub || to.dub || from.server == to.server || from.copy(server = to.server) != to) return positionMs
        val duration = target.episodeLengthMs?.takeIf { it > 0L } ?: targetDurationMs
        val delta = when {
            source.hasVerifiedOffset && target.hasVerifiedOffset -> target.offsetMs - source.offsetMs
            source.hasVerifiedOffset || target.hasVerifiedOffset -> return positionMs
            else -> nativeDelta(source, target) ?: return positionMs
        }
        if (delta == 0L) return positionMs
        return PlaybackLineOffsetPolicy.shiftPositionMs(positionMs, 0L, delta, duration)
    }

    // Provider annotations can both drift while the two underlying videos are identical.
    // Require independent evidence from the measured media lengths, never a history row.
    private fun nativeDelta(from: PlaybackSegments, to: PlaybackSegments): Long? {
        val duration = from.episodeLengthMs ?: return null
        val nextDuration = to.episodeLengthMs ?: return null
        val lengthDelta = nextDuration - duration
        if (abs(lengthDelta) !in 2_001L..30_000L) return null
        val start = from.introStartMs ?: return null
        val end = from.introEndMs ?: return null
        val outro = from.outroStartMs ?: return null
        val nextStart = to.introStartMs ?: return null
        val nextEnd = to.introEndMs ?: return null
        val nextOutro = to.outroStartMs ?: return null
        if (start < 0 || start >= end || end > outro || outro >= duration ||
            nextStart < 0 || nextStart >= nextEnd || nextEnd > nextOutro || nextOutro >= nextDuration) return null
        val delta = nextStart - start
        if (abs(delta) !in 2_001L..30_000L || abs(lengthDelta - delta) > 2_000L ||
            abs(nextOutro - outro - delta) > 1_000L || abs(nextEnd - end - delta) > 3_000L) return null
        return delta
    }
}
