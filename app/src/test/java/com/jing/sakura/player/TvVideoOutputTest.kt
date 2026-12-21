package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Test

class TvVideoOutputTest {
    private val hd = TvDisplayMode(4, 1920, 1080, 59.94f)
    private val uhd = TvDisplayMode(11, 3840, 2160, 60f)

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
}
