package com.notiflow.app.service

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.engine.VipBypassMatcher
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
                val isVipTest = runCatching {
                    notification.extras?.getBoolean(SelfTestNotifier.EXTRA_IS_VIP_BYPASS_TEST, false)
                }.getOrNull() == true
                if (isVipTest) {
                    val transientTexts = extractTransientNotificationTexts(notification)
                    if (
                        VipBypassMatcher.matchesAnyKeyword(
                            SelfTestNotifier.VIP_TEST_KEYWORDS,
                            transientTexts
                        )
                    ) {
                        // VIP keyword matched purely in memory — allow through untouched & unlogged
                        return
                    }
                }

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

        // 4. Fast in-memory rule check (< 1 ms) with transient VIP keyword/sender bypass
        val rules = NotiflowRepository.rulesFlow.value
        if (rules.isEmpty()) return

        val now = ZonedDateTime.now()
        val transientTexts = if (
            RuleEvaluationEngine.hasActiveRuleWithBypassKeywords(
                packageName = sbn.packageName,
                rules = rules,
                globalPaused = false,
                now = now
            )
        ) {
            extractTransientNotificationTexts(notification)
        } else {
            emptyList()
        }

        val match = RuleEvaluationEngine.findWinningMatchForNotification(
            packageName = sbn.packageName,
            notificationTexts = transientTexts,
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

    /**
     * Extracts notification sender/title/body fields transiently in memory for VIP keyword
     * matching. Extracted strings are never persisted, logged, or retained beyond this call.
     */
    private fun extractTransientNotificationTexts(notification: Notification): List<CharSequence> {
        val collected = ArrayList<CharSequence>(10)
        notification.tickerText?.takeIf { it.isNotBlank() }?.let { collected.add(it) }

        val extras: Bundle = notification.extras ?: return collected

        val directKeys = arrayOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TITLE_BIG,
            Notification.EXTRA_CONVERSATION_TITLE,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_SUMMARY_TEXT,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT
        )
        for (key in directKeys) {
            runCatching { extras.getCharSequence(key) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { collected.add(it) }
        }

        // InboxStyle lines (used by Gmail & bundled multi-message summaries)
        runCatching { extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) }
            .getOrNull()
            ?.forEach { line ->
                if (!line.isNullOrBlank()) {
                    collected.add(line)
                }
            }

        // MessagingStyle messages (used by WhatsApp, Slack, Telegram, Google Messages, Teams)
        collectMessagingBundleArray(extras, Notification.EXTRA_MESSAGES, collected)
        collectMessagingBundleArray(extras, Notification.EXTRA_HISTORIC_MESSAGES, collected)

        return collected
    }

    private fun collectMessagingBundleArray(
        extras: Bundle,
        key: String,
        sink: MutableList<CharSequence>
    ) {
        val rawArray = runCatching {
            BundleCompat.getParcelableArray(extras, key, Parcelable::class.java)
        }.getOrNull() ?: return

        for (entry in rawArray) {
            val msgBundle = entry as? Bundle ?: continue
            runCatching { msgBundle.getCharSequence("sender") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { sink.add(it) }
            runCatching { msgBundle.getCharSequence("text") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { sink.add(it) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val person = runCatching {
                    BundleCompat.getParcelable(msgBundle, "sender_person", Person::class.java)
                }.getOrNull()
                person?.name?.takeIf { it.isNotBlank() }?.let { sink.add(it) }
            }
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
