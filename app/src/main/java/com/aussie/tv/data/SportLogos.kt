package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Real logos for the Sports hub.
 *
 * League logos and sport icons ship inside the APK (assets/logos), so they
 * show instantly and offline. Team crests come from the ESPN feed; a guide
 * fixture ESPN does not carry asks TheSportsDB once per team and remembers
 * the answer, hit or miss, for a week.
 */
object SportLogos {

    private const val LEAGUE_DIR = "logos/league"
    private const val SPORT_DIR = "logos/sport"

    /** A sport with no pictogram borrows its flagship competition's logo. */
    private val SPORT_FALLBACK = mapOf(
        "afl" to "afl",
        "nrl" to "nrl",
        "racing" to "royal-ascot",
        "netball" to "super-netball",
        "volleyball" to "vnl",
    )

    /**
     * Leagues with no dedicated crest borrow a close sibling/parent competition.
     * Keeps the hub from showing blank badges when a real logo asset is missing.
     */
    private val LEAGUE_FALLBACK = mapOf(
        "winter-olympics" to "olympics",
        "commonwealth-games" to "olympics",
        "nrlw" to "nrl",
        "aflw" to "afl",
        "challenge-cup" to "super-league",
        "autumn-nations" to "six-nations",
        "kbo" to "mlb",
        "masters" to "pga",
        "presidents-cup" to "ryder-cup",
        "melbourne-cup" to "royal-ascot",
        "kentucky-derby" to "royal-ascot",
        "grand-national" to "royal-ascot",
        "iihf" to "nhl",
        "motogp" to "f1",
        "cricket-world-cup" to "t20-world-cup",
        "ashes" to "t20-world-cup",
        "cs2-major" to "esl-pro-league",
    )

    @Volatile private var leagues: Set<String> = emptySet()
    @Volatile private var sports: Set<String> = emptySet()
    @Volatile private var loaded = false

    /** True once the bundled file names have been read, so a caller can skip the scan. */
    val isLoaded: Boolean get() = loaded

    /** Reads the bundled file names once. Cheap; safe to call from any screen. */
    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val assets = context.applicationContext.assets
            leagues = runCatching { assets.list(LEAGUE_DIR) }.getOrNull().orEmpty().map { it.removeSuffix(".png") }.toSet()
            sports = runCatching { assets.list(SPORT_DIR) }.getOrNull().orEmpty().map { it.removeSuffix(".png") }.toSet()
            loaded = true
        }
    }

    fun league(key: String?): String? {
        if (key == null) return null
        val direct = key.takeIf { it in leagues } ?: LEAGUE_FALLBACK[key]?.takeIf { it in leagues }
        return direct?.let { "asset://$LEAGUE_DIR/$it.png" }
    }

    fun sport(key: String?): String? = when {
        key == null -> null
        key in sports -> "asset://$SPORT_DIR/$key.png"
        else -> league(SPORT_FALLBACK[key])
    }

    // ------------------------------------------------------------ team badges

    private const val API = "https://www.thesportsdb.com/api/v1/json/123/searchteams.php?t="
    private const val WEEK_MS = 7L * 24 * 3_600_000L
    private const val PREFS = "team_badges"

    /** TheSportsDB names for our sport keys; a crest from another sport is never used. */
    private val SPORT_NAMES = mapOf(
        "football" to setOf("soccer"),
        "basketball" to setOf("basketball"),
        "cricket" to setOf("cricket"),
        "rugby" to setOf("rugby"),
        "nrl" to setOf("rugby"),
        "afl" to setOf("australian football"),
        "baseball" to setOf("baseball"),
        "hockey" to setOf("ice hockey"),
        "americanfootball" to setOf("american football"),
        "netball" to setOf("netball"),
        "volleyball" to setOf("volleyball"),
        "motorsport" to setOf("motorsport"),
        "tennis" to setOf("tennis"),
        "golf" to setOf("golf"),
        "darts" to setOf("darts"),
        "snooker" to setOf("snooker"),
        "esports" to setOf("esports"),
        "mma" to setOf("fighting"),
    )

    private val memory = ConcurrentHashMap<String, String>()
    private val gate = Mutex()
    private var nextAllowedAtMs = 0L

    private sealed interface BadgeLookup {
        data class Found(val url: String) : BadgeLookup
        data object NotFound : BadgeLookup
        data object Error : BadgeLookup
    }

    /** Crest for a team ESPN does not carry, or null. Never throws. */
    suspend fun teamBadge(context: Context, name: String, sportKey: String?): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val clean = name.trim()
        if (clean.length < 3 || clean.length > 40) return@withContext null
        val allowed = sportKey?.let { SPORT_NAMES[it] } ?: return@withContext null
        val key = "${sportKey}|${clean.lowercase(Locale.US)}"
        memory[key]?.let { return@withContext it.ifBlank { null } }

        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(key, null)
        if (saved != null) {
            val at = saved.substringBefore('|').toLongOrNull() ?: 0L
            val url = saved.substringAfter('|', "")
            if (System.currentTimeMillis() - at < WEEK_MS) {
                memory[key] = url
                return@withContext url.ifBlank { null }
            }
        }

        // The free key allows about 30 calls a minute, so lookups queue one at a time.
        // Pace BEFORE the request using nextAllowedAtMs so callers get the badge immediately
        // after fetching instead of waiting 2.1s, and cancellation never breaks rate limiting.
        gate.withLock {
            memory[key]?.let { return@withLock it.ifBlank { null } }
            val waitMs = nextAllowedAtMs - System.currentTimeMillis()
            if (waitMs > 0L) delay(waitMs)
            nextAllowedAtMs = System.currentTimeMillis() + 2_100L
            when (val result = search(clean, allowed)) {
                is BadgeLookup.Found -> {
                    memory[key] = result.url
                    prefs.edit().putString(key, "${System.currentTimeMillis()}|${result.url}").apply()
                    result.url
                }
                BadgeLookup.NotFound -> {
                    memory[key] = ""
                    prefs.edit().putString(key, "${System.currentTimeMillis()}|").apply()
                    null
                }
                BadgeLookup.Error -> null
            }
        }
    }

    private suspend fun search(name: String, allowed: Set<String>): BadgeLookup {
        val wanted = normalize(name)
        if (wanted.length < 2) return BadgeLookup.NotFound
        val text = attempt {
            Net.get(API + URLEncoder.encode(name, "UTF-8"), mapOf("User-Agent" to "AndroidTV/1.0"), timeoutMs = 10_000)
        }.getOrNull() ?: return BadgeLookup.Error
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return BadgeLookup.Error
        val teams = root.optJSONArray("teams") ?: return BadgeLookup.NotFound
        var best: String? = null
        for (i in 0 until teams.length()) {
            val team = teams.optJSONObject(i) ?: continue
            val sport = team.str("strSport").lowercase(Locale.US)
            if (sport !in allowed) continue
            val badge = team.str("strBadge").takeIf { it.startsWith("http") } ?: continue
            val names = listOf(
                team.str("strTeam"),
                team.str("strTeamShort"),
            ) + team.str("strTeamAlternate").split(',')
            if (names.any { normalize(it) == wanted }) return BadgeLookup.Found(badge)
            if (best == null && normalize(team.str("strTeam")).contains(wanted)) best = badge
        }
        return if (best != null) BadgeLookup.Found(best) else BadgeLookup.NotFound
    }

    private val MARKS_RE = Regex("\\p{M}+")
    private val CLUB_PREFIX_RE = Regex("\\b(fc|afc|cf|sc|fk|bk|ac)\\b")
    private val NON_ALNUM_RE = Regex("[^a-z0-9]+")

    private fun normalize(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replace(MARKS_RE, "")
            .lowercase(Locale.US)
            .replace(CLUB_PREFIX_RE, "")
            .replace(NON_ALNUM_RE, " ")
            .trim()
}
