package com.jing.sakura.player.mac

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MacPictureBuffersTest {
    @Test fun reusedPacketNeverWritesThePreviousFramesTail() {
        val buffers = MacPictureBuffers()
        val original = buffers.take(31_000).apply { fill(95) }
        buffers.recycle(original)
        val shorter = buffers.take(29_000)
        assertSame(original, shorter)
        shorter.fill(7, 0, 29_000)
        val packet = Picture(42, true, shorter, 29_000)

        val wire = ByteArrayOutputStream()
        packet.writeTo(DataOutputStream(wire))
        val expected = ByteArray(29_000) { 7 }
        assertArrayEquals(ByteBuffer.allocate(12 + expected.size).putLong(42)
            .putInt(expected.size).put(expected).array(), wire.toByteArray())
        val codec = ByteBuffer.allocate(expected.size)
        packet.copyTo(codec)
        assertArrayEquals(expected, codec.array())
    }

    @Test fun outstandingPicturesAreNotSharedAndLargeKeyframesAreNotCached() {
        val buffers = MacPictureBuffers()
        val pending = buffers.take(64_000)
        assertNotSame(pending, buffers.take(64_000))
        val keyframe = buffers.take(512 * 1024)
        assertEquals(512 * 1024, keyframe.size)
        buffers.recycle(keyframe)
        assertNotSame(keyframe, buffers.take(512 * 1024))
        assertEquals(0, buffers.take(0).size)
    }

    @Test fun retainedStorageIsBoundedAcrossSizes() {
        val buffers = MacPictureBuffers()
        val pictures = (1..32).flatMap { size -> List(8) { buffers.take(size * 8192) } }
        pictures.forEach(buffers::recycle)
        val reused = pictures.map { buffers.take(it.size) }.filter { it in pictures }
        assertTrue(reused.isNotEmpty())
        assertTrue(reused.sumOf { it.size } <= 3 * 1024 * 1024)
    }
}
