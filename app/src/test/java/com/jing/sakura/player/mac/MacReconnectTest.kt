package com.jing.sakura.player.mac

import java.io.EOFException
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class MacReconnectTest {
    @Test fun namedChannelPreservesPriorityAndLegacyFraming() {
        val priority = MacPriority(true)
        priority.request(playback = true)
        assertEquals(5, priority.openOperation(true, named = true).toInt())
        assertEquals(12, priority.openOperation(false, named = true).toInt())
        assertEquals(11, priority.openOperation(false, named = true).toInt())
        assertEquals(2, priority.openOperation(false).toInt())
        assertEquals("客廳", tvDisplayName(" 客廳 ", "Model")!!.decodeToString())
        assertEquals("Model", tvDisplayName("  ", "Model")!!.decodeToString())
        assertNull(tvDisplayName(null, "unknown"))
        assertEquals("📺".repeat(28), tvDisplayName("📺".repeat(30), null)!!.decodeToString())
    }

    @Test fun foregroundAndPlaybackPriorityAreSingleUse() {
        val request = MacPriority(true)
        val word = 0x732003e9
        request.request(playback = false)
        assertEquals(5, request.openOperation(true).toInt())
        assertEquals(9, request.openOperation(false).toInt())
        assertEquals(word, request.header(word))
        request.request(playback = true)
        assertEquals(word or Int.MIN_VALUE, request.header(word))
        assertEquals(2, request.openOperation(false).toInt())
        assertEquals(word, request.header(word))
        request.request(playback = true)
        assertEquals(9, request.openOperation(false).toInt())
        assertEquals(2, request.openOperation(false).toInt())
        assertEquals(word or Int.MIN_VALUE, request.header(word))
        val legacy = MacPriority(false)
        legacy.request(playback = true)
        assertEquals(2, legacy.openOperation(false).toInt())
        assertEquals(word, legacy.header(word))
    }

    @Test fun aFullMacDoesNotCauseDisconnectWarningsOrRapidSourceChanges() {
        val reconnect = MacReconnect()
        reconnect.interrupted(0)
        reconnect.waitForSlot(50)
        assertFalse(reconnect.pending)
        assertFalse(reconnect.due(15_049))
        assertTrue(reconnect.due(15_050))
        reconnect.restored(500)
        assertTrue(reconnect.due(501))
    }

    @Test fun capacityAndAccessRepliesDoNotRevokePairing() {
        requireMacAdmission(1)
        listOf(MacConnectionIssue.PAIR_LIMIT, MacConnectionIssue.CONNECTION_LIMIT,
            MacConnectionIssue.PAUSED, MacConnectionIssue.STANDBY, MacConnectionIssue.BUSY, MacConnectionIssue.HANDED_OFF)
            .forEachIndexed { index, issue ->
                val error = assertThrows(MacAdmissionException::class.java) { requireMacAdmission(index + 3) }
                assertEquals(issue, error.issue)
                assertTrue(issue.isAdmissionIssue)
                assertEquals(MacPairStatus.UNVERIFIED, pairingStatus(index + 3))
            }
        assertThrows(IOException::class.java) { requireMacAdmission(-1) }
        assertFalse(MacConnectionIssue.INTERRUPTED.isAdmissionIssue)
    }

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
