package com.jing.sakura.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpeedTransitionAudioTest {
    private fun create() = SpeedTransitionAudio().apply {
        configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        flush()
    }

    private fun SpeedTransitionAudio.feed(frames: Int, sample: Int): ShortArray {
        val source = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames) { source.putShort(sample.toShort()).putShort((-sample).toShort()) }
        source.flip()
        queueInput(source)
        val result = output.asShortBuffer()
        assertEquals(frames * 2, result.remaining())
        return ShortArray(result.remaining()).also { result.get(it) }
    }

    @Test fun joinsBothDirectionsAcrossBuffersWithoutShiftingTheClock() {
        val audio = create()
        audio.feed(25, 12000)
        for (speed in listOf(2f, 1f)) {
            val old = if (speed == 2f) 12000 else -12000
            audio.queueEndOfStream()
            audio.pendingSpeed = speed
            audio.flush()
            val samples = audio.feed(15, -old) + audio.feed(90, -old)
            assertEquals(old, samples[0].toInt())
            assertEquals(0, samples[48 * 2].toInt())
            assertEquals(-old, samples[96 * 2].toInt())
            for (i in samples.indices step 2) assertEquals(-samples[i].toInt(), samples[i + 1].toInt())
        }
    }

    @Test fun seeksAndSameRateDrainsAreBitExact() {
        val audio = create()
        val normal = audio.feed(8, 7000)
        audio.feed(5, -12000)
        audio.pendingSpeed = 2f
        audio.flush()
        assertArrayEquals(normal, audio.feed(8, 7000))
        audio.feed(5, -12000)
        audio.queueEndOfStream()
        audio.flush()
        assertArrayEquals(normal, audio.feed(8, 7000))
    }
}
