package com.jing.sakura.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.jing.sakura.player.mac.MacTransportException

/** A stale media URL and a broken LAN stream have independent retry budgets.
 * Rearm only after sustained playback, never just because prepare() returned. */
internal class PlaybackRecovery {
    enum class Failure { EXPIRED_SOURCE, MAC_TRANSPORT }
    private val used = mutableSetOf<Failure>()
    private var playingSince: Long? = null

    fun playing(active: Boolean, now: Long) {
        if (!active && playingSince?.let { now - it >= 30_000L } == true) used.clear()
        playingSince = if (active) now else null
    }

    fun take(failure: Failure, now: Long): Boolean {
        playing(false, now)
        return used.add(failure)
    }

    companion object {
        @UnstableApi
        fun cause(error: Throwable): Failure? {
            for (cause in generateSequence(error) { it.cause }.take(12)) {
                when (cause) {
                    is HttpDataSource.InvalidResponseCodeException ->
                        return if (cause.responseCode == 410) Failure.EXPIRED_SOURCE else null
                    is MacTransportException -> return Failure.MAC_TRANSPORT
                }
            }
            return null
        }
    }
}
