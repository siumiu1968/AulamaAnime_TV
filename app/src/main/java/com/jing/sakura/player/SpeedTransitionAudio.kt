package com.jing.sakura.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer

/** The final sample must come from Sonic's output, after its last overlap has drained. */
@UnstableApi
internal class SpeedTransitionChain : DefaultAudioSink.DefaultAudioProcessorChain() {
    private val transition = SpeedTransitionAudio()

    override fun getAudioProcessors(): Array<AudioProcessor> = super.getAudioProcessors() + transition

    override fun applyPlaybackParameters(parameters: PlaybackParameters): PlaybackParameters =
        super.applyPlaybackParameters(parameters).also { transition.pendingSpeed = it.speed }
}

/** Join adjacent playback rates over 2 ms. No frames are added, buffered or dropped. */
@UnstableApi
internal class SpeedTransitionAudio : BaseAudioProcessor() {
    var pendingSpeed = 1f
    private var speed = 1f
    private var format = AudioProcessor.AudioFormat.NOT_SET
    private var last = ShortArray(0)
    private var anchor = ShortArray(0)
    private var hasAudio = false
    private var drained = false
    private var remaining = 0

    override fun onConfigure(input: AudioProcessor.AudioFormat) =
        if (input.encoding == C.ENCODING_PCM_16BIT) input else AudioProcessor.AudioFormat.NOT_SET

    override fun onQueueEndOfStream() {
        drained = hasAudio
    }

    override fun onFlush() {
        // A seek flushes without draining. Never mix in samples from the old position.
        remaining = 0
        if (inputAudioFormat != format) {
            format = inputAudioFormat
            last = ShortArray(format.channelCount.coerceAtLeast(0))
            anchor = ShortArray(last.size)
        } else if (drained && speed != pendingSpeed) {
            last.copyInto(anchor)
            remaining = format.sampleRate / 500
        }
        speed = pendingSpeed
        drained = false
        hasAudio = false
    }

    override fun queueInput(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        val out = replaceOutputBuffer(input.remaining())
        val frames = format.sampleRate / 500
        while (remaining > 0 && input.hasRemaining()) {
            for (channel in anchor.indices) {
                val sample = input.short.toInt()
                val mixed = anchor[channel] * remaining + sample * (frames - remaining)
                out.putShort((mixed / frames).toShort())
            }
            remaining--
        }
        out.put(input)
        out.flip()
        val tail = out.limit() - format.bytesPerFrame
        for (channel in last.indices) last[channel] = out.getShort(tail + channel * 2)
        hasAudio = true
    }
}
