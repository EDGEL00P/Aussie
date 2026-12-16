package com.aussie.tv.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.aussie.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest

/** One release, as the update file describes it. */
data class UpdateInfo(
    val code: Int,
    val name: String,
    /** The APK: an absolute address, or one relative to the update file. */
    val apk: String,
    /** Lower-case SHA-256 of the APK; empty when the file gives none. */
    val sha256: String,
    val notes: String,
    val expectedBytes: Long = 0L,
)

/**
 * Updates without adb: read a small JSON file, fetch the APK it names, check
 * it, then hand it to Android's installer.
 *
 * The file, at the address set in Options > General > App updates:
 * `{"versionCode": 52, "versionName": "2.0.1", "apk": "aussie.apk",
 * "sha256": "...", "notes": "What changed"}`
 *
 * The checks that decide are made here, not taken from the file: the APK must
 * carry this package name, a higher version code and the same signing
 * certificate as the copy already on the box. Anything else is deleted before
 * the installer is asked, so a wrong or replaced file never installs.
 */
object AppUpdate {

    /** The newest release found, or null when this copy is current. */
    var available by mutableStateOf<UpdateInfo?>(null)
        private set

    /** One line under the row: checking, downloading, or what went wrong. */
    var message by mutableStateOf<String?>(null)

    var busy by mutableStateOf(false)
        private set

    const val DEFAULT_UPDATE_URL = "https://api.github.com/repos/EDGEL00P/Aussie/releases/latest"
    private const val MIN_FREE_FALLBACK_BYTES = 180L * 1024L * 1024L

    /**
     * Deletes leftover APKs from previous installs so cache doesn't bloat on TV
     * boxes. Runs once per app version, not once per Activity create: a download
     * in flight must survive a recreation mid-stream.
     */
    fun cleanupCache(context: Context) {
        val prefs = context.getSharedPreferences("aussie_update", Context.MODE_PRIVATE)
        if (prefs.getInt("cleaned_version", 0) >= BuildConfig.VERSION_CODE) return
        val dir = File(context.cacheDir, "updates")
        if (dir.isDirectory) dir.listFiles()?.forEach { runCatching { it.delete() } }
        prefs.edit().putInt("cleaned_version", BuildConfig.VERSION_CODE).apply()
    }

    /** Reads the update file (custom JSON or GitHub Releases API). Null means this copy is already the newest. */
    suspend fun check(address: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val target = address.trim().ifBlank { DEFAULT_UPDATE_URL }
        val headers = mapOf(
            "Cache-Control" to "no-cache",
            "Accept" to "application/vnd.github+json, application/json",
        )
        val text = Net.get(target, headers = headers, timeoutMs = 20_000)
        val json = JSONObject(text)
        // Support GitHub Releases API JSON when pointing at api.github.com/repos/.../releases/latest.
        if (json.has("tag_name") && json.has("assets")) {
            val tag = json.str("tag_name").trim().removePrefix("v").removePrefix("V")
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            var expectedBytes = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.str("name")
                    val dl = asset.str("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && dl.startsWith("http", ignoreCase = true)) {
                        apkUrl = dl
                        expectedBytes = asset.optLong("size", 0L)
                        break
                    }
                }
            }
            if (apkUrl.isEmpty()) return@withContext null
            val cleanTag = tag.trim().removePrefix("v").removePrefix("V")
            val newerCode = parseNewerGithubCode(cleanTag) ?: return@withContext null
            return@withContext UpdateInfo(
                code = newerCode,
                name = tag.ifBlank { newerCode.toString() },
                apk = apkUrl,
                sha256 = "",
                notes = json.str("body").trim(),
                expectedBytes = expectedBytes,
            )
        }
        val code = json.optInt("versionCode", 0)
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        val apk = json.str("apk").trim()
        if (apk.isEmpty()) throw IllegalStateException("The update file names no APK.")
        // A relative name sits beside the update file, so one folder holds both.
        val url = if (apk.startsWith("http://", ignoreCase = true) || apk.startsWith("https://", ignoreCase = true)) {
            apk
        } else {
            URL(URL(target), apk).toString()
        }
        UpdateInfo(
            code = code,
            name = json.str("versionName").ifBlank { code.toString() },
            apk = url,
            sha256 = json.str("sha256").trim().lowercase(),
            notes = json.str("notes").trim(),
            expectedBytes = json.optLong("size", 0L),
        )
    }

    private fun parseNewerGithubCode(cleanTag: String): Int? {
        if (cleanTag.isBlank()) return null
        val dotMatch = Regex("""(\d+(?:\.\d+)+)""").find(cleanTag)
        if (dotMatch != null) {
            val remoteParts = dotMatch.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
            val localParts = BuildConfig.VERSION_NAME.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-').split('.').mapNotNull { it.toIntOrNull() }
            val maxLen = maxOf(remoteParts.size, localParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val l = localParts.getOrElse(i) { 0 }
                if (r != l) return if (r > l) BuildConfig.VERSION_CODE + 1 else null
            }
            return null
        }
        val num = Regex("""\b(\d+)\b""").findAll(cleanTag).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        return if (num > BuildConfig.VERSION_CODE) num else null
    }

    /** Runs a check and keeps [available] and [message] in step with it. */
    suspend fun refresh(address: String) {
        if (busy) return
        val target = address.trim().ifBlank { DEFAULT_UPDATE_URL }
        busy = true
        message = "Checking..."
        try {
            val found = check(target)
            available = found
            message = if (found == null) {
                "AUSSIE ${BuildConfig.VERSION_NAME} is up to date."
            } else {
                "Version ${found.name} is ready."
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            if (message == "Checking...") message = null
            throw cancel
        } catch (error: Exception) {
            available = null
            message = "Can't read the update feed. ${error.message.orEmpty()}".trim()
        } finally {
            busy = false
        }
    }

    /**
     * Fetches the APK into the cache folder after checking available storage (3x APK size).
     */
    suspend fun download(context: Context, info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // One download at a time: clear older copies first so free space is accurate.
        dir.listFiles()?.forEach { it.delete() }
        val stat = android.os.StatFs(dir.path)
        val availBytes = stat.availableBytes
        val needBytes = if (info.expectedBytes > 0L) info.expectedBytes * 3L else MIN_FREE_FALLBACK_BYTES
        if (availBytes < needBytes) {
            val needMb = ((needBytes - availBytes) / (1024L * 1024L)).coerceAtLeast(1L)
            throw IllegalStateException("Not enough free storage on this device. Free at least $needMb MB and try again.")
        }
        val tmp = File(dir, "aussie-${info.code}.apk.part")
        val target = File(dir, "aussie-${info.code}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        var totalRead = 0L
        try {
            Net.openStream(info.apk, timeoutMs = 120_000) { input ->
                tmp.outputStream().use { sink ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalRead += read
                        digest.update(buffer, 0, read)
                        sink.write(buffer, 0, read)
                    }
                }
            }
            if (info.expectedBytes > 0L && totalRead != info.expectedBytes) {
                tmp.delete()
                throw IllegalStateException("Download ended early ($totalRead of ${info.expectedBytes} bytes).")
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256.isNotEmpty() && hash != info.sha256) {
                tmp.delete()
                throw IllegalStateException("The download does not match the hash in the update file.")
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw IllegalStateException("Could not save update file.")
            }
            target
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /**
     * Why this APK must not be installed, or null when it is safe: the same
     * app, a higher version, and the same signing key as the copy on the box.
     */
    fun problem(context: Context, file: File, info: UpdateInfo): String? {
        val manager = context.packageManager
        val archive = manager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "This file is not an Android app."
        if (archive.packageName != context.packageName) return "This file is a different app."
        if (info.code <= BuildConfig.VERSION_CODE || archive.longVersionCode <= BuildConfig.VERSION_CODE) {
            return "This file is not newer than the copy on the box."
        }
        val theirs = signers(archive.signingInfo)
        val ours = runCatching {
            signers(manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo)
        }.getOrDefault(emptySet())
        val current = runCatching {
            currentSigners(manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo)
        }.getOrDefault(emptySet())
        val archiveCurrent = currentSigners(archive.signingInfo)
        // Exact signer match, or rotated lineage that includes our current signing key.
        val valid = archiveCurrent.isNotEmpty() && current.isNotEmpty() &&
            (archiveCurrent == current || (theirs.any { it in ours } && current.all { it in theirs }))
        if (!valid) {
            return "This file is signed with another key, so Android would refuse it."
        }
        return null
    }

    private fun currentSigners(info: SigningInfo?): Set<String> =
        info?.apkContentsSigners?.map(::certHash)?.toSet().orEmpty()

    private fun signers(info: SigningInfo?): Set<String> {
        if (info == null) return emptySet()
        val list = if (info.hasMultipleSigners()) info.apkContentsSigners else (info.signingCertificateHistory ?: info.apkContentsSigners)
        return list?.map(::certHash)?.toSet().orEmpty()
    }

    private fun certHash(certificate: android.content.pm.Signature): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** True when Android lets this app open the installer without asking first. */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Sends the viewer to the switch that lets AUSSIE install an update. */
    fun askToAllowInstall(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** Opens the installer on a file that passed [problem]. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val targetCode = available?.code ?: (BuildConfig.VERSION_CODE + 1)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        SelfUpdate.markAsked(context, targetCode = targetCode, fromCode = BuildConfig.VERSION_CODE)
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            SelfUpdate.clear(context)
            throw t
        }
    }
}
