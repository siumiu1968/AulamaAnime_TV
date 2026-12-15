package com.jing.sakura.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AniLumaTest {
    @Test fun nativeUhdHdrAndUnknownFormatsStayOnTheDecoderSurface() {
        for (mode in Tv4kMode.entries) {
            assertTrue(mode.tvPlan(3840, 2160, false, 24f).bypass)
            assertTrue(mode.tvPlan(1920, 1080, true, 24f).bypass)
            assertTrue(mode.tvPlan(1280, 720, true, 60f).bypass)
            assertTrue(mode.tvPlan(0, -1, false, -1f).bypass)
        }
        assertTrue(Tv4kMode.OFF.tvPlan(1920, 1080, false, 24f).bypass)
    }

    @Test fun modelsUseTheCorrectPixelGridAndPreserveAspectRatio() {
        val full = Tv4kMode.QUALITY.tvPlan(1920, 1080, false, 23.976f)
        val hd = Tv4kMode.QUALITY.tvPlan(1280, 720, false, 30f)
        val classic = Tv4kMode.BALANCED.tvPlan(1440, 1080, false, 25f)
        val scope = Tv4kMode.FAST.tvPlan(1920, 800, false, 24f)
        assertEquals(3840, full.targetWidth)
        assertEquals(2160, full.targetHeight)
        assertEquals(32, full.units)
        assertFalse(full.triple)
        assertFalse(full.fused)
        assertEquals(3840, hd.targetWidth)
        assertEquals(2160, hd.targetHeight)
        assertTrue(hd.triple)
        assertEquals(2880, classic.targetWidth)
        assertEquals(2160, classic.targetHeight)
        assertEquals(16, classic.units)
        assertEquals(3840, scope.targetWidth)
        assertEquals(1600, scope.targetHeight)
        assertEquals(8, scope.units)
    }

    @Test fun saverFusesSubpixelsAndHighFrameRatesAvoidTheUhdBuffer() {
        val saver = Tv4kMode.RESOURCE_SAVER.tvPlan(1920, 1080, false, 24f)
        assertEquals(1920, saver.targetWidth)
        assertEquals(1080, saver.targetHeight)
        assertTrue(saver.fused)
        assertFalse(saver.triple)
        for (mode in Tv4kMode.entries.filter { it.isEnabled }) {
            val fast = mode.tvPlan(1280, 720, false, 59.94f)
            assertEquals(0, fast.units)
            assertEquals(1280, fast.targetWidth)
            assertEquals(720, fast.targetHeight)
            assertFalse(fast.bypass)
        }
    }

    @Test fun menuReflectsBypassOrHighFrameRateWithoutLosingTheNextEpisodePreference() {
        val preference = Tv4kMode.QUALITY
        val hdr = preference.tvPlan(1920, 1080, true, 24f)
        val highRate = preference.tvPlan(1920, 1080, false, 60f)
        val film = preference.tvPlan(1920, 1080, false, 24f)
        assertEquals(Tv4kMode.OFF, preference.displayedFor(hdr))
        assertEquals(Tv4kMode.RESOURCE_SAVER, preference.displayedFor(highRate))
        assertEquals(Tv4kMode.QUALITY, preference.displayedFor(film))
    }

    @Test fun hotSwapRequiresIdenticalInputAndOutputSizes() {
        val full = Tv4kMode.QUALITY.tvPlan(1920, 1080, false, 24f)
        assertTrue(full.canSwapKernel(Tv4kMode.FAST.tvPlan(1920, 1080, false, 24f)))
        assertFalse(full.canSwapKernel(Tv4kMode.BALANCED.tvPlan(1280, 720, false, 24f)))
        assertFalse(full.canSwapKernel(Tv4kMode.RESOURCE_SAVER.tvPlan(1920, 1080, false, 24f)))
        assertFalse(full.canSwapKernel(Tv4kMode.OFF.effectPlan))
    }

    @Test fun onlyRecoverTheKnownPaddedYuvFilteringInset() {
        for ((size, buffer) in listOf(720 to 736, 1080 to 1088)) {
            val matrix = FloatArray(16)
            matrix[0] = 1f
            matrix[5] = -(size - 2f) / buffer
            matrix[13] = (size - 1f) / buffer
            TvTextureCrop.align(matrix, 1920, size)
            assertEquals(-size.toFloat() / buffer, matrix[5], 0.000001f)
            assertEquals(size.toFloat() / buffer, matrix[13], 0.000001f)
            assertEquals(1f, matrix[0], 0f)
        }
        val crop = FloatArray(16)
        crop[0] = 1f
        crop[5] = -718f / 736
        crop[13] = 712f / 736
        val expected = crop.copyOf()
        TvTextureCrop.align(crop, 1280, 720)
        assertArrayEquals(expected, crop, 0f)
    }

    @Test fun stallsSpeedChangesAndOneBusyWindowDoNotTriggerALowerMode() {
        val budget = TvGpuBudget()
        var time = 1L
        fun tick(costMs: Int, fps: Float = 25f): Boolean {
            time += 40_000_000
            return budget.record(time, costMs * 1_000_000L, fps)
        }
        repeat(51) { assertFalse(tick(47)) }
        time += 900_000_000
        repeat(51) { assertFalse(tick(47)) }
        repeat(50) { assertFalse(tick(5)) }
        repeat(50) { assertFalse(tick(44)) }
        assertFalse(tick(60, 0f))
        assertFalse(tick(60, Float.NaN))
        repeat(51) { assertFalse(tick(48, 30f)) }
        repeat(100) { assertFalse(tick(45)) }
        assertTrue(tick(45))
        budget.reset()
        repeat(140) { assertFalse(tick(12)) }
    }

    @Test fun allKernelSizesSelectTheExpectedOutputAttachments() {
        for (units in listOf(8, 16, 32)) {
            for (triple in listOf(false, true)) {
                val shader = AniLumaShaders.residual(units, fused = false, triple = triple)
                assertEquals(triple, shader.contains("#define TRIPLE"))
                assertEquals(triple, shader.contains("out vec4 axial)"))
                assertEquals(units / 4, "vec4 z[0-9]+ = max".toRegex().findAll(shader).count())
                assertFalse(shader.contains("NaN"))
                assertFalse(shader.contains("Infinity"))
            }
        }
    }
}
