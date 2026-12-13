package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherFeaturesTest {

    private fun app(pkg: String, label: String) = AppEntry(
        label = label,
        packageName = pkg,
        activity = "$pkg.Main",
        icon = null,
    )

    @Test
    fun appShelfRenameHidePinOrderAndFoldersRoundTrip() {
        val installed = listOf(
            app("com.alpha", "Alpha"),
            app("com.beta", "Beta"),
            app("com.gamma", "Gamma"),
            app("com.delta", "Delta"),
        )

        var state = AppShelfState()
        state = AppShelfCodec.setLabel(state, "com.alpha", "Movies")
        state = AppShelfCodec.toggleHidden(state, "com.beta")
        state = AppShelfCodec.togglePinned(state, "com.gamma")
        state = AppShelfCodec.togglePinned(state, "com.alpha")
        state = AppShelfCodec.createFolder(state, "Streaming", listOf("com.delta"), id = "f1")
        state = AppShelfCodec.addToFolder(state, "f1", "com.gamma")
        state = AppShelfCodec.moveApp(state, "com.gamma", -1, listOf("com.alpha", "com.gamma"))

        val json = AppShelfCodec.toJson(state)
        val restored = AppShelfCodec.fromJson(json)

        assertEquals("Movies", restored.customLabels["com.alpha"])
        assertTrue(restored.isHidden("com.beta"))
        assertFalse(restored.isHidden("com.alpha"))
        assertEquals(listOf("com.gamma", "com.alpha"), restored.pinnedApps)
        assertEquals(listOf("Gamma", "Movies"), restored.pinnedEntries(installed).map { it.label })

        val visibleUnfoldered = restored.effectiveApps(installed, includeHidden = false, excludeFoldered = true)
        assertEquals(listOf("com.alpha"), visibleUnfoldered.map { it.packageName })

        val visibleAll = restored.effectiveApps(installed, includeHidden = false, excludeFoldered = false)
        assertEquals(listOf("com.gamma", "com.alpha", "com.delta"), visibleAll.map { it.packageName })

        val withHidden = restored.effectiveApps(installed, includeHidden = true, excludeFoldered = false)
        assertEquals(4, withHidden.size)

        val folder = restored.folders.single()
        assertEquals("Streaming", folder.name)
        assertEquals(listOf("com.delta", "com.gamma"), folder.packages)

        val renamed = AppShelfCodec.renameFolder(restored, "f1", "Media")
        assertEquals("Media", renamed.folders.single().name)
        val dissolved = AppShelfCodec.deleteFolder(renamed, "f1")
        assertTrue(dissolved.folders.isEmpty())
    }

    @Test
    fun remoteRemapCodecRoundTripsAndUpserts() {
        val r1 = KeyRemapRule(
            keyCode = 183,
            scanCode = 398,
            keyName = "PROG RED",
            tapAction = KeyRemapRule.ACTION_RECENTS,
            doubleTapAction = KeyRemapRule.ACTION_SCREENSAVER,
            holdAction = KeyRemapRule.ACTION_SEARCH,
        )
        val r2 = KeyRemapRule(
            keyCode = 184,
            scanCode = 399,
            keyName = "PROG GREEN",
            tapAction = KeyRemapRule.PREFIX_APP + "com.netflix.ninja",
        )
        val list = RemoteRemapCodec.upsert(RemoteRemapCodec.upsert(emptyList(), r1), r2)
        val decoded = RemoteRemapCodec.fromJson(RemoteRemapCodec.toJson(list))
        assertEquals(2, decoded.size)
        assertEquals(KeyRemapRule.ACTION_RECENTS, decoded[0].tapAction)
        assertEquals(KeyRemapRule.ACTION_SCREENSAVER, decoded[0].doubleTapAction)
        assertEquals(KeyRemapRule.ACTION_SEARCH, decoded[0].holdAction)
        assertEquals(KeyRemapRule.PREFIX_APP + "com.netflix.ninja", decoded[1].tapAction)

        // Updating a rule with all ACTION_NONE removes it.
        val cleared = RemoteRemapCodec.upsert(decoded, r1.copy(
            tapAction = KeyRemapRule.ACTION_NONE,
            doubleTapAction = KeyRemapRule.ACTION_NONE,
            holdAction = KeyRemapRule.ACTION_NONE,
        ))
        assertEquals(1, cleared.size)
        assertEquals(184, cleared.single().keyCode)
    }

    @Test
    fun recentRelativeTimeFormatsCleanly() {
        val now = 1_000_000_000L
        assertEquals("Just now", RecentAppsRepository.relativeTime(now - 20_000L, now))
        assertEquals("5m ago", RecentAppsRepository.relativeTime(now - 5 * 60_000L, now))
        assertEquals("3h ago", RecentAppsRepository.relativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2d ago", RecentAppsRepository.relativeTime(now - 2 * 86_400_000L, now))
    }
}
