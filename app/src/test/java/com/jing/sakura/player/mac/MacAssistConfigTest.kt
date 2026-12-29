package com.jing.sakura.player.mac

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MacAssistConfigTest {
    @Test fun fastPlaybackKeepsUhdWhileFramesAndClockAreHealthy() {
        val guard = MacStreamGuard()
        for (i in 0..6) assertFalse(guard.behind(6_000L * i, 12_000L * i, 2f,
            i * 144, 60_000L, i * 144))
        // Audio advancing alone cannot conceal a blocked renderer.
        assertTrue(guard.behind(42_000, 84_000, 2f, 1008, 60_000, 870))
        guard.resetRate()
        assertFalse(guard.behind(45_000, 90_000, 2f, 0, 60_000, 0))
        assertTrue(guard.behind(51_000, 93_000, 2f, 0, 60_000, 144))
    }

    @Test fun decoderReplacementAndRebufferDoNotCountAsDroppedOutput() {
        val guard = MacStreamGuard()
        assertFalse(guard.behind(0, 0, 2f, 11, 60_000, 200))
        assertFalse(guard.behind(6_000, 12_000, 2f, 144, 60_000, 144))
        guard.playback(true, 6_500)
        guard.playback(false, 6_900)
        assertFalse(guard.behind(12_000, 24_000, 2f, 288, 60_000, 288))
        assertTrue(guard.behind(18_000, 36_000, 2f, 436, 60_000, 300))
    }

    @Test fun stableUhdRearmsAutomaticRecoveryForAnUnrelatedLaterDip() {
        val guard = MacStreamGuard()
        assertFalse(guard.retryAtSpeed(0, 2f, true, 30_000))
        assertTrue(guard.retryAtSpeed(12_000, 2f, true, 30_000))
        guard.resetRate()
        for (i in 0..5) assertFalse(guard.behind(13_000 + 6_000L * i, 12_000L * i, 2f,
            0, 60_000L, i * 270))
        guard.resetRate()
        assertFalse(guard.retryAtSpeed(44_000, 2f, true, 30_000))
        assertTrue(guard.retryAtSpeed(56_000, 2f, true, 30_000))
    }

    @Test fun cachedSeekDoesNotCountDecoderStartupAsSlowPlayback() {
        val guard = MacStreamGuard()
        guard.playback(true, 0)
        assertFalse(guard.behind(500, 13_000, 2f, 0, 120_000))
        assertFalse(guard.behind(7_000, 13_000, 2f, 0, 120_000))
        guard.playback(false, 7_500)
        assertFalse(guard.behind(8_000, 14_000, 2f, 0, 119_000))
        assertFalse(guard.behind(14_000, 26_000, 2f, 0, 107_000))
    }

    @Test fun highSpeedFallbackRequiresSustainedLagWithSourceDataAvailable() {
        val guard = MacStreamGuard()
        assertTrue(supportsMacSpeed(2f))
        assertTrue(supportsMacSpeed(3f))
        assertFalse(supportsMacSpeed(4f))
        assertFalse(guard.behind(0, 0, 3f, 0, 120_000))
        assertFalse(guard.behind(6_000, 18_000, 3f, 0, 100_000))
        assertFalse(guard.behind(12_000, 20_000, 3f, 0, 200))
        assertFalse(guard.behind(13_000, 23_000, 3f, 0, 90_000))
        guard.resetRate() // seek or pause
        assertFalse(guard.behind(20_000, 1_000, 3f, 0, 90_000))
        assertTrue(guard.behind(26_000, 13_000, 3f, 0, 80_000))
        assertFalse(guard.behind(32_000, 19_000, 1f, 0, 75_000))
        assertFalse(guard.behind(33_000, 20_000, 2f, 0, 75_000))
        assertFalse(guard.behind(39_000, 32_000, 2f, 70, 60_000))
        assertTrue(guard.behind(45_000, 44_000, 2f, 115, 48_000))
    }

    @Test fun recoversFromOneSlowWindowAndIgnoresLagBeforePauseOrSeek() {
        val guard = MacStreamGuard()
        fun sample(second: Int, position: Int, drops: Int = 0) =
            guard.behind(second * 1_000L, position * 1_000L, 2f, drops, 60_000)
        assertFalse(sample(0, 0))
        assertFalse(sample(6, 9))
        assertFalse(sample(12, 21))
        assertFalse(sample(18, 31, 40))
        guard.resetRate()
        assertFalse(sample(19, 15))
        assertFalse(sample(25, 24))
        assertTrue(sample(31, 33))
        guard.resetRate()
        assertFalse(sample(32, 100))
        assertTrue(sample(38, 102))
        guard.resetRate()
        assertFalse(sample(40, 120))
        assertTrue(sample(46, 132, 110))
    }

    @Test fun decoderOverloadSurvivesRebuffersButNotSeeksOrNetworkStalls() {
        val guard = MacStreamGuard()
        fun tick(second: Int, drops: Int, buffered: Long = 80_000): Boolean {
            guard.playback(second % 2 == 0, second * 1000L)
            return guard.behind(second * 1000L, 15_000, 2f, drops, buffered)
        }
        for (second in 0..6) assertFalse(tick(second, 0))
        for (second in 7..11) assertFalse(tick(second, (second - 6) * 20))
        assertTrue(tick(12, 120))
        guard.resetRate()
        assertFalse(tick(14, 200))
        assertFalse(tick(19, 300, 250))
        assertFalse(tick(20, 320))
        assertFalse(tick(26, 321))
    }

    @Test fun retriesOnceAfterStablePlaybackAndNeverRearmsOnASeek() {
        val guard = MacStreamGuard()
        fun check(t: Int, stable: Boolean = true, speed: Float = 2f, ahead: Long = 80_000) =
            guard.retryAtSpeed(t * 1000L, speed, stable, ahead)
        assertFalse(check(0))
        assertFalse(check(11))
        assertFalse(check(12, stable = false))
        assertFalse(check(13))
        assertFalse(check(25, ahead = 3_000))
        assertFalse(check(26))
        guard.resetRate()
        assertFalse(check(40))
        assertTrue(check(52))
        guard.resetRate()
        assertFalse(check(60))
        assertFalse(check(90))
        guard.newSpeedSession()
        assertFalse(check(91, speed = 3f))
        assertFalse(check(105, speed = 3f))
        assertFalse(check(110))
        assertTrue(check(122))
    }

    @Test fun statusRequiresAPositiveLiveReply() {
        assertEquals(MacPairStatus.UNPAIRED, pairingStatus(0))
        assertEquals(MacPairStatus.PAIRED, pairingStatus(1))
        assertEquals(MacPairStatus.CONNECTED, pairingStatus(2))
        for (reply in listOf(null, -1, 3, 255))
            assertEquals(MacPairStatus.UNVERIFIED, pairingStatus(reply))
    }

    @Test fun onlyConfirmedRemovalClearsTheLocalPairing() {
        assertEquals(MacPairStatus.UNPAIRED, pairingStatus(1, remove = true))
        for (reply in listOf(null, -1, 0, 2, 255))
            assertEquals(MacPairStatus.UNVERIFIED, pairingStatus(reply, remove = true))
    }

    @Test fun onlySignedInActivityHandoffsGetTheGracePeriod() {
        assertTrue(standbyGrace(signedIn = true, blocked = false))
        assertFalse(standbyGrace(signedIn = false, blocked = false))
        assertFalse(standbyGrace(signedIn = true, blocked = true))
    }

    @Test fun firstFramePreservesSavedQualityAndWarmthAndRespectsHdrSupport() {
        val saved = MacAssistConfig(Mac4kLevel.QUALITY, MacHdrLevel.HIGH, MacWarmth.MILD)
        assertEquals(saved, MacRoute(saved.forDisplay(true)).onReset())
        assertEquals(saved.copy(hdr = MacHdrLevel.OFF), MacRoute(saved.forDisplay(false)).onReset())
        val hdrOnly = saved.copy(upscale = Mac4kLevel.OFF)
        assertTrue(hdrOnly.forDisplay(true).isEnabled)
        assertFalse(hdrOnly.forDisplay(false).isEnabled)
        assertFalse(MacAssistConfig(Mac4kLevel.OFF).forDisplay(true).isEnabled)
    }

    @Test fun onlyFinalRequestedModeIsAppliedOnReset() {
        val original = MacAssistConfig(Mac4kLevel.OFF)
        val route = MacRoute(original)
        route.requested = MacAssistConfig(Mac4kLevel.FAST)
        val highest = MacAssistConfig(Mac4kLevel.QUALITY, MacHdrLevel.HIGH)
        route.requested = highest
        assertEquals(original, route.applied)
        assertEquals(highest, route.onReset())
        assertEquals(highest, route.applied)
        route.requested = original
        assertEquals(original, route.onReset())
    }

    @Test fun separateBufferingIntervalsDoNotAccumulate() {
        val guard = MacStreamGuard()
        guard.playback(true, 0)
        guard.playback(false, 6745)
        guard.playback(true, 6777)
        assertFalse(guard.stalled(13000))
        guard.playback(true, 14000) // another seek while buffering
        assertFalse(guard.stalled(25999))
        assertTrue(guard.stalled(26000))
        guard.playback(false, 26200)
        assertFalse(guard.stalled(36000))
    }

    @Test fun keyframePrerollAndSuccessiveSeeksDoNotLookLikeDisconnects() {
        val guard = MacStreamGuard()
        guard.playback(true, 0)
        assertFalse(guard.stalled(12000, 10200))
        assertFalse(guard.stalled(22000, 10200))
        assertTrue(guard.stalled(22200, 10200))
        assertTrue(guard.stalled(30000, 29999))
        guard.playback(true, 30100)
        assertFalse(guard.stalled(41000, 29999))
        assertTrue(guard.stalled(42100, 29999))
        guard.playback(false, 42200)
        assertFalse(guard.stalled(99000, 42200))
    }

    @Test fun renewalFollowsTheLastAcceptedStreamAndRetriesWithinItsLease() {
        val guard = MacStreamGuard()
        assertEquals(MacStreamGuard.Lease.WAIT, guard.lease(null, 55000))
        assertEquals(MacStreamGuard.Lease.RENEW, guard.lease(0, 45000))
        assertEquals(MacStreamGuard.Lease.RENEW, guard.lease(0, 49000))
        guard.playback(true, 50000)
        assertEquals(MacStreamGuard.Lease.WAIT, guard.lease(0, 51000))
        guard.playback(false, 58000)
        assertEquals(MacStreamGuard.Lease.WAIT, guard.lease(55000, 99000))
        assertEquals(MacStreamGuard.Lease.RENEW, guard.lease(55000, 100000))
        assertEquals(MacStreamGuard.Lease.EXPIRED, guard.lease(55000, 130000))
    }

    @Test fun warmthIsOptionalAndNeverChangesSdrOrOtherHeaderFields() {
        val hdr = MacAssistConfig(Mac4kLevel.BALANCED, MacHdrLevel.HIGH)
        val sdr = MacAssistConfig(Mac4kLevel.QUALITY)
        assertEquals(0x132003e9, hdr.packHeaderWord(1001))
        for (setting in MacWarmth.entries) {
            val packed = hdr.copy(warmth = setting).packHeaderWord(1001)
            assertEquals(hdr.packHeaderWord(1001), packed and 0x1fff_ffff)
            assertEquals(setting.code, packed ushr 29)
            assertEquals(sdr.packHeaderWord(24000), sdr.copy(warmth = setting).packHeaderWord(24000))
        }
        assertEquals(MacWarmth.ORIGINAL, MacWarmth.fromCode(3))
    }

    @Test
    fun pairingDoesNotEnableUpscaling() {
        val cfg = MacAssistConfig.DEFAULT
        assertEquals(Mac4kLevel.OFF, cfg.upscale)
        assertEquals(MacHdrLevel.OFF, cfg.hdr)
        assertFalse(cfg.isEnabled)
    }

    @Test
    fun bothOffDisablesMacStream() {
        val off = MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.OFF)
        assertFalse(off.isEnabled)
        assertTrue(MacAssistConfig(Mac4kLevel.FAST, MacHdrLevel.OFF).isEnabled)
        assertTrue(MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.LOW).isEnabled)
    }

    @Test
    fun hdrOnlyHdNeedsBothPeersAndKeepsWarmthAndRate() {
        val hdr = MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.HIGH, MacWarmth.WARM)
        assertEquals(MacVideoStream.LEGACY_HDR, hdr.videoStream(false))
        assertEquals(0x530003e9, hdr.packHeaderWord(1001))
        assertEquals(MacVideoStream.HDR_HD, hdr.videoStream(true))
        assertEquals(1920, hdr.videoStream(true).width)
        assertEquals(1080, hdr.videoStream(true).height)
        assertEquals(0x538003e9, hdr.packHeaderWord(1001, hdrHd = true))
        val both = hdr.copy(upscale = Mac4kLevel.QUALITY)
        assertEquals(MacVideoStream.UPSCALED, both.videoStream(true))
        assertEquals(0x533003e9, both.packHeaderWord(1001, hdrHd = true))
        assertEquals(0x100003e9, MacAssistConfig.DEFAULT.packHeaderWord(1001, hdrHd = true))
    }

    @Test
    fun packHeaderWordMatchesMacWireProtocol() {
        // Explicit bit (28) + hdr=0 (bits 24..27) + upscale=3 (bits 20..23) + rate=1001 (0x3E9)
        val sdrHeavy = MacAssistConfig(Mac4kLevel.QUALITY, MacHdrLevel.OFF).packHeaderWord(1001)
        assertEquals(0x1030_03E9, sdrHeavy)

        // Explicit bit (28) + hdr=3 (bits 24..27) + upscale=3 (bits 20..23) + rate=1001 (0x3E9)
        val hdrHeavy = MacAssistConfig(Mac4kLevel.QUALITY, MacHdrLevel.HIGH).packHeaderWord(1001)
        assertEquals(0x1330_03E9, hdrHeavy)

        // Explicit bit (28) + hdr=2 (MEDIUM) + upscale=1 (FAST) + rate=24000 (0x5DC0)
        val mixed = MacAssistConfig(Mac4kLevel.FAST, MacHdrLevel.MEDIUM).packHeaderWord(24000)
        assertEquals(0x1210_5DC0, mixed)

        // Explicit bit (28) + hdr=1 (LOW) + upscale=0 (OFF) + rate=60000 (0xEA60)
        val hdrOnly = MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.LOW).packHeaderWord(60000)
        assertEquals(0x1100_EA60, hdrOnly)
    }

    @Test
    fun roundTripCodesFallbackSafely() {
        assertEquals(Mac4kLevel.OFF, Mac4kLevel.fromCode(0))
        assertEquals(Mac4kLevel.FAST, Mac4kLevel.fromCode(1))
        assertEquals(Mac4kLevel.BALANCED, Mac4kLevel.fromCode(2))
        assertEquals(Mac4kLevel.QUALITY, Mac4kLevel.fromCode(3))
        assertEquals(Mac4kLevel.OFF, Mac4kLevel.fromCode(99))

        assertEquals(MacHdrLevel.OFF, MacHdrLevel.fromCode(0))
        assertEquals(MacHdrLevel.LOW, MacHdrLevel.fromCode(1))
        assertEquals(MacHdrLevel.MEDIUM, MacHdrLevel.fromCode(2))
        assertEquals(MacHdrLevel.HIGH, MacHdrLevel.fromCode(3))
        assertEquals(MacHdrLevel.OFF, MacHdrLevel.fromCode(99))
    }
}
