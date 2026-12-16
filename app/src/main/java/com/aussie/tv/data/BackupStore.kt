package com.aussie.tv.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Backup & restore in public `Download/AUSSIE` via `MediaStore.Downloads`.
 *
 * No storage permission is needed to write or to restore files created by this
 * install. On API 30+ Scoped Storage, MediaStore hides files owned by a prior
 * install after uninstall/reinstall, so post-reinstall restore uses Android's
 * document picker via [restoreFromUri].
 */
object BackupStore {
    private const val FORMAT = "aussie-backup"
    private const val VERSION = 1
    private const val RELATIVE_DIR = "Download/AUSSIE"
    private const val KEEP_BACKUPS = 5
    private const val MAX_BACKUP_BYTES = 1024 * 1024
    private val STAMP_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.US)

    data class BackupResult(val fileName: String, val sizeBytes: Int)

    fun buildJson(context: Context, prefs: Prefs): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("createdAt", System.currentTimeMillis())
        // Backups sit in public Downloads: keys, sign-ins, server URLs and coordinates stay on the device.
        root.put("settings", JSONObject(ConfigImport.toJson(prefs, includeSecrets = false)))
        root.put("profiles", JSONObject(Profiles.exportBundle(context)))
        return root.toString(2)
    }

    private fun restoreJsonInternal(context: Context, json: String, store: SettingsStore): Boolean {
        // A truncated or hand-edited file is "not a valid backup", not a raw JSONException.
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
        val settingsObj = root.optJSONObject("settings")
        val target = when {
            settingsObj != null && ConfigImport.hasRecognizedKeys(settingsObj) -> settingsObj
            ConfigImport.hasRecognizedKeys(root) -> root
            else -> return false
        }
        // Import profiles before applying settings so a malformed profile bundle fails
        // before mutating settings (no partial restore).
        val profilesObj = root.optJSONObject("profiles")
        if (profilesObj != null) {
            Profiles.importBundle(context, profilesObj.toString())
        }
        store.update { current -> ConfigImport.applyJson(target, current) }
        return true
    }

    fun restoreJson(context: Context, json: String, store: SettingsStore): Boolean =
        restoreJsonInternal(context, json, store)

    /** Writes an atomic timestamped backup to `Download/AUSSIE` and prunes older copies beyond 5. */
    suspend fun saveToDownloads(context: Context, prefs: Prefs): BackupResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val payload = buildJson(app, prefs).toByteArray(Charsets.UTF_8)
        val requestedName = "aussie-backup-${LocalDateTime.now().format(STAMP_FMT)}.json"
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, requestedName)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AUSSIE")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create backup in $RELATIVE_DIR.")
        try {
            resolver.openOutputStream(uri)?.use { it.write(payload) }
                ?: throw IllegalStateException("Could not write backup file.")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        val actualName = queryDisplayName(resolver, uri) ?: requestedName
        pruneOld(app)
        BackupResult(actualName, payload.size)
    }

    /**
     * Restores the newest backup file owned by this install in `Download/AUSSIE`.
     * Returns file name or null if none are visible (including after reinstall on API 30+).
     */
    suspend fun restoreLatestFromDownloads(context: Context, store: SettingsStore): String? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.DATE_MODIFIED,
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0"
        val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/AUSSIE%", "aussie-backup-%.json")
        val sort = "${MediaStore.Downloads.DATE_MODIFIED} DESC, ${MediaStore.Downloads._ID} DESC"
        resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, sort)?.use { cursor ->
            if (!cursor.moveToFirst()) return@withContext null
            var lastName = "backup.json"
            do {
                val id = cursor.getLong(0)
                val name = cursor.getString(1) ?: "backup.json"
                lastName = name
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                val restored = runCatching {
                    val text = readCappedText(resolver, uri)
                    text.isNotBlank() && restoreJsonInternal(app, text, store)
                }.getOrDefault(false)
                if (restored) return@withContext name
            } while (cursor.moveToNext())
            throw IllegalStateException("Backup file $lastName is invalid.")
        }
    }

    /** Restores a backup chosen through Android's document picker (works across reinstall on API 30+). */
    suspend fun restoreFromUri(context: Context, uri: Uri, store: SettingsStore): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val text = readCappedText(resolver, uri)
        if (text.isBlank() || !restoreJson(app, text, store)) {
            throw IllegalStateException("The selected file is not a valid AUSSIE backup.")
        }
        queryDisplayName(resolver, uri) ?: "backup.json"
    }

    private fun readCappedText(resolver: android.content.ContentResolver, uri: Uri): String =
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_BACKUP_BYTES) throw IllegalStateException("Backup file is too large.")
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }.orEmpty()

    private fun queryDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? =
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()

    private fun pruneOld(context: Context) {
        runCatching {
            val resolver = context.contentResolver
            val projection = arrayOf(MediaStore.Downloads._ID)
            val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0"
            val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/AUSSIE%", "aussie-backup-%.json")
            val sort = "${MediaStore.Downloads.DATE_MODIFIED} DESC, ${MediaStore.Downloads._ID} DESC"
            val ids = ArrayList<Long>()
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, sort)?.use { c ->
                while (c.moveToNext()) ids += c.getLong(0)
            }
            ids.drop(KEEP_BACKUPS).forEach { id ->
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                resolver.delete(uri, null, null)
            }
        }
    }
}
