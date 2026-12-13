package com.aussie.tv.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cacheDataStore by preferencesDataStore(name = "aussie_cache")

/**
 * DataStore-backed TTL/migration markers (step 2).
 * Existing SharedPreferences stores remain source-of-truth until migrated;
 * this records migration state and cache timestamps.
 */
class StoreMigrations(private val context: Context) {
    private val ds = context.cacheDataStore

    suspend fun isPlaybackMigrated(): Boolean =
        ds.data.map { it[PLAYBACK_MIGRATED] == true }.first()

    suspend fun markPlaybackMigrated() {
        ds.edit { it[PLAYBACK_MIGRATED] = true }
    }

    suspend fun setLastShelfRefresh(key: String, atMs: Long = System.currentTimeMillis()) {
        ds.edit { it[longPreferencesKey("shelf_refresh_$key")] = atMs }
    }

    suspend fun lastShelfRefresh(key: String): Long =
        ds.data.map { it[longPreferencesKey("shelf_refresh_$key")] ?: 0L }.first()

    companion object {
        private val PLAYBACK_MIGRATED = booleanPreferencesKey("playback_migrated")
    }
}
