package com.jing.sakura.player.mac

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.jing.sakura.TvSession
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.player.PlaybackActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The Mac closes its control socket after granting a ticket. Keep the authenticated
 * session in memory, without sending video or running the encoder while browsing. */
@UnstableApi
internal object MacStandby {
    private class Session(val owner: String, val pin: String, val network: Network,
                          val ticket: MacTicket, val ready: Long)
    private var cached: Session? = null
    private var preparing: MacPairing? = null

    fun clear() {
        preparing?.cancel()
        preparing = null
        cached = null
    }

    private fun network(context: Context) = context.getSystemService(ConnectivityManager::class.java).activeNetwork

    fun take(context: Context, pairing: MacPairing): MacTicket? {
        val saved = cached ?: return null
        cached = null
        if (saved.owner != pairing.current() || saved.pin != pairing.bound(context) ||
            saved.network != network(context) || SystemClock.elapsedRealtime() - saved.ready > 90_000L) return null
        Log.i("Mac4K", "Using prepared Mac session")
        return saved.ticket
    }

    val busy get() = preparing?.busy == true

    fun start(context: Context, auth: AulamaAuthRepository, scope: CoroutineScope) {
        if (Build.VERSION.SDK_INT < 34) return
        scope.launch {
            combine(TvSession.foreground, TvSession.awake, auth.session, auth.regionBlock) { activity, awake, user, block ->
                if (!awake || block != null || activity == null || user == null || user.isExpired()) null
                else user.accessToken to (activity is PlaybackActivity)
            }.collectLatest { state ->
                if (state == null) {
                    delay(1200) // onPause -> onResume between TV activities
                    clear()
                    return@collectLatest
                }
                val (owner, playing) = state
                if (cached?.owner?.let { it != owner } == true || preparing?.current()?.let { it != owner } == true) clear()
                if (playing) return@collectLatest
                val pairing = MacPairing(auth)
                while (isActive && pairing.current() == owner) {
                    val pin = pairing.bound(context)
                    val net = network(context)
                    val ready = cached
                    if (pin == null || net == null) clear()
                    else if (!busy && (ready == null || ready.pin != pin || ready.network != net ||
                            SystemClock.elapsedRealtime() - ready.ready >= 60_000L)) {
                        cached = null
                        preparing = pairing
                        pairing.connect(context, scope, automatic = true) { ticket, _ ->
                            if (preparing !== pairing) return@connect
                            preparing = null
                            if (ticket != null && owner == pairing.current() && pairing.bound(context) == pin &&
                                network(context) == net && auth.regionBlock.value == null) {
                                cached = Session(owner, pin, net, ticket, SystemClock.elapsedRealtime())
                                Log.i("Mac4K", "Mac session ready before playback")
                            }
                        }
                    }
                    delay(15_000)
                }
            }
        }
    }
}
