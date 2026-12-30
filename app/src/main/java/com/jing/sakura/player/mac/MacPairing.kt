package com.jing.sakura.player.mac

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.player.sr.SrSupport
import java.net.Socket
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class Mac4kLevel(val code: Int) {
    OFF(0),
    FAST(1),
    BALANCED(2),
    QUALITY(3);

    val isEnabled: Boolean get() = this != OFF

    companion object {
        fun fromCode(code: Int): Mac4kLevel = entries.firstOrNull { it.code == code } ?: OFF
    }
}

internal enum class MacHdrLevel(val code: Int) {
    OFF(0),
    LOW(1),
    MEDIUM(2),
    HIGH(3);

    val isEnabled: Boolean get() = this != OFF

    companion object {
        fun fromCode(code: Int): MacHdrLevel = entries.firstOrNull { it.code == code } ?: OFF
    }
}

internal enum class MacWarmth(val code: Int) {
    ORIGINAL(0), MILD(1), WARM(2);
    companion object {
        fun fromCode(code: Int) = entries.firstOrNull { it.code == code } ?: ORIGINAL
    }
}

internal data class MacAssistConfig(
    val upscale: Mac4kLevel = Mac4kLevel.OFF,
    val hdr: MacHdrLevel = MacHdrLevel.OFF,
    val warmth: MacWarmth = MacWarmth.ORIGINAL,
) {
    val isEnabled: Boolean get() = upscale.isEnabled || hdr.isEnabled

    fun forDisplay(hdr10: Boolean) = if (hdr10) this else copy(hdr = MacHdrLevel.OFF)

    fun videoStream(hdrHd: Boolean) = when {
        upscale.isEnabled -> MacVideoStream.UPSCALED
        hdr.isEnabled && hdrHd -> MacVideoStream.HDR_HD
        else -> MacVideoStream.LEGACY_HDR
    }

    /**
     * Wire header word matching macOS `TVFullHdrEngine.swift`:
     * - bits 29..30: optional HDR warmth, ignored by earlier explicit-mode engines
     * - bit 28 (0x1000_0000): explicit mode flag
     * - bits 24..27: hdrCode (0..3)
     * - bits 20..23: upscaleCode (0..3), or 8 for negotiated HDR-only HD
     * - bits 0..19: rateToken (1000, 1001, or 12000..120000)
     */
    fun packHeaderWord(rateToken: Int, hdrHd: Boolean = false): Int {
        val mode = if (videoStream(hdrHd) == MacVideoStream.HDR_HD) 8 else upscale.code
        val rate = rateToken and 0x000F_FFFF
        return EXPLICIT_MODE_BIT or
            ((if (hdr.isEnabled) warmth.code else 0) shl 29) or
            ((hdr.code and 0x0F) shl 24) or
            ((mode and 0x0F) shl 20) or
            rate
    }

    companion object {
        const val EXPLICIT_MODE_BIT = 1 shl 28
        val DEFAULT = MacAssistConfig()
    }
}

internal enum class MacSwitch { WAIT, APPLY, CANCEL, UNSUPPORTED }

/** ExoPlayer removes the track formats while replacing a source or seeking. */
internal inline fun MacAssistConfig.switchAction(state: Int, hasVideo: Boolean, eligible: () -> Boolean): MacSwitch =
    when {
        !isEnabled -> MacSwitch.APPLY
        state == Player.STATE_BUFFERING -> MacSwitch.WAIT
        state != Player.STATE_READY -> MacSwitch.CANCEL
        !hasVideo -> MacSwitch.WAIT
        eligible() -> MacSwitch.APPLY
        else -> MacSwitch.UNSUPPORTED
    }

internal enum class MacConnectionIssue { SIGN_IN, NOT_FOUND, ACCOUNT, PAIRING, REVOKED, SOURCE, INTERRUPTED,
    PAIR_LIMIT, CONNECTION_LIMIT, PAUSED, STANDBY, BUSY, HANDED_OFF
}

internal class MacAdmissionException(val issue: MacConnectionIssue) : java.io.IOException(issue.name)

internal fun requireMacAdmission(reply: Int) {
    val issue = when (reply) {
        1 -> return
        3 -> MacConnectionIssue.PAIR_LIMIT
        4 -> MacConnectionIssue.CONNECTION_LIMIT
        5 -> MacConnectionIssue.PAUSED
        6 -> MacConnectionIssue.STANDBY
        7 -> MacConnectionIssue.BUSY
        8 -> MacConnectionIssue.HANDED_OFF
        else -> throw java.io.IOException("Invalid Mac admission response")
    }
    throw MacAdmissionException(issue)
}

internal val MacConnectionIssue.isAdmissionIssue: Boolean
    get() = this == MacConnectionIssue.PAIR_LIMIT || this == MacConnectionIssue.CONNECTION_LIMIT ||
        this == MacConnectionIssue.PAUSED || this == MacConnectionIssue.STANDBY || this == MacConnectionIssue.BUSY ||
        this == MacConnectionIssue.HANDED_OFF

internal sealed interface MacControl {
    data class Local(
        val paired: Boolean,
        val issue: MacConnectionIssue?,
        val connect: () -> Unit,
    ) : MacControl

    data class Connecting(val code: String?, val cancel: () -> Unit) : MacControl

    data class Connected(
        val processing: Boolean,
        val config: MacAssistConfig,
        val hdrSupported: Boolean,
        val onConfigChange: (MacAssistConfig) -> Unit,
        val disconnect: () -> Unit,
        val unsupported: Boolean = false,
    ) : MacControl
}

internal enum class MacPairStatus { UNPAIRED, CHECKING, UNVERIFIED, PAIRED, CONNECTED }

// Unknown replies, EOF and timeouts never revoke a local pairing. An older Mac
// may understand status checks but have no support for TV-initiated removal.
internal fun pairingStatus(reply: Int?, remove: Boolean = false): MacPairStatus = when {
    remove -> if (reply == 1) MacPairStatus.UNPAIRED else MacPairStatus.UNVERIFIED
    reply == 0 -> MacPairStatus.UNPAIRED
    reply == 1 -> MacPairStatus.PAIRED
    reply == 2 -> MacPairStatus.CONNECTED
    else -> MacPairStatus.UNVERIFIED
}

internal object MacPairingStore {
    private const val KEY_PREFER_LOCAL = "prefer_local_4k"
    fun prefersLocal(context: Context) = store(context).getBoolean(KEY_PREFER_LOCAL, false)
    fun setLocalPreference(context: Context, local: Boolean) {
        store(context).edit().putBoolean(KEY_PREFER_LOCAL, local).apply()
    }
    private const val KEY_MAC_4K_LEVEL = "mac_assist_4k_level"
    private const val KEY_MAC_HDR_LEVEL = "mac_assist_hdr_level"
    private const val KEY_MAC_WARMTH = "mac_assist_hdr_warmth"
    private val pinPattern = Regex("[0-9a-f]{48}")
    fun store(context: Context) = context.getSharedPreferences("aniluma", Context.MODE_PRIVATE)
    fun slot(email: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(email.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun bound(context: Context, email: String): String? =
        if (email.isBlank()) null else store(context).getString(slot(email), null)?.takeIf(pinPattern::matches)
    fun isBound(context: Context, email: String): Boolean = bound(context, email) != null
    fun forget(context: Context, email: String) {
        if (email.isNotBlank()) {
            store(context).edit().remove(slot(email)).apply()
            MacStandby.clear()
        }
    }
    private val statusRequests = Mutex()

    @RequiresApi(34)
    suspend fun reconcile(context: Context, auth: AulamaAuthRepository, email: String): Boolean {
        val pin = bound(context, email) ?: return false
        return verify(context, auth, email, pin) == MacPairStatus.UNPAIRED
    }

    @RequiresApi(34)
    suspend fun verify(context: Context, auth: AulamaAuthRepository, email: String, pin: String,
                       remove: Boolean = false): MacPairStatus = statusRequests.withLock {
        val session = auth.session.value?.takeIf { !it.isExpired() && it.account.email == email }
            ?: return@withLock MacPairStatus.UNVERIFIED
        fun current() = auth.session.value?.accessToken == session.accessToken &&
            bound(context, email) == pin && auth.regionBlock.value == null
        if (!current()) return@withLock MacPairStatus.UNVERIFIED
        if (!remove && MacStandby.verifyChannel(context, session.accessToken, pin)) {
            return@withLock if (current()) MacPairStatus.CONNECTED else MacPairStatus.UNVERIFIED
        }
        val result = try {
            val endpoint = discoverMac(context, pin)
            if (!current()) return@withLock MacPairStatus.UNVERIFIED
            val reply = withContext(Dispatchers.IO) {
                endpoint.pairingReply(remove) { auth.assistKey(session, it) }
            }
            pairingStatus(reply, remove)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            MacPairStatus.UNVERIFIED
        }
        currentCoroutineContext().ensureActive()
        if (!current()) return@withLock MacPairStatus.UNVERIFIED
        if (result == MacPairStatus.UNPAIRED) {
            forget(context, email)
            Log.i("Mac4K", "Mac confirmed pairing removal")
        }
        result
    }

    fun loadConfig(context: Context): MacAssistConfig {
        val prefs = store(context)
        return MacAssistConfig(
            upscale = Mac4kLevel.fromCode(prefs.getInt(KEY_MAC_4K_LEVEL, MacAssistConfig.DEFAULT.upscale.code)),
            hdr = MacHdrLevel.fromCode(prefs.getInt(KEY_MAC_HDR_LEVEL, MacHdrLevel.OFF.code)),
            warmth = MacWarmth.fromCode(prefs.getInt(KEY_MAC_WARMTH, MacWarmth.ORIGINAL.code)),
        )
    }
    fun saveConfig(context: Context, config: MacAssistConfig) {
        store(context).edit()
            .putInt(KEY_MAC_4K_LEVEL, config.upscale.code)
            .putInt(KEY_MAC_HDR_LEVEL, config.hdr.code)
            .putInt(KEY_MAC_WARMTH, config.warmth.code)
            .apply()
    }
}

@UnstableApi
internal class MacPairing(private val auth: AulamaAuthRepository) {
    private val handshake = Mutex()

    @RequiresApi(34)
    suspend fun reconcile(context: Context): Boolean = handshake.withLock {
        val email = auth.session.value?.account?.email ?: return false
        MacPairingStore.reconcile(context, auth, email)
    }

    private var job: Job? = null
    @Volatile private var socket: Socket? = null
    var code by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun cancel() {
        job?.cancel()
        job = null
        runCatching { socket?.close() }
        socket = null
        code = null
        busy = false
    }

    fun current() = auth.session.value?.takeUnless { it.isExpired() || auth.regionBlock.value != null }?.accessToken

    private fun store(context: Context) = MacPairingStore.store(context)
    private fun slot(email: String) = MacPairingStore.slot(email)

    fun bound(context: Context): String? {
        val email = auth.session.value?.takeUnless { it.isExpired() }?.account?.email ?: return null
        return MacPairingStore.bound(context, email)
    }

    fun forget(context: Context) {
        cancel()
        auth.session.value?.account?.email?.let { MacPairingStore.forget(context, it) }
    }

    fun supportsHdr10(display: Display): Boolean =
        Build.VERSION.SDK_INT >= 34 &&
            display.mode.supportedHdrTypes.contains(Display.HdrCapabilities.HDR_TYPE_HDR10)

    fun eligible(player: ExoPlayer, display: Display, requireHdr: Boolean = false, macActive: Boolean = false): Boolean {
        if (Build.VERSION.SDK_INT < 34 || !supportsMacSpeed(player.playbackParameters.speed) ||
            player.isPlayingAd || player.currentMediaItem?.localConfiguration?.drmConfiguration != null) return false
        if (requireHdr && !supportsHdr10(display)) return false
        val format = player.videoFormat ?: return false
        // During a live mode change ExoPlayer reports the Mac's output. MacSource
        // still validates every upstream format and rejects DRM before sending.
        val macOutput = macActive && format.sampleMimeType == MimeTypes.VIDEO_H265 &&
            format.customData is MacVideoStream && SrSupport.clear(format)
        return (macOutput || SrSupport.macVideo(format)) && player.audioFormat?.let { SrSupport.clear(it) } != false
    }

    @RequiresApi(34)
    fun connect(context: Context, scope: CoroutineScope, automatic: Boolean, standby: Boolean = false,
                priority: Boolean = !automatic, result: (MacTicket?, MacConnectionIssue?) -> Unit) {
        if (busy) return
        val session = auth.session.value
        if (session == null || session.isExpired() || session.account.email.isBlank()) {
            result(null, MacConnectionIssue.SIGN_IN)
            return
        }
        val fingerprint = bound(context)
        if (automatic && fingerprint == null) return
        busy = true
        job = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext.job
            var failure = MacConnectionIssue.NOT_FOUND
            try {
                Log.i("Mac4K", "Discovering Mac (automatic=$automatic)")
                val endpoint = discoverMac(context,fingerprint)
                Log.i("Mac4K", "Found Mac, starting TLS pairing")
                failure = MacConnectionIssue.ACCOUNT
                val ticket = handshake.withLock {
                    if (fingerprint != bound(context)) {
                        result(null, MacConnectionIssue.REVOKED)
                        return@launch
                    }
                    withContext(Dispatchers.IO) {
                        endpoint.pair({
                            if (!currentJob.isActive) throw CancellationException()
                            socket = it
                        }, { value ->
                            withContext(Dispatchers.Main.immediate) {
                                ensureActive()
                                code = value
                                failure = MacConnectionIssue.PAIRING
                            }
                        }, fingerprint, forPlayback = !standby, priority = priority) { challenge -> auth.assistKey(session,challenge) }
                    }
                }
                ensureActive()
                check(current() == session.accessToken)
                if (fingerprint == null) {
                    store(context).edit().putString(slot(session.account.email),endpoint.pin).apply()
                }
                Log.i("Mac4K", "Paired with Mac")
                result(ticket,null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is MacAdmissionException) {
                    failure = e.issue
                } else if (fingerprint != null && failure == MacConnectionIssue.ACCOUNT && reconcile(context)) {
                    failure = MacConnectionIssue.REVOKED
                }
                Log.w("Mac4K", "Mac connect failed ($failure): ${e.javaClass.simpleName}")
                result(null,failure)
            }
            finally {
                if (currentJob === job) {
                    socket = null
                    code = null
                    busy = false
                    job = null
                }
            }
        }
        job?.start()
    }
}
