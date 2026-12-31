package com.jing.sakura.player

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.preload.PreloadMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import okhttp3.OkHttpClient

/** Prepare samples on the current playback looper without allocating a second decoder. */
@UnstableApi
internal class NextEpisodeBuffer(
    context: Context, player: ExoPlayer, client: OkHttpClient,
    control: PreviewHandoffLoadControl, val episode: EpisodeUrlAndHistory, allowUhd: Boolean
) : PreloadMediaSource.PreloadControl {
    private val playback = Handler(player.playbackLooper)
    private val createdAt = SystemClock.elapsedRealtime()
    val expired get() = SystemClock.elapsedRealtime() - createdAt >= 90_000
    private val selector = episodeSelector(context, allowUhd)
    @Volatile private var promoted = false
    @Volatile private var released = false
    private val startUs = episode.startMs * 1_000
    private val source: PreloadMediaSource

    init {
        val meter = DefaultBandwidthMeter.getSingletonInstance(context)
        if (episode.englishCaptions != null) selector.setParameters(selector.buildUponParameters().englishPlayback().build())
        selector.init({}, meter)
        val capabilities = Array(player.rendererCount) { player.getRenderer(it).capabilities }
        val media = episodeMediaSource(client, episode.videoUrl, episode.headers, control,
            episode.englishCaptions, subtitleTracks = episode.subtitleTracks,
            englishStream = EnglishStream.decode(episode.episode.episodeId) != null) { promoted }
        source = PreloadMediaSource.Factory(DefaultMediaSourceFactory(context.applicationContext), this,
            selector, meter, capabilities, control.allocator, player.playbackLooper).createMediaSource(media)
        source.preload(startUs)
    }

    fun claim(): PreloadMediaSource {
        check(!released)
        promoted = true
        return source
    }

    fun release() {
        if (released) return
        released = true
        // Media3 retains a playing period and only releases the preload ownership.
        source.releasePreloadMediaSource()
        playback.post { selector.release() }
    }

    override fun onSourcePrepared(mediaSource: PreloadMediaSource) = !released
    override fun onTracksSelected(mediaSource: PreloadMediaSource) = !released
    override fun onContinueLoadingRequested(mediaSource: PreloadMediaSource, bufferedPositionUs: Long) =
        !released && hasPlaybackHeadroom() && bufferedPositionUs - startUs < 3_000_000L
    override fun onUsedByPlayer(mediaSource: PreloadMediaSource) = Unit
}
