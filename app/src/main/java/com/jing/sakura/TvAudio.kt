package com.jing.sakura

import android.app.Activity
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jing.sakura.player.PlaybackActivity
import java.io.DataInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The shared navigation player only contains short, one-shot cues. */
internal object TvAudio {
    private val handler = Handler(Looper.getMainLooper())
    private var pool: SoundPool? = null
    private val samples = mutableMapOf<Int, Int>()
    private val ready = mutableSetOf<Int>()
    private var pending: Int? = null
    private var arrivalStream = 0
    private var previousPage: String? = null
    private var visible = false
    private var lastCue = 0
    private var lastEffect = -1000L
    private val release = Runnable { releaseEffects() }

    fun foreground(activity: Activity?) {
        handler.removeCallbacks(release)
        visible = activity != null && activity !is PlaybackActivity
        if (!visible) {
            pool?.autoPause()
            pending = null
            if (activity == null) handler.postDelayed(release, 650) else releaseEffects()
            return
        }
        val page = activity?.javaClass?.name
        val turn = previousPage != null && previousPage != page
        previousPage = page
        refresh()
        if (turn) effect()
    }

    fun refresh() {
        if (!TvOptions.effects) releaseEffects()
        else if (visible && pool == null) loadEffects()
    }

    fun playOpening() = effect(R.raw.tv_arrival)

    fun effect(res: Int = R.raw.tv_turn) {
        if (!visible || !TvOptions.effects) return
        val sample = samples[res] ?: return
        if (sample !in ready) {
            pending = res
            return
        }
        pending = null
        val now = SystemClock.elapsedRealtime()
        if (res == lastCue && now - lastEffect < 155L) return
        lastCue = res
        lastEffect = now
        if (arrivalStream != 0) {
            pool?.stop(arrivalStream)
            arrivalStream = 0
        }
        val gain = when (res) {
            R.raw.tv_arrival -> .38f
            R.raw.tv_turn -> .14f
            R.raw.tv_login -> .22f
            R.raw.tv_favorite -> .20f
            else -> .24f
        }
        val stream = runCatching { pool?.play(sample, gain, gain, 1, 0, 1f) }.getOrNull()
        if (res == R.raw.tv_arrival) arrivalStream = stream ?: 0
    }

    private fun loadEffects() {
        runCatching {
            val sound = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            ).build()
            pool = sound
            sound.setOnLoadCompleteListener { source, sample, status ->
                if (source === pool && status == 0) {
                    ready.add(sample)
                    pending?.let { if (samples[it] == sample) effect(it) }
                }
            }
            for (res in listOf(R.raw.tv_arrival, R.raw.tv_turn, R.raw.tv_language, R.raw.tv_star, R.raw.tv_login, R.raw.tv_favorite)) {
                val sample = sound.load(SakuraApplication.context, res, 1)
                if (sample != 0) samples[res] = sample
            }
        }.onFailure { releaseEffects() }
    }

    private fun releaseEffects() {
        pool?.release()
        pool = null
        arrivalStream = 0
        pending = null
        ready.clear()
        samples.clear()
    }
}

/** Owned by the setup and sign-in flow. No decoder restart, padding or seek at the loop point. */
@Suppress("DEPRECATION")
internal class SetupMusic(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var track: AudioTrack? = null
    private var focused = false
    private var gain = 0f
    private var ducked = false
    private val focusChange = AudioManager.OnAudioFocusChangeListener { change ->
        val player = track ?: return@OnAudioFocusChangeListener
        ducked = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> { setGain(gain); player.play() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setGain(gain)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> player.pause()
            AudioManager.AUDIOFOCUS_LOSS -> stop()
        }
    }

    suspend fun start() {
        val manager = audio ?: return
        if (track != null) stop()
        if (manager.isMusicActive) return
        ducked = false
        val pcm = withContext(Dispatchers.IO) {
            // AssetInputStream reports the full remaining length of this packaged loop.
            // Read once into the buffer passed to AudioTrack instead of copying it twice.
            DataInputStream(app.resources.openRawResource(R.raw.tv_meadow)).use { input ->
                val bytes = ByteArray(input.available())
                input.readFully(bytes)
                check(bytes.isNotEmpty() && input.read() == -1)
                bytes
            }
        }
        val player = AudioTrack(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            AudioFormat.Builder().setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
            pcm.size, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE
        )
        track = player
        if (player.write(pcm, 0, pcm.size) != pcm.size ||
            player.setLoopPoints(0, pcm.size / 2, -1) != AudioTrack.SUCCESS) return stop()
        focused = manager.requestAudioFocus(focusChange, AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focused) return stop()
        setGain(0f)
        player.play()
        repeat(20) { step ->
            delay(36)
            if (track !== player) return
            setGain(.065f * (step + 1) / 20f)
        }
    }

    suspend fun fadeOut() {
        val player = track ?: return
        val level = gain
        for (step in 9 downTo 0) {
            if (track !== player) return
            setGain(level * step / 10f)
            delay(16)
        }
        stop()
    }

    private fun setGain(level: Float) {
        gain = level
        track?.setVolume(if (ducked) level * .18f else level)
    }

    fun stop() {
        val current = track
        track = null
        if (focused) runCatching { audio?.abandonAudioFocus(focusChange) }
        focused = false
        current?.release()
    }
}
