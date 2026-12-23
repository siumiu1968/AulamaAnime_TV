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
import android.provider.Settings
import com.jing.sakura.player.PlaybackActivity
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Synthesize a crisp, gentle 18 ms UI focus tick WAV (16-bit mono 44.1 kHz). */
internal fun buildUiTickWavBytes(): ByteArray {
    val sampleRate = 44100
    val samples = (sampleRate * 0.018).roundToInt() // 18 ms
    val pcmBytes = samples * 2
    val out = ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
    out.put("RIFF".toByteArray(Charsets.US_ASCII))
    out.putInt(36 + pcmBytes)
    out.put("WAVE".toByteArray(Charsets.US_ASCII))
    out.put("fmt ".toByteArray(Charsets.US_ASCII))
    out.putInt(16) // PCM chunk size
    out.putShort(1) // PCM format
    out.putShort(1) // mono
    out.putInt(sampleRate)
    out.putInt(sampleRate * 2) // byte rate
    out.putShort(2) // block align
    out.putShort(16) // bits per sample
    out.put("data".toByteArray(Charsets.US_ASCII))
    out.putInt(pcmBytes)
    for (i in 0 until samples) {
        val t = i.toDouble() / sampleRate
        val attack = (t / 0.0014).coerceIn(0.0, 1.0)
        val decay = exp(-t * 260.0)
        val tone = 0.72 * sin(2.0 * PI * 1180.0 * t) + 0.28 * sin(2.0 * PI * 2420.0 * t)
        val v = (attack * decay * tone * 26000.0).roundToInt().coerceIn(-32767, 32767)
        out.putShort(v.toShort())
    }
    return out.array()
}

/** The shared navigation player only contains short, one-shot cues. */
internal object TvAudio {
    private const val TICK_KEY = -1
    private const val POSTER_KEY = -2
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
    private var lastTick = -1000L
    private val release = Runnable { releaseEffects() }

    private fun currentUiActivity(): Activity? =
        TvSession.foreground.value?.takeIf { TvSession.awake.value && it !is PlaybackActivity }

    private fun syncRootSoundPreference(activity: Activity? = TvSession.foreground.value) {
        runCatching { activity?.window?.decorView?.isSoundEffectsEnabled = TvOptions.effects }
    }

    fun foreground(activity: Activity?) {
        handler.removeCallbacks(release)
        syncRootSoundPreference(activity)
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
        syncRootSoundPreference()
        if (!TvOptions.effects) {
            releaseEffects()
            return
        }
        if (!visible && currentUiActivity() != null) visible = true
        if (visible && pool == null) loadEffects()
    }

    fun playOpening() = effect(R.raw.tv_arrival)

    fun movePoster(direction: Int) {
        if (!TvOptions.effects || direction == 0) return
        val context = SakuraApplication.context
        // Both the media pool and the fallback must honour the TV's UI sound switch.
        val enabled = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1)
        }.getOrDefault(1)
        if (enabled == 0) return
        if (pool == null) refresh()
        val sample = samples[POSTER_KEY]
        if (sample != null && sample in ready) {
            val stream = runCatching { pool?.play(sample, 1f, 1f, 1, 0, 1f) }.getOrNull()
            if (stream != null && stream != 0) return
        }
        // Some vendors don't expose their navigation sample to apps.
        val fx = if (direction > 0) AudioManager.FX_FOCUS_NAVIGATION_RIGHT
                 else AudioManager.FX_FOCUS_NAVIGATION_LEFT
        runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.playSoundEffect(fx)
        }
    }

    fun tick() {
        if (!TvOptions.effects) return
        if (!visible) {
            if (currentUiActivity() == null) return
            visible = true
        }
        if (pool == null) {
            loadEffects()
            return
        }
        val sample = samples[TICK_KEY] ?: return
        if (sample !in ready) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTick < 55L) return
        lastTick = now
        runCatching { pool?.play(sample, .38f, .38f, 0, 0, 1f) }
    }

    fun effect(res: Int = R.raw.tv_turn) {
        if (!TvOptions.effects) return
        if (!visible) {
            if (currentUiActivity() == null) return
            visible = true
        }
        if (pool == null) {
            loadEffects()
        }
        val sample = samples[res] ?: run {
            pending = res
            return
        }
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
            R.raw.tv_arrival -> .65f
            R.raw.tv_turn -> .50f
            R.raw.tv_login -> .56f
            R.raw.tv_favorite -> .54f
            else -> .54f
        }
        val stream = runCatching { pool?.play(sample, gain, gain, 1, 0, 1f) }.getOrNull()
        if (res == R.raw.tv_arrival) arrivalStream = stream ?: 0
    }

    private fun ensureTickFile(context: Context): File? = runCatching {
        val file = File(context.cacheDir, "tv_ui_tick_v1.wav")
        if (!file.exists() || file.length() < 128L) {
            file.writeBytes(buildUiTickWavBytes())
        }
        file
    }.getOrNull()

    private fun loadEffects() {
        runCatching {
            // Use USAGE_MEDIA so TV HDMI and Bluetooth A2DP route UI audio at consistent
            // audible volume instead of Android TV's attenuated STREAM_SYSTEM fast track.
            val sound = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            ).build()
            pool = sound
            sound.setOnLoadCompleteListener { source, sample, status ->
                handler.post {
                    if (source === pool && status == 0) {
                        ready.add(sample)
                        val queued = pending
                        if (queued != null && samples[queued] == sample) {
                            effect(queued)
                        }
                    }
                }
            }
            for (res in listOf(R.raw.tv_arrival, R.raw.tv_turn, R.raw.tv_language, R.raw.tv_star, R.raw.tv_login, R.raw.tv_favorite)) {
                val sample = sound.load(SakuraApplication.context, res, 1)
                if (sample != 0) samples[res] = sample
            }
            // Reuse the TV's own focus sound on the same output as our other UI cues.
            // The system stream can be heavily attenuated on Bluetooth outputs.
            for (path in listOf("/product/media/audio/ui/Effect_Tick.ogg", "/system/media/audio/ui/Effect_Tick.ogg")) {
                val sample = runCatching { if (File(path).canRead()) sound.load(path, 1) else 0 }.getOrDefault(0)
                if (sample > 0) {
                    samples[POSTER_KEY] = sample
                    break
                }
            }
            ensureTickFile(SakuraApplication.context)?.let { tickFile ->
                val sample = sound.load(tickFile.absolutePath, 1)
                if (sample != 0) samples[TICK_KEY] = sample
            }
        }.onFailure { releaseEffects() }
    }

    private fun releaseEffects() {
        if (arrivalStream != 0) {
            runCatching { pool?.stop(arrivalStream) }
            arrivalStream = 0
        }
        runCatching { pool?.release() }
        pool = null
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
