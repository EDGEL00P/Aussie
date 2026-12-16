package com.aussie.tv.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.view.KeyEvent
import java.lang.ref.WeakReference

/**
 * Lifecycle holder for [RemoteServer]. Finds the activity from the Compose
 * context, keeps it weak, and turns remote presses into key events on the
 * UI thread so the same focus and back handling runs as with the real remote.
 */
object RemoteHub {

    @Volatile private var server: RemoteServer? = null
    @Volatile private var host = WeakReference<Activity>(null)

    @Volatile
    var pin: String = ""
        private set

    val running: Boolean get() = server != null

    /** Refreshes the weak Activity pointer after configuration change / recreation. */
    @Synchronized
    fun attach(activity: Activity) {
        if (running) host = WeakReference(activity)
    }

    @Synchronized
    fun start(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        val appContext = activity.applicationContext
        stop()
        val fresh = RemoteServer.newPin()
        val next = RemoteServer(
            fresh,
            onKey = { code -> press(code) },
            // Capture applicationContext, never activity, so host's WeakReference stays effective.
            profiles = { Profiles.exportBundle(appContext) },
        )
        return runCatching {
            next.start(5000)
            server = next
            pin = fresh
            host = WeakReference(activity)
            true
        }.getOrElse {
            runCatching { next.stop() }
            false
        }
    }

    @Synchronized
    fun stop() {
        runCatching { server?.stop() }
        server = null
        pin = ""
        host = WeakReference(null)
    }

    fun address(): String {
        val ip = SetupServer.wifiIp()
        // A loopback address only works on the TV itself: show nothing instead.
        return if (ip == "127.0.0.1") "" else "http://$ip:${RemoteServer.PORT}/"
    }

    private fun press(code: Int) {
        val activity = host.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            val audio = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            when (code) {
                KeyEvent.KEYCODE_VOLUME_UP ->
                    audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                KeyEvent.KEYCODE_VOLUME_DOWN ->
                    audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                KeyEvent.KEYCODE_VOLUME_MUTE ->
                    audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                KeyEvent.KEYCODE_HOME -> runCatching {
                    activity.startActivity(
                        Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                else -> {
                    activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
            }
        }
    }

    private fun Context.findActivity(): Activity? =
        generateSequence(this) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
}
