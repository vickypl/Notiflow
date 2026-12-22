package com.notiflow.app.poc.model

enum class SuppressionMode(val title: String, val subtitle: String) {
    OBSERVE_ONLY(
        title = "Observe Only (Baseline)",
        subtitle = "Logs incoming notification latency and flags without dismissing."
    ),
    MODE_A1_CANCEL(
        title = "Option A1: Immediate Cancel",
        subtitle = "Calls cancelNotification(key) inside onNotificationPosted."
    ),
    MODE_A2_SNOOZE(
        title = "Option A2: OS Snooze & Auto-Resume",
        subtitle = "Calls snoozeNotification(key, durationMs); OS re-posts automatically."
    ),
    MODE_C_HYBRID_DND(
        title = "Option C: Hybrid Cancel + DND",
        subtitle = "Pairs cancelNotification(key) with DND policy to prevent audio/heads-up leaks."
    )
}

enum class GroupHandlingStrategy(val title: String, val subtitle: String) {
    SMART_PRUNE_ORPHAN_SUMMARY(
        title = "Smart Prune Orphan Summaries",
        subtitle = "Dismisses muted children and prunes group summary once 0 active children remain."
    ),
    NAIVE_CANCEL_EVERYTHING(
        title = "Naive Cancel Everything",
        subtitle = "Cancels every event from a muted package including group summaries immediately."
    ),
    SKIP_GROUP_SUMMARIES(
        title = "Skip Group Summaries",
        subtitle = "Leaves FLAG_GROUP_SUMMARY untouched (reproduces ghost-header behavior)."
    )
}

enum class InterceptionOutcome(val shortLabel: String) {
    ALLOWED_NOT_MUTED("ALLOWED"),
    OBSERVED_ONLY("OBSERVED"),
    CANCEL_REQUESTED("CANCEL_SENT"),
    SNOOZE_REQUESTED("SNOOZE_SENT"),
    SKIPPED_PROTECTED_CALL_OR_ALARM("SKIP_PROTECTED"),
    SKIPPED_ONGOING_OR_NON_CLEARABLE("SKIP_ONGOING"),
    SKIPPED_GROUP_SUMMARY_WITH_ACTIVE_CHILDREN("HOLD_SUMMARY"),
    SKIPPED_GROUP_SUMMARY_BY_STRATEGY("SKIP_SUMMARY"),
    ERROR_EXCEPTION("ERROR")
}

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val isSelf: Boolean = false
)

data class PocConfig(
    val mode: SuppressionMode = SuppressionMode.MODE_A1_CANCEL,
    val snoozeDurationMs: Long = 30_000L,
    val groupStrategy: GroupHandlingStrategy = GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY,
    val interceptOwnSyntheticNotifications: Boolean = true,
    val attemptCancelOngoingExperimental: Boolean = false,
    val mutedPackages: Set<String> = emptySet()
)

/**
 * Pure Kotlin snapshot of an incoming StatusBarNotification + Ranking metadata so
 * SuppressionDecisionEngine can be unit-tested on the JVM without Android framework mocks.
 */
data class NotificationSnapshot(
    val key: String,
    val packageName: String,
    val isSelfPackage: Boolean,
    val postTimeMs: Long,
    val interceptTimeMs: Long,
    val isOngoing: Boolean,
    val isClearable: Boolean,
    val isForegroundService: Boolean,
    val isNoClear: Boolean,
    val isGroupSummary: Boolean,
    val groupKey: String?,
    val category: String?,
    val hasFullScreenIntent: Boolean,
    val activeNonSummarySiblingsInGroup: Int,
    val channelId: String?,
    val importance: Int,
    val hasSoundOrVibration: Boolean
)

data class SuppressionDecision(
    val outcome: InterceptionOutcome,
    val shouldPruneOrphanGroupSummaries: Boolean = false,
    val snoozeDurationMs: Long = 0L,
    val reasonNote: String
)

data class InterceptionLogEntry(
    val id: Long,
    val notificationKey: String,
    val packageName: String,
    val appLabel: String,
    val postTimeMs: Long,
    val interceptTimeMs: Long,
    val postToInterceptMs: Long,
    val apiCallMicros: Long,
    val outcome: InterceptionOutcome,
    val reasonNote: String,
    val flagsSummary: String,
    val importanceLabel: String,
    val hasSoundOrVibration: Boolean,
    val groupKey: String?,
    val isGroupSummary: Boolean,
    val prunedOrphanSummaryCount: Int = 0,
    val removalConfirmedAtMs: Long? = null,
    val totalPostToRemovedMs: Long? = null,
    val osRemovalReason: String? = null
)
