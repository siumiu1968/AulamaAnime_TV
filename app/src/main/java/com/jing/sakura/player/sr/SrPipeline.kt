package com.jing.sakura.player.sr

import android.content.res.AssetManager
import androidx.annotation.RequiresApi
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Ordered AVC -> GPU -> two parallel JPEG jobs. Only the playback thread touches MediaCodec. */
@RequiresApi(31)
internal class SrPipeline(
    private val assets: AssetManager,
    private val csd: ByteArray,
    private val shared: Boolean = true
) : Closeable {
    class AccessUnit {
        val bytes: ByteBuffer = ByteBuffer.allocateDirect(2 shl 20)
        var pts = 0L
        var epoch = 0L
        var size = 0
        var start = 0L
    }

    class Packet {
        var bytes = ByteArray(0)
        var pts = 0L
        var epoch = 0L
        var size = 0
    }

    private class Picture(val slot: Int, val pts: Long, val epoch: Long)
    private class Job(val slot: SrCompute.Slot) {
        var pts = 0L
        var epoch = 0L
        lateinit var result: Future<Packet>
    }

    @Volatile private var epoch = 0L
    @Volatile private var drained = -1L
    @Volatile private var closed = false
    @Volatile var failure: Throwable? = null
        private set

    private val freeInput = ArrayBlockingQueue<AccessUnit>(INPUT)
    private val access = ArrayBlockingQueue<AccessUnit>(INPUT)
    private val freePictures = ArrayBlockingQueue<Int>(3)
    private val pictures = ArrayBlockingQueue<Picture>(4)
    private val freeOutput = ArrayBlockingQueue<Packet>(PREROLL + SLOTS)
    private val output = ArrayBlockingQueue<Packet>(PREROLL)
    private val producer = thread(name = "TV-SR-Compute", start = false) { produce() }

    fun start() = producer.start()

    fun input(): AccessUnit? = freeInput.poll()?.apply { bytes.clear() }

    fun submit(unit: AccessUnit, size: Int, pts: Long, start: Long) {
        unit.size = size
        unit.pts = pts
        unit.start = start
        unit.epoch = epoch
        access.add(unit)
    }

    fun peek(): Packet? {
        while (true) {
            val packet = output.peek() ?: return null
            if (packet.epoch == epoch) return packet
            consume()
        }
    }

    fun consume() = freeOutput.add(output.remove())
    val buffered: Int get() { peek(); return output.size }
    val complete: Boolean get() = drained == epoch

    // Never block a seek on an in-flight GPU fence. Each stage discards pre-seek work.
    fun flush(held: AccessUnit? = null) {
        epoch++
        if (held != null) freeInput.add(held)
        while (true) freeInput.add(access.poll() ?: break)
        while (true) freeOutput.add(output.poll() ?: break)
    }

    override fun close() {
        closed = true
        producer.interrupt()
    }

    private fun decode(decoder: Long) {
        var generation = -1L
        var cadence = SrCadence()
        var skipped = 0
        val time = LongArray(1)
        while (!closed) {
            val unit = access.take()
            try {
                if (unit.epoch != epoch) continue
                if (generation != unit.epoch) {
                    if (generation >= 0) SrNative.flushDecoder(decoder)
                    generation = unit.epoch
                    cadence = SrCadence()
                    skipped = 0
                }
                // Drain after every packet. FFmpeg may return zero or several pictures,
                // reordered by PTS. A null packet drains delayed B frames at EOS.
                var sent: Boolean
                do {
                    val result = SrNative.send(decoder, unit.bytes, unit.size, unit.pts)
                    check(result >= 0) { "AVC input: $result" }
                    sent = result == 0
                    var received = false
                    while (!closed && epoch == generation) {
                        val slot = freePictures.take()
                        val status = SrNative.receive(decoder, slot, time)
                        if (status != 1) {
                            freePictures.add(slot)
                            check(status == 0 || (unit.size == 0 && status == 2)) { "AVC output: $status" }
                            if (status == 2) pictures.put(Picture(-1, 0, generation))
                            break
                        }
                        received = true
                        skipped = 0
                        if (time[0] < unit.start || generation != epoch) {
                            freePictures.add(slot)
                            continue
                        }
                        check(cadence.accept(time[0])) { "Unsupported AVC timestamps" }
                        pictures.put(Picture(slot, time[0], generation))
                    }
                    if (!received && epoch == generation && !closed) {
                        check(sent && ++skipped < 48) { "AVC decoder stalled" }
                    }
                } while (!sent && epoch == generation && !closed)
            } finally {
                freeInput.add(unit)
            }
        }
    }

    private fun produce() {
        // There must never be two sets of full-size coefficient buffers on a rapid
        // episode switch. The replacement worker waits off the playback thread.
        try {
            singleSession.acquire()
            try {
                if (closed) return
                val decoder = SrNative.openDecoder(csd)
                check(decoder != 0L) { "AVC unavailable" }
                try {
                    SrCompute(shared).use { gpu ->
                        gpu.open(assets)
                        runStages(decoder, gpu)
                    }
                } finally {
                    SrNative.closeDecoder(decoder)
                }
            } finally {
                singleSession.release()
            }
        } catch (error: Throwable) {
            if (!closed && failure == null) failure = error
        }
    }

    private fun runStages(decoder: Long, gpu: SrCompute) {
        repeat(INPUT) { freeInput.add(AccessUnit()) }
        repeat(3) { freePictures.add(it) }
        repeat(PREROLL + SLOTS) { freeOutput.add(Packet()) }
        val idle = ArrayDeque<Job>()
        val computing = ArrayDeque<Job>()
        val encoding = ArrayDeque<Job>()
        repeat(SLOTS) { idle.add(Job(gpu.allocate())) }
        val pooledBytes = AtomicInteger()
        val scratch = object : ThreadLocal<ByteBuffer>() {
            override fun initialValue(): ByteBuffer = ByteBuffer.allocateDirect(MAX_PACKET)
        }
        val encoders = Executors.newFixedThreadPool(WORKERS) { Thread(it, "TV-SR-JPEG") }
        val reader = thread(name = "TV-SR-AVC", start = false) {
            try {
                decode(decoder)
            } catch (error: Throwable) {
                if (!closed && error !is InterruptedException) {
                    failure = error
                    producer.interrupt()
                }
            }
        }

        fun encodeNext() {
            val job = computing.removeFirst()
            job.slot.map()
            val packet = freeOutput.take()
            job.result = encoders.submit<Packet> {
                val direct = checkNotNull(scratch.get())
                direct.clear()
                val n = job.slot.encode(direct)
                // Bound the aggregate heap even on noisy scenes with large JPEGs.
                if (packet.bytes.size < n || packet.bytes.size - n > 512 * 1024) {
                    val capacity = (n + 65535) and -65536
                    val pooled = pooledBytes.addAndGet(capacity - packet.bytes.size)
                    val runtime = Runtime.getRuntime()
                    val free = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
                    check(pooled <= MAX_POOL && free > capacity + HEAP_RESERVE) {
                        "4K preroll memory budget exceeded"
                    }
                    packet.bytes = ByteArray(capacity)
                }
                direct.get(packet.bytes, 0, n)
                packet.size = n
                packet.pts = job.pts
                packet.epoch = job.epoch
                packet
            }
            encoding.add(job)
        }

        fun deliverNext() {
            val job = encoding.removeFirst()
            val packet = job.result.get(3, TimeUnit.SECONDS)
            job.slot.unmap()
            idle.add(job)
            if (packet.epoch == epoch) output.put(packet) else freeOutput.add(packet)
        }

        fun drain() {
            while (computing.isNotEmpty()) encodeNext()
            while (encoding.isNotEmpty()) deliverNext()
        }

        try {
            reader.start()
            while (!closed) {
                val frame = if (computing.isEmpty() && encoding.isEmpty()) pictures.take()
                    else pictures.poll(35, TimeUnit.MILLISECONDS)
                if (frame == null || frame.slot == -1) {
                    drain()
                    if (frame != null) drained = frame.epoch
                    continue
                }
                if (frame.epoch != epoch) {
                    freePictures.add(frame.slot)
                    continue
                }
                if (idle.isEmpty()) deliverNext()
                val job = idle.removeFirst()
                job.pts = frame.pts
                job.epoch = frame.epoch
                job.slot.submit(decoder, frame.slot)
                freePictures.add(frame.slot)
                computing.add(job)
                if (computing.size >= DEPTH) encodeNext()
            }
        } finally {
            reader.interrupt()
            encoders.shutdownNow()
            // Workers own native frame references / mapped buffers until they actually exit.
            while (reader.isAlive || !encoders.isTerminated) {
                try {
                    reader.join()
                    encoders.awaitTermination(1, TimeUnit.SECONDS)
                } catch (_: InterruptedException) { /* keep ownership */ }
            }
        }
    }

    companion object {
        private const val INPUT = 5
        private const val DEPTH = 3
        private const val WORKERS = 2
        private const val SLOTS = DEPTH + WORKERS + 1
        const val MAX_PACKET = 4 shl 20
        private const val MAX_POOL = 64 shl 20
        private const val HEAP_RESERVE = 20 shl 20
        const val PREROLL = SrTiming.PREROLL
        private val singleSession = Semaphore(1, true)
    }
}
