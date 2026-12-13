package com.aussie.tv

import android.content.Intent
import com.aussie.tv.data.DebridItem
import com.aussie.tv.data.SettingsStore
import kotlinx.coroutines.runBlocking

/**
 * adb-only fixture hook, compiled into debug builds only. A debug build reads a
 * playlist and guide URL from the launch intent so a screen can be rendered
 * against known content:
 *
 *   adb shell am start -n com.aussie.tv/.MainActivity \
 *       --es debug_m3u http://10.0.2.2:8123/list.m3u
 *
 * The release source set holds a stub with the same shape and no data, so a
 * shipped build carries none of these fixtures.
 */
object DebugSeed {

    /** Force the place lookup to fail, so the inline error state can be rendered. */
    var weatherFailure: Boolean = false
        private set

    /** Force the YouTube sign-in attempt to fail. */
    var tubeAuthFailure: Boolean = false
        private set

    /** Open Sports on a given segment, so the rigid D-pad path is not needed. */
    var sportsSegment: String? = null
        private set

    /** Open Live TV on a given segment (CHANNELS or GUIDE). */
    var liveSegment: String? = null
        private set

    /** Open a YouTube page straight away: signin, search or gaming. */
    var tubePage: String? = null
        private set

    /** Open the merged Apps tab on a pane: "weather" or "apps". */
    var appsPane: String? = null
        private set

    /** One cloud library entry, so the library detail surface renders without a key. */
    var libraryFixture: List<DebridItem> = emptyList()
        private set

    fun apply(intent: Intent?, store: SettingsStore) {
        if (intent == null) return
        weatherFailure = intent.getBooleanExtra("debug_weather_fail", false)
        tubeAuthFailure = intent.getBooleanExtra("debug_auth_fail", false)
        sportsSegment = intent.getStringExtra("debug_sports")
        liveSegment = intent.getStringExtra("debug_live")
        tubePage = intent.getStringExtra("debug_tube")
        appsPane = intent.getStringExtra("debug_apps")
        libraryFixture = if (intent.getBooleanExtra("debug_library", false)) {
            listOf(
                DebridItem(
                    key = "debug-library-1",
                    provider = "torbox",
                    title = "Harbour Lights 2026 1080p WEB-DL",
                    bytes = 8_589_934_592L,
                    status = "downloaded",
                ),
                DebridItem(
                    key = "debug-library-2",
                    provider = "torbox",
                    title = "Coastal Road 2025 2160p BluRay",
                    bytes = 21_474_836_480L,
                    status = "cached",
                ),
            )
        } else emptyList()
        val m3u = intent.getStringExtra("debug_m3u") ?: return
        val epg = intent.getStringExtra("debug_epg")
        runBlocking {
            store.update { prefs ->
                prefs.copy(m3uUrl = m3u, epgUrls = epg ?: prefs.epgUrls)
            }
        }
    }
}
