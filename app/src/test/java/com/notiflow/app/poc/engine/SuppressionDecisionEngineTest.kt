package com.notiflow.app.poc.engine

import com.notiflow.app.poc.model.GroupHandlingStrategy
import com.notiflow.app.poc.model.InterceptionOutcome
import com.notiflow.app.poc.model.NotificationSnapshot
import com.notiflow.app.poc.model.PocConfig
import com.notiflow.app.poc.model.SuppressionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuppressionDecisionEngineTest {

    private fun baseSnapshot(
        packageName: String = "com.twitter.android",
        isSelfPackage: Boolean = false,
        isOngoing: Boolean = false,
        isClearable: Boolean = true,
        isForegroundService: Boolean = false,
        isNoClear: Boolean = false,
        isGroupSummary: Boolean = false,
        groupKey: String? = null,
        category: String? = "msg",
        hasFullScreenIntent: Boolean = false,
        activeSiblings: Int = 0
    ) = NotificationSnapshot(
        key = "0|$packageName|101|null|10001",
        packageName = packageName,
        isSelfPackage = isSelfPackage,
        postTimeMs = 1_000L,
        interceptTimeMs = 1_012L,
        isOngoing = isOngoing,
        isClearable = isClearable,
        isForegroundService = isForegroundService,
        isNoClear = isNoClear,
        isGroupSummary = isGroupSummary,
        groupKey = groupKey,
        category = category,
        hasFullScreenIntent = hasFullScreenIntent,
        activeNonSummarySiblingsInGroup = activeSiblings,
        channelId = "messages",
        importance = 4,
        hasSoundOrVibration = true
    )

    @Test
    fun `unmuted third-party package is allowed untouched`() {
        val config = PocConfig(
            mode = SuppressionMode.MODE_A1_CANCEL,
            mutedPackages = setOf("com.instagram.android")
        )
        val decision = SuppressionDecisionEngine.evaluate(baseSnapshot("com.whatsapp"), config)
        assertEquals(InterceptionOutcome.ALLOWED_NOT_MUTED, decision.outcome)
    }

    @Test
    fun `muted package in Mode A1 requests immediate cancellation`() {
        val config = PocConfig(
            mode = SuppressionMode.MODE_A1_CANCEL,
            mutedPackages = setOf("com.twitter.android")
        )
        val decision = SuppressionDecisionEngine.evaluate(baseSnapshot(), config)
        assertEquals(InterceptionOutcome.CANCEL_REQUESTED, decision.outcome)
    }

    @Test
    fun `muted package in Mode A2 requests OS snooze with configured duration`() {
        val config = PocConfig(
            mode = SuppressionMode.MODE_A2_SNOOZE,
            snoozeDurationMs = 60_000L,
            mutedPackages = setOf("com.twitter.android")
        )
        val decision = SuppressionDecisionEngine.evaluate(baseSnapshot(), config)
        assertEquals(InterceptionOutcome.SNOOZE_REQUESTED, decision.outcome)
        assertEquals(60_000L, decision.snoozeDurationMs)
    }

    @Test
    fun `incoming voice calls and full-screen alarms are protected even if app is muted`() {
        val config = PocConfig(
            mode = SuppressionMode.MODE_A1_CANCEL,
            mutedPackages = setOf("com.whatsapp")
        )

        val callDecision = SuppressionDecisionEngine.evaluate(
            baseSnapshot(packageName = "com.whatsapp", category = "call"),
            config
        )
        assertEquals(InterceptionOutcome.SKIPPED_PROTECTED_CALL_OR_ALARM, callDecision.outcome)

        val fullScreenDecision = SuppressionDecisionEngine.evaluate(
            baseSnapshot(packageName = "com.whatsapp", category = "msg", hasFullScreenIntent = true),
            config
        )
        assertEquals(InterceptionOutcome.SKIPPED_PROTECTED_CALL_OR_ALARM, fullScreenDecision.outcome)
    }

    @Test
    fun `ongoing and foreground-service notifications are skipped unless experimental flag enabled`() {
        val baseConfig = PocConfig(
            mode = SuppressionMode.MODE_A1_CANCEL,
            mutedPackages = setOf("com.spotify.music"),
            attemptCancelOngoingExperimental = false
        )
        val fgsSnapshot = baseSnapshot(
            packageName = "com.spotify.music",
            isOngoing = true,
            isClearable = false,
            isForegroundService = true
        )

        val safeDecision = SuppressionDecisionEngine.evaluate(fgsSnapshot, baseConfig)
        assertEquals(InterceptionOutcome.SKIPPED_ONGOING_OR_NON_CLEARABLE, safeDecision.outcome)

        val experimentalDecision = SuppressionDecisionEngine.evaluate(
            fgsSnapshot,
            baseConfig.copy(attemptCancelOngoingExperimental = true)
        )
        assertEquals(InterceptionOutcome.CANCEL_REQUESTED, experimentalDecision.outcome)
    }

    @Test
    fun `smart group strategy prunes orphan summaries and holds summaries with active children`() {
        val config = PocConfig(
            mode = SuppressionMode.MODE_A1_CANCEL,
            groupStrategy = GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY,
            mutedPackages = setOf("com.whatsapp")
        )

        // Child message in a group triggers orphan-summary check after cancelling child
        val childDecision = SuppressionDecisionEngine.evaluate(
            baseSnapshot(packageName = "com.whatsapp", isGroupSummary = false, groupKey = "chat_grp"),
            config
        )
        assertEquals(InterceptionOutcome.CANCEL_REQUESTED, childDecision.outcome)
        assertTrue(childDecision.shouldPruneOrphanGroupSummaries)

        // Summary while 2 active children still exist (e.g. protected ongoing call child) is held
        val activeSummaryDecision = SuppressionDecisionEngine.evaluate(
            baseSnapshot(
                packageName = "com.whatsapp",
                isGroupSummary = true,
                groupKey = "chat_grp",
                activeSiblings = 2
            ),
            config
        )
        assertEquals(
            InterceptionOutcome.SKIPPED_GROUP_SUMMARY_WITH_ACTIVE_CHILDREN,
            activeSummaryDecision.outcome
        )

        // Orphan summary with 0 remaining children is immediately dismissed
        val orphanSummaryDecision = SuppressionDecisionEngine.evaluate(
            baseSnapshot(
                packageName = "com.whatsapp",
                isGroupSummary = true,
                groupKey = "chat_grp",
                activeSiblings = 0
            ),
            config
        )
        assertEquals(InterceptionOutcome.CANCEL_REQUESTED, orphanSummaryDecision.outcome)
        assertFalse(orphanSummaryDecision.shouldPruneOrphanGroupSummaries)
    }
}
