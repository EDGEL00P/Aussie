package com.aussie.tv.data

/**
 * Normalizes provider group names like "EU | VIP | SPORTS" or "US: NEWS".
 *
 * M3U playlists only have one [group-title] field, so providers pack region,
 * tier and category into a single string. This splits those tokens out so the
 * UI can show a clean category and group/filter by region when needed.
 */
object GroupName {

    data class Parsed(
        val raw: String,
        /** Clean category label for display/filtering (e.g. "Sports"). */
        val display: String,
        /** Canonical region hint when present (us, uk, ca, au, nz, ie, eu, as, am, af, lat, ar, int). */
        val region: String?,
    )

    private val SPLIT = Regex("""\s*[|:>]+\s*|\s+[-\u2013\u2014]\s+""")
    private val WS = Regex("\\s+")
    private val NON_KEY = Regex("[^a-z0-9.]")
    private val CONTINENTS = setOf("eu", "as", "am", "af", "int")

    /** Region tokens providers use as prefixes. Not all are English markets. */
    private val REGION = mapOf(
        "us" to "us", "usa" to "us", "u.s" to "us", "u.s.a" to "us",
        "uk" to "uk", "gb" to "uk", "u.k" to "uk",
        "ca" to "ca", "can" to "ca", "canada" to "ca",
        "au" to "au", "aus" to "au", "australia" to "au",
        "nz" to "nz", "nzl" to "nz",
        "ie" to "ie", "irl" to "ie", "ireland" to "ie",
        "eu" to "eu", "europe" to "eu", "euro" to "eu",
        "as" to "as", "asia" to "as", "asian" to "as",
        "am" to "am", "americas" to "am", "america" to "am",
        "lat" to "lat", "latam" to "lat", "latino" to "lat", "latin" to "lat",
        "af" to "af", "africa" to "af",
        "ar" to "ar", "arab" to "ar", "arabic" to "ar", "mena" to "ar",
        "int" to "int", "international" to "int", "world" to "int",
        "en" to "en", "eng" to "en", "english" to "en",
    )

    /** Tier/quality/packaging tokens that add noise, not meaning, to a category label. */
    private val NOISE = setOf(
        "vip", "premium", "gold", "plus",
        "hevc", "h264", "h265", "x264", "x265",
        "4k", "8k", "uhd", "fhd", "hd", "sd", "lq", "hq",
        "50fps", "60fps",
        "raw", "backup", "bk",
    )

    fun parse(raw: String): Parsed {
        val clean = raw.trim().replace(WS, " ")
        if (clean.isBlank()) return Parsed(raw, "Uncategorised", null)

        val tokens = SPLIT.split(clean).map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Parsed(raw, clean, null)

        var region: String? = null
        val kept = ArrayList<String>(tokens.size)
        for (token in tokens) {
            val key = token.lowercase(java.util.Locale.US).replace(NON_KEY, "").trimEnd('.')
            val regionKey = REGION[key]
            if (regionKey != null) {
                if (region == null || region in CONTINENTS) region = regionKey
                // Drop region token from display; keep scanning for a category.
                continue
            }
            if (key in NOISE) continue
            kept += token
        }

        // Also strip a leading region word when there was no delimiter, e.g. "USA NEWS" or "AM | USA SPORTS".
        if ((region == null || region in CONTINENTS) && kept.isNotEmpty()) {
            val parts = kept[0].split(WS, limit = 2)
            if (parts.size == 2) {
                val head = parts[0].lowercase(java.util.Locale.US).replace(NON_KEY, "").trimEnd('.')
                val regionKey = REGION[head]
                if (regionKey != null) {
                    region = regionKey
                    kept[0] = parts[1].trim()
                }
            }
        }

        val display = kept.joinToString(" ")
            .replace(WS, " ")
            .trim()
            .ifBlank { clean }
        return Parsed(raw = raw, display = display, region = region)
    }

    /** Display label for a raw group name. */
    fun display(raw: String): String = parse(raw).display
}
