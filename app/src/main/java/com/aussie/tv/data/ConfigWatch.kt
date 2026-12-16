package com.aussie.tv.data

import android.content.Context
import java.io.File

object ConfigWatch {

    const val FILE_NAME = "aussie-config.json"
    private const val MAX_CONFIG_BYTES = 256 * 1024L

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
        if (!file.exists() || file.length() > MAX_CONFIG_BYTES) return false
        val text = runCatching { file.readText() }.getOrNull() ?: return false
        // Parse and validate once off-lock, then merge atomically against the latest state.
        val parsed = runCatching { ConfigImport.extractSettingsObject(text) }.getOrNull() ?: return false
        // A pushed file is a silent import: it must not repoint the app-update source.
        parsed.remove("updateUrl")
        store.update { current -> ConfigImport.applyJson(parsed, current) }
        // The file carries every pasted key, so consume it outright: renaming it to
        // ".applied" kept the secrets on app-external storage indefinitely.
        runCatching {
            File(dir, "$FILE_NAME.applied").delete()
            file.delete()
        }
        return true
    }
}
