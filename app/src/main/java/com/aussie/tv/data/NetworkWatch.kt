package com.aussie.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Counts "the internet is usable again" moments. AppState retries failed
 * pipelines on each tick, which is what rescues a Shield that booted before
 * its Wi-Fi associated.
 *
 * Ticks on the first validated capability change of each new default
 * network (or after a WAN drop on the same interface), not on onAvailable:
 * on API 30 onAvailable can fire before captive-portal validation completes.
 */
object NetworkWatch {

    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick

    fun interface Handle { fun stop() }

    private fun isUsable(caps: NetworkCapabilities?): Boolean =
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    fun start(context: Context): Handle {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return Handle { }
        // Seed with the already-validated default network so cold launch on live Wi-Fi/Ethernet
        // does not fire a spurious recovery tick that cancels the initial weather/refresh fetch.
        val initialNetwork = runCatching {
            val active = manager.activeNetwork
            if (active != null && isUsable(manager.getNetworkCapabilities(active))) active else null
        }.getOrNull()
        val callback = object : ConnectivityManager.NetworkCallback() {
            @Volatile private var announced: Network? = initialNetwork

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val usable = isUsable(caps)
                if (usable) {
                    if (announced != network) {
                        announced = network
                        _tick.update { it + 1 }
                    }
                } else if (announced == network) {
                    // WAN dropped on the same link: clear so recovery on this interface ticks again.
                    announced = null
                }
            }

            override fun onLost(network: Network) {
                if (announced == network) announced = null
            }
        }
        val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
        return Handle { if (registered) runCatching { manager.unregisterNetworkCallback(callback) } }
    }
}
