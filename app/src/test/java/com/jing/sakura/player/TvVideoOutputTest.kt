package com.jing.sakura.player

import com.jing.sakura.player.mac.Mac4kLevel
import com.jing.sakura.player.mac.MacAssistConfig
import com.jing.sakura.player.mac.MacHdrLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvVideoOutputTest {
    private val hd = TvDisplayMode(4, 1920, 1080, 59.94f)
    private val uhd = TvDisplayMode(11, 3840, 2160, 60f)

    @Test fun onlyEnabledUpscalingRequestsUhd() {
        assertFalse(requestsUhdOutput(Tv4kMode.OFF, null))
        assertFalse(requestsUhdOutput(Tv4kMode.RESOURCE_SAVER, null))
        assertFalse(requestsUhdOutput(Tv4kMode.OFF, MacAssistConfig.DEFAULT))
        assertFalse(requestsUhdOutput(Tv4kMode.OFF, MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.HIGH)))
        assertTrue(requestsUhdOutput(Tv4kMode.QUALITY, null))
        assertTrue(requestsUhdOutput(Tv4kMode.OFF, MacAssistConfig(Mac4kLevel.FAST)))
        assertFalse(requestsUhdOutput(Tv4kMode.QUALITY, MacAssistConfig.DEFAULT))
    }

    @Test fun nativeUhdKeepsCurrentMode() {
        assertEquals(TvOutputPlan(true), tvOutputPlan(uhd, 1920, 1080, listOf(uhd, hd)))
    }

    @Test fun vendorPhysicalSizeCanDifferFromUi() {
        assertEquals(TvOutputPlan(true, videoPlane = true), tvOutputPlan(hd, 3840, 2160, listOf(hd)))
        assertEquals(TvOutputPlan(true, videoPlane = true), tvOutputPlan(hd, 2160, 3840, emptyList()))
    }

    @Test fun usesRealModeIdClosestToCurrentRefresh() {
        val modes = listOf(hd, uhd.copy(id = 9, hz = 24f), uhd, uhd.copy(id = 12, hz = 30f))
        assertEquals(TvOutputPlan(true, 11), tvOutputPlan(hd, 1920, 1080, modes))
    }

    @Test fun decoderOrWideUiAloneDoesNotImplyUhd() {
        assertEquals(TvOutputPlan(false), tvOutputPlan(hd, 1920, 1080, listOf(hd)))
        assertEquals(TvOutputPlan(false), tvOutputPlan(hd, 3840, 1080, listOf(hd, uhd.copy(id = 0))))
    }

    @Test fun pendingModeChangeDoesNotLeaveVideoAtUiResolution() {
        val pending = tvOutputPlan(hd, 1920, 1080, listOf(hd, uhd))
        assertTrue(pending.needsUhdBuffer(0, 0, false))
        val active = tvOutputPlan(uhd, 3840, 2160, listOf(hd, uhd))
        assertTrue(active.needsUhdBuffer(0, 0, false))
        assertTrue(active.needsUhdBuffer(1920, 1080, false))
        assertTrue(active.needsUhdBuffer(3840, 2160, true))
        assertFalse(active.needsUhdBuffer(3840, 2160, false))
    }

    @Test fun independentVideoPlaneUsesUhdButHdOnlySinkReleasesIt() {
        val plane = tvOutputPlan(hd, 3840, 2160, listOf(hd))
        assertTrue(plane.needsUhdBuffer(0, 0, false))
        assertTrue(plane.needsUhdBuffer(1920, 1080, false))
        val hdOnly = tvOutputPlan(hd, 1920, 1080, listOf(hd))
        assertFalse(hdOnly.needsUhdBuffer(1920, 1080, true))
    }

    @Test fun previewWaitsForNewFrameAtFinalUhdSize() {
        val gate = PreviewSurfaceGate(fixedUhd = true)
        repeat(5) { assertFalse(gate.ready(1920, 1080, it, it * 16L)) }
        assertFalse(gate.ready(3840, 2160, 5, 80))
        assertFalse(gate.ready(3840, 2160, 5, 96))
        assertFalse(gate.ready(3840, 2160, 5, 112))
        assertTrue(gate.ready(3840, 2160, 6, 128))
    }

    @Test fun newLayoutAndLostSurfaceRestartTheHandoffCheck() {
        val gate = PreviewSurfaceGate(fixedUhd = false)
        assertFalse(gate.ready(1280, 720, 2, 0))
        assertFalse(gate.ready(1280, 720, 3, 16))
        assertFalse(gate.ready(1920, 1080, 4, 32))
        assertFalse(gate.ready(1920, 1080, 5, 48))
        assertFalse(gate.ready(0, 0, 6, 64))
        assertFalse(gate.ready(1920, 1080, 7, 80))
        assertFalse(gate.ready(1920, 1080, 8, 96))
        assertTrue(gate.ready(1920, 1080, 9, 112))
    }

    @Test fun stuckCountersAndMissingCountersCannotStrandThePreview() {
        val gate = PreviewSurfaceGate(fixedUhd = false)
        repeat(5) { assertFalse(gate.ready(1920, 1080, 10, it * 16L)) }
        assertFalse(gate.ready(0, 0, 10, 250))
        assertTrue(gate.ready(1920, 1080, 10, 250))
        val noCounter = PreviewSurfaceGate(fixedUhd = false)
        assertFalse(noCounter.ready(1920, 1080, null, 0))
        assertFalse(noCounter.ready(1920, 1080, null, 16))
        assertTrue(noCounter.ready(1920, 1080, null, 32))
    }
}
