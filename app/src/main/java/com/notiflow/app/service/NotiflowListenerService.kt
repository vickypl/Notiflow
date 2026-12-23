package com.notiflow.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.model.SuppressionBehavior
import java.time.ZonedDateTime

/**
 * Production NotificationListenerService executing < 1 ms in-memory rule checks.
 *
 * Safety & reliability guarantees:
 * - Zero synchronous disk/SQLite calls on the Main/Binder thread
 * - Protects incoming phone calls, alarms, full-screen alerts, and ongoing foreground services
 * - Prunes orphaned group-summary cards (WhatsApp, Gmail, Instagram) so empty ghost headers never remain
 * - Wraps every Android binder interaction in runCatching so transient OS state shifts never crash
 */
class NotiflowListenerService : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        NotiflowRepository.ensureInitialized(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotiflowRepository.ensureInitialized(applicationContext)
        NotiflowRepository.setListenerConnected(true)
        NotiflowRepository.sweepExpiredRulesAsync()
    }

    override fun onListenerDisconnected() {
        NotiflowRepository.setListenerConnected(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (sbn == null) return
        val notification = sbn.notification ?: return

        NotiflowRepository.ensureInitialized(applicationContext)
        val globalPaused = NotiflowRepository.globalPausedFlow.value
        if (globalPaused) return

        // 1. Built-in self-test verification channel handling
        if (sbn.packageName == applicationContext.packageName) {
            if (notification.channelId == SelfTestNotifier.CHANNEL_TEST_ID) {
                runCatching { cancelNotification(sbn.key) }
                NotiflowRepository.recordSuppressionAsync(
                    packageName = sbn.packageName,
                    appLabel = "Notiflow Self-Test",
                    ruleId = 0L,
                    ruleTitle = "Protection Verification Test",
                    actionLabel = "Verified & Dismissed"
                )
            }
            return
        }

        // 2. Hard safety guardrails: never block phone calls, alarms, or emergency full-screen alerts
        if (
            notification.category == Notification.CATEGORY_CALL ||
            notification.category == Notification.CATEGORY_ALARM ||
            notification.fullScreenIntent != null
        ) {
            return
        }

        // 3. Respect ongoing / foreground-service / non-clearable system notifications
        val flags = notification.flags
        val isOngoing = sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isForegroundService = (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isNoClear = (flags and Notification.FLAG_NO_CLEAR) != 0
        if (isOngoing || !sbn.isClearable || isForegroundService || isNoClear) {
            return
        }

        // 4. Fast in-memory rule check (< 1 ms)
        val rules = NotiflowRepository.rulesFlow.value
        if (rules.isEmpty()) return

        val now = ZonedDateTime.now()
        val match = RuleEvaluationEngine.findWinningMatchForPackage(
            packageName = sbn.packageName,
            rules = rules,
            globalPaused = false,
            now = now
        ) ?: return

        // 5. Smart grouped notification handling (prevent empty ghost group headers)
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val activeSnapshot = runCatching { activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())

        val activeNonSummarySiblings = if (!sbn.groupKey.isNullOrBlank()) {
            activeSnapshot.count { other ->
                other.packageName == sbn.packageName &&
                    other.groupKey == sbn.groupKey &&
                    other.key != sbn.key &&
                    (other.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
            }
        } else {
            0
        }

        // Hold summary card if an active protected child (such as an ongoing call) still exists
        if (isGroupSummary && activeNonSummarySiblings > 0) {
            return
        }

        val actionLabel = applySuppression(
            notificationKey = sbn.key,
            behavior = match.rule.behavior,
            remainingMillis = match.remainingMillis
        ) ?: return

        // Prune orphaned group summary if we just dismissed the last child in the bundle
        if (!isGroupSummary && !sbn.groupKey.isNullOrBlank() && activeNonSummarySiblings == 0) {
            activeSnapshot
                .filter { other ->
                    other.packageName == sbn.packageName &&
                        other.groupKey == sbn.groupKey &&
                        other.key != sbn.key &&
                        (other.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                }
                .forEach { orphanSummary ->
                    applySuppression(
                        notificationKey = orphanSummary.key,
                        behavior = match.rule.behavior,
                        remainingMillis = match.remainingMillis
                    )
                }
        }

        // Avoid double-counting invisible Android FLAG_GROUP_SUMMARY headers in user stats
        if (!isGroupSummary) {
            val appLabel = NotiflowRepository.resolveAppLabel(applicationContext, sbn.packageName)
            NotiflowRepository.recordSuppressionAsync(
                packageName = sbn.packageName,
                appLabel = appLabel,
                ruleId = match.rule.id,
                ruleTitle = match.rule.title,
                actionLabel = actionLabel
            )
        }
    }

    private fun applySuppression(
        notificationKey: String,
        behavior: SuppressionBehavior,
        remainingMillis: Long
    ): String? {
        return when (behavior) {
            SuppressionBehavior.SNOOZE_UNTIL_END -> {
                val safeDurationMs = remainingMillis.coerceIn(MIN_SNOOZE_MS, MAX_SAFE_SNOOZE_MS)
                runCatching {
                    snoozeNotification(notificationKey, safeDurationMs)
                    "Snoozed"
                }.recoverCatching {
                    cancelNotification(notificationKey)
                    "Dismissed"
                }.getOrNull()
            }

            SuppressionBehavior.DISMISS -> {
                runCatching {
                    cancelNotification(notificationKey)
                    "Dismissed"
                }.getOrNull()
            }
        }
    }

    companion object {
        private const val MIN_SNOOZE_MS = 5_000L
        private const val MAX_SAFE_SNOOZE_MS = 24L * 60L * 60L * 1_000L
    }
}
