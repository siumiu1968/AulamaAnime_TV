package com.jing.sakura.player

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.jing.sakura.player.mac.MacStandby
import java.util.UUID

internal data class PreparedPreviewSource(
    val url: String,
    val headers: Map<String, String>,
    val positionMs: Long,
    val durationMs: Long,
    val danmakuTrack: String? = null,
    val englishCaptions: String? = null,
    val englishSegments: com.jing.sakura.auth.PlaybackSegments? = null,
    val subtitleTracks: List<ExternalSubtitleTrack> = emptyList()
)

@UnstableApi
internal data class PreviewPlaybackTransfer(
    val player: ExoPlayer,
    val trackSelector: DefaultTrackSelector,
    val source: PreparedPreviewSource,
    val snapshot: Bitmap?,
    val control: PreviewHandoffLoadControl? = null,
    val outgoingFrame: ImageView? = null,
    val mac: MacStandby.Preview? = null
) {
    fun release() {
        player.release()
        mac?.release()
    }
}

internal fun ImageView.removePreviewFrame() {
    setImageDrawable(null)
    (parent as? ViewGroup)?.removeView(this)
}

/** One short-lived owner between the Compose preview and the Leanback activity. */
@UnstableApi
internal object PreviewPlaybackHandoff {
    private const val TIMEOUT_MS = 10_000L
    private val handler = Handler(Looper.getMainLooper())
    private data class Entry(
        val animeId: String,
        val sourceId: String,
        val episodeId: String,
        var source: PreparedPreviewSource,
        var transfer: PreviewPlaybackTransfer?,
        val detachPreview: () -> Unit
    )
    private val entries = mutableMapOf<String, Entry>()

    fun register(
        arg: NavigateToPlayerArg,
        url: String,
        headers: Map<String, String>,
        player: ExoPlayer,
        trackSelector: DefaultTrackSelector,
        snapshot: Bitmap?,
        control: PreviewHandoffLoadControl? = null,
        preparedEpisode: EpisodeUrlAndHistory? = null,
        englishCaptions: String? = null,
        englishSegments: com.jing.sakura.auth.PlaybackSegments? = null,
        subtitleTracks: List<ExternalSubtitleTrack> = emptyList(),
        danmakuTrack: String? = null,
        mac: MacStandby.Preview? = null,
        detachPreview: () -> Unit
    ): NavigateToPlayerArg {
        check(Looper.myLooper() == Looper.getMainLooper())
        val token = UUID.randomUUID().toString()
        val source = PreparedPreviewSource(url, headers.toMap(),
            preparedEpisode?.startMs ?: player.currentPosition.coerceAtLeast(0L),
            player.contentDuration.takeIf { it > 0 } ?: preparedEpisode?.videoDuration ?: 0L,
            preparedEpisode?.danmakuTrack ?: danmakuTrack, preparedEpisode?.englishCaptions ?: englishCaptions,
            preparedEpisode?.englishSegments ?: englishSegments,
            preparedEpisode?.subtitleTracks?.ifEmpty { subtitleTracks } ?: subtitleTracks)
        synchronized(entries) {
            entries[token] = Entry(arg.animeId, arg.sourceId, initialEpisodeId(arg), source,
                PreviewPlaybackTransfer(player, trackSelector, source, snapshot, control, mac = mac), detachPreview)
        }
        handler.postDelayed({ expire(token) }, TIMEOUT_MS)
        return arg.copy(resumePositionMs = source.positionMs, previewHandoffId = token)
    }

    // Losing foreground removes the Compose video before Android draws the next window.
    // Keep the same frame on both windows through that gap, independent of Compose disposal.
    fun coverOutgoingWindow(activity: Activity, arg: NavigateToPlayerArg) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val entry = synchronized(entries) { entries[arg.previewHandoffId] } ?: return
        val transfer = entry.transfer ?: return
        val snapshot = transfer.snapshot ?: return
        if (transfer.outgoingFrame != null || arg.detailWarm || entry.animeId != arg.animeId ||
            entry.sourceId != arg.sourceId || entry.episodeId != initialEpisodeId(arg)) return
        val frame = ImageView(activity).apply {
            setImageBitmap(snapshot)
            // Match the preview's RESIZE_MODE_ZOOM across both windows.
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(android.graphics.Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        activity.addContentView(frame, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        entry.transfer = transfer.copy(outgoingFrame = frame)
    }

    /** Source metadata remains briefly after the activity claims the player for ViewModel startup. */
    fun source(arg: NavigateToPlayerArg, episodeId: String): PreparedPreviewSource? =
        synchronized(entries) {
            arg.previewHandoffId?.let(entries::get)?.takeIf {
                it.animeId == arg.animeId && it.sourceId == arg.sourceId && it.episodeId == episodeId
            }?.source
        }

    fun claim(arg: NavigateToPlayerArg): PreviewPlaybackTransfer? {
        check(Looper.myLooper() == Looper.getMainLooper())
        val (entry, transfer) = synchronized(entries) {
            val entry = arg.previewHandoffId?.let(entries::get)?.takeIf {
                it.animeId == arg.animeId && it.sourceId == arg.sourceId &&
                    it.episodeId == initialEpisodeId(arg)
            } ?: return null
            val transfer = entry.transfer ?: return null
            if (transfer.player.playerError != null || transfer.player.playbackState == Player.STATE_IDLE ||
                transfer.player.playbackState == Player.STATE_ENDED) {
                // Reject source and player atomically: old events are not replayed to a new listener.
                entries.remove(arg.previewHandoffId)
                entry to null
            } else {
                entry.transfer = null
                // A live preview keeps moving while the target window is created. A parked
                // detail player, in contrast, must retain its explicit resume checkpoint.
                if (!arg.detailWarm && transfer.player.isPlaying) {
                    entry.source = entry.source.copy(positionMs = transfer.player.currentPosition.coerceAtLeast(0L))
                }
                entry to transfer.copy(source = entry.source)
            }
        }
        if (transfer == null) {
            dispose(entry)
            return null
        }
        transfer.control?.promote()
        entry.detachPreview()
        return transfer
    }

    /** Also used when activity navigation fails, so an unclaimed decoder cannot leak. */
    fun expire(token: String?) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (token == null) return
        val entry = synchronized(entries) { entries.remove(token) } ?: return
        dispose(entry)
    }

    private fun dispose(entry: Entry) {
        entry.transfer?.let {
            entry.detachPreview()
            it.release()
            it.outgoingFrame?.removePreviewFrame()
            it.snapshot?.recycle()
        }
    }

    internal fun initialEpisodeId(arg: NavigateToPlayerArg): String =
        (arg.playlists.getOrNull(arg.playlistIndex)?.episodeList?.takeIf { it.isNotEmpty() }
            ?: arg.playlist).getOrNull(arg.playIndex)?.episodeId.orEmpty()
}
