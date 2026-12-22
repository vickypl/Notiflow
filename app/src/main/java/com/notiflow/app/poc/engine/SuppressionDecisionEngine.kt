package com.notiflow.app.poc.engine

import com.notiflow.app.poc.model.GroupHandlingStrategy
import com.notiflow.app.poc.model.InterceptionOutcome
import com.notiflow.app.poc.model.NotificationSnapshot
import com.notiflow.app.poc.model.PocConfig
import com.notiflow.app.poc.model.SuppressionDecision
import com.notiflow.app.poc.model.SuppressionMode

/**
 * Pure, stateless decision engine for Stage 0 interception & suppression validation.
 * Runs in < 1 ms in-memory inside onNotificationPosted with zero disk I/O.
 */
object SuppressionDecisionEngine {

    private const val CATEGORY_CALL = "call"
    private const val CATEGORY_ALARM = "alarm"

    fun evaluate(snapshot: NotificationSnapshot, config: PocConfig): SuppressionDecision {
        // 1. Check whether this source package is targeted for suppression.
        val isTargeted = if (snapshot.isSelfPackage) {
            config.interceptOwnSyntheticNotifications
        } else {
            config.mutedPackages.contains(snapshot.packageName)
        }

        if (!isTargeted) {
            return SuppressionDecision(
                outcome = InterceptionOutcome.ALLOWED_NOT_MUTED,
                reasonNote = "Source package not in active mute set"
            )
        }

        // 2. Hard safety guardrails: never auto-cancel incoming phone calls, alarms, or full-screen emergency alerts.
        if (
            snapshot.category == CATEGORY_CALL ||
            snapshot.category == CATEGORY_ALARM ||
            snapshot.hasFullScreenIntent
        ) {
            return SuppressionDecision(
                outcome = InterceptionOutcome.SKIPPED_PROTECTED_CALL_OR_ALARM,
                reasonNote = "Protected alert (category=${snapshot.category ?: "none"}, fullScreen=${snapshot.hasFullScreenIntent})"
            )
        }

        // 3. Ongoing / Foreground Service / Non-clearable notifications.
        val isPersistent = snapshot.isOngoing ||
            !snapshot.isClearable ||
            snapshot.isForegroundService ||
            snapshot.isNoClear

        if (isPersistent && !config.attemptCancelOngoingExperimental) {
            return SuppressionDecision(
                outcome = InterceptionOutcome.SKIPPED_ONGOING_OR_NON_CLEARABLE,
                reasonNote = "Ongoing/FGS/NoClear notification (enable experimental toggle to test OS rejection)"
            )
        }

        // 4. Baseline observe-only mode.
        if (config.mode == SuppressionMode.OBSERVE_ONLY) {
            return SuppressionDecision(
                outcome = InterceptionOutcome.OBSERVED_ONLY,
                reasonNote = "Observe-only baseline active"
            )
        }

        // 5. Grouped notification summary handling (e.g., WhatsApp / Gmail / Slack bundle headers).
        if (snapshot.isGroupSummary) {
            when (config.groupStrategy) {
                GroupHandlingStrategy.SKIP_GROUP_SUMMARIES -> {
                    return SuppressionDecision(
                        outcome = InterceptionOutcome.SKIPPED_GROUP_SUMMARY_BY_STRATEGY,
                        reasonNote = "Skipped FLAG_GROUP_SUMMARY per selected group strategy"
                    )
                }

                GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY -> {
                    if (snapshot.activeNonSummarySiblingsInGroup > 0) {
                        return SuppressionDecision(
                            outcome = InterceptionOutcome.SKIPPED_GROUP_SUMMARY_WITH_ACTIVE_CHILDREN,
                            reasonNote = "Held summary (${snapshot.activeNonSummarySiblingsInGroup} active children remain)"
                        )
                    }
                }

                GroupHandlingStrategy.NAIVE_CANCEL_EVERYTHING -> {
                    // Proceed straight to cancel/snooze below.
                }
            }
        }

        val pruneOrphanSummaries = !snapshot.isGroupSummary &&
            !snapshot.groupKey.isNullOrBlank() &&
            config.groupStrategy == GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY

        // 6. Apply selected suppression mechanism.
        return when (config.mode) {
            SuppressionMode.MODE_A2_SNOOZE -> SuppressionDecision(
                outcome = InterceptionOutcome.SNOOZE_REQUESTED,
                shouldPruneOrphanGroupSummaries = pruneOrphanSummaries,
                snoozeDurationMs = config.snoozeDurationMs,
                reasonNote = "Requested OS snooze for ${config.snoozeDurationMs / 1000}s"
            )

            SuppressionMode.MODE_A1_CANCEL,
            SuppressionMode.MODE_C_HYBRID_DND -> SuppressionDecision(
                outcome = InterceptionOutcome.CANCEL_REQUESTED,
                shouldPruneOrphanGroupSummaries = pruneOrphanSummaries,
                reasonNote = if (config.mode == SuppressionMode.MODE_C_HYBRID_DND) {
                    "Requested immediate cancel (with Hybrid DND policy)"
                } else {
                    "Requested immediate cancel"
                }
            )

            SuppressionMode.OBSERVE_ONLY -> SuppressionDecision(
                outcome = InterceptionOutcome.OBSERVED_ONLY,
                reasonNote = "Observe-only baseline active"
            )
        }
    }
}
