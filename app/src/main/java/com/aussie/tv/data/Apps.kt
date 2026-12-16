package com.aussie.tv.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lists launchable TV apps. Android 11 package visibility is handled in the
 * manifest <queries> block.
 */
object AppsRepository {

    suspend fun installed(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val seen = HashSet<String>()
        val result = ArrayList<AppEntry>()

        val intents = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        )
        for (intent in intents) {
            val activities = try {
                pm.queryIntentActivities(intent, 0)
            } catch (t: Throwable) {
                emptyList()
            }
            for (info in activities) {
                val packageName = info.activityInfo?.packageName ?: continue
                if (packageName == context.packageName) continue
                if (!seen.add(packageName)) continue
                val activityName = info.activityInfo.name ?: continue
                val label = runCatching { info.loadLabel(pm).toString() }.getOrNull().orEmpty().ifBlank { packageName }
                result.add(
                    AppEntry(
                        label = label,
                        packageName = packageName,
                        activity = activityName,
                        icon = runCatching { info.loadIcon(pm) }.getOrNull(),
                        banner = runCatching {
                            info.activityInfo.loadBanner(pm)
                                ?: info.activityInfo.applicationInfo?.loadBanner(pm)
                        }.getOrNull(),
                    )
                )
            }
        }
        result.sortBy { it.label.lowercase() }
        result
    }

    /**
     * Search by display name, initials and package name. Package ids only match
     * literally (via the banded matcher) so a short query cannot hit every app.
     */
    fun search(entries: List<AppEntry>, query: String): List<AppEntry> =
        if (query.isBlank()) entries else SearchText.rank(query, entries, fields = { entry ->
            val lastSegment = entry.packageName.substringAfterLast('.')
            listOf(
                SearchText.Field(entry.label, 1.2),
                SearchText.Field(SearchText.acronym(entry.label), 0.9),
                SearchText.Field(lastSegment, 0.8),
                SearchText.Field(entry.packageName, 0.4),
            )
        }).map { it.value }

    private const val USAGE = "aussie_app_usage"

    /** When each app was last opened from AUSSIE, newest first. Feeds the Home apps row. */
    fun lastLaunched(context: Context): Map<String, Long> =
        context.getSharedPreferences(USAGE, Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }
            .toMap()

    /** Recently opened apps first, then the rest in name order. */
    fun byRecent(context: Context, entries: List<AppEntry>): List<AppEntry> {
        val used = lastLaunched(context)
        return entries.sortedWith(
            compareByDescending<AppEntry> { used[it.packageName] ?: 0L }.thenBy { it.label.lowercase() },
        )
    }

    private fun recordLaunch(context: Context, packageName: String) {
        context.getSharedPreferences(USAGE, Context.MODE_PRIVATE).edit()
            .putLong(packageName, System.currentTimeMillis())
            .apply()
    }

    fun launch(context: Context, entry: AppEntry): Boolean {
        val pm = context.packageManager
        val explicit = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            component = ComponentName(entry.packageName, entry.activity)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val launched = runCatching { context.startActivity(explicit); true }.getOrElse {
            val fallback = pm.getLeanbackLaunchIntentForPackage(entry.packageName)
                ?: pm.getLaunchIntentForPackage(entry.packageName)
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(fallback) }.isSuccess
            } else false
        }
        if (launched) recordLaunch(context, entry.packageName)
        return launched
    }

    fun openYouTube(context: Context, url: String = "https://www.youtube.com"): Boolean {
        val deep = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
            setPackage("com.google.android.youtube.tv")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(deep) }.isSuccess) return true
        val web = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(web) }.isSuccess
    }
}

fun Drawable.toImageBitmap(size: Int = 96): ImageBitmap = toImageBitmap(size, size)

fun Drawable.toImageBitmap(width: Int, height: Int): ImageBitmap {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val saved = copyBounds()
    try {
        setBounds(0, 0, w, h)
        draw(canvas)
    } finally {
        bounds = saved
    }
    return bitmap.asImageBitmap()
}
