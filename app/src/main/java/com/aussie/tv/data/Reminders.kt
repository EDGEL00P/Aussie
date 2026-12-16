package com.aussie.tv.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aussie.tv.MainActivity
import com.aussie.tv.R
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A programme the viewer asked to be told about. */
data class Reminder(
    val channelId: String,
    val channelName: String,
    val title: String,
    val start: Long,
    val stop: Long,
) {
    val key: String get() = "$channelId|$start"
}

/**
 * Programme reminders, one list per profile. Each one also holds an alarm, so
 * the viewer hears about it while another app is in front; inside AUSSIE the
 * root shows its own banner instead.
 */
class ReminderStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("aussie_reminders", Context.MODE_PRIVATE)

    /** Bumped on every change so Compose readers refresh (shared across instances, including ReminderReceiver). */
    val version: MutableStateFlow<Int> = sharedVersion

    private fun slot(): String = SLOT_PREFIX + Profiles.activeId(context)

    fun all(): List<Reminder> = synchronized(LOCK) { read(slot()) }

    private fun read(slot: String): List<Reminder> {
        val raw = prefs.getString(slot, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            // One malformed record must not lose every reminder in the slot.
            (0 until array.length()).mapNotNull { index ->
                val o = array.optJSONObject(index) ?: return@mapNotNull null
                val channel = o.strOrNull("channel") ?: return@mapNotNull null
                val title = o.strOrNull("title") ?: return@mapNotNull null
                Reminder(
                    channel, o.strOrNull("name").orEmpty(), title,
                    o.optLong("start", 0L), o.optLong("stop", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun isSet(channelId: String, start: Long): Boolean = all().any { it.channelId == channelId && it.start == start }

    /** Adds the reminder, or removes it when it is already set. Returns true when now set. */
    fun toggle(reminder: Reminder): Boolean {
        val nowSet = synchronized(LOCK) {
            val list = read(slot()).toMutableList()
            val existing = list.indexOfFirst { it.key == reminder.key }
            val added = if (existing >= 0) {
                list.removeAt(existing)
                cancelAlarm(reminder)
                false
            } else {
                list += reminder
                scheduleAlarm(reminder)
                true
            }
            save(list)
            added
        }
        if (nowSet) askToNotify()
        return nowSet
    }

    /**
     * Android 13+ shows no reminder notification until it is allowed, so the
     * first reminder asks. The API 30 box needs nothing and never reaches here (L19).
     */
    private fun askToNotify() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val activity = (context as? android.app.Activity) ?: AppSignals.currentActivity() ?: return
        val granted = activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            androidx.core.app.ActivityCompat.requestPermissions(
                activity,
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                731,
            )
        }
    }

    fun remove(reminder: Reminder) = synchronized(LOCK) {
        cancelAlarm(reminder)
        save(read(slot()).filterNot { it.key == reminder.key })
    }

    /** Reminders whose programme has begun (or begins within [leadMs]) and not yet ended. */
    fun due(now: Long, leadMs: Long = LEAD_MS): List<Reminder> =
        all().filter { now >= it.start - leadMs && now < it.stop }

    /** Cancels all Android alarms belonging to [profileId] before deleting that profile. */
    fun cancelAllForProfile(profileId: String) = synchronized(LOCK) {
        read(SLOT_PREFIX + profileId).forEach { cancelAlarm(it, profileId) }
    }

    /** Drops finished programmes and re-arms alarms, after boot or an update. */
    fun rearm(now: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        val slots = prefs.all.keys.filter { it.startsWith(SLOT_PREFIX) }
        for (slot in slots) {
            val profileId = slot.removePrefix(SLOT_PREFIX)
            val live = read(slot).filter { it.stop > now }
            write(slot, live)
            live.forEach { scheduleAlarm(it, profileId) }
        }
        bumpVersion()
    }

    private fun save(list: List<Reminder>) {
        write(slot(), list)
        bumpVersion()
    }

    private fun bumpVersion() {
        sharedVersion.value = sharedVersion.value + 1
    }

    private fun write(slot: String, list: List<Reminder>) {
        val array = JSONArray()
        list.sortedBy { it.start }.forEach { r ->
            array.put(
                JSONObject()
                    .put("channel", r.channelId).put("name", r.channelName)
                    .put("title", r.title).put("start", r.start).put("stop", r.stop)
            )
        }
        prefs.edit().putString(slot, array.toString()).apply()
    }

    private fun alarmIntent(reminder: Reminder, profileId: String = Profiles.activeId(context)): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra(EXTRA_CHANNEL, reminder.channelId)
            .putExtra(EXTRA_CHANNEL_NAME, reminder.channelName)
            .putExtra(EXTRA_TITLE, reminder.title)
            .putExtra(EXTRA_START, reminder.start)
            .putExtra(EXTRA_PROFILE, profileId)
        return PendingIntent.getBroadcast(
            context, "$profileId|${reminder.key}".hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun scheduleAlarm(reminder: Reminder, profileId: String = Profiles.activeId(context)) {
        val now = System.currentTimeMillis()
        if (reminder.stop <= now) return
        val at = maxOf(now + 1_000L, reminder.start - LEAD_MS)
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = alarmIntent(reminder, profileId)
        // The API 30 box grants exact alarms to everyone. From Android 12 the viewer
        // can withhold them, so ask first and fall back to an inexact alarm (L19).
        val exact = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
            alarms.canScheduleExactAlarms()
        if (exact) {
            runCatching { alarms.setExact(AlarmManager.RTC_WAKEUP, at, intent) }
                .onFailure { runCatching { alarms.set(AlarmManager.RTC_WAKEUP, at, intent) } }
        } else {
            runCatching { alarms.set(AlarmManager.RTC_WAKEUP, at, intent) }
        }
    }

    private fun cancelAlarm(reminder: Reminder, profileId: String = Profiles.activeId(context)) {
        runCatching {
            context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(reminder, profileId))
        }
    }

    /** Removes a fired reminder from a specific profile's stored list (used by ReminderReceiver). */
    internal fun consumeFired(profileId: String, channelId: String, start: Long) = synchronized(LOCK) {
        val s = SLOT_PREFIX + profileId
        val updated = read(s).filterNot { it.channelId == channelId && it.start == start }
        write(s, updated)
        bumpVersion()
    }

    companion object {
        private val LOCK = Any()
        private val sharedVersion = MutableStateFlow(0)
        const val LEAD_MS = 60_000L
        private const val SLOT_PREFIX = "list:"
        const val EXTRA_CHANNEL = "com.aussie.tv.reminder.CHANNEL"
        const val EXTRA_CHANNEL_NAME = "com.aussie.tv.reminder.CHANNEL_NAME"
        const val EXTRA_TITLE = "com.aussie.tv.reminder.TITLE"
        const val EXTRA_START = "com.aussie.tv.reminder.START"
        const val EXTRA_PROFILE = "com.aussie.tv.reminder.PROFILE"
        const val NOTIFY_CHANNEL = "reminders"
    }
}

/** Foreground state and hand-offs from outside Compose (alarms, notifications, remote key service, Watch Next). */
object AppSignals {
    @Volatile
    var foreground: Boolean = false

    private var activityRef: java.lang.ref.WeakReference<android.app.Activity>? = null

    fun attachActivity(activity: android.app.Activity) {
        activityRef = java.lang.ref.WeakReference(activity)
    }

    fun currentActivity(): android.app.Activity? = activityRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    /** A channel to tune as soon as the playlist is ready (from a reminder notification). */
    val tuneChannel = MutableStateFlow<String?>(null)

    /** A command sent by [com.aussie.tv.service.AussieKeyService] (e.g. aussie:recents). */
    val remoteCommand = MutableStateFlow<String?>(null)

    /** A title or channel key from an Android TV Watch Next deep link. */
    val watchNextKey = MutableStateFlow<String?>(null)
}

/**
 * The alarm side of a reminder. Inside AUSSIE the root's own banner covers
 * it; with another app in front a notification opens the channel.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (AppSignals.foreground) return
        val channelId = intent.getStringExtra(ReminderStore.EXTRA_CHANNEL) ?: return
        val title = intent.getStringExtra(ReminderStore.EXTRA_TITLE).orEmpty()
        val channelName = intent.getStringExtra(ReminderStore.EXTRA_CHANNEL_NAME).orEmpty()
        val start = intent.getLongExtra(ReminderStore.EXTRA_START, 0L)
        val profileId = intent.getStringExtra(ReminderStore.EXTRA_PROFILE)
        if (!profileId.isNullOrBlank() && start > 0L) {
            runCatching { ReminderStore(context.applicationContext).consumeFired(profileId, channelId, start) }
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                ReminderStore.NOTIFY_CHANNEL, "Programme reminders", NotificationManager.IMPORTANCE_HIGH,
            )
        )
        val open = PendingIntent.getActivity(
            context, channelId.hashCode(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(ReminderStore.EXTRA_CHANNEL, channelId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = android.app.Notification.Builder(context, ReminderStore.NOTIFY_CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title.ifBlank { "Starting now" })
            .setContentText("Now on $channelName")
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(channelId.hashCode(), notification) }
    }
}
