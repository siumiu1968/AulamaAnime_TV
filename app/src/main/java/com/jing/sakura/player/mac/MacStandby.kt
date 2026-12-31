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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun standbyGrace(signedIn: Boolean, blocked: Boolean) = signedIn && !blocked

/** App-owned while browsing, exclusively player-owned after take(). All ownership
 * changes run on Main. Never hand off a socket across accounts, networks or Macs. */
@UnstableApi
internal object MacStandby {
    private class Session(val owner: String, val pin: String, val network: Network, val ticket: MacTicket)
    private val coverFocus = Channel<Unit>(Channel.CONFLATED)
    private var previewPairing: MacPairing? = null
    private var cached: Session? = null
    private var preparing: MacPairing? = null
    private var warming: Job? = null
    private var returning: Session? = null
    private var inPlayer: MacTicket? = null
    private var foregroundPriority = true
    var waitingForRender = false
        private set

    // Keep a separate idle channel while the player is showing its original
    // source. An automatic retry still has to pass the render preflight.
    fun waitForRender() {
        waitingForRender = true
        foregroundPriority = false
    }

    fun acquired(ticket: MacTicket) {
        waitingForRender = false
        foregroundPriority = false
        inPlayer = ticket
    }

    fun released(ticket: MacTicket) {
        if (inPlayer === ticket) inPlayer = null
        ticket.discardChannel()
    }

    fun clear() {
        waitingForRender = false
        preparing?.cancel()
        preparing = null
        warming?.cancel()
        warming = null
        cached?.ticket?.discardChannel()
        cached = null
        returning = null
    }

    fun network(context: Context) = context.getSystemService(ConnectivityManager::class.java).activeNetwork

    // A successful renewal proves this exact TV still owns a live channel,
    // including with older Macs which reject status probes while streaming.
    suspend fun verifyChannel(context: Context, owner: String, pin: String): Boolean {
        val saved = cached ?: return false
        if (saved.owner != owner || saved.pin != pin || saved.network != network(context) ||
            !saved.ticket.prepared) return false
        val renewed = saved.ticket.renew()
        return renewed && cached === saved && saved.ticket.prepared && saved.network == network(context)
    }

    fun take(context: Context, pairing: MacPairing): MacTicket? {
        val saved = cached ?: return null
        if (saved.owner != pairing.current() || saved.pin != pairing.bound(context) ||
            saved.network != network(context) || MacPairingStore.prefersLocal(context)) {
            clear()
            return null
        }
        cached = null
        waitingForRender = false
        // A very late first frame should perform a fresh authenticated open.
        if (saved.ticket.prepared && SystemClock.elapsedRealtime() - (saved.ticket.acceptedAtMs ?: 0L) >= 75_000L)
            saved.ticket.discardChannel()
        Log.i("Mac4K", "Using prepared Mac session, channel=${saved.ticket.prepared}")
        return saved.ticket
    }

    // After playback the old media channel has ended, but the authenticated
    // ticket is still valid. Opening a fresh channel verifies both logins again.
    fun recycle(context: Context, pairing: MacPairing, owner: String, ticket: MacTicket) {
        if (owner != pairing.current() || pairing.bound(context) != ticket.pin ||
            MacPairingStore.prefersLocal(context) || cached != null || busy) return
        ticket.route = null
        returning = Session(owner, ticket.pin, network(context) ?: return, ticket)
    }

    val expectsChannel get() = busy || cached?.ticket?.prepared == true || returning != null
    val busy get() = preparing != null || warming?.isActive == true

    private fun warm(context: Context, pairing: MacPairing, scope: CoroutineScope, session: Session) {
        val ticket = session.ticket
        warming = scope.launch {
            try {
                if (MacPairingStore.loadConfig(context).isEnabled && !ticket.prepared)
                    withContext(Dispatchers.IO) { ticket.prepareChannel() }
                if (isActive && session.owner == pairing.current() && session.pin == pairing.bound(context) &&
                    session.network == network(context) && !MacPairingStore.prefersLocal(context)) {
                    cached = session
                    Log.i("Mac4K", "Mac session ready before playback, channel=${ticket.prepared}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Mac4K", "Standby unavailable: ${e.javaClass.simpleName}")
            } finally {
                if (cached !== session) ticket.discardChannel()
            }
        }
    }

    // Interrupt a discovery backoff when a cover settles. Never initiate another handshake
    // while a player owns the channel or borrow a different TV's active render slot.
    fun preparePreview() {
        if (previewPairing != null && inPlayer == null && cached == null && !busy)
            coverFocus.trySend(Unit)
    }

    class Preview internal constructor(
        val ticket: MacTicket, val config: MacAssistConfig, private val owner: String,
        private val net: Network, private val pairing: MacPairing, private val saved: MacAssistConfig
    ) {
        fun current(context: Context) = inPlayer === ticket && pairing.current() == owner &&
            pairing.bound(context) == ticket.pin && network(context) == net &&
            !MacPairingStore.prefersLocal(context) && MacPairingStore.loadConfig(context) == saved

        fun release() {
            if (inPlayer === ticket) released(ticket)
        }
    }

    fun takePreview(context: Context): Preview? {
        val pairing = previewPairing ?: return null
        val session = cached ?: return null
        if (Build.VERSION.SDK_INT < 34 || inPlayer != null || !session.ticket.prepared ||
            !com.jing.sakura.player.tvVideoOutput(context).supported) return null
        val config = MacPairingStore.loadConfig(context)
        if (!config.upscale.isEnabled) return null
        val display = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return null
        val ticket = take(context, pairing) ?: return null
        if (!ticket.prepared) {
            preparePreview()
            return null
        }
        acquired(ticket)
        return Preview(ticket, config.forDisplay(pairing.supportsHdr10(display)), session.owner,
            session.network, pairing, config)
    }

    fun start(context: Context, auth: AulamaAuthRepository, scope: CoroutineScope) {
        if (Build.VERSION.SDK_INT < 34) return
        previewPairing = MacPairing(auth)
        scope.launch {
            combine(TvSession.foreground, TvSession.awake, auth.session, auth.regionBlock) { activity, awake, user, block ->
                if (!awake || block != null || activity == null || user == null || user.isExpired()) null
                else user.accessToken to (activity is PlaybackActivity)
            }.collectLatest { state ->
                if (state == null) {
                    // TvSession.pause() clears *both* foreground and awake. Do not
                    // discard a channel between the detail and playback activities.
                    // On resume, foreground is published before awake. Either
                    // ordering can transiently signal inactivity.
                    if (standbyGrace(auth.session.value?.isExpired() == false, auth.regionBlock.value != null))
                        delay(2_500)
                    if (cached != null) Log.i("Mac4K", "Closing standby after inactivity")
                    clear()
                    foregroundPriority = true
                    return@collectLatest
                }
                val (owner, playing) = state
                val pairing = MacPairing(auth)
                while (isActive && pairing.current() == owner) {
                    // Detail can resume before PlaybackActivity.onStop releases
                    // its renderer. A second pairing would race that live channel.
                    if (!playing && inPlayer != null) {
                        delay(100)
                        continue
                    }
                    val pin = pairing.bound(context)
                    val net = network(context)
                    val existing = cached ?: returning
                    if (pin == null || net == null || MacPairingStore.prefersLocal(context)) {
                        clear()
                    } else {
                        if (existing != null && (existing.pin != pin || existing.owner != owner || existing.network != net)) {
                            Log.i("Mac4K", "Standby context changed")
                            clear()
                        }
                        val ready = cached?.ticket
                        if (ready?.prepared == true) {
                            val age = SystemClock.elapsedRealtime() - (ready.acceptedAtMs ?: 0L)
                            if (age >= 45_000L) {
                                val renewed = ready.renew()
                                if (cached?.ticket === ready) {
                                    if (renewed) Log.i("Mac4K", "Standby channel renewed") else clear()
                                }
                            }
                        } else if ((!playing || waitingForRender) && !busy && ready == null && inPlayer == null) {
                            val resume = returning
                            returning = null
                            if (resume != null) {
                                Log.i("Mac4K", "Preparing next channel with existing Mac session")
                                warm(context, pairing, scope, resume)
                            } else {
                                preparing = pairing
                                pairing.connect(context, scope, automatic = true, standby = true) { ticket, _ ->
                                    if (preparing !== pairing) return@connect
                                    preparing = null
                                    if (ticket != null && owner == pairing.current() && pairing.bound(context) == pin &&
                                        network(context) == net && auth.regionBlock.value == null && inPlayer == null) {
                                        if (foregroundPriority) ticket.requestPriority(playback = false)
                                        foregroundPriority = false
                                        warm(context, pairing, scope, Session(owner, pin, net, ticket))
                                    }
                                }
                            }
                        }
                    }
                    if (cached != null || busy) delay(3_000)
                    else if (playing) delay(1_000)
                    else withTimeoutOrNull(10_000L) { coverFocus.receive() }
                }
            }
        }
    }
}
