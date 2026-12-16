package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class DiscoveredService(val name: String, val url: String, val port: Int)

object ServiceDiscovery {

    private val PORTS = listOf(
        3000 to "AIOStreams / MediaFusion",
        9696 to "Prowlarr",
        9117 to "Jackett",
        36400 to "m3u-editor",
        9191 to "Dispatcharr",
        8888 to "MediaFlow Proxy",
        8096 to "Jellyfin",
        7878 to "Radarr",
        8989 to "Sonarr",
        3333 to "bitmagnet",
        8181 to "Zilean",
    )

    suspend fun discover(): List<DiscoveredService> = withContext(Dispatchers.IO) {
        val ip = SetupServer.wifiIp()
        // wifiIp() falls back to 127.0.0.1 when it finds no LAN interface, so a
        // loopback address would only scan 254 dead hosts.
        if (ip.startsWith("127.") || ip == "0.0.0.0") return@withContext emptyList()
        val parts = ip.split('.')
        if (parts.size != 4) return@withContext emptyList()
        val prefix = parts.take(3).joinToString(".")
        val found = ArrayList<DiscoveredService>()
        val gate = Semaphore(32)
        coroutineScope {
            val jobs = (1..254).flatMap { host ->
                PORTS.map { (port, name) ->
                    async {
                        gate.withPermit {
                            val address = InetSocketAddress("$prefix.$host", port)
                            val socket = Socket()
                            try {
                                socket.connect(address, 140)
                                DiscoveredService(name, "http://$prefix.$host:$port", port)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            } finally {
                                runCatching { socket.close() }
                            }
                        }
                    }
                }
            }
            jobs.forEach { job ->
                job.await()?.let { found.add(it) }
            }
        }
        found.distinctBy { it.url }
    }
}
