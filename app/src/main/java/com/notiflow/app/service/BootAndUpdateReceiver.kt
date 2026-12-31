package com.notiflow.app.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.notiflow.app.data.NotiflowRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Restores Notiflow repository state, cleans up expired one-time mutes, requests OS
 * NotificationListenerService rebinding, and reconciles & re-schedules Sound Mode Profile alarms
 * after device reboots, app updates, clock/timezone changes, or permission grants.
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
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            action == NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED
        ) {
            runCatching {
                NotiflowRepository.ensureInitialized(ctx)
                NotiflowRepository.sweepExpiredRulesAsync()
                NotiflowRepository.requestListenerRebindIfPermitted(ctx)
            }

            val pendingResult = goAsync()
            receiverScope.launch {
                try {
                    NotiflowRepository.reconcileSoundSchedulesSuspend(ctx)
                } finally {
                    runCatching { pendingResult.finish() }
                }
            }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
