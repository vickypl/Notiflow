package com.notiflow.app.poc.dnd

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.service.notification.Condition
import android.service.notification.ZenPolicy
import com.notiflow.app.MainActivity
import com.notiflow.app.poc.data.PocStateRepository
import com.notiflow.app.poc.service.NotiflowListenerService

/**
 * Stage 0 validator for Do Not Disturb (Option B / Option C companion policy).
 *
 * Demonstrates both:
 * 1. Android 10+ (API 29+) AutomaticZenRule + ZenPolicy + setAutomaticZenRuleState
 * 2. Fallback global NotificationManager.setInterruptionFilter(INTERRUPTION_FILTER_PRIORITY)
 *
 * Confirms empirically that ZenPolicy filters by category (Calls/Messages/Alarms) rather than packageName,
 * making it suitable as an optional companion audio-silence layer rather than a standalone per-app scheduler.
 */
object DndController {

    private const val PREFS_DND = "notiflow_stage0_dnd_prefs"
    private const val KEY_ZEN_RULE_ID = "zen_rule_id"
    private const val RULE_NAME = "Notiflow PoC Quiet Mode"
    private val CONDITION_URI: Uri = Uri.parse("condition://com.notiflow.app/stage0_quiet_mode")

    fun hasPolicyAccess(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        return nm?.isNotificationPolicyAccessGranted == true
    }

    fun enableQuietMode(context: Context): Result<String> {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return Result.failure(IllegalStateException("NotificationManager unavailable"))

        if (!nm.isNotificationPolicyAccessGranted) {
            val msg = "DND Policy Access not granted"
            PocStateRepository.setDndStatusMessage(msg)
            return Result.failure(SecurityException(msg))
        }

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val zenPolicy = ZenPolicy.Builder()
                    .allowAlarms(true)
                    .allowCalls(ZenPolicy.PEOPLE_TYPE_STARRED)
                    .allowMessages(ZenPolicy.PEOPLE_TYPE_NONE)
                    .hideAllVisualEffects()
                    .build()

                val configActivity = ComponentName(context, MainActivity::class.java)
                val ownerComponent = ComponentName(context, NotiflowListenerService::class.java)

                val rule = AutomaticZenRule(
                    RULE_NAME,
                    ownerComponent,
                    configActivity,
                    CONDITION_URI,
                    zenPolicy,
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                    true
                )

                val prefs = context.getSharedPreferences(PREFS_DND, Context.MODE_PRIVATE)
                val existingId = prefs.getString(KEY_ZEN_RULE_ID, null)
                val activeRuleId = if (existingId != null && nm.getAutomaticZenRule(existingId) != null) {
                    nm.updateAutomaticZenRule(existingId, rule)
                    existingId
                } else {
                    val createdId = nm.addAutomaticZenRule(rule)
                    prefs.edit().putString(KEY_ZEN_RULE_ID, createdId).apply()
                    createdId
                }

                val condition = Condition(
                    CONDITION_URI,
                    "Notiflow Stage 0 Hybrid Quiet Window Active",
                    Condition.STATE_TRUE
                )
                nm.setAutomaticZenRuleState(activeRuleId, condition)
                val status = "Active via AutomaticZenRule ($activeRuleId)"
                PocStateRepository.setDndStatusMessage(status)
                status
            } else {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                val status = "Active via InterruptionFilter (PRIORITY)"
                PocStateRepository.setDndStatusMessage(status)
                status
            }
        }.recoverCatching { primaryError ->
            // Fallback on OEMs that reject AutomaticZenRule owner without ConditionProviderService:
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            val fallbackStatus =
                "Active via InterruptionFilter fallback (${primaryError.javaClass.simpleName})"
            PocStateRepository.setDndStatusMessage(fallbackStatus)
            fallbackStatus
        }
    }

    fun disableQuietMode(context: Context): Result<String> {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return Result.failure(IllegalStateException("NotificationManager unavailable"))

        if (!nm.isNotificationPolicyAccessGranted) {
            val msg = "DND Companion Inactive (no policy permission)"
            PocStateRepository.setDndStatusMessage(msg)
            return Result.success(msg)
        }

        return runCatching {
            val prefs = context.getSharedPreferences(PREFS_DND, Context.MODE_PRIVATE)
            val existingId = prefs.getString(KEY_ZEN_RULE_ID, null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && existingId != null) {
                runCatching {
                    val inactiveCondition = Condition(
                        CONDITION_URI,
                        "Notiflow Stage 0 Hybrid Quiet Window Inactive",
                        Condition.STATE_FALSE
                    )
                    nm.setAutomaticZenRuleState(existingId, inactiveCondition)
                    nm.removeAutomaticZenRule(existingId)
                }
                prefs.edit().remove(KEY_ZEN_RULE_ID).apply()
            }
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            val status = "DND Companion Inactive (Restored ALL)"
            PocStateRepository.setDndStatusMessage(status)
            status
        }
    }
}
