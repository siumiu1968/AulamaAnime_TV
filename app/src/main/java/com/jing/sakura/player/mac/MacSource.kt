package com.jing.sakura.player.mac

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import com.jing.sakura.player.sr.SrSupport
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
internal fun ExoPlayer.switchMacSource(
    original: MediaSource,
    ticket: MacTicket?,
    config: MacAssistConfig = MacAssistConfig.DEFAULT,
) {
    val position = currentPosition.coerceAtLeast(0)
    val resume = playWhenReady
    setMediaSource(if (ticket != null) MacSource(original, ticket, config) else original, position)
    prepare()
    playWhenReady = resume
}

/** Reuse the episode's original loader, authorization, audio, text and timeline.
 * Media3 still owns rendering and sync. Only the selected clear AVC stream changes. */
@UnstableApi
internal class MacSource(
    source: MediaSource,
    private val ticket: MacTicket,
    private val config: MacAssistConfig = MacAssistConfig.DEFAULT,
) : WrappingMediaSource(source) {
    private val route = MacRoute(config).also { ticket.route = it }
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long) =
        Period(super.createPeriod(id, allocator, startPositionUs), ticket, route)
    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        val period = mediaPeriod as Period
        period.close()
        super.releasePeriod(period.child)
    }

    class Period(
        val child: MediaPeriod,
        private val ticket: MacTicket,
        private val route: MacRoute,
    ) : MediaPeriod by child {
        private var video: MacStream? = null
        override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
            child.prepare(object : MediaPeriod.Callback {
                override fun onPrepared(period: MediaPeriod) = callback.onPrepared(this@Period)
                override fun onContinueLoadingRequested(source: MediaPeriod) =
                    callback.onContinueLoadingRequested(this@Period)
            },positionUs)
        }

        override fun selectTracks(selections: Array<out ExoTrackSelection?>, mayRetainStreamFlags: BooleanArray,
            streams: Array<out SampleStream?>, streamResetFlags: BooleanArray, positionUs: Long): Long {
            @Suppress("UNCHECKED_CAST")
            val target = streams as Array<SampleStream?>
            val old = video
            target.indices.forEach { i -> if (target[i] === old) target[i] = old?.upstream }
            val result = child.selectTracks(selections, mayRetainStreamFlags, target, streamResetFlags,positionUs)
            video = null
            val protectedTracks = selections.filterNotNull().any { !SrSupport.clear(it.selectedFormat) }
            for (i in target.indices) {
                val sample = target[i] ?: continue
                if (selections[i]?.trackGroup?.type != C.TRACK_TYPE_VIDEO) continue
                video = if (old?.upstream === sample && old.protectedTracks == protectedTracks) old.also { if (streamResetFlags[i]) it.reset() }
                        else MacStream(sample, ticket, route, protectedTracks)
                target[i] = video
            }
            if (old !== video) old?.reset()
            return result
        }

        override fun seekToUs(positionUs: Long): Long {
            video?.reset()
            return child.seekToUs(positionUs)
        }
        override fun readDiscontinuity(): Long = child.readDiscontinuity().also {
            if (it != C.TIME_UNSET) video?.reset()
        }
        fun close() { video?.reset(); video = null }
    }
}

/** Publish a slider change only across a decoder flush. A previously queued frame
 * must always be described by the format under which it was encoded. */
internal class MacRoute(initial: MacAssistConfig) {
    @Volatile var requested = initial
    @Volatile var applied = initial
        private set
    fun onReset(): MacAssistConfig = requested.also { applied = it }
}

@UnstableApi
internal class UnsupportedMacTrack : IOException("Source cannot use Mac assistance")

internal class MacStream(
    val upstream: SampleStream,
    private val ticket: MacTicket,
    private val route: MacRoute,
    val protectedTracks: Boolean = false,
) : SampleStream {
    private var assistConfig = route.onReset()
    private var requireFormat = true
    private val holder = FormatHolder()
    private val input = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private var client: MacLink? = null
    private var source: Format? = null
    private var output: Format? = null
    private var error: IOException? = null
    private var eos = false

    fun reset() {
        client?.close()
        client = null
        source = null
        assistConfig = route.onReset()
        requireFormat = true
        output = null
        error = null
        eos = false
    }

    private fun pump() {
        if (eos || error != null) return
        try {
            // Limit work per render() and never hold a codec buffer while waiting on Wi-Fi.
            for (attempt in 0 until 6) {
                if (client?.room() == false) break
                input.clear()
                holder.clear()
                val flags = if (source == null) SampleStream.FLAG_REQUIRE_FORMAT else 0
                when (upstream.readData(holder, input, flags)) {
                    C.RESULT_FORMAT_READ -> {
                        val format = holder.format ?: throw IOException()
                        if (protectedTracks || !SrSupport.macVideo(format) || holder.drmSession != null) throw UnsupportedMacTrack()
                        if (client != null && source?.initializationDataEquals(format) != true) throw IOException()
                        source = format
                    }
                    C.RESULT_BUFFER_READ -> {
                        if (input.isEncrypted) throw UnsupportedMacTrack()
                        // A cancelled seek may deliver only a format. Keep the prepared
                        // channel for the first seek that actually produces samples.
                        if (client == null) {
                            val format = source ?: throw IOException()
                            val config = format.initializationData.fold(ByteArray(0)) { all, bytes -> all + bytes }
                            if (config.size !in 1..65536) throw IOException()
                            val rateToken = SrSupport.macRateToken(format.frameRate)
                            val headerWord = assistConfig.packHeaderWord(rateToken, ticket.hdrHd)
                            Log.i(
                                "Mac4K",
                                "Opening MacLink: ${format.sampleMimeType} ${format.width}x${format.height} " +
                                    "fps=${format.frameRate} 4k=${assistConfig.upscale} hdr=${assistConfig.hdr} " +
                                    "word=0x${headerWord.toUInt().toString(16)} cfg=${config.size}B"
                            )
                            ticket.lastFrameMs = SystemClock.elapsedRealtime()
                            client = MacLink(ticket, config, headerWord)
                        }
                        val link = client ?: throw IOException()
                        if (input.isEndOfStream) link.submit(Picture(0,false,ByteArray(0)))
                        else {
                            val data = input.data ?: throw IOException()
                            if (data.position() !in 1..4194304) throw IOException()
                            val length = data.position()
                            val bytes = link.buffers.take(length)
                            data.flip()
                            data.get(bytes, 0, length)
                            link.submit(Picture(input.timeUs, input.isKeyFrame, bytes, length))
                        }
                    }
                    else -> break
                }
            }
            client?.checkProgress(SystemClock.elapsedRealtime())
        } catch (e: Exception) {
            client?.close()
            error = IOException("Mac video unavailable",e)
        }
    }

    override fun isReady(): Boolean {
        if (!assistConfig.isEnabled) return upstream.isReady
        pump()
        // readData refuses queued frames after a link failure. Reporting those
        // frames as ready prevents Media3 from polling maybeThrowError().
        return error == null && (eos || client?.next(true) != null)
    }
    override fun maybeThrowError() {
        error?.let { throw it }
        upstream.maybeThrowError()
    }

    override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
        if (!assistConfig.isEnabled) {
            val flags = if (requireFormat) readFlags or SampleStream.FLAG_REQUIRE_FORMAT else readFlags
            return upstream.readData(formatHolder, buffer, flags).also {
                if (it == C.RESULT_FORMAT_READ) requireFormat = false
            }
        }
        pump()
        if (error != null) return C.RESULT_NOTHING_READ
        val link = client ?: return C.RESULT_NOTHING_READ
        val config = link.setup ?: return C.RESULT_NOTHING_READ
        if (output == null || readFlags and SampleStream.FLAG_REQUIRE_FORMAT != 0) {
            val color = if (assistConfig.hdr.isEnabled) {
                // Same mastering display and content light levels as the PQ encoder's SEI.
                val hdr = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN).put(0)
                for (field in intArrayOf(35400, 14600, 8500, 39850, 6550, 2300, 15635, 16450, 400, 50, 395, 0))
                    hdr.putShort(field.toShort())
                ColorInfo.Builder()
                    .setHdrStaticInfo(hdr.array())
                    .setColorSpace(C.COLOR_SPACE_BT2020)
                    .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                    .setColorRange(C.COLOR_RANGE_LIMITED)
                    .setLumaBitdepth(10)
                    .setChromaBitdepth(10)
                    .build()
            } else {
                // 10-bit BT.709 SDR keeps the TV in its SDR picture mode with zero color shift.
                ColorInfo.Builder()
                    .setColorSpace(C.COLOR_SPACE_BT709)
                    .setColorTransfer(C.COLOR_TRANSFER_SDR)
                    .setColorRange(C.COLOR_RANGE_LIMITED)
                    .setLumaBitdepth(10)
                    .setChromaBitdepth(10)
                    .build()
            }
            val stream = assistConfig.videoStream(ticket.hdrHd)
            val format = checkNotNull(source).buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265)
                .setCustomData(stream).setWidth(stream.width).setHeight(stream.height)
                .setCodecs(if (stream == MacVideoStream.HDR_HD) null else "hvc1.2.4.L153.B0")
                .setColorInfo(color).setInitializationData(listOf(config)).setMaxInputSize(4194304)
                .setAverageBitrate(55000000).setPeakBitrate(75000000).build()
            val modeDesc = if (assistConfig.hdr.isEnabled) "BT2020 ST2084 HDR10" else "BT709 10-bit SDR"
            Log.i("Mac4K", "Received HEVC setup (${config.size}B) -> ${format.width}x${format.height} Main10 $modeDesc")
            ticket.lastFrameMs = SystemClock.elapsedRealtime()
            output = format
            formatHolder.format = format
            formatHolder.drmSession = null
            return C.RESULT_FORMAT_READ
        }
        val peek = readFlags and SampleStream.FLAG_PEEK != 0
        val picture = if (eos) null else link.next(peek) ?: return C.RESULT_NOTHING_READ
        if (picture == null || picture.length == 0) {
            if (!peek) eos = true
            buffer.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
        } else {
            if (!peek) ticket.lastFrameMs = SystemClock.elapsedRealtime()
            buffer.timeUs = picture.pts
            buffer.setFlags(if (picture.sync) C.BUFFER_FLAG_KEY_FRAME else 0)
            if (readFlags and SampleStream.FLAG_OMIT_SAMPLE_DATA == 0) {
                buffer.ensureSpaceForWrite(picture.length)
                picture.copyTo(buffer.data!!)
            }
            // A peek still belongs to the queue, including when sample data is omitted.
            if (!peek) link.buffers.recycle(picture.data)
        }
        return C.RESULT_BUFFER_READ
    }

    // No safe in-place drop across reference frames. Explicit seeks recreate the link.
    override fun skipData(positionUs: Long) = if (assistConfig.isEnabled) 0 else upstream.skipData(positionUs)
}
