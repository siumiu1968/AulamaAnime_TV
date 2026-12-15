package com.jing.sakura

import org.junit.Assert.assertEquals
import org.junit.Test

class PosterCacheLimitTest {
    private val mib = 1024L * 1024L

    @Test fun capsBothEditionsAndScalesDownOnAFullDevice() {
        assertEquals(48 * mib, posterCacheLimit(8_192 * mib, compact = true))
        assertEquals(128 * mib, posterCacheLimit(8_192 * mib, compact = false))
        for (compact in listOf(true, false)) {
            assertEquals(8 * mib, posterCacheLimit(256 * mib, compact))
            assertEquals(mib, posterCacheLimit(0L, compact))
        }
    }
}
