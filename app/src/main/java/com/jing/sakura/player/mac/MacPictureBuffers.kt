package com.jing.sakura.player.mac

import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.ArrayDeque

/** One link owns its compressed pictures. Only the valid prefix may leave the buffer. */
internal class Picture(val pts: Long, val sync: Boolean, val data: ByteArray, val length: Int = data.size) {
    fun writeTo(out: DataOutputStream) {
        out.writeLong(pts)
        out.writeInt(length)
        out.write(data, 0, length)
    }

    fun copyTo(destination: ByteBuffer) {
        destination.put(data, 0, length)
    }
}

/** Shared by the socket reader, writer and playback thread. Never wait for a free buffer. */
internal class MacPictureBuffers {
    private val buckets = Array(MAX_POOLED / STEP) { ArrayDeque<ByteArray>() }
    private var idleBytes = 0

    fun take(length: Int): ByteArray {
        if (length !in 1..MAX_POOLED) return ByteArray(length)
        val index = (length - 1) / STEP
        synchronized(this) {
            buckets[index].pollFirst()?.let {
                idleBytes -= it.size
                return it
            }
        }
        return ByteArray((index + 1) * STEP)
    }

    @Synchronized fun recycle(data: ByteArray) {
        if (data.size !in 1..MAX_POOLED || data.size % STEP != 0 || idleBytes + data.size > MAX_IDLE) return
        val bucket = buckets[data.size / STEP - 1]
        if (bucket.size >= MAX_PER_BUCKET) return
        bucket.addFirst(data)
        idleBytes += data.size
    }

    private companion object {
        const val STEP = 8 * 1024
        const val MAX_POOLED = 32 * STEP
        const val MAX_PER_BUCKET = 6
        const val MAX_IDLE = 3 * 1024 * 1024
    }
}
