package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Open-Meteo needs no API key. If the viewer has not picked a place yet the
 * automatic fix is used: the internet address, the city of the TV's own clock
 * zone, the last good answer, and Sydney only so the HUD is never empty.
 */
object WeatherRepository {

    /** A point on the map. [timezone] is the IANA zone a lookup named for it. */
    data class Place(
        val name: String,
        val region: String,
        val latitude: Double,
        val longitude: Double,
        val timezone: String = "",
    )

    private const val SYDNEY_LAT = -33.8688
    private const val SYDNEY_LON = 151.2093

    suspend fun forecast(prefs: Prefs): Forecast = withContext(Dispatchers.IO) {
        val place = if (prefs.hasPlace) null else resolve(prefs)
        val lat = if (prefs.hasPlace) prefs.latitude else place?.latitude ?: SYDNEY_LAT
        val lon = if (prefs.hasPlace) prefs.longitude else place?.longitude ?: SYDNEY_LON

        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
            ",snowfall_sum,rain_sum,showers_sum" +
            "&timezone=auto&forecast_days=7&forecast_hours=12&wind_speed_unit=kmh"
        val root = JSONObject(Net.get(url, timeoutMs = 25_000))
        val current = root.optJSONObject("current") ?: JSONObject()
        val daily = root.optJSONObject("daily") ?: JSONObject()
        val codes = daily.optJSONArray("weather_code")
        val dayTime = daily.optJSONArray("time")
        val max = daily.optJSONArray("temperature_2m_max")
        val min = daily.optJSONArray("temperature_2m_min")
        val sunrise = daily.optJSONArray("sunrise")
        val sunset = daily.optJSONArray("sunset")
        val snowSum = daily.optJSONArray("snowfall_sum")
        val rainSum = daily.optJSONArray("rain_sum")
        val showerSum = daily.optJSONArray("showers_sum")

        val hourly = root.optJSONObject("hourly") ?: JSONObject()
        val hourTime = hourly.optJSONArray("time")
        val hourTemp = hourly.optJSONArray("temperature_2m")
        val hourCode = hourly.optJSONArray("weather_code")
        val hourPop = hourly.optJSONArray("precipitation_probability")
        val nowHour = current.str("time").take(13)
        val hours = ArrayList<HourForecast>(12)
        if (hourTime != null && hourTemp != null) {
            // Start at the hour that holds the observation, so the strip never
            // opens on a past hour. Empty current time keeps index 0.
            val start = (0 until hourTime.length()).firstOrNull {
                hourTime.str(it).take(13) >= nowHour
            } ?: 0
            for (i in start until minOf(start + 12, hourTime.length())) {
                hours.add(
                    HourForecast(
                        label = hourLabel(hourTime.str(i), i == start, prefs.clock24),
                        time = hourTime.str(i),
                        temp = hourTemp.optDouble(i, 0.0).takeIf { it.isFinite() }?.roundToInt() ?: 0,
                        code = hourCode?.optInt(i) ?: 0,
                        precip = hourPop?.optInt(i) ?: 0,
                    )
                )
            }
        }

        val days = ArrayList<DayForecast>(7)
        if (codes != null) {
            for (i in 0 until codes.length()) {
                days.add(
                    DayForecast(
                        label = dayLabel(i, dayTime?.str(i).orEmpty()),
                        code = codes.optInt(i),
                        max = max?.optDouble(i, 0.0)?.takeIf { it.isFinite() }?.roundToInt() ?: 0,
                        min = min?.optDouble(i, 0.0)?.takeIf { it.isFinite() }?.roundToInt() ?: 0,
                        snow = snowSum?.optDouble(i, 0.0)?.takeIf { it.isFinite() } ?: 0.0,
                        precip = (rainSum?.optDouble(i, 0.0)?.takeIf { it.isFinite() } ?: 0.0) +
                            (showerSum?.optDouble(i, 0.0)?.takeIf { it.isFinite() } ?: 0.0),
                    )
                )
            }
        }

        // Falls back to the two places whose coordinates we use, never to a guess.
        val label = prefs.placeName.ifBlank { place?.name.orEmpty() }
            .ifBlank { place?.region.orEmpty() }
            .ifBlank { "Sydney" }
        val region = when {
            prefs.hasPlace -> prefs.placeName.substringAfter(", ", "").trim()
            place != null -> place.region
            else -> "Australia"
        }

        Forecast(
            place = label,
            region = region,
            temp = current.optDouble("temperature_2m", 0.0).takeIf { it.isFinite() }?.roundToInt() ?: 0,
            feels = current.optDouble("apparent_temperature", 0.0).takeIf { it.isFinite() }?.roundToInt() ?: 0,
            code = current.optInt("weather_code"),
            wind = current.optDouble("wind_speed_10m", 0.0).takeIf { it.isFinite() }?.roundToInt() ?: 0,
            humidity = current.optDouble("relative_humidity_2m", 0.0).takeIf { it.isFinite() }?.roundToInt() ?: 0,
            sunrise = sunrise?.str(0)?.substringAfter('T', "--:--") ?: "--:--",
            sunset = sunset?.str(0)?.substringAfter('T', "--:--") ?: "--:--",
            days = days,
            isDay = current.optInt("is_day", 1) == 1,
            precip = hours.firstOrNull()?.precip ?: 0,
            hours = hours,
            lat = lat,
            lon = lon,
            localTime = current.str("time").substringAfter('T', "").take(5),
            placeFound = place != null,
        )
    }

    /**
     * The automatic place: the internet address, then the city of the TV's own
     * clock zone, then the last good answer. The saved city beats Sydney, so a
     * lookup that fails keeps the app on the viewer's town.
     */
    suspend fun resolve(prefs: Prefs): Place? {
        // The ISP can route an address through another state, so a Hobart line
        // answers Melbourne. The TV's own clock zone is not a guess: when the
        // lookup names a different zone, take the city that shares the TV's.
        val here = java.util.TimeZone.getDefault().id
        val ip = locateByIp()
        if (ip != null && ip.agreesWith(here)) return ip
        attempt { placeInZone(here) }.getOrNull()?.let { return it }
        if (ip != null) return ip
        return saved(prefs)
    }

    private fun Place.agreesWith(zone: String): Boolean = timezone.isBlank() || timezone == zone

    private fun saved(prefs: Prefs): Place? {
        if (prefs.autoPlaceName.isBlank() ||
            (prefs.autoLatitude == 0.0 && prefs.autoLongitude == 0.0)
        ) return null
        return Place(
            name = prefs.autoPlaceName,
            region = prefs.autoRegion,
            latitude = prefs.autoLatitude,
            longitude = prefs.autoLongitude,
        )
    }

    /**
     * The city that shares a time zone. Zones are named after their city
     * ("Australia/Hobart"), and the geocoder returns the zone of every result,
     * so the match is exact and never a guess.
     */
    suspend fun placeInZone(zone: String): Place? {
        val city = zone.substringAfterLast('/').replace('_', ' ').trim()
        if (city.isBlank()) return null
        return search(city).firstOrNull { it.timezone == zone }
    }

    /**
     * Keyless IP geolocation, first answer wins. ipapi.co now answers
     * unauthenticated clients with a Cloudflare challenge page (403, checked
     * 2026-12-09), so it is the last resort, not the first.
     */
    val IP_LOCATORS = listOf(
        "https://ipwho.is/",
        "https://free.freeipapi.com/api/v1/json",
        "https://ipapi.co/json/",
    )

    suspend fun locateByIp(): Place? = coroutineScope {
        // Query primary locators concurrently with a tight timeout; only hit last-resort ipapi.co if both fail.
        val primary = IP_LOCATORS.dropLast(1)
        val answers = primary.map { url ->
            async {
                kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                    attempt { parseIpPlace(Net.get(url, timeoutMs = 4_000)) }.getOrNull()
                }
            }
        }.awaitAll().filterNotNull()
        consensus(answers)?.let { return@coroutineScope it }
        val fallback = IP_LOCATORS.lastOrNull() ?: return@coroutineScope null
        kotlinx.coroutines.withTimeoutOrNull(4_500L) {
            attempt { parseIpPlace(Net.get(fallback, timeoutMs = 4_000)) }.getOrNull()
        }
    }

    /**
     * All hosts answer for the same address, but each rounds the city to a
     * different point. Keep the city most of them name, then average their
     * points: the middle lands nearer the city centre than any one host alone.
     * Ties keep the host order in [IP_LOCATORS].
     */
    fun consensus(places: List<Place>): Place? {
        if (places.isEmpty()) return null
        val best = places.groupBy { it.name.trim().lowercase(Locale.US) }
            .entries
            .maxByOrNull { it.value.size }
            ?.value
            ?: return null
        val first = best.first()
        return Place(
            name = first.name,
            region = best.map { it.region }.firstOrNull { it.isNotBlank() }.orEmpty(),
            latitude = best.map { it.latitude }.average(),
            longitude = best.map { it.longitude }.average(),
            timezone = best.map { it.timezone }.firstOrNull { it.isNotBlank() }.orEmpty(),
        )
    }

    /**
     * Reads ipwho.is (`city`, `region`, `latitude`), freeipapi (`cityName`,
     * `regionName`) and ipapi.co (`city`, `region`). Null for an error body,
     * a challenge page, or a 0,0 position.
     */
    fun parseIpPlace(text: String): Place? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (root.has("success") && !root.optBoolean("success", true)) return null
        if (root.optBoolean("error", false)) return null
        val lat = root.optDouble("latitude", 0.0).takeUnless { it.isNaN() } ?: 0.0
        val lon = root.optDouble("longitude", 0.0).takeUnless { it.isNaN() } ?: 0.0
        if (lat == 0.0 && lon == 0.0) return null
        val city = root.str("city").ifBlank { root.str("cityName") }
        val region = root.str("region").ifBlank { root.str("regionName") }
        val country = root.str("country").ifBlank { root.str("countryName") }
        val timezone = when (val zone = root.opt("timezone")) {
            is JSONObject -> zone.str("id")
            is String -> zone
            null -> root.optJSONArray("timeZones")?.str(0).orEmpty()
            else -> root.optJSONArray("timeZones")?.str(0).orEmpty()
        }
        // A city name is what free-to-air TV picks its playlist from. A host
        // that names only a region must not be relabelled Sydney.
        return Place(
            name = city.ifBlank { region }.ifBlank { country },
            region = region.ifBlank { country },
            latitude = lat,
            longitude = lon,
            timezone = timezone,
        )
    }

    suspend fun search(query: String): List<Place> = withContext(Dispatchers.IO) {
        val phrase = SearchText.searchPhrase(query).ifBlank { query.trim() }
        if (phrase.isBlank()) return@withContext emptyList()
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(phrase, "UTF-8") + "&count=8&language=en&format=json"
        val root = JSONObject(Net.get(url, timeoutMs = 15_000))
        val results = root.optJSONArray("results") ?: return@withContext emptyList()
        // A place that really carries this postcode answers a postcode better than
        // one whose name merely looks like it. Australian postcodes are not in
        // this geocoder at all, so they find nothing here.
        val found = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.sortedByDescending { obj ->
            obj.optJSONArray("postcodes")?.let { codes -> (0 until codes.length()).any { codes.str(it) == phrase } } == true
        }
        val places = ArrayList<Place>()
        for (obj in found) {
            val lat = obj.optDouble("latitude", Double.NaN)
            val lon = obj.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val name = obj.strOrNull("name") ?: continue
            places.add(
                Place(
                    name = name,
                    region = listOfNotNull(
                        obj.strOrNull("admin1"),
                        obj.strOrNull("country"),
                    ).joinToString(", "),
                    latitude = lat,
                    longitude = lon,
                    timezone = obj.str("timezone"),
                )
            )
        }
        // Geocoders return fuzzy matches in their own order; put the exact and
        // prefix names first, then keep any valid geocoder matches (e.g. postcodes
        // or accented names) that ASCII-only ranking scored zero.
        val ranked = SearchText.rank(phrase, places, fields = { place ->
            listOf(
                SearchText.Field(place.name, 1.2),
                SearchText.Field("${place.name} ${place.region}"),
            )
        }).map { it.value }
        (ranked + places)
            .distinctBy { "${it.name}|${it.region}|${it.latitude}|${it.longitude}" }
            .take(8)
    }

    /**
     * Rain radar frames come from RainViewer: the last two hours of real radar
     * sweeps, about ten minutes apart. Its forecast frames were withdrawn at the
     * start of 2026, so every frame now is an observation.
     */
    data class Radar(val host: String, val frames: List<RadarFrame>)

    data class RadarFrame(
        val time: Long,
        val path: String,
        /** True for frames ahead of now. RainViewer no longer publishes any, so this is always false. */
        val nowcast: Boolean,
    ) {
        // RainViewer keeps only the Universal Blue scheme (2) on the free tier
        // and stops at zoom 7, so callers must overzoom above that.
        fun tileUrl(zoom: Int, x: Int, y: Int, host: String = "https://tilecache.rainviewer.com"): String {
            val base = host.ifBlank { "https://tilecache.rainviewer.com" }.trimEnd('/')
            return "$base$path/512/$zoom/$x/$y/2/1_1.png"
        }
    }

    suspend fun radar(): Radar = withContext(Dispatchers.IO) {
        val root = JSONObject(
            Net.get("https://api.rainviewer.com/public/weather-maps.json", timeoutMs = 15_000)
        )
        val host = root.str("host").ifBlank { "https://tilecache.rainviewer.com" }
        val radar = root.optJSONObject("radar") ?: JSONObject()
        val frames = ArrayList<RadarFrame>(16)
        fun read(key: String, nowcast: Boolean, keep: Int, fromEnd: Boolean) {
            val arr = radar.optJSONArray(key) ?: return
            val from = if (fromEnd) (arr.length() - keep).coerceAtLeast(0) else 0
            val to = if (fromEnd) arr.length() else minOf(keep, arr.length())
            for (i in from until to) {
                val obj = arr.optJSONObject(i) ?: continue
                val path = obj.str("path")
                if (path.isBlank()) continue
                frames.add(RadarFrame(obj.optLong("time"), path, nowcast))
            }
        }
        read("past", false, 12, fromEnd = true)
        Radar(host, frames)
    }

    /** "NOW" for the current hour, then the hour on the viewer's dial: "9PM" or "21". */
    fun hourLabel(iso: String, now: Boolean, use24: Boolean): String {
        if (now) return "NOW"
        val time = runCatching { LocalTime.parse(iso.substringAfter('T')) }.getOrNull()
            ?: return "--"
        return if (use24) {
            time.format(DateTimeFormatter.ofPattern("H", Locale.US))
        } else {
            time.format(DateTimeFormatter.ofPattern("ha", Locale.US)).uppercase(Locale.US)
        }
    }

    /** "TODAY", then the weekday at the place, not at the TV. */
    private fun dayLabel(index: Int, date: String): String {
        if (index == 0) return "TODAY"
        val day = runCatching { LocalDate.parse(date) }.getOrNull()
            ?: LocalDate.now().plusDays(index.toLong())
        return day.format(DateTimeFormatter.ofPattern("EEE", Locale.US)).uppercase(Locale.US)
    }
}
