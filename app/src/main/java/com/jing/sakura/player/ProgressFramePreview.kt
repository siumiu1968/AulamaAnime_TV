package com.jing.sakura.player

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.jing.sakura.player.mac.MacAssistConfig
import com.jing.sakura.player.mac.MacRoute

// During a drag reuse the paused player's surface, buffered original video and
// audio clock. Flushing a Mac stream for every preview would reopen a TLS
// connection and a 4K encoder for each remote repeat.
@UnstableApi
internal fun ExoPlayer.previewProgressFrame(position: Long, exact: Boolean, route: MacRoute?) {
    if (!exact && playbackState == Player.STATE_BUFFERING) return
    if (route != null) route.requested = MacAssistConfig()
    if (exact) seekPastSegment(position) else seekTo(position)
}

@UnstableApi
internal fun ExoPlayer.finishProgressPreview(position: Long, route: MacRoute?, config: MacAssistConfig) {
    if (route != null) route.requested = config
    // A seek to the current millisecond can be elided by Media3 even when a
    // format switch is pending. Force the same tiny flush as a quality change.
    val refresh = route != null && route.applied != config && position == currentPosition
    seekPastSegment(if (refresh) (position - 1L).takeIf { it >= 0L } ?: 1L else position)
}
