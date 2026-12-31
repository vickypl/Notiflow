package com.notiflow.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.notiflow.app.data.NotiflowRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives scheduled start/end boundary alarms for Sound Mode Profiles, applies the target or
 * default ringer mode under an asynchronous BroadcastReceiver wake-lock guarantee, and arms the
 * next transition boundary.
 */
class SoundAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val appCtx = context?.applicationContext ?: return
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                NotiflowRepository.reconcileSoundSchedulesSuspend(appCtx)
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
