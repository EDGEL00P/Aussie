package com.aussie.tv.data

import android.content.Context
import androidx.core.content.edit

/**
 * Remembers that AUSSIE started Android's installer, so the copy that comes
 * back afterwards knows the update was started here.
 *
 * The installer takes the screen and Android kills the old process, so nothing
 * inside AUSSIE can see the end of the install. [com.aussie.tv.BootReceiver]
 * runs in the new copy: a recent stamp means "our own update just finished,
 * put Home back".
 */
object SelfUpdate {

    private const val FILE = "aussie_self_update"
    private const val KEY_AT = "askedAt"
    private const val KEY_TARGET = "targetCode"
    private const val KEY_FROM = "fromCode"

    /** Long enough for a slow install on the Shield, short enough to drop a stale stamp. */
    private const val WINDOW_MS = 15 * 60_000L
    /** Drop a cancelled/failed install note automatically after 24 hours. */
    private const val NOTE_TTL_MS = 24 * 60 * 60_000L

    /** Call right before the installer opens. */
    fun markAsked(context: Context, targetCode: Int = 0, fromCode: Int = 0) {
        // commit() flushes synchronously before PackageInstaller kills this process during replacement.
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) {
            putLong(KEY_AT, System.currentTimeMillis())
            putInt(KEY_TARGET, targetCode)
            putInt(KEY_FROM, fromCode)
        }
    }

    /** True when AUSSIE opened the installer recently, so this copy came from our own update. */
    fun wasOurInstall(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val asked = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY_AT, 0L)
        return asked > 0L && now - asked in 0..WINDOW_MS
    }

    /** Describes the outcome of a recent update attempt if this version did not advance. */
    fun failedNote(context: Context, currentCode: Int, now: Long = System.currentTimeMillis()): String? {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val asked = p.getLong(KEY_AT, 0L)
        val target = p.getInt(KEY_TARGET, 0)
        val from = p.getInt(KEY_FROM, 0)
        if (asked <= 0L || now - asked !in 0..NOTE_TTL_MS) return null
        if (target <= 0 || currentCode >= target) return null
        return if (from > 0 && currentCode == from) {
            "Previous update did not finish installing."
        } else {
            null
        }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            remove(KEY_AT)
            remove(KEY_TARGET)
            remove(KEY_FROM)
        }
    }
}
