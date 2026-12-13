package com.aussie.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Counts "the internet is usable again" moments. AppState retries failed
 * pipelines on each tick, which is what rescues a Shield that booted before
 * its Wi-Fi associated.
 *
 * Ticks on the first validated capability change of each new default
 * network, not on onAvailable: on API 30 onAvailable can fire before the
 * network has passed captive-portal validation.
 */
object NetworkWatch {

    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick

    fun interface Handle { fun stop() }

    fun start(context: Context): Handle {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return Handle { }
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var announced: Network? = null

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val usable = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (usable && announced != network) {
                    announced = network
                    _tick.value = _tick.value + 1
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
