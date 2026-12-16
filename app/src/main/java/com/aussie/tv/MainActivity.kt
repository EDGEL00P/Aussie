package com.aussie.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.aussie.tv.data.AppSignals
import com.aussie.tv.data.HomeRole
import com.aussie.tv.data.ReminderStore
import com.aussie.tv.data.RemoteHub
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.ui.AppRoot

class MainActivity : ComponentActivity() {

    private val homeRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.aussie.tv.data.CrashNote.install(applicationContext)
        AppSignals.attachActivity(this)
        // Clean up leftover APKs from previous self-updates. A plain Thread is deliberate:
        // the cleanup must outlive a finishing Activity, which would cancel a coroutine.
        Thread { runCatching { com.aussie.tv.data.AppUpdate.cleanupCache(applicationContext) } }.start()
        // Compose delivers key events only to a focused subtree. The root's safety
        // net for a lost focus ring therefore runs here, before the view hierarchy,
        // through the window's callback, which is the public way in (V1).
        val originalCallback = window.callback
        window.callback = object : android.view.Window.Callback by originalCallback {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                com.aussie.tv.ui.RootKeyGate.offer?.invoke(event) == true || originalCallback.dispatchKeyEvent(event)
        }
        val store = SettingsStore(applicationContext)
        DebugSeed.apply(intent, store)
        com.aussie.tv.data.Collections.init(applicationContext)
        RemoteHub.attach(this)
        takeIntentSignals(intent)
        setContent {
            AppRoot(store)
        }
        claimHome()
    }

    @Deprecated("Forward external player intent results")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        com.aussie.tv.data.ExternalPlayerBridge.onActivityResult(requestCode, resultCode, data)
    }

    /** Ask Android once per version, and only when AUSSIE is not already home. */
    private fun claimHome() {
        if (!HomeRole.shouldAutoAsk(this, BuildConfig.VERSION_CODE)) return
        val request = HomeRole.requestIntent(this) ?: return
        HomeRole.markAsked(this, BuildConfig.VERSION_CODE)
        runCatching { homeRequest.launch(request) }
    }

    // singleTask: a reminder notification, Watch Next card, or remapped remote key lands here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeIntentSignals(intent)
    }

    private fun takeIntentSignals(intent: Intent?) {
        if (intent == null) return
        intent.getStringExtra(ReminderStore.EXTRA_CHANNEL)?.let { channel ->
            intent.removeExtra(ReminderStore.EXTRA_CHANNEL)
            AppSignals.tuneChannel.value = channel
        }
        if (intent.action == com.aussie.tv.data.RemoteRemapStore.ACTION_REMOTE_COMMAND) {
            intent.getStringExtra(com.aussie.tv.data.RemoteRemapStore.EXTRA_COMMAND)?.let { cmd ->
                intent.removeExtra(com.aussie.tv.data.RemoteRemapStore.EXTRA_COMMAND)
                AppSignals.remoteCommand.value = cmd
            }
        }
        com.aussie.tv.data.WatchNextPublisher.parseDeepLink(intent)?.let { key ->
            intent.data = null
            intent.removeExtra(com.aussie.tv.data.WatchNextPublisher.EXTRA_WATCH_NEXT_KEY)
            AppSignals.watchNextKey.value = key
        }
    }

    override fun onStart() {
        super.onStart()
        AppSignals.foreground = true
    }

    override fun onStop() {
        AppSignals.foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        com.aussie.tv.data.ExternalPlayerBridge.clearPending()
        if (isFinishing) {
            // A plain Thread is deliberate: the stop must outlive this Activity, and a
            // lifecycle-scoped coroutine would be cancelled mid-stop by onDestroy.
            Thread { runCatching { RemoteHub.stop() } }.start()
        }
        super.onDestroy()
    }
}
