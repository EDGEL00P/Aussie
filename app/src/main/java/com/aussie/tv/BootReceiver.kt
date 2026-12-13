package com.aussie.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aussie.tv.data.SelfUpdate

/**
 * Re-asserts the home screen after boot or an in-place update.
 * Without this, a reboot can leave the device on a blank home when the
 * stock launcher is disabled.
 *
 * It also covers an update started from Options: the installer's last screen
 * stays up and the old AUSSIE is gone, so the new copy puts Home back.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                // Our own install: the stamp was written just before the installer opened.
                val ourUpdate = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED &&
                    SelfUpdate.wasOurInstall(context)
                if (ourUpdate) SelfUpdate.clear(context)
                val home = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (ourUpdate) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                runCatching { context.startActivity(home) }
                // Alarms do not survive a reboot or an update.
                runCatching { com.aussie.tv.data.ReminderStore(context.applicationContext).rearm() }
                // Re-enable the remote key service after an in-place update if WRITE_SECURE_SETTINGS was granted.
                runCatching { com.aussie.tv.service.AussieKeyService.repairIfNeeded(context.applicationContext) }
            }
        }
    }
}
