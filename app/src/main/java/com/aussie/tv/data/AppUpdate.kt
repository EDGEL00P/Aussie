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

    /** Reads the update file. Null means this copy is already the newest. */
    suspend fun check(address: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val text = Net.get(address, timeoutMs = 20_000)
        val json = JSONObject(text)
        val code = json.optInt("versionCode", 0)
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        val apk = json.str("apk").trim()
        if (apk.isEmpty()) throw IllegalStateException("The update file names no APK.")
        // A relative name sits beside the update file, so one folder holds both.
        val url = if (apk.startsWith("http://", ignoreCase = true) || apk.startsWith("https://", ignoreCase = true)) {
            apk
        } else {
            URL(URL(address), apk).toString()
        }
        UpdateInfo(
            code = code,
            name = json.str("versionName").ifBlank { code.toString() },
            apk = url,
            sha256 = json.str("sha256").trim().lowercase(),
            notes = json.str("notes").trim(),
        )
    }

    /** Runs a check and keeps [available] and [message] in step with it. */
    suspend fun refresh(address: String) {
        if (address.isBlank()) {
            message = "Set the address of the update file first."
            return
        }
        busy = true
        message = "Checking..."
        try {
            val found = check(address)
            available = found
            message = if (found == null) {
                "AUSSIE ${BuildConfig.VERSION_NAME} is the newest at this address."
            } else {
                "Version ${found.name} is ready."
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            available = null
            message = "Can't read the update file. ${error.message.orEmpty()}".trim()
        } finally {
            busy = false
        }
    }

    /**
     * Fetches the APK into the cache folder and returns it. When the file gives
     * a hash, a download that does not match it is deleted and nothing is
     * returned.
     */
    suspend fun download(context: Context, info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // One download at a time: an older attempt is not worth keeping.
        dir.listFiles()?.forEach { it.delete() }
        val tmp = File(dir, "aussie-${info.code}.apk.part")
        val target = File(dir, "aussie-${info.code}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            Net.openStream(info.apk, timeoutMs = 120_000) { input ->
                tmp.outputStream().use { sink ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                        sink.write(buffer, 0, read)
                    }
                }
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
        // The stamp lets the new copy know this install came from AUSSIE, so
        // BootReceiver can put Home back over the installer's last screen.
        SelfUpdate.markAsked(context)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
