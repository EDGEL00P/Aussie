package com.aussie.tv.data

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.util.Log
import androidx.core.net.toUri
import com.aussie.tv.R

/**
 * External video player support (VLC, Vimu, MX Player, Just Player).
 *
 * Supplies player-specific intent extras (`position` Long for VLC vs Int +
 * `startfrom`/`forcename` for Vimu/MX/Just, `headers` String[] for MX) and parses
 * result intents back into stop position & completion state.
 */
object ExternalPlayerBridge {
    const val PLAY_REQUEST = 4714
    const val VLC = "org.videolan.vlc"
    private const val VLC_PLAYER = "org.videolan.vlc.gui.video.VideoPlayerActivity"
    private const val VIDEO = "video/*"
    private const val TAG = "AussieExternalPlayer"

    val VIMU_PACKAGES = setOf("net.gtvbox.videoplayer", "net.gtvbox.vimuhd", "net.gtvbox.vimu")

    const val COMPLETED = "playback_completion"
    const val ERROR = "error"

    data class AppOption(val packageName: String, val label: String)

    data class PlayOutcome(
        val code: Int,
        val positionMs: Long?,
        val durationMs: Long?,
        val endBy: String?,
    ) {
        val completed: Boolean get() = endBy == COMPLETED
        val failed: Boolean get() = endBy == ERROR
    }

    private var pendingRequest: PlayRequest? = null
    private var pendingPackage: String? = null
    private var pendingCallback: ((PlayRequest, PlayOutcome) -> Unit)? = null

    fun installedPlayers(context: Context): List<AppOption> {
        val pm = context.packageManager
        val byPackage = LinkedHashMap<String, String>()
        for (sample in listOf("http://example.invalid/video.mp4", "https://example.invalid/video.ts")) {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(sample.toUri(), VIDEO)
            for (info in handlers(context, intent)) {
                val app = info.activityInfo ?: continue
                if (app.packageName in byPackage) continue
                val label = runCatching { app.applicationInfo.loadLabel(pm).toString() }
                    .getOrElse { runCatching { info.loadLabel(pm).toString() }.getOrDefault(app.packageName) }
                byPackage[app.packageName] = label.ifBlank { app.packageName }
            }
        }
        return byPackage.entries
            .sortedBy { it.value.lowercase() }
            .map { AppOption(it.key, it.value) }
    }

    internal fun buildExtras(
        pkg: String?,
        title: String?,
        headers: Map<String, String>?,
        positionMs: Long,
    ): Map<String, Any> {
        val extras = LinkedHashMap<String, Any>()
        title?.takeIf { it.isNotBlank() }?.let {
            extras["title"] = it
            if (pkg != VLC) extras["forcename"] = it
        }
        if (!headers.isNullOrEmpty()) {
            extras["headers"] = headers.flatMap { listOf(it.key, it.value) }.toTypedArray()
        }
        if (positionMs > 0L) {
            if (pkg == VLC) {
                extras["position"] = positionMs
            } else {
                val ms = positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                extras["position"] = ms
                extras["startfrom"] = ms
            }
        }
        extras["return_result"] = true
        return extras
    }

    internal fun parseResult(
        code: Int,
        action: String?,
        extras: Map<String, Any?>,
        pkg: String?,
    ): PlayOutcome {
        fun number(vararg keys: String): Long? =
            keys.firstNotNullOfOrNull { (extras[it] as? Number)?.toLong()?.takeIf { v -> v > 0L } }
        val vimu = action?.startsWith("net.gtvbox.") == true || pkg in VIMU_PACKAGES
        val endBy = when {
            vimu && code == 1 -> COMPLETED
            vimu && code == 4 -> ERROR
            else -> extras["end_by"] as? String
        }
        return PlayOutcome(
            code = code,
            positionMs = number("extra_position", "position"),
            durationMs = number("extra_duration", "duration"),
            endBy = endBy,
        )
    }

    /** Clears any pending result callback (e.g. when the hosting Activity is destroyed). */
    fun clearPending() {
        pendingRequest = null
        pendingPackage = null
        pendingCallback = null
    }

    /**
     * Launches [request] in [packageName] (or Android's chooser when null/blank or uninstalled).
     * Returns true when started, false when no player can handle the link.
     */
    fun open(
        activity: Activity,
        request: PlayRequest,
        positionMs: Long,
        packageName: String? = null,
        onResult: ((PlayRequest, PlayOutcome) -> Unit)? = null,
    ): Boolean {
        // A previous external player may have exited without delivering a result; do not
        // strand future launches. Starting a new request supersedes the stale pending one.
        if (pendingCallback != null) clearPending()
        val uri = runCatching { request.url.toUri() }.getOrNull() ?: return false
        val requestedPkg = packageName?.takeIf { it.isNotBlank() }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, VIDEO)
        var resolvedPkg: String? = requestedPkg
        var activityName: String? = null
        if (requestedPkg != null) {
            intent.setPackage(requestedPkg)
            val match = handlers(activity, intent).firstOrNull()
            if (match != null) {
                activityName = vlcActivity(activity, requestedPkg) ?: match.activityInfo.name
            } else {
                // Saved external player was uninstalled: fall back to the system chooser.
                intent.setPackage(null)
                resolvedPkg = null
                if (handlers(activity, intent).isEmpty()) return false
            }
        } else {
            if (handlers(activity, intent).isEmpty()) return false
        }
        val extras = buildExtras(resolvedPkg, request.title, request.headers, positionMs)
        extras.forEach { (name, value) ->
            when (value) {
                is String -> intent.putExtra(name, value)
                is Int -> intent.putExtra(name, value)
                is Long -> intent.putExtra(name, value)
                is Boolean -> intent.putExtra(name, value)
                is Array<*> -> intent.putExtra(name, value.map { it.toString() }.toTypedArray())
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val vlcSingleTask = resolvedPkg == VLC && activityName == VLC_PLAYER
        val launch = if (resolvedPkg != null && activityName != null && !vlcSingleTask) {
            intent.setClassName(resolvedPkg, activityName)
        } else if (resolvedPkg != null) {
            // Keep package targeting but let Android resolve a result-capable activity.
            intent
        } else {
            Intent.createChooser(intent, activity.getString(R.string.external_player_chooser)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            }
        }
        return try {
            pendingRequest = request
            pendingPackage = resolvedPkg
            pendingCallback = onResult
            @Suppress("DEPRECATION")
            activity.startActivityForResult(launch, PLAY_REQUEST)
            true
        } catch (e: Exception) {
            Log.w(TAG, "external player launch failed: ${e.message}")
            clearPending()
            false
        }
    }

    /** Called by MainActivity.onActivityResult when an external player finishes. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PLAY_REQUEST) return
        val req = pendingRequest ?: return
        val pkg = pendingPackage
        val cb = pendingCallback
        clearPending()
        val extras = LinkedHashMap<String, Any?>()
        data?.extras?.let { bundle ->
            // External players may attach custom Parcelables from their own classloader,
            // making bundle.keySet() throw BadParcelableException on unparcel.
            runCatching {
                @Suppress("DEPRECATION")
                for (k in bundle.keySet()) {
                    runCatching { extras[k] = bundle.get(k) }
                }
            }
        }
        val outcome = parseResult(resultCode, data?.action, extras, pkg)
        runCatching { cb?.invoke(req, outcome) }
    }

    private fun vlcActivity(context: Context, pkg: String): String? {
        if (pkg != VLC) return null
        return runCatching {
            val info = context.packageManager.getActivityInfo(ComponentName(pkg, VLC_PLAYER), 0)
            if (info.exported) VLC_PLAYER else null
        }.getOrNull()
    }

    private fun handlers(context: Context, intent: Intent): List<ResolveInfo> =
        runCatching {
            context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .filter { it.activityInfo?.packageName != context.packageName }
        }.getOrDefault(emptyList())
}
