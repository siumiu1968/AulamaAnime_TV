package com.jing.sakura.player

import androidx.media3.common.util.UnstableApi
import com.jing.sakura.player.PlaybackRecovery.Failure
import com.jing.sakura.player.mac.MacTransportException
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

@UnstableApi
class PlaybackRecoveryTest {
    @Test fun distinguishesTransportFailuresFromSourceErrors() {
        assertNull(PlaybackRecovery.cause(IOException("source error")))
        assertEquals(Failure.SOURCE_IO, PlaybackRecovery.cause(IOException("source", java.io.EOFException())))
        assertEquals(Failure.MAC_TRANSPORT, PlaybackRecovery.cause(
            IOException("wrapper", IOException("video", MacTransportException()))))
    }

    @Test fun returningToReadyDoesNotCreateAnInfiniteLoop() {
        val policy = PlaybackRecovery()
        assertTrue(policy.take(Failure.EXPIRED_SOURCE, 0))
        policy.playing(true, 1500)
        policy.playing(false, 2000)
        assertFalse(policy.take(Failure.EXPIRED_SOURCE, 3000))
        assertTrue(policy.take(Failure.MAC_TRANSPORT, 3500))
        assertFalse(policy.take(Failure.MAC_TRANSPORT, 3501))
        assertFalse(policy.take(Failure.EXPIRED_SOURCE, 41000))
        policy.playing(true, 45000)
        assertTrue(policy.take(Failure.EXPIRED_SOURCE, 75000))
    }
}
