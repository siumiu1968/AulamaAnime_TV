package com.jing.sakura.player

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackSegmentSeekTest {
    @Test fun skipBetweenKeyframesDoesNotSnapBackOrChangeManualSeeking() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val bytes = inst.context.assets.open("preview-prepared.mp4").use { it.readBytes() }
        val source = ProgressiveMediaSource.Factory { ByteArrayDataSource(bytes) }
            .createMediaSource(MediaItem.fromUri("memory:///preview-prepared.mp4"))
        lateinit var player: ExoPlayer
        var ready = CountDownLatch(1)
        inst.runOnMainSync {
            player = ExoPlayer.Builder(inst.targetContext).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) ready.countDown()
                }
            })
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            player.setMediaSource(source)
            player.prepare()
        }
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            inst.runOnMainSync {
                ready = CountDownLatch(1)
                // This fixture has keyframes at 0 and 1 s. A nearest-frame seek lands at 1 s.
                player.seekPastSegment(1_350L)
                assertEquals(SeekParameters.CLOSEST_SYNC, player.seekParameters)
            }
            // The immediate position may hide a later seek adjustment. Wait for the decoder.
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            inst.runOnMainSync { assertEquals(1_350L, player.currentPosition) }
        } finally {
            inst.runOnMainSync { player.release() }
        }
    }
}
