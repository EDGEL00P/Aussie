package com.aussie.tv.data

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * The HOME role on Android 10+. When AUSSIE holds it, nothing should ever send
 * the viewer to the system "Default home app" picker. When it does not, the
 * role request is a single confirm dialog instead of that picker.
 */
object HomeRole {

    private const val PREFS = "home_role"
    private const val KEY_ASKED = "asked_version"

    private fun roles(context: Context): RoleManager? =
        context.getSystemService(RoleManager::class.java)
            ?.takeIf { runCatching { it.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false) }

    fun isDefault(context: Context): Boolean {
        roles(context)?.let { rm ->
            return runCatching { rm.isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)
        }
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == context.packageName
    }

    /** The system confirm dialog, or null when the role is held or unavailable. */
    fun requestIntent(context: Context): Intent? {
        if (isDefault(context)) return null
        return roles(context)?.let { runCatching { it.createRequestRoleIntent(RoleManager.ROLE_HOME) }.getOrNull() }
    }

    /** Ask by itself at most once per installed version, and never when already home. */
    fun shouldAutoAsk(context: Context, versionCode: Int): Boolean {
        if (isDefault(context)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_ASKED, -1) != versionCode
    }

    fun markAsked(context: Context, versionCode: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_ASKED, versionCode).apply()
    }

    /** Last resort when the role dialog is missing: the system home picker. */
    fun openSystemPicker(context: Context): Boolean {
        val intent = Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
