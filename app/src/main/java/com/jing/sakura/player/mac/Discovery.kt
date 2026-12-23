package com.jing.sakura.player.mac

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

@RequiresApi(34)
internal suspend fun discoverMac(context: Context, bound: String?): MacEndpoint {
    val manager = context.getSystemService(NsdManager::class.java)
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val network = connectivity.activeNetwork ?: throw IOException()
    val caps = connectivity.getNetworkCapabilities(network) ?: throw IOException()
    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) throw IOException()
    val routes = connectivity.getLinkProperties(network)?.routes ?: throw IOException()
    val found = CompletableDeferred<MacEndpoint>()
    val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) {
            Log.w("Mac4K", "NSD discovery failed code=$code")
            found.completeExceptionally(IOException())
        }
        override fun onServiceLost(info: NsdServiceInfo) = Unit
        @Suppress("DEPRECATION")
        override fun onServiceFound(info: NsdServiceInfo) {
            Log.d("Mac4K", "NSD found service=${info.serviceName}")
            if (!info.serviceName.matches(Regex("AniLuma4K-[0-9a-f]{48}")) || found.isCompleted) return
            if (bound != null && info.serviceName != "AniLuma4K-$bound") return
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, code: Int) {
                    Log.w("Mac4K", "NSD resolve failed service=${service.serviceName} code=$code")
                }
                override fun onServiceResolved(service: NsdServiceInfo) {
                    if (service.serviceName != info.serviceName || service.port !in 1024..65535) return
                    val ip = service.hostAddresses.firstOrNull { addr ->
                        addr is Inet4Address && addr.isSiteLocalAddress && routes.any {
                            !it.hasGateway() && it.destination.prefixLength > 0 && it.matches(addr)
                        }
                    } ?: run {
                        Log.w("Mac4K", "NSD resolved ${service.hostAddresses} port=${service.port} but no on-link IPv4 matched")
                        return
                    }
                    Log.i("Mac4K", "NSD resolved ${service.serviceName} -> ${ip.hostAddress}:${service.port}")
                    found.complete(MacEndpoint(network.socketFactory, InetSocketAddress(ip,service.port),
                        info.serviceName.substringAfter('-'),
                        multiTV = service.attributes["multi"]?.decodeToString() == "1",
                        handoff = service.attributes["handoff"]?.decodeToString() == "1",
                        hdrHd = service.attributes["hdrhd"]?.decodeToString() == "1",
                        displayName = if (service.attributes["names"]?.decodeToString() == "1") {
                            val name = runCatching {
                                Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
                            }.getOrNull()
                            tvDisplayName(name, Build.MODEL)
                        } else null))
                }
            })
        }
    }
    manager.discoverServices("_aniluma._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
    return try { withTimeoutOrNull(8000L) { found.await() } ?: throw IOException() }
    finally { runCatching { manager.stopServiceDiscovery(listener) } }
}
