package com.notiflow.app.poc.service

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.notiflow.app.poc.data.PocStateRepository
import com.notiflow.app.poc.engine.SuppressionDecisionEngine
import com.notiflow.app.poc.model.InterceptionLogEntry
import com.notiflow.app.poc.model.InterceptionOutcome
import com.notiflow.app.poc.model.NotificationSnapshot

/**
 * Core Stage 0 NotificationListenerService harness.
 *
 * Measures exact millisecond latency between StatusBarNotification.postTime,
 * onNotificationPosted interception, API execution time, and onNotificationRemoved OS confirmation.
 */
class NotiflowListenerService : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        PocStateRepository.ensureInitialized(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        PocStateRepository.ensureInitialized(applicationContext)
        PocStateRepository.setListenerConnected(true)
    }

    override fun onListenerDisconnected() {
        PocStateRepository.setListenerConnected(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        val interceptTimeMs = System.currentTimeMillis()
        if (sbn == null) return

        PocStateRepository.ensureInitialized(applicationContext)
        val config = PocStateRepository.configFlow.value

        val notification = sbn.notification ?: return
        val flags = notification.flags
        val isOngoingFlag = (flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isForegroundService = (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isNoClear = (flags and Notification.FLAG_NO_CLEAR) != 0
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0

        val ranking = Ranking()
        val hasRanking = rankingMap?.getRanking(sbn.key, ranking) == true
        val importance = if (hasRanking) ranking.importance else NotificationManager.IMPORTANCE_UNSPECIFIED
        val channel = if (hasRanking) ranking.channel else null
        val hasSoundOrVibration = if (channel != null) {
            channel.sound != null || channel.shouldVibrate()
        } else {
            importance >= NotificationManager.IMPORTANCE_DEFAULT
        }

        val currentActive = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
        val activeNonSummarySiblings = if (!sbn.groupKey.isNullOrBlank()) {
            currentActive.count { other ->
                other.packageName == sbn.packageName &&
                    other.groupKey == sbn.groupKey &&
                    other.key != sbn.key &&
                    (other.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
            }
        } else {
            0
        }

        val snapshot = NotificationSnapshot(
            key = sbn.key,
            packageName = sbn.packageName,
            isSelfPackage = sbn.packageName == applicationContext.packageName,
            postTimeMs = sbn.postTime,
            interceptTimeMs = interceptTimeMs,
            isOngoing = sbn.isOngoing || isOngoingFlag,
            isClearable = sbn.isClearable,
            isForegroundService = isForegroundService,
            isNoClear = isNoClear,
            isGroupSummary = isGroupSummary,
            groupKey = sbn.groupKey,
            category = notification.category,
            hasFullScreenIntent = notification.fullScreenIntent != null,
            activeNonSummarySiblingsInGroup = activeNonSummarySiblings,
            channelId = notification.channelId,
            importance = importance,
            hasSoundOrVibration = hasSoundOrVibration
        )

        val decision = SuppressionDecisionEngine.evaluate(snapshot, config)

        var apiCallMicros = 0L
        var finalOutcome = decision.outcome
        var finalNote = decision.reasonNote
        var prunedSummaries = 0

        if (
            decision.outcome == InterceptionOutcome.CANCEL_REQUESTED ||
            decision.outcome == InterceptionOutcome.SNOOZE_REQUESTED
        ) {
            val startNanos = System.nanoTime()
            runCatching {
                when (decision.outcome) {
                    InterceptionOutcome.CANCEL_REQUESTED -> cancelNotification(sbn.key)
                    InterceptionOutcome.SNOOZE_REQUESTED -> snoozeNotification(sbn.key, decision.snoozeDurationMs)
                    else -> Unit
                }
                if (decision.shouldPruneOrphanGroupSummaries && activeNonSummarySiblings == 0) {
                    val orphanSummaries = currentActive.filter { other ->
                        other.packageName == sbn.packageName &&
                            other.groupKey == sbn.groupKey &&
                            other.key != sbn.key &&
                            (other.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                    }
                    orphanSummaries.forEach { summarySbn ->
                        if (decision.outcome == InterceptionOutcome.SNOOZE_REQUESTED) {
                            snoozeNotification(summarySbn.key, decision.snoozeDurationMs)
                        } else {
                            cancelNotification(summarySbn.key)
                        }
                        prunedSummaries++
                    }
                }
            }.onFailure { err ->
                finalOutcome = InterceptionOutcome.ERROR_EXCEPTION
                finalNote = "${err.javaClass.simpleName}: ${err.message}"
            }
            apiCallMicros = (System.nanoTime() - startNanos) / 1_000L
        }

        // Skip cluttering the diagnostic log with unmuted third-party apps unless in Observe-Only mode.
        if (
            finalOutcome == InterceptionOutcome.ALLOWED_NOT_MUTED &&
            config.mode != com.notiflow.app.poc.model.SuppressionMode.OBSERVE_ONLY
        ) {
            return
        }

        val entry = InterceptionLogEntry(
            id = PocStateRepository.nextLogId(),
            notificationKey = sbn.key,
            packageName = sbn.packageName,
            appLabel = PocStateRepository.resolveAppLabel(applicationContext, sbn.packageName),
            postTimeMs = sbn.postTime,
            interceptTimeMs = interceptTimeMs,
            postToInterceptMs = (interceptTimeMs - sbn.postTime).coerceAtLeast(0L),
            apiCallMicros = apiCallMicros,
            outcome = finalOutcome,
            reasonNote = finalNote,
            flagsSummary = formatFlags(
                isOngoing = snapshot.isOngoing,
                isClearable = snapshot.isClearable,
                isFgs = isForegroundService,
                isNoClear = isNoClear,
                isSummary = isGroupSummary
            ),
            importanceLabel = formatImportance(importance),
            hasSoundOrVibration = hasSoundOrVibration,
            groupKey = sbn.groupKey,
            isGroupSummary = isGroupSummary,
            prunedOrphanSummaryCount = prunedSummaries
        )
        PocStateRepository.appendLog(entry)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        val removedAtMs = System.currentTimeMillis()
        if (sbn == null) return
        PocStateRepository.recordRemovalConfirmation(
            notificationKey = sbn.key,
            removedAtMs = removedAtMs,
            osReasonLabel = formatRemovalReason(reason)
        )
    }

    private fun formatFlags(
        isOngoing: Boolean,
        isClearable: Boolean,
        isFgs: Boolean,
        isNoClear: Boolean,
        isSummary: Boolean
    ): String {
        val parts = mutableListOf<String>()
        if (isSummary) parts += "GROUP_SUMMARY"
        if (isOngoing) parts += "ONGOING"
        if (isFgs) parts += "FGS"
        if (isNoClear) parts += "NO_CLEAR"
        parts += if (isClearable) "CLEARABLE" else "NON_CLEARABLE"
        return parts.joinToString("|")
    }

    private fun formatImportance(importance: Int): String = when (importance) {
        NotificationManager.IMPORTANCE_HIGH,
        NotificationManager.IMPORTANCE_MAX -> "HIGH(HeadsUp)"
        NotificationManager.IMPORTANCE_DEFAULT -> "DEFAULT(Sound)"
        NotificationManager.IMPORTANCE_LOW -> "LOW(Silent)"
        NotificationManager.IMPORTANCE_MIN -> "MIN"
        NotificationManager.IMPORTANCE_NONE -> "NONE"
        else -> "UNSPEC($importance)"
    }

    private fun formatRemovalReason(reason: Int): String = when (reason) {
        REASON_CLICK -> "CLICK"
        REASON_CANCEL -> "USER_SWIPE"
        REASON_CANCEL_ALL -> "USER_CLEAR_ALL"
        REASON_ERROR -> "ERROR"
        REASON_APP_CANCEL -> "APP_CANCEL"
        REASON_APP_CANCEL_ALL -> "APP_CANCEL_ALL"
        REASON_LISTENER_CANCEL -> "LISTENER_CANCEL"
        REASON_LISTENER_CANCEL_ALL -> "LISTENER_CANCEL_ALL"
        REASON_GROUP_SUMMARY_CANCELED -> "GROUP_SUMMARY_CANCELED"
        REASON_GROUP_OPTIMIZATION -> "GROUP_OPT"
        REASON_SNOOZED -> "OS_SNOOZED"
        REASON_TIMEOUT -> "TIMEOUT"
        REASON_PACKAGE_BANNED -> "PKG_BANNED"
        else -> "CODE_$reason"
    }
}
