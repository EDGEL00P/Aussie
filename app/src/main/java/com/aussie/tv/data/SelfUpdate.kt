package com.aussie.tv.data

import android.content.Context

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

    /** Long enough for a slow install on the Shield, short enough to drop a stale stamp. */
    private const val WINDOW_MS = 15 * 60_000L

    /** Call right before the installer opens. */
    fun markAsked(context: Context) {
        // commit() flushes synchronously before PackageInstaller kills this process during replacement.
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_AT, System.currentTimeMillis())
            .commit()
    }

    /** True when AUSSIE opened the installer recently, so this copy came from our own update. */
    fun wasOurInstall(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val asked = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY_AT, 0L)
        return asked > 0L && now - asked in 0..WINDOW_MS
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY_AT).apply()
    }
}
