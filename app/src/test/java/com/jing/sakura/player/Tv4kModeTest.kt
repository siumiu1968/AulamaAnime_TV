package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Test

class Tv4kModeTest {
    @Test
    fun qualityModesDegradeOneStepAtATime() {
        assertEquals(Tv4kMode.BALANCED, Tv4kMode.QUALITY.fallback())
        assertEquals(Tv4kMode.FAST, Tv4kMode.BALANCED.fallback())
        assertEquals(Tv4kMode.RESOURCE_SAVER, Tv4kMode.FAST.fallback())
        assertEquals(Tv4kMode.OFF, Tv4kMode.RESOURCE_SAVER.fallback())
        assertEquals(Tv4kMode.OFF, Tv4kMode.OFF.fallback())
    }

    @Test
    fun offModeCompletelyBypassesVideoEffects() {
        val plan = Tv4kMode.OFF.effectPlan

        assertEquals(true, plan.bypass)
        assertEquals(Tv4kEffectStrategy.NONE, plan.strategy)
        assertEquals(0, plan.targetWidth)
        assertEquals(0, plan.targetHeight)
    }

    @Test
    fun enabledModesUseDistinctEffectPlans() {
        assertEquals(Tv4kEffectStrategy.MATRIX, Tv4kMode.RESOURCE_SAVER.effectPlan.strategy)
        assertEquals(2560, Tv4kMode.RESOURCE_SAVER.effectPlan.targetWidth)
        assertEquals(Tv4kEffectStrategy.MATRIX, Tv4kMode.FAST.effectPlan.strategy)
        assertEquals(3840, Tv4kMode.FAST.effectPlan.targetWidth)
        assertEquals(Tv4kEffectStrategy.LINES, Tv4kMode.BALANCED.effectPlan.strategy)
        assertEquals(Tv4kEffectStrategy.LANCZOS, Tv4kMode.QUALITY.effectPlan.strategy)
    }

    @Test
    fun trackConstraintsOnlyPermit2160pFor4kModes() {
        assertEquals(1920, Tv4kMode.OFF.trackConstraint.maxWidth)
        assertEquals(1920, Tv4kMode.RESOURCE_SAVER.trackConstraint.maxWidth)
        assertEquals(3840, Tv4kMode.FAST.trackConstraint.maxWidth)
        assertEquals(2160, Tv4kMode.FAST.trackConstraint.maxHeight)
        assertEquals(3840, Tv4kMode.BALANCED.trackConstraint.maxWidth)
        assertEquals(3840, Tv4kMode.QUALITY.trackConstraint.maxWidth)
        assertEquals(true, Tv4kMode.QUALITY.trackConstraint.maxBitrate > Tv4kMode.BALANCED.trackConstraint.maxBitrate)
    }

    @Test
    fun unsupportedOutputFallsBackToTrueBypass() {
        assertEquals(
            Tv4kMode.OFF,
            Tv4kRuntimePolicy.effectiveMode(
                requested = Tv4kMode.BALANCED,
                supports4kOutput = false,
                isLowRamDevice = false
            )
        )
    }

    @Test
    fun lowRamGoogleTvAvoidsLanczosButKeepsFastMode() {
        assertEquals(
            Tv4kMode.FAST,
            Tv4kRuntimePolicy.effectiveMode(
                requested = Tv4kMode.BALANCED,
                supports4kOutput = true,
                isLowRamDevice = true
            )
        )
    }

    @Test
    fun lowRamGoogleTvDowngradesQualityOneStep() {
        assertEquals(
            Tv4kMode.BALANCED,
            Tv4kRuntimePolicy.effectiveMode(
                requested = Tv4kMode.QUALITY,
                supports4kOutput = true,
                isLowRamDevice = true
            )
        )
    }

    @Test fun expensivePassesAreSkippedForNativeAndExtendedRangeFrames() {
        for (mode in Tv4kMode.entries) {
            assertEquals(true, mode.planFor(3840,2160,false,false).bypass)
            assertEquals(true, mode.planFor(1920,1080,false,true).bypass)
        }
        assertEquals(true, Tv4kMode.RESOURCE_SAVER.planFor(1280,720,true,false).bypass)
        assertEquals(Tv4kEffectStrategy.MATRIX, Tv4kMode.BALANCED.planFor(2560,1440,false,false).strategy)
    }

    @Test fun onlySustainedDropsTriggerDowngrade() {
        val window = DropWindow()
        assertEquals(false, window.overloaded(65000, 40, 60000, Tv4kMode.FAST))
        assertEquals(false, window.overloaded(66000, 14, 1000, Tv4kMode.FAST))
        assertEquals(true, window.overloaded(68000, 11, 2000, Tv4kMode.FAST))
        assertEquals(false, window.overloaded(76000, 1, 1000, Tv4kMode.FAST))
    }
}
