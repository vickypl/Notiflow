package com.notiflow.app.poc.synthetic

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.notiflow.app.R

/**
 * Short-lived Foreground Service strictly for Stage 0 empirical validation of
 * how Android 10-15 handles cancelNotification/snoozeNotification against FLAG_FOREGROUND_SERVICE.
 */
class SyntheticForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnable = Runnable { stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            mainHandler.removeCallbacks(autoStopRunnable)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel(this)
        val notification = NotificationCompat.Builder(this, CHANNEL_FGS_ID)
            .setSmallIcon(R.drawable.ic_stat_notiflow)
            .setContentTitle("Stage 0 Foreground Service Test")
            .setContentText("Testing FLAG_FOREGROUND_SERVICE suppression resistance (auto-stops in 15s)")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID_FGS,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )

        mainHandler.removeCallbacks(autoStopRunnable)
        mainHandler.postDelayed(autoStopRunnable, 15_000L)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoStopRunnable)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_FGS_ID = "notiflow_poc_fgs_channel"
        const val NOTIFICATION_ID_FGS = 9400
        const val ACTION_STOP = "com.notiflow.app.poc.ACTION_STOP_SYNTHETIC_FGS"

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (nm.getNotificationChannel(CHANNEL_FGS_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_FGS_ID,
                    "PoC Foreground Service Test",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Synthetic foreground service notifications for Stage 0 validation"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }
}
