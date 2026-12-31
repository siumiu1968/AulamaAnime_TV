package com.jing.sakura.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator
import java.util.UUID

// Retain the preceding keyframe for in-buffer decoder switches.
// Media3 reads this policy when it creates the player, before preview promotion.
@UnstableApi
internal fun playbackLoadControl(allocator: DefaultAllocator? = null): DefaultLoadControl =
    DefaultLoadControl.Builder().apply {
        if (allocator != null) setAllocator(allocator)
        setBufferDurationsMs(30_000, 120_000, 2_500, 5_000)
        setBackBuffer(60_000, true)
        // Both directions share this allocation. Leave room for the UI, next episode and decoder.
        setTargetBufferBytes((Runtime.getRuntime().maxMemory() / 3).coerceAtMost(96L * 1024 * 1024).toInt())
    }.build()

/** Both profiles share allocations; promotion changes loading decisions, never the player/buffer. */
@UnstableApi
internal class PreviewHandoffLoadControl private constructor(
    private val normal: LoadControl,
    private val preview: LoadControl,
    previewing: Boolean
) : LoadControl {
    @Volatile private var promoted = !previewing
    @Volatile var bufferedMs = 0L
        private set
    val playingFullEpisode get() = promoted
    val cacheNamespace = UUID.randomUUID().toString()
    @Volatile var canPrefetch = false
        private set

    fun suspendPrefetch() { canPrefetch = false }
    private var policy = PlaybackBufferPolicy()
    private val active: LoadControl get() = if (promoted) normal else preview

    fun promote() { promoted = true }

    // Java interface defaults are not forwarded by Kotlin delegation. Implement every current
    // ExoPlayer entry point explicitly; the legacy defaults deliberately throw at runtime.
    override fun getAllocator(): Allocator = normal.allocator
    override fun getBackBufferDurationUs(playerId: PlayerId): Long =
        normal.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
        normal.retainBackBufferFromKeyframe(playerId)

    override fun onPrepared(playerId: PlayerId) {
        suspendPrefetch()
        bufferedMs = 0L
        policy = PlaybackBufferPolicy()
        normal.onPrepared(playerId)
        preview.onPrepared(playerId)
    }

    override fun onTracksSelected(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaPeriodId,
        renderers: Array<out Renderer>, trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection>) {
        normal.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        preview.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
    }

    override fun onStopped(playerId: PlayerId) {
        suspendPrefetch()
        normal.onStopped(playerId)
        preview.onStopped(playerId)
    }

    override fun onReleased(playerId: PlayerId) {
        suspendPrefetch()
        normal.onReleased(playerId)
        preview.onReleased(playerId)
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        // Wall-clock headroom: 120 s of media gives 60 s at 2x or 40 s at 3x.
        bufferedMs = playoutBufferMs(parameters.bufferedDurationUs, parameters.playbackSpeed)
        // Keep a hidden cover's preload small. Once playing, allow enough runway
        // for a slow segment without opening additional network connections.
        val preloadFull = !promoted && !parameters.playWhenReady && bufferedMs >= 5_000
        val loading = !preloadFull && active.shouldContinueLoading(parameters)
        canPrefetch = promoted && !loading && parameters.playWhenReady &&
            parameters.targetLiveOffsetUs == C.TIME_UNSET && bufferedMs >= 20_000
        return loading
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        // Keep Media3's memory and live-stream safeguards and the preview's 400 ms profile.
        if (!promoted || parameters.targetLiveOffsetUs != C.TIME_UNSET)
            return active.shouldStartPlayback(parameters)
        val minimum = policy.thresholdMs(parameters.rebuffering, SystemClock.elapsedRealtime())
        val enough = parameters.bufferedDurationUs >= minimum * 1000 * parameters.playbackSpeed
        return (enough || normal.shouldStartPlayback(parameters)).also { if (it) policy.started() }
    }

    companion object {
        fun create(previewing: Boolean = true): PreviewHandoffLoadControl {
            val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
            return PreviewHandoffLoadControl(
                normal = playbackLoadControl(allocator),
                preview = DefaultLoadControl.Builder().setAllocator(allocator)
                    .setBufferDurationsMs(6_000, 12_000, 400, 1_800).setBackBuffer(0, false).build(),
                previewing = previewing
            )
        }
    }
}
