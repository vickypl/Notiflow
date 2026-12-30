package com.notiflow.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.notiflow.app.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * Built-in end-to-end verification helper allowing users to fire a test notification
 * and watch Notiflow intercept and suppress it immediately (or after a 3-second lock-screen delay).
 */
object SelfTestNotifier {

    const val CHANNEL_TEST_ID = "notiflow_verify_protection_channel"
    const val EXTRA_IS_VIP_BYPASS_TEST = "com.notiflow.app.EXTRA_IS_VIP_BYPASS_TEST"
    val VIP_TEST_KEYWORDS: List<String> = listOf("OTP", "Mom", "Urgent")
    private val mainHandler = Handler(Looper.getMainLooper())
    private val counter = AtomicInteger(1)

    fun hasPostNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (nm.getNotificationChannel(CHANNEL_TEST_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_TEST_ID,
                "Notiflow Self-Test Verification",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Used solely when you tap 'Send Test Notification' inside Notiflow"
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun sendVerificationNotification(context: Context, delayMs: Long = 0L) {
        val appCtx = context.applicationContext
        val action = Runnable {
            if (!hasPostNotificationPermission(appCtx)) return@Runnable
            ensureChannel(appCtx)
            val seq = counter.getAndIncrement()
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_TEST_ID)
                .setSmallIcon(R.drawable.ic_stat_notiflow)
                .setContentTitle("Notiflow Test Alert #$seq")
                .setContentText(
                    "If Notiflow is paused or disconnected, you see this; when active, Notiflow suppresses it!"
                )
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()

            runCatching {
                NotificationManagerCompat.from(appCtx).notify(8500 + seq, notification)
            }
        }

        if (delayMs <= 0L) {
            action.run()
        } else {
            mainHandler.postDelayed(action, delayMs)
        }
    }

    /**
     * Fires a test notification containing VIP keywords ("Mom", "Urgent", "OTP") so users can
     * verify in 1 tap that VIP exceptions pass through to the notification shade untouched.
     */
    fun sendVipBypassVerificationNotification(context: Context, delayMs: Long = 0L) {
        val appCtx = context.applicationContext
        val action = Runnable {
            if (!hasPostNotificationPermission(appCtx)) return@Runnable
            ensureChannel(appCtx)
            val seq = counter.getAndIncrement()
            val extras = android.os.Bundle().apply {
                putBoolean(EXTRA_IS_VIP_BYPASS_TEST, true)
            }
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_TEST_ID)
                .setSmallIcon(R.drawable.ic_stat_notiflow)
                .setContentTitle("Mom • Urgent VIP Test #$seq")
                .setContentText(
                    "Your OTP verification code is 482910 — allowed through by VIP Smart Exceptions!"
                )
                .addExtras(extras)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()

            runCatching {
                NotificationManagerCompat.from(appCtx).notify(9500 + seq, notification)
            }
        }

        if (delayMs <= 0L) {
            action.run()
        } else {
            mainHandler.postDelayed(action, delayMs)
        }
    }
}
