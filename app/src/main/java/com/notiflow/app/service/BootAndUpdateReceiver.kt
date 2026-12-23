package com.notiflow.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.notiflow.app.data.NotiflowRepository

/**
 * Restores Notiflow repository state, cleans up expired one-time mutes, and requests OS
 * NotificationListenerService rebinding after device reboots, app updates, or clock/timezone changes.
 */
class BootAndUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        val action = intent?.action ?: return

        if (
            action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            runCatching {
                NotiflowRepository.ensureInitialized(ctx)
                NotiflowRepository.sweepExpiredRulesAsync()
                NotiflowRepository.requestListenerRebindIfPermitted(ctx)
            }
        }
    }
}
