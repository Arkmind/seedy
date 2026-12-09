package io.github.arkmind.seedy.core.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Whether this device has a network at all (a LAN without internet counts: the server may be on it). A VPN alone
 * doesn't: it carries nothing without a network under it, yet an always-on VPN stays up in airplane mode.
 */
object Connectivity {
    fun online(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.let(::carries) == true }
    }

    private fun carries(caps: NetworkCapabilities): Boolean =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)

    /** [online], now and each time it changes. */
    fun flow(context: Context): Flow<Boolean> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm == null) {
            trySend(true)
            awaitClose()
            return@callbackFlow
        }
        // Every network that isn't a VPN (Wi-Fi, mobile data, Ethernet), from the callback's own arguments.
        val callback = object : ConnectivityManager.NetworkCallback() {
            val up = mutableSetOf<Network>()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (carries(caps)) up += network else up -= network
                trySend(up.isNotEmpty())
            }
            override fun onLost(network: Network) {
                up -= network
                trySend(up.isNotEmpty())
            }
        }
        trySend(online(context))
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        cm.registerNetworkCallback(request, callback)
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
