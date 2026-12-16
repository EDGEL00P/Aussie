package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class AppFolder(
    val id: String,
    val name: String,
    val packages: List<String> = emptyList(),
)

data class AppShelfState(
    val customLabels: Map<String, String> = emptyMap(),
    val hiddenApps: Set<String> = emptySet(),
    val pinnedApps: List<String> = emptyList(),
    val appOrder: List<String> = emptyList(),
    val folders: List<AppFolder> = emptyList(),
) {
    fun displayLabel(entry: AppEntry): String =
        customLabels[entry.packageName]?.takeIf { it.isNotBlank() } ?: entry.label

    fun isHidden(packageName: String): Boolean = packageName in hiddenApps

    fun isPinned(packageName: String): Boolean = packageName in pinnedApps

    fun foldersContaining(packageName: String): List<AppFolder> =
        folders.filter { packageName in it.packages }

    /**
     * Applies custom labels, hides hidden apps (unless [includeHidden] is true),
     * excludes apps tucked into folders (when [excludeFoldered] is true), and
     * sorts by [appOrder] followed by alphabetical display label.
     */
    fun effectiveApps(
        installed: List<AppEntry>,
        includeHidden: Boolean = false,
        excludeFoldered: Boolean = false,
    ): List<AppEntry> {
        val foldered = if (excludeFoldered) folders.flatMap { it.packages }.toSet() else emptySet()
        val orderIndex = appOrder.withIndex().associate { (i, pkg) -> pkg to i }
        return installed
            .asSequence()
            .filter { includeHidden || it.packageName !in hiddenApps }
            .filter { it.packageName !in foldered }
            .map { entry ->
                val custom = customLabels[entry.packageName]?.takeIf { it.isNotBlank() }
                if (custom != null) entry.copy(label = custom) else entry
            }
            .sortedWith(
                compareBy<AppEntry> { orderIndex[it.packageName] ?: Int.MAX_VALUE }
                    .thenBy { it.label.lowercase() },
            )
            .toList()
    }

    /** Pinned apps in user-chosen order, with custom labels applied. */
    fun pinnedEntries(installed: List<AppEntry>): List<AppEntry> {
        if (pinnedApps.isEmpty()) return emptyList()
        val byPkg = installed.associateBy { it.packageName }
        return pinnedApps.mapNotNull { pkg ->
            val base = byPkg[pkg] ?: return@mapNotNull null
            val custom = customLabels[pkg]?.takeIf { it.isNotBlank() }
            if (custom != null) base.copy(label = custom) else base
        }
    }

    /** Entries inside a given folder, preserving folder order and custom labels. */
    fun folderEntries(folder: AppFolder, installed: List<AppEntry>): List<AppEntry> {
        val byPkg = installed.associateBy { it.packageName }
        return folder.packages.mapNotNull { pkg ->
            val base = byPkg[pkg] ?: return@mapNotNull null
            val custom = customLabels[pkg]?.takeIf { it.isNotBlank() }
            if (custom != null) base.copy(label = custom) else base
        }
    }
}

/**
 * Pure transformations and JSON codec for [AppShelfState]. Unit-tested directly.
 */
object AppShelfCodec {

    fun toJson(state: AppShelfState): String {
        val root = JSONObject()
        val labels = JSONObject()
        state.customLabels.forEach { (k, v) -> if (v.isNotBlank()) labels.put(k, v) }
        root.put("labels", labels)

        val hidden = JSONArray()
        state.hiddenApps.sorted().forEach { hidden.put(it) }
        root.put("hidden", hidden)

        val pinned = JSONArray()
        state.pinnedApps.forEach { pinned.put(it) }
        root.put("pinned", pinned)

        val order = JSONArray()
        state.appOrder.forEach { order.put(it) }
        root.put("order", order)

        val folders = JSONArray()
        state.folders.forEach { f ->
            val obj = JSONObject()
            obj.put("id", f.id)
            obj.put("name", f.name)
            val pkgs = JSONArray()
            f.packages.forEach { pkgs.put(it) }
            obj.put("packages", pkgs)
            folders.put(obj)
        }
        root.put("folders", folders)
        return root.toString()
    }

    fun fromJson(raw: String?): AppShelfState {
        if (raw.isNullOrBlank()) return AppShelfState()
        return runCatching {
            val root = JSONObject(raw)
            val labels = LinkedHashMap<String, String>()
            root.optJSONObject("labels")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k).trim()
                    if (v.isNotBlank()) labels[k] = v
                }
            }
            val hidden = LinkedHashSet<String>()
            root.optJSONArray("hidden")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let { hidden.add(it) }
                }
            }
            val pinned = ArrayList<String>()
            root.optJSONArray("pinned")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i)
                    if (p.isNotBlank() && p !in pinned) pinned.add(p)
                }
            }
            val order = ArrayList<String>()
            root.optJSONArray("order")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i)
                    if (p.isNotBlank() && p !in order) order.add(p)
                }
            }
            val folders = ArrayList<AppFolder>()
            val seenFolderIds = HashSet<String>()
            root.optJSONArray("folders")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.str("id").trim()
                    val name = obj.str("name").trim()
                    if (id.isBlank() || name.isBlank() || !seenFolderIds.add(id)) continue
                    val pkgs = ArrayList<String>()
                    obj.optJSONArray("packages")?.let { pa ->
                        for (j in 0 until pa.length()) {
                            val p = pa.optString(j)
                            if (p.isNotBlank() && p !in pkgs) pkgs.add(p)
                        }
                    }
                    folders.add(AppFolder(id = id, name = name, packages = pkgs))
                }
            }
            AppShelfState(
                customLabels = labels,
                hiddenApps = hidden,
                pinnedApps = pinned,
                appOrder = order,
                folders = folders,
            )
        }.getOrDefault(AppShelfState())
    }

    fun setLabel(state: AppShelfState, packageName: String, label: String): AppShelfState {
        val trimmed = label.trim()
        val next = LinkedHashMap(state.customLabels)
        if (trimmed.isBlank()) next.remove(packageName) else next[packageName] = trimmed
        return state.copy(customLabels = next)
    }

    fun toggleHidden(state: AppShelfState, packageName: String): AppShelfState {
        val next = LinkedHashSet(state.hiddenApps)
        if (!next.remove(packageName)) next.add(packageName)
        return state.copy(hiddenApps = next)
    }

    fun togglePinned(state: AppShelfState, packageName: String): AppShelfState {
        val next = ArrayList(state.pinnedApps)
        if (!next.remove(packageName)) next.add(packageName)
        return state.copy(pinnedApps = next)
    }

    fun moveApp(
        state: AppShelfState,
        packageName: String,
        delta: Int,
        visibleOrder: List<String>,
    ): AppShelfState {
        if (delta == 0 || visibleOrder.size < 2) return state
        val list = ArrayList(visibleOrder)
        val idx = list.indexOf(packageName)
        if (idx < 0) return state
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return state
        val item = list.removeAt(idx)
        list.add(target, item)
        // Keep any other previously ordered packages after the visible ones.
        val rest = state.appOrder.filter { it !in list }
        return state.copy(appOrder = list + rest)
    }

    fun createFolder(
        state: AppShelfState,
        name: String,
        initialPackages: List<String> = emptyList(),
        id: String = "f_${java.util.UUID.randomUUID().toString().take(12)}",
    ): AppShelfState {
        val clean = name.trim().ifBlank { "Folder" }
        val unique = initialPackages.distinct()
        var finalId = id
        var suffix = 2
        while (state.folders.any { it.id == finalId }) {
            finalId = "${id}_${suffix++}"
        }
        return state.copy(folders = state.folders + AppFolder(id = finalId, name = clean, packages = unique))
    }

    fun renameFolder(state: AppShelfState, folderId: String, name: String): AppShelfState {
        val clean = name.trim()
        if (clean.isBlank()) return state
        return state.copy(folders = state.folders.map { if (it.id == folderId) it.copy(name = clean) else it })
    }

    fun deleteFolder(state: AppShelfState, folderId: String): AppShelfState =
        state.copy(folders = state.folders.filterNot { it.id == folderId })

    fun addToFolder(state: AppShelfState, folderId: String, packageName: String): AppShelfState =
        state.copy(
            folders = state.folders.map { folder ->
                if (folder.id == folderId && packageName !in folder.packages) {
                    folder.copy(packages = folder.packages + packageName)
                } else {
                    folder
                }
            },
        )

    fun removeFromFolder(state: AppShelfState, folderId: String, packageName: String): AppShelfState =
        state.copy(
            folders = state.folders.map { folder ->
                if (folder.id == folderId) folder.copy(packages = folder.packages.filterNot { it == packageName })
                else folder
            },
        )
}

/**
 * Shared singleton store for app labels, hidden apps, pinned-to-Home apps,
 * custom ordering, and app folders.
 */
object AppShelfStore {

    private const val PREF_FILE = "aussie_app_shelf"
    private const val KEY_JSON = "shelf_json"

    private val _state = MutableStateFlow(AppShelfState())
    val state: StateFlow<AppShelfState> = _state

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context): AppShelfState {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val raw = context.applicationContext
                        .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                        .getString(KEY_JSON, null)
                    _state.value = AppShelfCodec.fromJson(raw)
                    loaded = true
                }
            }
        }
        return _state.value
    }

    @Synchronized
    fun update(context: Context, transform: (AppShelfState) -> AppShelfState) {
        ensureLoaded(context)
        val next = transform(_state.value)
        _state.value = next
        context.applicationContext
            .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, AppShelfCodec.toJson(next))
            .apply()
    }
}
