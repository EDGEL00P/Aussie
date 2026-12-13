package com.aussie.tv

import android.content.Intent
import com.aussie.tv.data.DebridItem
import com.aussie.tv.data.SettingsStore

/**
 * Release stub. It keeps the shape the UI reads, and holds no fixture, no
 * sample title and no forced-failure switch. A shipped build therefore cannot
 * be driven by a launch intent.
 */
object DebugSeed {

    val weatherFailure: Boolean = false
    val tubeAuthFailure: Boolean = false
    val sportsSegment: String? = null
    val liveSegment: String? = null
    val tubePage: String? = null
    val appsPane: String? = null
    val libraryFixture: List<DebridItem> = emptyList()

    @Suppress("UNUSED_PARAMETER")
    fun apply(intent: Intent?, store: SettingsStore) = Unit
}
