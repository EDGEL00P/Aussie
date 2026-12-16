package com.aussie.tv.data

import android.content.Context
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class KeyRemapRule(
    val keyCode: Int,
    val scanCode: Int = 0,
    val keyName: String = "",
    val tapAction: String = ACTION_NONE,
    val doubleTapAction: String = ACTION_NONE,
    val holdAction: String = ACTION_NONE,
) {
    val hasAnyAction: Boolean
        get() = tapAction != ACTION_NONE || doubleTapAction != ACTION_NONE || holdAction != ACTION_NONE

    fun matches(eventKeyCode: Int, eventScanCode: Int): Boolean {
        if (keyCode > 0 && eventKeyCode == keyCode) return true
        if (keyCode <= 0 && scanCode > 0 && eventScanCode == scanCode) return true
        return false
    }

    companion object {
        const val ACTION_NONE = "none"
        const val ACTION_HOME = "aussie:home"
        const val ACTION_LIVE = "aussie:live"
        const val ACTION_SPORTS = "aussie:sports"
        const val ACTION_CINEMA = "aussie:cinema"
        const val ACTION_YOUTUBE = "aussie:youtube"
        const val ACTION_APPS = "aussie:apps"
        const val ACTION_WEATHER = "aussie:weather"
        const val ACTION_OPTIONS = "aussie:options"
        const val ACTION_SEARCH = "aussie:search"
        const val ACTION_RECENTS = "aussie:recents"
        const val ACTION_SCREENSAVER = "aussie:screensaver"
        const val ACTION_MINIPLAYER = "aussie:miniplayer"
        const val PREFIX_APP = "app:"

        /**
         * Keys no rule may ever take: the ones the viewer steers every app with. The
         * learner refuses them, and the key service passes them through even when a
         * rule for one is already stored, so a bad rule can never strand the box.
         */
        val PROTECTED_KEYS: Set<Int> = setOf(
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_SOFT_SLEEP, KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
        )

        val BUILTIN_ACTIONS: List<Pair<String, String>> = listOf(
            ACTION_NONE to "Default (unchanged)",
            ACTION_HOME to "AUSSIE: Home",
            ACTION_LIVE to "AUSSIE: Live TV",
            ACTION_SPORTS to "AUSSIE: Sports",
            ACTION_CINEMA to "AUSSIE: On Demand",
            ACTION_YOUTUBE to "AUSSIE: YouTube",
            ACTION_APPS to "AUSSIE: Apps",
            ACTION_WEATHER to "AUSSIE: Weather",
            ACTION_OPTIONS to "AUSSIE: Settings",
            ACTION_SEARCH to "AUSSIE: Universal Search",
            ACTION_RECENTS to "AUSSIE: Recents Switcher",
            ACTION_SCREENSAVER to "AUSSIE: Start Screensaver",
            ACTION_MINIPLAYER to "AUSSIE: Media Mini-Player",
        )

        fun actionLabel(action: String, apps: List<AppEntry> = emptyList()): String {
            BUILTIN_ACTIONS.firstOrNull { it.first == action }?.let { return it.second }
            if (action.startsWith(PREFIX_APP)) {
                val pkg = action.removePrefix(PREFIX_APP)
                val name = apps.firstOrNull { it.packageName == pkg }?.label ?: pkg
                return "App: $name"
            }
            return action
        }

        fun friendlyKeyName(keyCode: Int, scanCode: Int = 0): String {
            if (keyCode > 0) {
                val raw = runCatching { KeyEvent.keyCodeToString(keyCode) }.getOrNull()
                    ?.removePrefix("KEYCODE_")
                    .orEmpty()
                if (raw.isNotBlank() && !raw.all { it.isDigit() }) {
                    return raw.replace('_', ' ')
                }
                return "Key $keyCode"
            }
            return if (scanCode > 0) "Scan $scanCode" else "Unknown key"
        }
    }
}

/** Pure JSON codec and rule-list ops for [KeyRemapRule]. */
object RemoteRemapCodec {

    fun toJson(rules: List<KeyRemapRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            if (!r.hasAnyAction) continue
            val obj = JSONObject()
            obj.put("keyCode", r.keyCode)
            obj.put("scanCode", r.scanCode)
            obj.put("keyName", r.keyName)
            obj.put("tap", r.tapAction)
            obj.put("double", r.doubleTapAction)
            obj.put("hold", r.holdAction)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun fromJson(raw: String?): List<KeyRemapRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<KeyRemapRule>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val kc = obj.optInt("keyCode", 0)
                val sc = obj.optInt("scanCode", 0)
                if ((kc <= 0 && sc <= 0) || kc in KeyRemapRule.PROTECTED_KEYS) continue
                val rule = KeyRemapRule(
                    keyCode = kc,
                    scanCode = sc,
                    keyName = obj.str("keyName").ifBlank { KeyRemapRule.friendlyKeyName(kc, sc) },
                    tapAction = obj.str("tap").ifBlank { KeyRemapRule.ACTION_NONE },
                    doubleTapAction = obj.str("double").ifBlank { KeyRemapRule.ACTION_NONE },
                    holdAction = obj.str("hold").ifBlank { KeyRemapRule.ACTION_NONE },
                )
                if (rule.hasAnyAction) out.add(rule)
            }
            out
        }.getOrDefault(emptyList())
    }

    fun upsert(rules: List<KeyRemapRule>, rule: KeyRemapRule): List<KeyRemapRule> {
        if (rule.keyCode in KeyRemapRule.PROTECTED_KEYS) return rules
        val filtered = rules.filterNot {
            (rule.keyCode > 0 && it.keyCode == rule.keyCode) ||
                (rule.keyCode <= 0 && rule.scanCode > 0 && it.scanCode == rule.scanCode)
        }
        return if (rule.hasAnyAction) filtered + rule else filtered
    }

    fun remove(rules: List<KeyRemapRule>, keyCode: Int, scanCode: Int): List<KeyRemapRule> =
        rules.filterNot {
            (keyCode > 0 && it.keyCode == keyCode) ||
                (keyCode <= 0 && scanCode > 0 && it.scanCode == scanCode)
        }
}

/**
 * Persistent remote-key remap rules shared between the UI and [com.aussie.tv.service.AussieKeyService].
 */
object RemoteRemapStore {

    const val ACTION_REMOTE_COMMAND = "com.aussie.tv.ACTION_REMOTE_COMMAND"
    const val EXTRA_COMMAND = "command"

    private const val PREF_FILE = "aussie_remote_remap"
    private const val KEY_RULES = "rules_json"

    private val _rules = MutableStateFlow<List<KeyRemapRule>>(emptyList())
    val rules: StateFlow<List<KeyRemapRule>> = _rules

    /** Non-null while the in-app Button Learner dialog is waiting for a remote key press. */
    @Volatile
    var learnCallback: ((keyCode: Int, scanCode: Int) -> Unit)? = null

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context): List<KeyRemapRule> {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val raw = context.applicationContext
                        .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                        .getString(KEY_RULES, null)
                    _rules.value = RemoteRemapCodec.fromJson(raw)
                    loaded = true
                }
            }
        }
        return _rules.value
    }

    @Synchronized
    fun save(context: Context, next: List<KeyRemapRule>) {
        loaded = true
        _rules.value = next
        context.applicationContext
            .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RULES, RemoteRemapCodec.toJson(next))
            .apply()
    }

    @Synchronized
    fun upsert(context: Context, rule: KeyRemapRule) {
        save(context, RemoteRemapCodec.upsert(ensureLoaded(context), rule))
    }

    @Synchronized
    fun remove(context: Context, keyCode: Int, scanCode: Int = 0) {
        save(context, RemoteRemapCodec.remove(ensureLoaded(context), keyCode, scanCode))
    }

    fun findRule(context: Context, keyCode: Int, scanCode: Int): KeyRemapRule? =
        ensureLoaded(context).firstOrNull { it.matches(keyCode, scanCode) }
}
