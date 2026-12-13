package com.aussie.tv.data

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RecentAppItem(
    val entry: AppEntry,
    val lastUsedMs: Long,
    val fromSystemUsage: Boolean,
)

/**
 * Builds a recent-apps list for the Recents Switcher.
 * Uses Android's [UsageStatsManager] when PACKAGE_USAGE_STATS is granted
 * (`adb shell appops set com.aussie.tv GET_USAGE_STATS allow`), and merges
 * AUSSIE's own launch timestamps as a guaranteed fallback.
 */
object RecentAppsRepository {

    private const val LOOKBACK_MS = 7L * 24L * 60L * 60L * 1000L

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccessSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun openAppInfo(context: Context, packageName: String): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun closeBackgroundApp(context: Context, packageName: String): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return runCatching {
            am.killBackgroundProcesses(packageName)
            true
        }.getOrDefault(false)
    }

    suspend fun recent(
        context: Context,
        installed: List<AppEntry>,
        shelf: AppShelfState = AppShelfStore.ensureLoaded(context),
        limit: Int = 20,
    ): List<RecentAppItem> = withContext(Dispatchers.IO) {
        val byPkg = installed.associateBy { it.packageName }
        val local = AppsRepository.lastLaunched(context)
        val system = LinkedHashMap<String, Long>()
        if (hasUsageAccess(context)) {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = runCatching {
                usm?.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - LOOKBACK_MS, now).orEmpty()
            }.getOrDefault(emptyList())
            for (u in stats) {
                val pkg = u.packageName ?: continue
                if (pkg == context.packageName) continue
                val ts = u.lastTimeUsed
                if (ts <= 0L) continue
                val prev = system[pkg] ?: 0L
                if (ts > prev) system[pkg] = ts
            }
        }

        val merged = LinkedHashMap<String, Pair<Long, Boolean>>()
        for ((pkg, ts) in system) {
            if (pkg in byPkg) merged[pkg] = ts to true
        }
        for ((pkg, ts) in local) {
            if (pkg !in byPkg || ts <= 0L) continue
            val existing = merged[pkg]
            if (existing == null || ts > existing.first) {
                merged[pkg] = ts to (existing?.second == true)
            }
        }

        merged.entries
            .sortedByDescending { it.value.first }
            .take(limit)
            .mapNotNull { (pkg, pair) ->
                val base = byPkg[pkg] ?: return@mapNotNull null
                val label = shelf.displayLabel(base)
                RecentAppItem(
                    entry = if (label != base.label) base.copy(label = label) else base,
                    lastUsedMs = pair.first,
                    fromSystemUsage = pair.second,
                )
            }
    }

    fun relativeTime(lastUsedMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diff = (nowMs - lastUsedMs).coerceAtLeast(0L)
        val mins = diff / 60_000L
        return when {
            mins < 1L -> "Just now"
            mins < 60L -> "${mins}m ago"
            mins < 24L * 60L -> "${mins / 60L}h ago"
            else -> "${mins / (24L * 60L)}d ago"
        }
    }
}
