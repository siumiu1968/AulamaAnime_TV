package com.jing.sakura.player.mac

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.player.sr.SrSupport
import java.net.Socket
import kotlinx.coroutines.*

internal data class MacControl(val label: String, val activate: () -> Unit, val active: Boolean = false,
                               val code: String? = null, val forget: (() -> Unit)? = null)

internal object MacPairingStore {
    private val pinPattern = Regex("[0-9a-f]{48}")
    fun store(context: Context) = context.getSharedPreferences("aniluma", Context.MODE_PRIVATE)
    fun slot(email: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(email.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun bound(context: Context, email: String): String? =
        if (email.isBlank()) null else store(context).getString(slot(email), null)?.takeIf(pinPattern::matches)
    fun isBound(context: Context, email: String): Boolean = bound(context, email) != null
    fun forget(context: Context, email: String) {
        if (email.isNotBlank()) store(context).edit().remove(slot(email)).apply()
    }
}

@UnstableApi
internal class MacPairing(private val auth: AulamaAuthRepository) {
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

    fun current() = auth.session.value?.takeUnless { it.isExpired() }?.accessToken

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

    fun eligible(player: ExoPlayer, display: Display): Boolean {
        if (Build.VERSION.SDK_INT < 34 || player.playbackParameters.speed != 1f ||
            player.isPlayingAd || player.currentMediaItem?.localConfiguration?.drmConfiguration != null ||
            !display.mode.supportedHdrTypes.contains(Display.HdrCapabilities.HDR_TYPE_HDR10)) return false
        val format = player.videoFormat ?: return false
        return SrSupport.macVideo(format) && player.audioFormat?.let { SrSupport.clear(it) } != false
    }

    @RequiresApi(34)
    fun connect(context: Context, scope: CoroutineScope, automatic: Boolean, result: (MacTicket?, String?) -> Unit) {
        if (busy) return
        val session = auth.session.value
        if (session == null || session.isExpired() || session.account.email.isBlank()) {
            result(null,"請先登入 Aulama ID")
            return
        }
        val fingerprint = bound(context)
        if (automatic && fingerprint == null) return
        busy = true
        job = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext.job
            var failure = "搵唔到 Mac，請檢查網絡同協作設定"
            try {
                Log.i("Mac4K", "Discovering Mac (automatic=$automatic, bound=${fingerprint?.take(8)})")
                val endpoint = discoverMac(context,fingerprint)
                Log.i("Mac4K", "Found Mac ${endpoint.pin.take(8)}..., starting TLS pairing")
                failure = "未能連接 Mac，請確認兩邊用緊同一個 Aulama ID"
                val ticket = withContext(Dispatchers.IO) {
                    endpoint.pair({
                        if (!currentJob.isActive) throw CancellationException()
                        socket = it
                    }, { value ->
                        withContext(Dispatchers.Main.immediate) {
                            ensureActive()
                            code = value
                            failure = "配對未完成，請重新連線"
                        }
                    }, fingerprint) { challenge -> auth.assistKey(session,challenge) }
                }
                ensureActive()
                check(current() == session.accessToken)
                if (fingerprint == null) {
                    store(context).edit().putString(slot(session.account.email),endpoint.pin).apply()
                }
                Log.i("Mac4K", "Paired with Mac ${endpoint.pin.take(8)}...")
                result(ticket,null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.w("Mac4K", "Mac connect failed ($failure): ${e.javaClass.simpleName}: ${e.message}")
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
