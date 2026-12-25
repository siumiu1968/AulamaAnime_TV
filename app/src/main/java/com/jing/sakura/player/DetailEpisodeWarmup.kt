package com.jing.sakura.player

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.jing.sakura.TvOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

internal fun canWarmEpisode(context: Context): Boolean {
    if (TvOptions.constrained || !hasPlaybackHeadroom()) return false
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    if (memory.lowMemory || memory.availMem - memory.threshold < 96L * 1024 * 1024) return false
    return Build.VERSION.SDK_INT < 29 ||
        context.getSystemService(PowerManager::class.java).currentThermalStatus < PowerManager.THERMAL_STATUS_MODERATE
}

@UnstableApi
internal fun episodeSelector(context: Context, allowUhd: Boolean): DefaultTrackSelector =
    DefaultTrackSelector(context.applicationContext).apply {
        val limit = Tv4kMode.OFF.trackConstraint
        setParameters(buildUponParameters().setMaxVideoSize(limit.maxWidth, limit.maxHeight)
            .setMaxVideoBitrate(limit.maxBitrate).setExceedVideoConstraintsIfNecessary(allowUhd))
    }

/** One paused player, owned by the focused tile until playback takes ownership. Main thread only. */
@UnstableApi
internal class DetailEpisodeWarmup(private val context: Context, private val client: OkHttpClient) {
    private class Entry(
        val episode: EpisodeUrlAndHistory, val line: Int, val player: ExoPlayer,
        val selector: DefaultTrackSelector, val control: PreviewHandoffLoadControl
    )
    private var held: Entry? = null

    suspend fun watch(line: Int, resolve: suspend () -> EpisodeUrlAndHistory?) {
        delay(500)
        if (!canWarmEpisode(context)) return
        var mine: Entry? = null
        try {
            val episode = withTimeoutOrNull(8_000) { resolve() } ?: return
            if (!canWarmEpisode(context)) return
            val selector = episodeSelector(context, tvVideoOutput(context).supported)
            val english = EnglishStream.decode(episode.episode.episodeId)
            val wantsCaptions = episode.englishCaptions != null
            selector.setParameters(selector.buildUponParameters().apply {
                if (english != null) {
                    setPreferredAudioLanguage(if (english.dub) "en" else "ja")
                    setPreferredTextLanguage(if (wantsCaptions) "en" else null)
                    setSelectUndeterminedTextLanguage(wantsCaptions)
                    setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, !wantsCaptions)
                } else {
                    setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true)
                }
            })
            val control = PreviewHandoffLoadControl.create()
            val player = tvPlayerBuilder(context.applicationContext)
                .setTrackSelector(selector).setLoadControl(control)
                .setSeekBackIncrementMs(10_000L).setSeekForwardIncrementMs(10_000L).build()
            mine = Entry(episode, line, player, selector, control)
            held?.player?.release()
            held = mine
            player.volume = 0f
            player.playWhenReady = false
            player.setMediaSource(episodeMediaSource(client, episode.videoUrl, episode.headers, control,
                episode.englishCaptions, englishStream = english != null), episode.startMs)
            player.prepare()
            // Never pin a decoder or a signed URL while the viewer walks away.
            delay(35_000)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Optional warmup. The normal playback path reports real source errors.
        } finally {
            if (mine != null && held === mine) {
                held = null
                mine.player.release()
            }
        }
    }

    fun take(arg: NavigateToPlayerArg): NavigateToPlayerArg {
        val entry = held ?: return arg
        val player = entry.player
        if (entry.line != arg.playlistIndex || entry.episode.episode != arg.playlist.getOrNull(arg.playIndex) ||
            player.playerError != null || player.playbackState == Player.STATE_IDLE ||
            player.playbackState == Player.STATE_ENDED) return arg
        val ticket = PreviewPlaybackHandoff.register(arg.copy(detailWarm = true), entry.episode.videoUrl,
            entry.episode.headers, player, entry.selector, null, control = entry.control,
            preparedEpisode = entry.episode) {}
        held = null
        return ticket
    }
}
