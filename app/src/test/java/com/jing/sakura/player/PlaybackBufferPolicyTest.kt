package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackBufferPolicyTest {
    @Test fun onlyAbandonParallelReadsOnASustainedSlowdown() {
        assertEquals(true, sharedLinkSlowed(640_000, 256_000, 900_000_000))
        assertEquals(false, sharedLinkSlowed(640_000, 256_000, 500_000_000))
        assertEquals(false, sharedLinkSlowed(4_000_000, 20_000, 20_000_000))
    }

    @Test fun repeatedChecksWithinOneStallDoNotCountAsAnotherStall() {
        val policy = PlaybackBufferPolicy()
        assertEquals(900L, policy.thresholdMs(false, 0))
        assertEquals(2_500L, policy.thresholdMs(true, 1_000))
        assertEquals(2_500L, policy.thresholdMs(true, 2_000))
        policy.started()
        assertEquals(5_000L, policy.thresholdMs(true, 4_000))
        policy.started()
        assertEquals(2_500L, policy.thresholdMs(false, 5_000))
        assertEquals(900L, policy.thresholdMs(false, 65_000))
        assertEquals(2_500L, policy.thresholdMs(true, 66_000))
    }

    @Test fun downloadsScaleDownWhenTheConnectionBufferOrMemoryChanges() {
        assertEquals(4, parallelism(300_000, 0, true))
        assertEquals(3, parallelism(600_000, 0, true))
        assertEquals(2, parallelism(1_100_000, 0, true))
        assertEquals(1, parallelism(3_000_000, 0, true))
        assertEquals(2, parallelism(200_000, 8_000, true))
        assertEquals(1, parallelism(200_000, 16_000, true))
        assertEquals(1, parallelism(200_000, 0, false))
    }
}
