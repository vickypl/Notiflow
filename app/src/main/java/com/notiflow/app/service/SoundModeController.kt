package com.notiflow.app.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import com.notiflow.app.model.SoundMode

/**
 * Handles Android system ringer mode transitions (Silent / Vibrate / Sound), Do Not Disturb
 * policy permission checks, and exact/Doze-aware AlarmManager boundary scheduling.
 */
object SoundModeController {

    const val ACTION_EVALUATE_SOUND_SCHEDULES =
        "com.notiflow.app.action.EVALUATE_SOUND_SCHEDULES"
    private const val ALARM_REQUEST_CODE = 7401

    fun isDndPolicyAccessGranted(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return runCatching { nm.isNotificationPolicyAccessGranted }.getOrDefault(false)
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun readCurrentDeviceSoundMode(context: Context): SoundMode {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return SoundMode.SOUND
        val mode = runCatching { audio.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)
        return when (mode) {
            AudioManager.RINGER_MODE_SILENT -> SoundMode.SILENT
            AudioManager.RINGER_MODE_VIBRATE -> SoundMode.VIBRATE
            else -> SoundMode.SOUND
        }
    }

    /**
     * Switches the phone's ringer mode safely across Android 8–15 and OEM variants.
     * Returns true if the desired ringer state was applied (or already active), false if blocked
     * by missing Do Not Disturb policy access.
     */
    fun applySoundMode(
        context: Context,
        targetMode: SoundMode,
        clearDndIfExitingSilent: Boolean = false
    ): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val policyGranted = nm != null &&
            runCatching { nm.isNotificationPolicyAccessGranted }.getOrDefault(false)

        return when (targetMode) {
            SoundMode.SILENT -> {
                if (!policyGranted) return false
                runCatching {
                    audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                    true
                }.getOrDefault(false)
            }

            SoundMode.VIBRATE, SoundMode.SOUND -> {
                val currentRinger = runCatching { audio.ringerMode }
                    .getOrDefault(AudioManager.RINGER_MODE_NORMAL)

                // Exiting RINGER_MODE_SILENT on Android 7+ requires Notification Policy Access
                if (currentRinger == AudioManager.RINGER_MODE_SILENT && !policyGranted) {
                    return false
                }

                // Clear DND interruption filter whenever transitioning out of Silent/DND into
                // Sound or Vibrate (prevents lingering DND state on Pixel, Xiaomi, and OnePlus ROMs).
                if ((clearDndIfExitingSilent || currentRinger == AudioManager.RINGER_MODE_SILENT) &&
                    policyGranted && nm != null
                ) {
                    val currentFilter = runCatching { nm.currentInterruptionFilter }
                        .getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
                    if (currentFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                        runCatching {
                            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        }
                    }
                }

                val desiredRinger = if (targetMode == SoundMode.VIBRATE) {
                    AudioManager.RINGER_MODE_VIBRATE
                } else {
                    AudioManager.RINGER_MODE_NORMAL
                }

                runCatching {
                    if (audio.ringerMode != desiredRinger) {
                        audio.ringerMode = desiredRinger
                    }
                    true
                }.getOrDefault(false)
            }
        }
    }

    /**
     * Arms (or cancels) the single next start/end transition wakeup in AlarmManager.
     * Uses exact Doze-piercing alarms when permitted and falls back gracefully to
     * setAndAllowWhileIdle when exact-alarm permission is not yet granted on Android 12+.
     */
    fun scheduleNextBoundaryAlarm(context: Context, nextTriggerEpochMillis: Long?) {
        val appCtx = context.applicationContext
        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return

        val intent = Intent(appCtx, SoundAlarmReceiver::class.java).apply {
            action = ACTION_EVALUATE_SOUND_SCHEDULES
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appCtx,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (nextTriggerEpochMillis == null) {
            runCatching { alarmManager.cancel(pendingIntent) }
            return
        }

        val triggerAt = nextTriggerEpochMillis.coerceAtLeast(System.currentTimeMillis() + 500L)
        if (canScheduleExactAlarms(appCtx)) {
            runCatching {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }.onFailure {
                runCatching {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                }
            }
        } else {
            runCatching {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }
        }
    }
}
