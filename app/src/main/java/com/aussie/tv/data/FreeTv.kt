package com.aussie.tv.data

import java.util.Locale

/**
 * Keyless free-to-air Live TV for a bare install.
 *
 * i.mjh.nz (Matt Huisman, the same project behind the free AU/NZ guides
 * already used in Epg.kt) publishes playlists that point at the
 * broadcasters' own free streams: ABC, SBS, Seven, Nine, Ten and their
 * multichannels, per capital city, each with a matching XMLTV guide in
 * the `x-tvg-url` header. No account, no key. Checked 2026-12-09: Brisbane
 * 176, Sydney 169, all-AU 243, NZ 37 channels; streams answer as HLS.
 *
 * Streams are geo-restricted by the broadcasters to their own country.
 */
object FreeTv {

    const val LABEL = "Free-to-air TV"

    private const val BASE = "https://i.mjh.nz"

    /** Capital-city playlists that exist; regional towns (Gold Coast etc.) do not. */
    val AU_REGIONS = listOf("Sydney", "Melbourne", "Brisbane", "Perth", "Adelaide", "Darwin", "Hobart", "Canberra")

    private val AU_STATES = listOf(
        "australia", "queensland", "new south wales", "victoria", "tasmania",
        "western australia", "south australia", "northern territory", "australian capital territory",
        "qld", "nsw", "vic", "tas", "wa", "sa", "nt", "act",
    )

    private val NZ_PLACES = listOf(
        "auckland", "wellington", "christchurch", "hamilton", "tauranga",
        "dunedin", "palmerston north", "napier", "nelson", "rotorua", "queenstown",
    )

    private val AU_STATE_PATTERNS: List<Regex> by lazy { AU_STATES.map { Regex("\\b${Regex.escape(it)}\\b") } }
    private val NZ_PLACE_PATTERNS: List<Regex> by lazy { NZ_PLACES.map { Regex("\\b${Regex.escape(it)}\\b") } }

    /**
     * The playlist for a place name ("Brisbane", "Brisbane, Queensland",
     * "Auckland"). Unknown or blank places get the all-Australia list, which
     * carries every capital's feeds.
     */
    fun playlistFor(place: String?): String {
        val text = place.orEmpty().lowercase(Locale.US)
        if (text.contains("new zealand")) return "$BASE/nz/raw-tv.m3u8"
        val city = AU_REGIONS.firstOrNull { text.contains(it.lowercase(Locale.US)) }
        if (city != null) return "$BASE/au/$city/raw-tv.m3u8"
        if (AU_STATE_PATTERNS.any { it.containsMatchIn(text) }) {
            return "$BASE/au/all/raw-tv.m3u8"
        }
        if (NZ_PLACE_PATTERNS.any { it.containsMatchIn(text) }) {
            return "$BASE/nz/raw-tv.m3u8"
        }
        return "$BASE/au/all/raw-tv.m3u8"
    }

    /** Uses the weather city when set, then the saved automatic fix, then IP. */
    suspend fun playlist(prefs: Prefs): String {
        if (prefs.placeName.isNotBlank()) return playlistFor(prefs.placeName)
        if (prefs.autoPlaceName.isNotBlank() || prefs.autoRegion.isNotBlank()) {
            return playlistFor("${prefs.autoPlaceName} ${prefs.autoRegion}".trim())
        }
        val place = WeatherRepository.locateByIp()
        return playlistFor(place?.let { "${it.name} ${it.region}" })
    }

    suspend fun load(prefs: Prefs): IptvData {
        val url = playlist(prefs)
        return Net.lines(url, timeoutMs = 60_000) { IptvRepository.parseM3u(it, LABEL) }
    }
}
