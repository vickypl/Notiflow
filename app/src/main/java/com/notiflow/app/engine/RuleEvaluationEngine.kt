package com.notiflow.app.engine

import com.notiflow.app.model.ActiveRuleMatch
import com.notiflow.app.model.DayMask
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SuppressionBehavior
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure, timezone- and DST-safe evaluation engine for Notiflow schedules.
 *
 * Handles:
 * - Same-day recurring windows (e.g., 9:00 AM - 6:00 PM on Mon-Fri)
 * - Overnight midnight-spanning windows (e.g., 8:00 PM - 8:00 AM checking today's evening leg
 *   and yesterday's early-morning tail accurately)
 * - Full 24-hour day rules (startMinuteOfDay == endMinuteOfDay)
 * - One-time temporary duration and "Until Date & Time" mutes
 * - Multi-rule conflict resolution (most restrictive / latest ending active rule wins)
 */
object RuleEvaluationEngine {

    private val timeFormatter12h = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
    private val fullDateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy • h:mm a", Locale.US)

    fun evaluateRuleAt(rule: ScheduleRule, now: ZonedDateTime): ActiveRuleMatch? {
        if (!rule.isEnabled || rule.targetPackages.isEmpty()) return null

        val nowMillis = now.toInstant().toEpochMilli()

        return when (rule.ruleType) {
            RuleType.ONE_TIME_UNTIL -> {
                if (nowMillis in rule.startEpochMillis until rule.endEpochMillis) {
                    val remaining = (rule.endEpochMillis - nowMillis).coerceAtLeast(1L)
                    ActiveRuleMatch(
                        rule = rule,
                        endsAtMillis = rule.endEpochMillis,
                        remainingMillis = remaining
                    )
                } else {
                    null
                }
            }

            RuleType.RECURRING_TIME -> evaluateRecurringRuleAt(rule, now, nowMillis)
        }
    }

    private fun evaluateRecurringRuleAt(
        rule: ScheduleRule,
        now: ZonedDateTime,
        nowMillis: Long
    ): ActiveRuleMatch? {
        val mask = rule.daysOfWeekMask and DayMask.EVERY_DAY
        if (mask == 0) return null

        val today: LocalDate = now.toLocalDate()
        val zone: ZoneId = now.zone
        val currentMinute = now.hour * 60 + now.minute
        val startMin = rule.startMinuteOfDay.coerceIn(0, 1439)
        val endMin = rule.endMinuteOfDay.coerceIn(0, 1439)

        val endZoned: ZonedDateTime = when {
            // Case 1: Same-day window (e.g., 09:00 -> 18:00)
            startMin < endMin -> {
                if (!DayMask.contains(mask, today.dayOfWeek)) return null
                if (currentMinute !in startMin until endMin) return null
                today.atTime(minuteToLocalTime(endMin)).atZone(zone)
            }

            // Case 2: Overnight window crossing midnight (e.g., 20:00 -> 08:00)
            startMin > endMin -> {
                when {
                    // Evening leg starting today (20:00 .. 23:59) -> ends tomorrow at endMin
                    currentMinute >= startMin -> {
                        if (!DayMask.contains(mask, today.dayOfWeek)) return null
                        today.plusDays(1).atTime(minuteToLocalTime(endMin)).atZone(zone)
                    }
                    // Morning leg started yesterday (00:00 .. endMin-1) -> ends today at endMin
                    currentMinute < endMin -> {
                        val yesterday = today.minusDays(1)
                        if (!DayMask.contains(mask, yesterday.dayOfWeek)) return null
                        today.atTime(minuteToLocalTime(endMin)).atZone(zone)
                    }
                    else -> return null
                }
            }

            // Case 3: Full 24-hour day rule (startMin == endMin)
            else -> {
                if (!DayMask.contains(mask, today.dayOfWeek)) return null
                today.plusDays(1).atStartOfDay(zone)
            }
        }

        val endsAtMillis = endZoned.toInstant().toEpochMilli()
        val remainingMillis = (endsAtMillis - nowMillis).coerceAtLeast(1_000L)
        return ActiveRuleMatch(
            rule = rule,
            endsAtMillis = endsAtMillis,
            remainingMillis = remainingMillis
        )
    }

    /**
     * Fast pre-check: returns true only when at least one currently active rule targeting
     * [packageName] has configured VIP bypass keywords. Allows NotificationListenerService to
     * avoid reading Notification.extras completely when no VIP exceptions are configured.
     */
    fun hasActiveRuleWithBypassKeywords(
        packageName: String,
        rules: List<ScheduleRule>,
        globalPaused: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Boolean {
        if (globalPaused) return false
        return rules.any { rule ->
            rule.isEnabled &&
                rule.bypassKeywords.isNotEmpty() &&
                rule.targetPackages.contains(packageName) &&
                evaluateRuleAt(rule, now) != null
        }
    }

    /**
     * Evaluates all active rules for a target package while honoring per-rule VIP keyword/sender
     * exceptions purely in memory. If an active rule's bypass list matches [notificationTexts],
     * that rule exempts the notification and allows it through untouched.
     */
    fun findWinningMatchForNotification(
        packageName: String,
        notificationTexts: List<CharSequence>,
        rules: List<ScheduleRule>,
        globalPaused: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ActiveRuleMatch? {
        if (globalPaused) return null

        return rules
            .asSequence()
            .filter { it.isEnabled && it.targetPackages.contains(packageName) }
            .mapNotNull { evaluateRuleAt(it, now) }
            .filter { match ->
                !VipBypassMatcher.matchesAnyKeyword(match.rule.bypassKeywords, notificationTexts)
            }
            .sortedWith(
                compareBy<ActiveRuleMatch> {
                    if (it.rule.behavior == SuppressionBehavior.DISMISS) 0 else 1
                }.thenByDescending { it.endsAtMillis }
            )
            .firstOrNull()
    }

    /**
     * Evaluates all rules for a target package and selects the winning active match, if any.
     * Conflict priority: DISMISS beats SNOOZE_UNTIL_END; ties pick the latest ending window.
     */
    fun findWinningMatchForPackage(
        packageName: String,
        rules: List<ScheduleRule>,
        globalPaused: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ActiveRuleMatch? {
        if (globalPaused) return null

        return rules
            .asSequence()
            .filter { it.isEnabled && it.targetPackages.contains(packageName) }
            .mapNotNull { evaluateRuleAt(it, now) }
            .sortedWith(
                compareBy<ActiveRuleMatch> {
                    if (it.rule.behavior == SuppressionBehavior.DISMISS) 0 else 1
                }.thenByDescending { it.endsAtMillis }
            )
            .firstOrNull()
    }

    /**
     * Computes map of currently muted packageName -> winning ActiveRuleMatch for dashboard & app list UI.
     */
    fun computeCurrentlyMutedApps(
        rules: List<ScheduleRule>,
        globalPaused: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Map<String, ActiveRuleMatch> {
        if (globalPaused) return emptyMap()

        val activeMatches = rules.mapNotNull { rule -> evaluateRuleAt(rule, now) }
        if (activeMatches.isEmpty()) return emptyMap()

        val result = mutableMapOf<String, ActiveRuleMatch>()
        for (match in activeMatches) {
            for (pkg in match.rule.targetPackages) {
                val existing = result[pkg]
                if (existing == null || isMoreRestrictive(match, existing)) {
                    result[pkg] = match
                }
            }
        }
        return result
    }

    private fun isMoreRestrictive(candidate: ActiveRuleMatch, current: ActiveRuleMatch): Boolean {
        if (candidate.rule.behavior != current.rule.behavior) {
            return candidate.rule.behavior == SuppressionBehavior.DISMISS
        }
        return candidate.endsAtMillis > current.endsAtMillis
    }

    fun minuteToLocalTime(minuteOfDay: Int): LocalTime {
        val clamped = minuteOfDay.coerceIn(0, 1439)
        return LocalTime.of(clamped / 60, clamped % 60)
    }

    fun formatMinuteOfDay(minuteOfDay: Int): String =
        minuteToLocalTime(minuteOfDay).format(timeFormatter12h)

    fun formatRuleScheduleSummary(
        rule: ScheduleRule,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        return when (rule.ruleType) {
            RuleType.RECURRING_TIME -> {
                val daysText = DayMask.formatSummary(rule.daysOfWeekMask)
                if (rule.startMinuteOfDay == rule.endMinuteOfDay) {
                    "All day • $daysText"
                } else {
                    val startStr = formatMinuteOfDay(rule.startMinuteOfDay)
                    val endStr = formatMinuteOfDay(rule.endMinuteOfDay)
                    val overnightSuffix = if (rule.isOvernightRecurring) " (next day)" else ""
                    "$startStr – $endStr$overnightSuffix • $daysText"
                }
            }

            RuleType.ONE_TIME_UNTIL -> {
                val targetZdt = Instant.ofEpochMilli(rule.endEpochMillis).atZone(zoneId)
                val nowYear = ZonedDateTime.now(zoneId).year
                val formatted = if (targetZdt.year == nowYear) {
                    targetZdt.format(dateTimeFormatter)
                } else {
                    targetZdt.format(fullDateTimeFormatter)
                }
                "Until $formatted"
            }
        }
    }

    fun formatResumeBadge(
        endsAtMillis: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ): String {
        val endZdt = Instant.ofEpochMilli(endsAtMillis).atZone(now.zone)
        val remainingMs = (endsAtMillis - now.toInstant().toEpochMilli()).coerceAtLeast(0L)
        val totalMinutes = (remainingMs + 59_999L) / 60_000L

        val relativePart = when {
            totalMinutes <= 1L -> "< 1m left"
            totalMinutes < 60L -> "${totalMinutes}m left"
            totalMinutes < 24 * 60L -> {
                val h = totalMinutes / 60L
                val m = totalMinutes % 60L
                if (m == 0L) "${h}h left" else "${h}h ${m}m left"
            }
            else -> {
                val d = totalMinutes / (24 * 60L)
                val h = (totalMinutes % (24 * 60L)) / 60L
                if (h == 0L) "${d}d left" else "${d}d ${h}h left"
            }
        }

        val timeStr = if (endZdt.toLocalDate() == now.toLocalDate()) {
            endZdt.format(timeFormatter12h)
        } else if (endZdt.toLocalDate() == now.toLocalDate().plusDays(1)) {
            "tomorrow ${endZdt.format(timeFormatter12h)}"
        } else {
            endZdt.format(dateTimeFormatter)
        }

        return "Resumes $timeStr ($relativePart)"
    }

    fun formatVipSummary(keywords: List<String>, maxPreview: Int = 3): String {
        if (keywords.isEmpty()) return ""
        val preview = keywords.take(maxPreview).joinToString(", ")
        val remaining = keywords.size - maxPreview
        return if (remaining > 0) {
            "VIP bypass: $preview +$remaining more"
        } else {
            "VIP bypass: $preview"
        }
    }
}
