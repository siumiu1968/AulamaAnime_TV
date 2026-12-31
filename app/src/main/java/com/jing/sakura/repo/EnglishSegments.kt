package com.jing.sakura.repo

import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.extend.executeWithCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToLong

/** English markers and subtitle cues use the selected stream's own clock. Only
 * verified shared boundaries are translated, never the subtitle clock. */
internal object EnglishSegments {
    private const val JITTER_TOLERANCE_MS = 1_500L
    private const val MIN_AUTO_BUMPER_MS = 2_000L
    private const val MAX_AUTO_BUMPER_MS = 10_000L

    /**
     * Automatically aligns uncalibrated segments when the actually playing stream's
     * duration differs from the segment source's duration by a typical distributor/fansub
     * leading logo bumper (`2s .. 10s`), while preserving `<= 1.5s` encoding drift and
     * blocking negative shifts when the longer source's OP already starts at `~0s`.
     */
    internal fun alignByDurationDelta(segments: PlaybackSegments, actualDurationMs: Long): PlaybackSegments {
        if (segments.calibrated || actualDurationMs < 60_000L) return segments
        val sourceLengthMs = segments.episodeLengthMs?.takeIf { it >= 60_000L } ?: return segments
        val delta = actualDurationMs - sourceLengthMs
        val absDelta = abs(delta)
        if (absDelta <= JITTER_TOLERANCE_MS || absDelta < MIN_AUTO_BUMPER_MS || absDelta > MAX_AUTO_BUMPER_MS) {
            return segments
        }
        val hasIntro = segments.introStartMs != null && segments.introEndMs != null && segments.introEndMs > segments.introStartMs
        val hasOutro = segments.outroStartMs != null && segments.outroEndMs != null && segments.outroEndMs > segments.outroStartMs
        if (!hasIntro && !hasOutro) return segments
        // Leading-edge guard: if the longer source already starts OP before |delta|, the extra time is at the tail.
        if (delta < 0L && hasIntro && segments.introStartMs!! < absDelta - 1_000L) return segments

        val nextIntroStart = if (hasIntro) (segments.introStartMs!! + delta).coerceAtLeast(0L) else null
        val nextIntroEnd = if (hasIntro) (segments.introEndMs!! + delta).coerceAtMost(actualDurationMs) else null
        val nextOutroStart = if (hasOutro) (segments.outroStartMs!! + delta).coerceAtLeast(0L) else null
        val nextOutroEnd = if (hasOutro) (segments.outroEndMs!! + delta).coerceAtMost(actualDurationMs) else null

        if (hasIntro && (nextIntroEnd!! <= nextIntroStart!! || segments.introEndMs!! + delta > actualDurationMs + 1_500L)) {
            return segments
        }
        if (hasOutro && (nextOutroEnd!! <= nextOutroStart!! || segments.outroEndMs!! + delta > actualDurationMs + 1_500L)) {
            return segments
        }
        if (hasIntro && hasOutro && nextIntroEnd!! > nextOutroStart!!) return segments

        return segments.copy(
            introStartMs = nextIntroStart,
            introEndMs = nextIntroEnd,
            outroStartMs = nextOutroStart,
            outroEndMs = nextOutroEnd,
            offsetMs = segments.offsetMs + delta,
            episodeLengthMs = actualDurationMs,
            hasVerifiedOffset = true
        )
    }

    private fun alignedOffset(base: PlaybackSegments, line: PlaybackSegments?, duration: Long?): Long? {
        val length = base.episodeLengthMs ?: return null
        val delta = (duration ?: return null) - length
        if (abs(delta) <= 2_000L) return 0L
        // Individually measured OP and ED anchors already use this edition's clock.
        if (base.calibrated) return null
        if (abs(delta) > 30_000L) return null
        if (line == null) {
            if (abs(delta) !in MIN_AUTO_BUMPER_MS..MAX_AUTO_BUMPER_MS) return null
            val aligned = alignByDurationDelta(base, duration)
            return delta.takeIf { aligned !== base && aligned.hasVerifiedOffset }
        }
        // A missing preview at the end is not an added distributor logo at the beginning.
        val anchors = listOfNotNull(
            difference(line.introStartMs, base.introStartMs), difference(line.introEndMs, base.introEndMs),
            difference(line.outroStartMs, base.outroStartMs), difference(line.outroEndMs, base.outroEndMs)
        )
        return delta.takeIf { anchors.size >= 2 && anchors.all { abs(it - delta) <= 2_000L } }
    }

    private fun difference(a: Long?, b: Long?) = if (a != null && b != null) a - b else null

    fun resolve(line: PlaybackSegments?, base: PlaybackSegments?, length: Long?): PlaybackSegments? {
        val duration = length ?: line?.episodeLengthMs
        val alignedLine = if (line != null && length != null && length >= 60_000L) {
            alignByDurationDelta(line, length)
        } else line
        val lineDurationAligned = alignedLine != null && alignedLine !== line
        val offset = base?.let { alignedOffset(it, alignedLine, duration) }
        fun range(kind: String, a: Long?, b: Long?, start: Long?, end: Long?): Pair<Long, Long>? {
            if (base?.blockedSegments?.contains(kind) == true) return null
            fun checked(from: Long?, to: Long?): Pair<Long, Long>? {
                if (from == null || to == null || from < 0L || to - from !in 500L..300_000L) return null
                if (duration != null && (to > duration + 1_500L || from >= duration)) return null
                return from to minOf(to, duration ?: to)
            }
            val local = checked(a, b)
            if (base?.calibrated == true && offset == 0L) return checked(start, end)
            if (offset != null && start != null && end != null) {
                val shared = checked(start + offset, end + offset) ?: return local
                // A matching runtime alone cannot resolve contradictory cut points.
                if (local != null && (abs(local.first - shared.first) > 2_000L ||
                        abs(local.second - shared.second) > 2_000L)) return local
                return shared
            }
            return local
        }
        val intro = range("intro", alignedLine?.introStartMs, alignedLine?.introEndMs, base?.introStartMs, base?.introEndMs)
        val ed = range("outro", alignedLine?.outroStartMs, alignedLine?.outroEndMs, base?.outroStartMs, base?.outroEndMs)
        val op = if (intro != null && ed != null && offset == null && base != null && !base.calibrated && duration != null)
            repairTruncatedIntro(intro, ed, base, duration) else intro
        if (op != null && ed != null && op.second > ed.first) return null
        if (op == null && ed == null && offset == null) return null
        val resolvedOffset = offset ?: if (lineDurationAligned) alignedLine!!.offsetMs else 0L
        val verified = offset != null || lineDurationAligned
        // Only the actual player's duration can turn a terminal ending into "Next episode".
        return PlaybackSegments(op?.first, op?.second, ed?.first, ed?.second,
            offsetMs = resolvedOffset, episodeLengthMs = duration, hasVerifiedOffset = verified)
    }

    // A provider may mark the end of an OP while credits are still running. Repair
    // only this endpoint when the other three boundaries independently agree with
    // the measured lead-in. This does not authorize a shift to saved progress.
    private fun repairTruncatedIntro(
        op: Pair<Long, Long>, ed: Pair<Long, Long>, base: PlaybackSegments, duration: Long
    ): Pair<Long, Long> {
        val delta = duration - (base.episodeLengthMs ?: return op)
        if (abs(delta) !in 2_001L..30_000L) return op
        val end = (base.introEndMs ?: return op) + delta
        if (end - op.second !in 4_001L..30_000L || end >= ed.first || end - op.first > 300_000L) return op
        val anchors = listOfNotNull(difference(op.first, base.introStartMs),
            difference(ed.first, base.outroStartMs), difference(ed.second, base.outroEndMs))
        return if (anchors.size == 3 && anchors.all { abs(it - delta) <= minOf(4_000L, abs(delta) / 2) })
            op.first to end else op
    }

    internal fun playlistLength(text: String): Long? {
        if (!text.startsWith("#EXTM3U") || !text.lineSequence().any { it.trim() == "#EXT-X-ENDLIST" }) return null
        var sum = 0.0
        for (line in text.lineSequence()) if (line.startsWith("#EXTINF:")) {
            val seconds = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: return null
            if (!seconds.isFinite() || seconds < 0) return null
            sum += seconds
        }
        return sum.takeIf { it in 1.0..86_400.0 }?.let { (it * 1000).roundToLong() }
    }

    // The primary provider has no duration field. Read only the master and one
    // same-origin VOD playlist, never a segment or key. A timeout is nonfatal.
    suspend fun duration(video: AnimationSource.VideoUrlResult): Long? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(1_800L) {
            val master = video.url.toHttpUrlOrNull() ?: return@withTimeoutOrNull null
            var url = master
            try {
                repeat(2) {
                    val request = Request.Builder().url(url).apply {
                        video.headers.forEach { (key, value) -> header(key, value) }
                    }.build()
                    val text = EnglishProvider.client.executeWithCoroutine(request).use { response ->
                        if (!response.isSuccessful) return@withTimeoutOrNull null
                        response.peekBody(512 * 1024L).string()
                    }
                    playlistLength(text)?.let { return@withTimeoutOrNull it }
                    val variant = text.lineSequence().zipWithNext().firstOrNull { (tag, uri) ->
                        tag.startsWith("#EXT-X-STREAM-INF:") && uri.isNotBlank() && !uri.startsWith("#")
                    }?.second ?: return@withTimeoutOrNull null
                    url = master.resolve(variant)?.takeIf {
                        it.isHttps && it.host == master.host && it.port == master.port &&
                            it.username.isEmpty() && it.password.isEmpty()
                    } ?: return@withTimeoutOrNull null
                }
            } catch (_: IOException) {
                return@withTimeoutOrNull null
            }
            null
        }
    }
}
