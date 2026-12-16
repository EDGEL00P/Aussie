package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The live state of one configured service, as the settings screen shows it. */
data class Health(val state: State, val summary: String) {
    enum class State { Ok, Warn, Bad, Off, Checking }

    /** True when [Warn] came from an offline/server error rather than a valid-but-limited account. */
    val isTransientFailure: Boolean
        get() = state == State.Warn && (summary.startsWith("No response") || summary.startsWith("Server error"))

    companion object {
        val NotSet = Health(State.Off, "Not configured")
        val Checking = Health(State.Checking, "Checking...")
        fun ok(text: String) = Health(State.Ok, text)
        fun warn(text: String) = Health(State.Warn, text)
        fun bad(text: String) = Health(State.Bad, text)
    }
}

/**
 * Asks each service whether the saved key or login works, and what account
 * it belongs to. Parsing is split from the network so it can be unit tested
 * against recorded responses.
 */
object AccountCheck {

    private const val RD = "https://api.real-debrid.com/rest/1.0"
    private const val TB = "https://api.torbox.app/v1/api"
    private const val PM = "https://www.premiumize.me/api"
    private const val TRAKT = "https://api.trakt.tv"
    private const val DAY_MS = 86_400_000L
    private const val TIMEOUT = 12_000

    // ------------------------------------------------------------ parsing

    internal fun parseRealDebrid(json: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Health {
        val o = JSONObject(json)
        val user = o.str("username").ifBlank { return Health.bad("Invalid key") }
        val premium = o.str("type").equals("premium", true)
        if (!premium) return Health.warn("$user \u00B7 Free account")
        val expires = parseInstant(o.str("expiration"))
        return withExpiry("$user \u00B7 Premium", expires, nowMs, zone)
    }

    internal fun parseTorBox(json: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Health {
        val root = JSONObject(json)
        if (!root.optBoolean("success", true)) return Health.bad(root.str("detail").ifBlank { "Invalid key" })
        val data = root.optJSONObject("data") ?: return Health.bad("Invalid key")
        val who = data.str("email").ifBlank { "TorBox" }
        val plan = when (data.optInt("plan", 0)) {
            1 -> "Essential"
            2 -> "Pro"
            3 -> "Standard"
            else -> return Health.warn("$who \u00B7 Free plan")
        }
        val expires = parseInstant(data.str("premium_expires_at"))
        return withExpiry("$who \u00B7 $plan", expires, nowMs, zone)
    }

    internal fun parseTraktSettings(json: String): Health {
        val user = JSONObject(json).optJSONObject("user") ?: return Health.bad("Authentication failed")
        val name = user.str("username").ifBlank { user.str("name") }.ifBlank { "Trakt user" }
        return Health.ok(if (user.optBoolean("vip")) "$name \u00B7 VIP" else name)
    }

    internal fun parseSimklSettings(json: String): Health {
        val o = JSONObject(json)
        val user = o.optJSONObject("user") ?: return Health.bad("Authentication failed")
        val name = user.str("name").ifBlank { "Simkl user" }
        val plan = o.optJSONObject("account")?.str("type").orEmpty()
        return Health.ok(if (plan.isBlank() || plan == "free") name else "$name \u00B7 ${plan.replaceFirstChar { it.uppercase() }}")
    }

    internal fun parseXtream(json: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Health {
        val info = JSONObject(json).optJSONObject("user_info")
            ?: return Health.bad("Not a valid Xtream panel")
        if (info.optInt("auth", 1) == 0) return Health.bad("Invalid credentials")
        val status = info.str("status").ifBlank { "Unknown" }
        val parts = ArrayList<String>()
        parts += status
        val expSec = info.str("exp_date").toLongOrNull()?.takeIf { it > 0L }
        val max = info.str("max_connections").toIntOrNull()
        val active = info.str("active_cons").toIntOrNull() ?: 0
        if (max != null && max > 0) parts += "$active of $max streams in use"
        if (expSec != null) {
            val expMs = expSec * 1000
            if (expMs < nowMs) return Health.bad("Expired on ${date(expMs, zone)}")
            parts += "until ${date(expMs, zone)}"
        }
        val text = parts.joinToString(" \u00B7 ")
        return when {
            !status.equals("Active", true) -> Health.bad(text)
            expSec != null && expSec * 1000 - nowMs < 7 * DAY_MS -> Health.warn(text)
            else -> Health.ok(text)
        }
    }

    internal fun parseTvdbLogin(json: String): Health {
        val token = JSONObject(json).optJSONObject("data")?.str("token").orEmpty()
        return if (token.isNotBlank()) Health.ok("Key verified") else Health.bad("Invalid key")
    }

    internal fun parseProwlarr(json: String): Health {
        val o = JSONObject(json)
        val version = o.str("version")
        if (version.isBlank()) return Health.bad("Not a valid Prowlarr server")
        return Health.ok("${o.str("appName").ifBlank { "Prowlarr" }} $version")
    }

    /** Model ids from an OpenAI-compatible /models response. */
    internal fun parseModels(json: String): List<String> {
        val list = JSONObject(json).optJSONArray("data") ?: return emptyList()
        return (0 until list.length())
            .mapNotNull { list.optJSONObject(it)?.strOrNull("id") }
            .distinct()
            .sorted()
    }

    internal fun parseManifestName(json: String): String? {
        val o = JSONObject(json)
        return o.strOrNull("name")
    }

    /** A failed request: a 401/403 means the key is wrong, anything else means no answer. */
    /** True when the server refused the credentials (HTTP 401/403), not when it was unreachable. */
    fun isRejected(t: Throwable): Boolean =
        t.message.orEmpty().let { it.startsWith("HTTP 401") || it.startsWith("HTTP 403") }

    internal fun failure(t: Throwable, rejected: String = "Invalid key"): Health {
        if (t is TraktExpiredException || t is SimklExpiredException) return Health.bad(rejected)
        val message = t.message.orEmpty()
        return when {
            message.startsWith("HTTP 401") || message.startsWith("HTTP 403") -> Health.bad(rejected)
            message.startsWith("HTTP 404") -> Health.bad("Address not found")
            message.startsWith("HTTP ") -> Health.warn("Server error ${message.substringAfter("HTTP ").take(3)}")
            else -> Health.warn("No response - check the address")
        }
    }

    internal fun parseInstant(text: String?): Instant? {
        if (text.isNullOrBlank() || text == "null") return null
        return runCatching { OffsetDateTime.parse(text).toInstant() }
            .recoverCatching { Instant.parse(text) }
            .recoverCatching { OffsetDateTime.parse(text.replace(' ', 'T') + "Z").toInstant() }
            .getOrNull()
    }

    private fun withExpiry(label: String, expires: Instant?, nowMs: Long, zone: ZoneId): Health {
        if (expires == null) return Health.ok(label)
        val left = expires.toEpochMilli() - nowMs
        if (left <= 0) return Health.bad("$label expired ${date(expires.toEpochMilli(), zone)}")
        val days = left / DAY_MS
        val text = "$label \u00B7 ${if (days == 0L) "expires today" else "$days days remaining"}"
        return if (days < 7) Health.warn(text) else Health.ok(text)
    }

    internal fun date(ms: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).format(Instant.ofEpochMilli(ms).atZone(zone))

    // ------------------------------------------------------------ network

    private suspend fun probe(rejected: String = "Invalid key", block: suspend () -> Health): Health =
        withContext(Dispatchers.IO) { attempt { block() }.getOrElse { failure(it, rejected) } }

    private val now get() = System.currentTimeMillis()

    suspend fun realDebrid(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe { parseRealDebrid(Net.get("$RD/user", bearer(key), TIMEOUT), now) }

    suspend fun torBox(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe { parseTorBox(Net.get("$TB/user/me", bearer(key), TIMEOUT), now) }

    suspend fun premiumize(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") { parsePremiumize(Net.get("$PM/account/info", bearer(key), TIMEOUT), now) }

    suspend fun openRouter(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            Net.get("https://openrouter.ai/api/v1/auth/key", bearer(key), TIMEOUT)
            Health.ok("Key verified")
        }

    /** Gemini proves a key cheapest through its OpenAI-compatible model list. */
    suspend fun gemini(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            Net.get("https://generativelanguage.googleapis.com/v1beta/openai/models", bearer(key), TIMEOUT)
            Health.ok("Key verified")
        }

    suspend fun topPosters(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            Net.get("https://api.top-posters.com/auth/verify/${enc(key)}", emptyMap(), TIMEOUT)
            Health.ok("Key verified")
        }

    suspend fun rpdb(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            Net.get("https://api.ratingposterdb.com/${enc(key)}/isValid", emptyMap(), TIMEOUT)
            Health.ok("Key verified")
        }

    suspend fun mdblist(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            Net.get("https://api.mdblist.com/lists/official?apikey=${enc(key)}", emptyMap(), TIMEOUT)
            Health.ok("Key verified")
        }

    suspend fun fastCrw(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            // The one call that costs no credits.
            Net.get("https://api.fastcrw.com/v1/capabilities", mapOf("Authorization" to "Bearer $key"), TIMEOUT)
            Health.ok("Key verified")
        }

    suspend fun publicMetaDb(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe("Invalid key") {
            Net.get(
                "https://publicmetadb.com/api/external/mappings?tmdb_id=550&media_type=movie",
                mapOf("Authorization" to "Bearer $key"),
                TIMEOUT,
            )
            Health.ok("Key verified")
        }

    /** Premiumize answers an invalid key with HTTP 200, so its envelope is read by hand. */
    internal fun parsePremiumize(text: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Health {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return Health.bad("Unexpected response from Premiumize")
        if (root.str("status") != "success") {
            return Health.bad(root.str("message").ifBlank { "Invalid key" })
        }
        val until = root.optLong("premium_until", 0L) * 1000L
        if (until <= 0L) return Health.warn("Free account")
        return withExpiry("Premium", Instant.ofEpochMilli(until), now, zone)
    }

    suspend fun traktClient(clientId: String): Health =
        if (clientId.isBlank()) Health.NotSet
        else probe("Client ID rejected") {
            Net.get("$TRAKT/movies/trending?limit=1", mapOf("trakt-api-version" to "2", "trakt-api-key" to clientId), TIMEOUT)
            Health.ok("Client ID verified")
        }

    suspend fun traktUser(prefs: Prefs): Health =
        if (prefs.traktClientId.isBlank() || prefs.traktAccessToken.isBlank()) Health(Health.State.Off, "Not paired")
        else probe("Session expired - pair again") {
            parseTraktSettings(
                TraktSession.call(prefs) { p -> Net.get("$TRAKT/users/settings", TraktRepository.headers(p), TIMEOUT) },
            )
        }

    suspend fun simklUser(prefs: Prefs): Health =
        if (prefs.simklClientId.isBlank() || prefs.simklAccessToken.isBlank()) Health(Health.State.Off, "Not paired")
        else probe("Session expired - pair again") { parseSimklSettings(Simkl.call(prefs) { Simkl.settings(it) }) }

    suspend fun xtream(prefs: Prefs): Health {
        if (prefs.xtreamHost.isBlank() || prefs.xtreamUser.isBlank() || prefs.xtreamPass.isBlank()) return Health.NotSet
        return probe("Invalid credentials") {
            val base = IptvRepository.normalizeHost(prefs.xtreamHost)
            val auth = "username=${enc(prefs.xtreamUser)}&password=${enc(prefs.xtreamPass)}"
            parseXtream(Net.get("$base/player_api.php?$auth", timeoutMs = 20_000), now)
        }
    }

    suspend fun tmdb(key: String): Health {
        val clean = key.trim()
        if (clean.isBlank()) return Health.NotSet
        // A v4 read token pasted into the key field still works: it is sent as a token (matches MetadataRepository > 40).
        if (clean.length > 40) return tmdbToken(clean)
        return probe {
            Net.get("https://api.themoviedb.org/3/configuration?api_key=${enc(clean)}", timeoutMs = TIMEOUT)
            Health.ok("Key verified")
        }
    }

    suspend fun tmdbToken(token: String): Health {
        val clean = token.trim()
        if (clean.isBlank()) return Health.NotSet
        return probe(rejected = "Token rejected") {
            Net.get("https://api.themoviedb.org/3/configuration", bearer(clean), TIMEOUT)
            Health.ok("Read token verified")
        }
    }

    suspend fun fanart(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe {
            // The Matrix: a title that always has artwork.
            Net.get("https://webservice.fanart.tv/v3/movies/603?api_key=${enc(key)}", timeoutMs = TIMEOUT)
            Health.ok("Key verified")
        }

    suspend fun tvdb(key: String): Health =
        if (key.isBlank()) Health.NotSet
        else probe {
            val body = JSONObject().put("apikey", key).toString().toByteArray()
            parseTvdbLogin(
                Net.request("POST", "https://api4.thetvdb.com/v4/login", mapOf("Content-Type" to "application/json"), body, TIMEOUT),
            )
        }

    private fun withScheme(raw: String): String {
        val t = raw.trim().trimEnd('/')
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "http://$t"
    }

    suspend fun prowlarr(url: String, key: String): Health {
        if (url.isBlank()) return Health.NotSet
        if (key.isBlank()) return Health.warn("API key required")
        return probe { parseProwlarr(Net.get(withScheme(url) + "/api/v1/system/status", mapOf("X-Api-Key" to key), TIMEOUT)) }
    }

    suspend fun models(url: String, key: String): List<String> = withContext(Dispatchers.IO) {
        parseModels(Net.get(withScheme(url) + "/models", if (key.isBlank()) emptyMap() else bearer(key), TIMEOUT))
    }

    suspend fun llm(url: String, key: String, model: String): Health {
        if (url.isBlank()) return Health.NotSet
        return probe {
            val list = models(url, key)
            when {
                list.isEmpty() -> Health.warn("Connected, but no models are available")
                model.isBlank() -> Health.warn("${list.size} models available. Select one.")
                model !in list -> Health.warn("$model is not available from this endpoint")
                else -> Health.ok("${list.size} models available. Using $model.")
            }
        }
    }

    /** Fetches each saved manifest and returns the names of add-ons that respond. */
    suspend fun scrapers(templates: String): Health {
        val lines = templates.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return Health.NotSet
        val manifests = lines.filter { "{" !in it && it.endsWith("manifest.json", true) }
        if (manifests.isEmpty()) return Health.ok("${lines.size} templates saved")
        val names = coroutineScope {
            manifests.map { url ->
                async(Dispatchers.IO) {
                    attempt { parseManifestName(Net.get(url, timeoutMs = TIMEOUT)) }.getOrNull()
                }
            }.awaitAll()
        }
        val up = names.filterNotNull()
        val text = "${up.size} of ${manifests.size} responding" + if (up.isNotEmpty()) " - ${up.joinToString(", ")}" else ""
        return when (up.size) {
            manifests.size -> Health.ok(text)
            0 -> Health.bad(text)
            else -> Health.warn(text)
        }
    }

    private fun bearer(key: String) = mapOf("Authorization" to "Bearer $key")

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
}
