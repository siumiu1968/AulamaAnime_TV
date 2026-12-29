package com.jing.sakura.player

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.player.mac.switchMacSource
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@androidx.annotation.OptIn(UnstableApi::class)
class ExpiredMediaTest {
    @Test fun goneAndInvalidRangeRefreshTheUrlWhileOtherHttpFailuresUseSourceIo() {
        val spec = DataSpec.Builder().setUri("memory:///fixture.mp4").build()
        fun status(code: Int) = PlaybackRecovery.cause(java.io.IOException("wrapped",
            HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), spec, byteArrayOf())))
        for (code in listOf(410, 416)) assertEquals("HTTP $code", PlaybackRecovery.Failure.EXPIRED_SOURCE, status(code))
        for (code in listOf(401, 403, 404, 429, 503)) assertEquals("HTTP $code", PlaybackRecovery.Failure.SOURCE_IO, status(code))
    }

    @Test fun expiredMediaRecoversAtThePausedPosition() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val bytes = inst.context.assets.open("preview-prepared.mp4").use { it.readBytes() }
        val media = MediaItem.fromUri("memory:///fixture.mp4")
        val expired = ProgressiveMediaSource.Factory {
            object : DataSource by ByteArrayDataSource(bytes) {
                override fun open(dataSpec: DataSpec): Long {
                    throw HttpDataSource.InvalidResponseCodeException(
                        410, "Gone", null, emptyMap(), dataSpec, byteArrayOf())
                }
            }
        }.createMediaSource(media)
        val fresh = ProgressiveMediaSource.Factory { ByteArrayDataSource(bytes) }.createMediaSource(media)
        val ready = CountDownLatch(1)
        var refreshes = 0
        lateinit var player: ExoPlayer
        inst.runOnMainSync {
            player = ExoPlayer.Builder(inst.targetContext).build()
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (PlaybackRecovery.cause(error) == PlaybackRecovery.Failure.EXPIRED_SOURCE &&
                        refreshes++ == 0) {
                        android.os.Handler(player.applicationLooper).post {
                            if (player.playerError != null) player.switchMacSource(fresh, null)
                        }
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) ready.countDown()
                }
            })
            player.setMediaSource(expired, 1250L)
            player.prepare()
        }
        try {
            assertTrue(ready.await(16, TimeUnit.SECONDS))
            inst.runOnMainSync {
                assertEquals(1, refreshes)
                assertEquals(1250L, player.currentPosition)
                assertFalse(player.playWhenReady)
            }
        } finally { inst.runOnMainSync { player.release() } }
    }
}
