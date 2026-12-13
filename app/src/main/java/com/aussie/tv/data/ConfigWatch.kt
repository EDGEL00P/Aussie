package com.aussie.tv.data

import android.content.Context
import java.io.File

object ConfigWatch {

    const val FILE_NAME = "aussie-config.json"

    /**
     * Reads a config dropped into the app's external files dir. It can be
     * delivered with `adb push` or Send Files to TV / LocalSend, so no text is
     * ever typed on the TV remote:
     *
     *   adb push aussie-config.json /sdcard/Android/data/com.aussie.tv/files/aussie-config.json
     */
    fun importIfPresent(context: Context, store: SettingsStore): Boolean {
        val dir = context.getExternalFilesDir(null) ?: return false
        val file = File(dir, FILE_NAME)
        if (!file.exists()) return false
        val text = runCatching { file.readText() }.getOrNull() ?: return false
        val prefs = runCatching { ConfigImport.fromJson(text, store.current) }.getOrNull() ?: return false
        store.update { prefs }
        runCatching {
            val applied = File(dir, "$FILE_NAME.applied")
            if (applied.exists()) applied.delete()
            file.renameTo(applied)
        }
        return true
    }
}
