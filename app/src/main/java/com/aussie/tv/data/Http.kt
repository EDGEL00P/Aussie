package com.aussie.tv.data

import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * The one HTTP client behind panel logins, playlists, guides and the player.
 *
 * With Secure DNS on, host names are looked up over HTTPS (Cloudflare, then
 * Google) instead of the ISP's resolver, which is what blocks many IPTV
 * panels. A lookup that fails over HTTPS falls back to the system resolver,
 * so a DoH outage never takes TV down.
 */
object Http {

    @Volatile
    var secureDns: Boolean = false

    private val pool = ConnectionPool(8, 5, TimeUnit.MINUTES)

    private val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(pool)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val doh: Dns by lazy {
        val bootstrap = base.newBuilder()
            .dns(Dns.SYSTEM)
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.SECONDS)
            .build()
        val cloudflare = DnsOverHttps.Builder()
            .client(bootstrap)
            .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
            .bootstrapDnsHosts(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1"))
            .build()
        val google = DnsOverHttps.Builder()
            .client(bootstrap)
            .url("https://dns.google/dns-query".toHttpUrl())
            .bootstrapDnsHosts(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4"))
            .build()
        object : Dns {
            @Volatile private var dohBypassUntilMs = 0L

            override fun lookup(hostname: String): List<InetAddress> {
                val now = System.currentTimeMillis()
                if (now < dohBypassUntilMs) return Dns.SYSTEM.lookup(hostname)
                val resolved = runCatching { cloudflare.lookup(hostname) }
                    .recoverCatching { google.lookup(hostname) }
                    .getOrNull()
                if (!resolved.isNullOrEmpty()) return resolved
                // Both DoH endpoints failed (offline or blocked): short circuit to system DNS for 30 s.
                dohBypassUntilMs = now + 30_000L
                return Dns.SYSTEM.lookup(hostname)
            }
        }
    }

    private val secure: OkHttpClient by lazy { base.newBuilder().dns(doh).build() }

    /** The client for the current setting. Cheap: both share one pool. */
    val client: OkHttpClient get() = if (secureDns) secure else base

    /** The client with its own timeouts, for one call site. */
    fun client(timeoutMs: Long): OkHttpClient = client.newBuilder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()
}
