package com.jing.sakura.player.mac

import java.io.EOFException
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class MacReconnectTest {
    @Test fun aBusyMacCanAcceptTheSameSeekWithoutLeavingTheLoadingScreen() {
        val delays = mutableListOf<Long>()
        var opens = 0
        val channel = openMacVideoChannel({ false }, { delays.add(it) }) {
            if (++opens < 3) throw EOFException()
            "accepted"
        }
        assertEquals("accepted", channel)
        assertEquals(listOf(300L, 800L), delays)
    }

    @Test fun supersededSeekDoesNotOpenAnotherChannel() {
        var closed = false
        var opens = 0
        assertThrows(InterruptedException::class.java) {
            openMacVideoChannel({ closed }, { closed = true }) { opens++; throw EOFException() }
        }
        assertEquals(1, opens)
    }

    @Test fun openingRetriesAreBoundedAndNeverRetryRejections() {
        var opens = 0
        assertThrows(EOFException::class.java) {
            openMacVideoChannel({ false }, {}) { opens++; throw EOFException() }
        }
        assertEquals(3, opens)
        assertThrows(IOException::class.java) {
            openMacVideoChannel({ false }, { fail() }) { throw IOException("rejected") }
        }
    }

    @Test fun anotherDisconnectThirteenSecondsLaterStillReconnectsWithoutWarning() {
        val retry = MacReconnect()
        assertFalse(retry.interrupted(0))
        assertTrue(retry.due(0))
        retry.restored(8_000)
        assertFalse(retry.pending)
        assertFalse(retry.interrupted(13_000))
        assertTrue(retry.pending)
        assertFalse(retry.due(14_999))
        assertTrue(retry.due(15_000))
        retry.restored(17_000)
        assertFalse(retry.interrupted(47_000))
        assertTrue(retry.due(47_000))
    }

    @Test fun briefInterruptionsWithRealVideoInBetweenNeverShowAnOutageWarning() {
        val retry = MacReconnect()
        repeat(8) {
            val now = it * 33_000L
            assertFalse(retry.interrupted(now))
            assertFalse(retry.interrupted(now + 500))
            retry.restored(now + 31_000)
        }
    }

    @Test fun sustainedOutageWarnsOnlyOnceAndKeepsTryingAfterTheBackoffCap() {
        val retry = MacReconnect()
        var t = 0L
        for ((i, delay) in listOf(0L, 2000L, 5000L, 10000L, 20000L, 30000L, 30000L).withIndex()) {
            assertEquals(i == 3, retry.interrupted(t))
            if (delay > 0) assertFalse(retry.due(t + delay - 1))
            t += delay
            assertTrue(retry.due(t))
        }
        retry.restored(t)
        assertFalse(retry.pending)
    }
}
