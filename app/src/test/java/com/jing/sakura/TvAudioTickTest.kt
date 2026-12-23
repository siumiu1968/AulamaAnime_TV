package com.jing.sakura

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvAudioTickTest {

    @Test
    fun synthesizedTickWavHasValidHeaderAndAudibleImpulse() {
        val wav = buildUiTickWavBytes()
        assertTrue("WAV too small: ${wav.size}", wav.size > 44)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(wav.size - 8, buf.getInt(4))
        assertEquals(1, buf.getShort(20).toInt()) // PCM
        assertEquals(1, buf.getShort(22).toInt()) // mono
        assertEquals(44100, buf.getInt(24)) // sample rate
        assertEquals(16, buf.getShort(34).toInt()) // 16-bit
        val dataBytes = buf.getInt(40)
        assertEquals(wav.size - 44, dataBytes)

        var peak = 0
        for (offset in 44 until wav.size step 2) {
            peak = maxOf(peak, abs(buf.getShort(offset).toInt()))
        }
        assertTrue("Expected audible peak > 10000, got $peak", peak > 10000)
        assertTrue("Expected no clipping, got $peak", peak <= 32767)
    }
}
