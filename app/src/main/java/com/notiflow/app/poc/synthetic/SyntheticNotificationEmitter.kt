package com.notiflow.app.poc.synthetic

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.notiflow.app.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * Emits realistic synthetic notifications on demand so the developer can validate:
 * 1. High-priority sound + vibration + heads-up race conditions
 * 2. Bundled / grouped notifications (3 child messages + FLAG_GROUP_SUMMARY)
 * 3. Ongoing / non-clearable notifications (FLAG_ONGOING_EVENT)
 * 4. True Foreground Service notifications (FLAG_FOREGROUND_SERVICE)
 */
object SyntheticNotificationEmitter {

    private const val CHANNEL_HIGH_ALERT_ID = "notiflow_poc_high_alert_v1"
    private const val CHANNEL_ONGOING_ID = "notiflow_poc_ongoing_v1"
    private const val GROUP_KEY_CHAT = "com.notiflow.app.poc.SYNTHETIC_CHAT_GROUP"
    private const val NOTIFICATION_ID_GROUP_SUMMARY = 9200
    private const val NOTIFICATION_ID_ONGOING = 9300

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sequence = AtomicInteger(1000)

    fun hasPostPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        if (nm.getNotificationChannel(CHANNEL_HIGH_ALERT_ID) == null) {
            val defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val highChannel = NotificationChannel(
                CHANNEL_HIGH_ALERT_ID,
                "PoC High-Priority Alerts (Sound & Heads-Up)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Tests post-delivery audio, vibration, and heads-up banner race timing"
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 180L, 80L, 180L)
                setSound(defaultSound, null)
            }
            nm.createNotificationChannel(highChannel)
        }

        if (nm.getNotificationChannel(CHANNEL_ONGOING_ID) == null) {
            val ongoingChannel = NotificationChannel(
                CHANNEL_ONGOING_ID,
                "PoC Ongoing Notification Test",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Tests FLAG_ONGOING_EVENT behavior across Android versions"
            }
            nm.createNotificationChannel(ongoingChannel)
        }

        SyntheticForegroundService.ensureChannel(context)
    }

    fun emitHighPriorityAlert(context: Context, delayMs: Long = 0L) {
        schedule(context.applicationContext, delayMs) { appCtx ->
            if (!hasPostPermission(appCtx)) return@schedule
            ensureChannels(appCtx)
            val id = sequence.incrementAndGet()
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_HIGH_ALERT_ID)
                .setSmallIcon(R.drawable.ic_stat_notiflow)
                .setContentTitle("High-Priority Test #$id")
                .setContentText("Did sound, vibration, or a heads-up banner leak before suppression?")
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(appCtx).notify(id, notification)
        }
    }

    fun emitGroupedChatBurst(context: Context, delayMs: Long = 0L) {
        schedule(context.applicationContext, delayMs) { appCtx ->
            if (!hasPostPermission(appCtx)) return@schedule
            ensureChannels(appCtx)
            val nm = NotificationManagerCompat.from(appCtx)

            for (index in 1..3) {
                val childId = sequence.incrementAndGet()
                val child = NotificationCompat.Builder(appCtx, CHANNEL_HIGH_ALERT_ID)
                    .setSmallIcon(R.drawable.ic_stat_notiflow)
                    .setContentTitle("Synthetic Chat Sender $index")
                    .setContentText("Bundled message #$index in group burst")
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setGroup(GROUP_KEY_CHAT)
                    .setAutoCancel(true)
                    .build()
                nm.notify(childId, child)
            }

            val summary = NotificationCompat.Builder(appCtx, CHANNEL_HIGH_ALERT_ID)
                .setSmallIcon(R.drawable.ic_stat_notiflow)
                .setContentTitle("3 new synthetic messages")
                .setContentText("Group summary header (check for ghost empty card)")
                .setStyle(
                    NotificationCompat.InboxStyle()
                        .addLine("Sender 1: Bundled message #1")
                        .addLine("Sender 2: Bundled message #2")
                        .addLine("Sender 3: Bundled message #3")
                        .setSummaryText("3 messages")
                )
                .setGroup(GROUP_KEY_CHAT)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .build()

            nm.notify(NOTIFICATION_ID_GROUP_SUMMARY, summary)
        }
    }

    fun emitOngoingNotification(context: Context, delayMs: Long = 0L) {
        schedule(context.applicationContext, delayMs) { appCtx ->
            if (!hasPostPermission(appCtx)) return@schedule
            ensureChannels(appCtx)
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ONGOING_ID)
                .setSmallIcon(R.drawable.ic_stat_notiflow)
                .setContentTitle("Ongoing Persistent Notification")
                .setContentText("FLAG_ONGOING_EVENT active — test whether OS ignores cancelNotification")
                .setOngoing(true)
                .setAutoCancel(false)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()

            NotificationManagerCompat.from(appCtx).notify(NOTIFICATION_ID_ONGOING, notification)
        }
    }

    fun clearOngoingNotification(context: Context) {
        NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID_ONGOING)
    }

    fun startForegroundServiceTest(context: Context, delayMs: Long = 0L) {
        schedule(context.applicationContext, delayMs) { appCtx ->
            ensureChannels(appCtx)
            val intent = Intent(appCtx, SyntheticForegroundService::class.java)
            ContextCompat.startForegroundService(appCtx, intent)
        }
    }

    fun stopForegroundServiceTest(context: Context) {
        val appCtx = context.applicationContext
        val stopIntent = Intent(appCtx, SyntheticForegroundService::class.java).apply {
            action = SyntheticForegroundService.ACTION_STOP
        }
        appCtx.startService(stopIntent)
    }

    private fun schedule(appContext: Context, delayMs: Long, block: (Context) -> Unit) {
        if (delayMs <= 0L) {
            block(appContext)
        } else {
            mainHandler.postDelayed({ block(appContext) }, delayMs)
        }
    }
}
