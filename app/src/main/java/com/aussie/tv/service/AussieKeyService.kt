package com.aussie.tv.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.aussie.tv.MainActivity
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.KeyRemapRule
import com.aussie.tv.data.RemoteRemapStore

/**
 * Global remote-key remapper service for Android TV.
 *
 * Strictly opt-in: only intercepts keys that the viewer explicitly mapped in
 * [RemoteRemapStore] (or while the in-app Button Learner is listening).
 * Gamepads and joysticks are always passed straight through untouched.
 */
class AussieKeyService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var activeKeyCode = 0
    private var activeScanCode = 0
    private var activeRule: KeyRemapRule? = null
    private var holdFired = false

    private var pendingTapKey = 0
    private var pendingTapScanCode = 0
    private var pendingTapRule: KeyRemapRule? = null
    private var learnedKeyCode = -1
    private var learnedScanCode = -1
    private val pendingTapRunnable = Runnable {
        val rule = pendingTapRule
        pendingTapKey = 0
        pendingTapScanCode = 0
        pendingTapRule = null
        if (rule != null && rule.tapAction != KeyRemapRule.ACTION_NONE) {
            dispatchAction(rule.tapAction)
        }
    }

    private val holdRunnable = Runnable {
        val rule = activeRule
        if (rule != null && rule.holdAction != KeyRemapRule.ACTION_NONE) {
            holdFired = true
            dispatchAction(rule.holdAction)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        RemoteRemapStore.ensureLoaded(applicationContext)
        Log.i(TAG, "AussieKeyService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Key-event only service; no window hierarchy scraping.
    }

    override fun onInterrupt() {
        clearPending()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearPending()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearPending()
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (isGamepadEvent(event)) return false

        // Consume the matching ACTION_UP right after learning a key so the OS/vendor app
        // doesn't launch on key release once RemoteMapperDialog closes learnCallback.
        if (event.action == KeyEvent.ACTION_UP &&
            learnedKeyCode >= 0 &&
            event.keyCode == learnedKeyCode &&
            event.scanCode == learnedScanCode
        ) {
            learnedKeyCode = -1
            learnedScanCode = -1
            return true
        }

        val learn = RemoteRemapStore.learnCallback
        if (learn != null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val code = event.keyCode
                // Back, OK and the arrows keep working while the learner listens, so the
                // viewer can still change their mind. The learner dialog uses the same list.
                if (code !in KeyRemapRule.PROTECTED_KEYS) {
                    learnedKeyCode = code
                    learnedScanCode = event.scanCode
                    learn(code, event.scanCode)
                    return true
                }
            }
            return false
        }

        // Navigation is never taken, whatever a stored rule says: a rule on OK or an
        // arrow would be consumed in every app, and the box could not be steered back.
        if (event.keyCode in KeyRemapRule.PROTECTED_KEYS) return false

        val rule = RemoteRemapStore.findRule(applicationContext, event.keyCode, event.scanCode)
            ?: return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return true
                activeKeyCode = event.keyCode
                activeScanCode = event.scanCode
                activeRule = rule
                holdFired = false
                handler.removeCallbacks(holdRunnable)
                if (rule.holdAction != KeyRemapRule.ACTION_NONE) {
                    handler.postDelayed(holdRunnable, HOLD_TIMEOUT_MS)
                }
                return true
            }
            KeyEvent.ACTION_UP -> {
                val matchesActive = activeRule != null &&
                    event.keyCode == activeKeyCode &&
                    event.scanCode == activeScanCode
                if (matchesActive) {
                    handler.removeCallbacks(holdRunnable)
                    val wasHold = holdFired
                    holdFired = false
                    activeRule = null
                    activeKeyCode = 0
                    activeScanCode = 0
                    if (wasHold) return true
                }
                val hasDouble = rule.doubleTapAction != KeyRemapRule.ACTION_NONE
                if (hasDouble) {
                    if (pendingTapRule != null &&
                        pendingTapKey == event.keyCode &&
                        pendingTapScanCode == event.scanCode
                    ) {
                        handler.removeCallbacks(pendingTapRunnable)
                        pendingTapKey = 0
                        pendingTapScanCode = 0
                        pendingTapRule = null
                        dispatchAction(rule.doubleTapAction)
                    } else {
                        handler.removeCallbacks(pendingTapRunnable)
                        pendingTapKey = event.keyCode
                        pendingTapScanCode = event.scanCode
                        pendingTapRule = rule
                        handler.postDelayed(pendingTapRunnable, DOUBLE_TAP_WINDOW_MS)
                    }
                } else if (rule.tapAction != KeyRemapRule.ACTION_NONE) {
                    dispatchAction(rule.tapAction)
                }
                return true
            }
        }
        return false
    }

    private fun dispatchAction(action: String) {
        if (action == KeyRemapRule.ACTION_NONE) return
        if (action.startsWith(KeyRemapRule.PREFIX_APP)) {
            val pkg = action.removePrefix(KeyRemapRule.PREFIX_APP)
            val pm = packageManager
            val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                runCatching { startActivity(launch) }
            }
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            this.action = RemoteRemapStore.ACTION_REMOTE_COMMAND
            putExtra(RemoteRemapStore.EXTRA_COMMAND, action)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        runCatching { startActivity(intent) }
    }

    private fun isGamepadEvent(event: KeyEvent): Boolean {
        val dev = event.device ?: return false
        val src = dev.sources
        val isGamepad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        return isGamepad && (src and InputDevice.SOURCE_KEYBOARD) != InputDevice.SOURCE_KEYBOARD
    }

    private fun clearPending() {
        handler.removeCallbacks(holdRunnable)
        handler.removeCallbacks(pendingTapRunnable)
        activeRule = null
        activeKeyCode = 0
        activeScanCode = 0
        pendingTapRule = null
        pendingTapKey = 0
        pendingTapScanCode = 0
        learnedKeyCode = -1
        learnedScanCode = -1
        holdFired = false
    }

    companion object {
        private const val TAG = "AussieKeyService"
        private const val HOLD_TIMEOUT_MS = 500L
        private const val DOUBLE_TAP_WINDOW_MS = 280L

        fun componentName(context: Context): ComponentName =
            ComponentName(context.packageName, AussieKeyService::class.java.name)

        fun isEnabled(context: Context): Boolean {
            val flat = componentName(context).flattenToString()
            val shortFlat = componentName(context).flattenToShortString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            return enabled.split(':').any { it.equals(flat, true) || it.equals(shortFlat, true) }
        }

        fun openAccessibilitySettings(context: Context): Boolean {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }

        /**
         * Re-enables [AussieKeyService] after an in-place package update when
         * `WRITE_SECURE_SETTINGS` has been granted via ADB and the user has
         * active key rules configured.
         */
        fun repairIfNeeded(context: Context): Boolean {
            val rules = RemoteRemapStore.ensureLoaded(context)
            if (rules.isEmpty() || isEnabled(context)) return false
            return runCatching {
                val resolver = context.contentResolver
                val existing = Settings.Secure.getString(
                    resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty()
                val flat = componentName(context).flattenToString()
                val next = if (existing.isBlank()) flat else "$existing:$flat"
                Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
                Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                true
            }.getOrDefault(false)
        }
    }
}
