package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class Profile(val id: String, val name: String)

/**
 * Viewer profiles. Each keeps its own favourite channels, last-channel
 * history and reminders; the playlist, guide and keys stay shared. One
 * profile, "main", always exists.
 *
 * [exportBundle] and [importBundle] carry every profile between AUSSIE boxes
 * (see the remote server's /profiles endpoint).
 */
object Profiles {

    const val MAIN = "main"
    private const val FILE = "aussie_profiles"

    /** The active profile id, for Compose readers. */
    val active = MutableStateFlow(MAIN)

    @Volatile
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun activeId(context: Context): String {
        if (!loaded) {
            active.value = prefs(context).getString("active", MAIN) ?: MAIN
            loaded = true
        }
        return active.value
    }

    fun all(context: Context): List<Profile> {
        val raw = prefs(context).getString("list", null)
        val parsed = raw?.let {
            runCatching {
                val array = JSONArray(it)
                (0 until array.length()).map { i ->
                    val o = array.getJSONObject(i)
                    Profile(o.getString("id"), o.getString("name"))
                }
            }.getOrNull()
        }.orEmpty()
        return if (parsed.any { it.id == MAIN }) parsed else listOf(Profile(MAIN, "Main")) + parsed
    }

    fun current(context: Context): Profile {
        val id = activeId(context)
        return all(context).firstOrNull { it.id == id } ?: Profile(MAIN, "Main")
    }

    fun setActive(context: Context, id: String) {
        val known = all(context).any { it.id == id }
        val target = if (known) id else MAIN
        prefs(context).edit().putString("active", target).apply()
        active.value = target
        loaded = true
    }

    fun add(context: Context, name: String): Profile {
        val clean = name.trim().ifBlank { "Viewer" }.take(24)
        val profile = Profile("p" + System.currentTimeMillis().toString(36), clean)
        save(context, all(context) + profile)
        return profile
    }

    fun rename(context: Context, id: String, name: String) {
        val clean = name.trim().take(24)
        if (clean.isBlank()) return
        save(context, all(context).map { if (it.id == id) it.copy(name = clean) else it })
    }

    /** Removes a profile and its data. Main cannot be removed. */
    fun remove(context: Context, id: String) {
        if (id == MAIN) return
        val app = context.applicationContext
        runCatching { ReminderStore(app).cancelAllForProfile(id) }
        save(context, all(context).filterNot { it.id == id })
        app.getSharedPreferences(FAVOURITES, Context.MODE_PRIVATE).edit().remove(id).apply()
        app.getSharedPreferences(ZAP, Context.MODE_PRIVATE).edit()
            .remove("last:$id").remove("previous:$id").apply()
        app.getSharedPreferences(REMINDERS, Context.MODE_PRIVATE).edit().remove("list:$id").apply()
        if (activeId(context) == id) setActive(context, MAIN)
    }

    private fun save(context: Context, list: List<Profile>) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)) }
        prefs(context).edit().putString("list", array.toString()).apply()
    }

    // Per-profile stores, keyed by profile id inside each file.
    const val FAVOURITES = "aussie_channel_favs"
    const val ZAP = "aussie_zap"
    const val REMINDERS = "aussie_reminders"

    fun favourites(context: Context, id: String = activeId(context)): Set<String> =
        context.applicationContext.getSharedPreferences(FAVOURITES, Context.MODE_PRIVATE)
            .getStringSet(id, emptySet()).orEmpty().toSet()

    fun setFavourites(context: Context, ids: Set<String>, id: String = activeId(context)) {
        context.applicationContext.getSharedPreferences(FAVOURITES, Context.MODE_PRIVATE)
            .edit().putStringSet(id, ids.toSet()).apply()
    }

    /** Every profile with its favourites, history and reminders, as JSON. */
    fun exportBundle(context: Context): String {
        val app = context.applicationContext
        val zap = app.getSharedPreferences(ZAP, Context.MODE_PRIVATE)
        val reminders = app.getSharedPreferences(REMINDERS, Context.MODE_PRIVATE)
        val out = JSONArray()
        all(context).forEach { profile ->
            out.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("favourites", JSONArray(favourites(context, profile.id).sorted()))
                    .put("last", zap.getString("last:${profile.id}", null) ?: JSONObject.NULL)
                    .put("previous", zap.getString("previous:${profile.id}", null) ?: JSONObject.NULL)
                    .put(
                        "reminders",
                        reminders.getString("list:${profile.id}", null)?.let { runCatching { JSONArray(it) }.getOrNull() }
                            ?: JSONArray(),
                    )
            )
        }
        return JSONObject().put("version", 1).put("profiles", out).toString()
    }

    /**
     * Copies profiles from another AUSSIE box on the LAN. [input] is
     * "address pin", e.g. "192.168.8.50 4821": the other box shows both under
     * Options > Phone remote while that remote is on. Returns profiles merged.
     */
    suspend fun pull(context: Context, input: String): Int {
        val parts = input.trim().split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        require(parts.size >= 2) { "Enter the other TV's address and PIN, for example 192.168.8.50 4821." }
        val host = parts[0].removePrefix("http://").removePrefix("https://").substringBefore('/').let {
            if (':' in it) it else "$it:${RemoteServer.PORT}"
        }
        val pin = parts[1]
        val json = Net.get("http://$host/profiles?pin=${java.net.URLEncoder.encode(pin, "UTF-8")}", timeoutMs = 8_000)
        return importBundle(context, json)
    }

    /**
     * Merges a bundle from another box: profiles matched by id are updated,
     * new ones added; favourites are unioned. Returns how many profiles came in.
     */
    fun importBundle(context: Context, json: String): Int {
        val app = context.applicationContext
        val root = JSONObject(json)
        val incoming = root.getJSONArray("profiles")
        val list = all(context).toMutableList()
        val zap = app.getSharedPreferences(ZAP, Context.MODE_PRIVATE).edit()
        val reminders = app.getSharedPreferences(REMINDERS, Context.MODE_PRIVATE)
        val remindersEdit = reminders.edit()
        for (i in 0 until incoming.length()) {
            val o = incoming.optJSONObject(i) ?: continue
            val id = o.strOrNull("id") ?: continue
            val name = o.strOrNull("name") ?: "Viewer"
            val at = list.indexOfFirst { it.id == id }
            if (at >= 0) list[at] = Profile(id, name) else list += Profile(id, name)
            val favs = o.optJSONArray("favourites")
            if (favs != null) {
                val merged = favourites(context, id).toMutableSet()
                for (j in 0 until favs.length()) favs.strOrNull(j)?.let { merged += it }
                setFavourites(context, merged, id)
            }
            o.strOrNull("last")?.let { zap.putString("last:$id", it) }
            o.strOrNull("previous")?.let { zap.putString("previous:$id", it) }
            o.optJSONArray("reminders")?.let { remindersEdit.putString("list:$id", it.toString()) }
        }
        zap.apply()
        remindersEdit.apply()
        save(context, list)
        runCatching { ReminderStore(app).rearm() }
        return incoming.length()
    }
}
