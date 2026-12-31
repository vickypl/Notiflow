package com.notiflow.app.engine

import com.notiflow.app.model.ActiveSoundRuleMatch
import com.notiflow.app.model.DayMask
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SoundScheduleType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure, timezone- and DST-safe evaluation & boundary-calculation engine for Scheduled Sound Mode
 * Profiles (Silent / Vibrate / Sound).
 *
 * Zero Android framework imports so all time windows, overnight rollovers, overlap priorities, and
 * next-alarm boundary timestamps are 100% JVM unit-testable.
 */
object SoundRuleEvaluationEngine {

    private val timeFormatter12h = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
    private val fullDateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy • h:mm a", Locale.US)

    fun evaluateRuleAt(rule: SoundScheduleRule, now: ZonedDateTime): ActiveSoundRuleMatch? {
        if (!rule.isEnabled) return null
        val nowMillis = now.toInstant().toEpochMilli()

        return when (rule.scheduleType) {
            SoundScheduleType.FIXED_TIME_WINDOW -> {
                if (rule.endEpochMillis <= rule.startEpochMillis) return null
                if (nowMillis in rule.startEpochMillis until rule.endEpochMillis) {
                    val remaining = (rule.endEpochMillis - nowMillis).coerceAtLeast(1L)
                    ActiveSoundRuleMatch(
                        rule = rule,
                        endsAtMillis = rule.endEpochMillis,
                        remainingMillis = remaining
                    )
                } else {
                    null
                }
            }

            SoundScheduleType.DAILY_RECURRING -> evaluateDailyRecurringAt(rule, now, nowMillis)
        }
    }

    private fun evaluateDailyRecurringAt(
        rule: SoundScheduleRule,
        now: ZonedDateTime,
        nowMillis: Long
    ): ActiveSoundRuleMatch? {
        val mask = rule.daysOfWeekMask and DayMask.EVERY_DAY
        if (mask == 0) return null

        val today: LocalDate = now.toLocalDate()
        val zone: ZoneId = now.zone
        val currentMinute = now.hour * 60 + now.minute
        val startMin = rule.startMinuteOfDay.coerceIn(0, 1439)
        val endMin = rule.endMinuteOfDay.coerceIn(0, 1439)

        val endZoned: ZonedDateTime = when {
            // Same-day window (e.g., 09:00 -> 18:00)
            startMin < endMin -> {
                if (!DayMask.contains(mask, today.dayOfWeek)) return null
                if (currentMinute !in startMin until endMin) return null
                today.atTime(RuleEvaluationEngine.minuteToLocalTime(endMin)).atZone(zone)
            }

            // Overnight window crossing midnight (e.g., 22:00 -> 07:00)
            startMin > endMin -> {
                when {
                    currentMinute >= startMin -> {
                        if (!DayMask.contains(mask, today.dayOfWeek)) return null
                        today.plusDays(1)
                            .atTime(RuleEvaluationEngine.minuteToLocalTime(endMin))
                            .atZone(zone)
                    }
                    currentMinute < endMin -> {
                        val yesterday = today.minusDays(1)
                        if (!DayMask.contains(mask, yesterday.dayOfWeek)) return null
                        today.atTime(RuleEvaluationEngine.minuteToLocalTime(endMin)).atZone(zone)
                    }
                    else -> return null
                }
            }

            // Full 24-hour day rule (startMin == endMin)
            else -> {
                if (!DayMask.contains(mask, today.dayOfWeek)) return null
                today.plusDays(1).atStartOfDay(zone)
            }
        }

        val endsAtMillis = endZoned.toInstant().toEpochMilli()
        val remainingMillis = (endsAtMillis - nowMillis).coerceAtLeast(1_000L)
        return ActiveSoundRuleMatch(
            rule = rule,
            endsAtMillis = endsAtMillis,
            remainingMillis = remainingMillis
        )
    }

    /**
     * Evaluates all enabled sound rules and picks the winning active match, if any.
     * Conflict priority: SILENT > VIBRATE > SOUND; ties pick the latest ending window.
     */
    fun findWinningActiveMatch(
        rules: List<SoundScheduleRule>,
        soundPaused: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ActiveSoundRuleMatch? {
        if (soundPaused) return null

        return rules
            .asSequence()
            .filter { it.isEnabled }
            .mapNotNull { evaluateRuleAt(it, now) }
            .sortedWith(
                compareBy<ActiveSoundRuleMatch> { it.rule.targetMode.priorityRank }
                    .thenByDescending { it.endsAtMillis }
            )
            .firstOrNull()
    }

    /**
     * Computes the exact next epoch millisecond (> now) when any enabled sound schedule starts
     * or ends, so AlarmManager only ever needs one lightweight next-boundary wakeup.
     */
    fun computeNextTransitionEpochMillis(
        rules: List<SoundScheduleRule>,
        soundPaused: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Long? {
        if (soundPaused) return null
        val nowMillis = now.toInstant().toEpochMilli()
        var earliestNext: Long? = null

        fun consider(candidateMillis: Long) {
            if (candidateMillis > nowMillis) {
                val current = earliestNext
                if (current == null || candidateMillis < current) {
                    earliestNext = candidateMillis
                }
            }
        }

        for (rule in rules) {
            if (!rule.isEnabled) continue

            when (rule.scheduleType) {
                SoundScheduleType.FIXED_TIME_WINDOW -> {
                    if (rule.endEpochMillis > rule.startEpochMillis) {
                        consider(rule.startEpochMillis)
                        consider(rule.endEpochMillis)
                    }
                }

                SoundScheduleType.DAILY_RECURRING -> {
                    val mask = rule.daysOfWeekMask and DayMask.EVERY_DAY
                    if (mask == 0) continue

                    val activeNow = evaluateRuleAt(rule, now)
                    if (activeNow != null) {
                        consider(activeNow.endsAtMillis)
                    }

                    val startMin = rule.startMinuteOfDay.coerceIn(0, 1439)
                    val endMin = rule.endMinuteOfDay.coerceIn(0, 1439)
                    val startTime = if (startMin == endMin) {
                        LocalTime.MIDNIGHT
                    } else {
                        RuleEvaluationEngine.minuteToLocalTime(startMin)
                    }

                    val baseDate = now.toLocalDate()
                    for (dayOffset in 0L..8L) {
                        val date = baseDate.plusDays(dayOffset)
                        if (!DayMask.contains(mask, date.dayOfWeek)) continue
                        val startMillis = date.atTime(startTime)
                            .atZone(now.zone)
                            .toInstant()
                            .toEpochMilli()
                        if (startMillis > nowMillis) {
                            consider(startMillis)
                            break
                        }
                    }
                }
            }
        }

        return earliestNext
    }

    fun formatScheduleSummary(
        rule: SoundScheduleRule,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        return when (rule.scheduleType) {
            SoundScheduleType.DAILY_RECURRING -> {
                val daysText = DayMask.formatSummary(rule.daysOfWeekMask)
                if (rule.startMinuteOfDay == rule.endMinuteOfDay) {
                    "All day • $daysText"
                } else {
                    val startStr = RuleEvaluationEngine.formatMinuteOfDay(rule.startMinuteOfDay)
                    val endStr = RuleEvaluationEngine.formatMinuteOfDay(rule.endMinuteOfDay)
                    val overnightSuffix = if (rule.isOvernightRecurring) " (next day)" else ""
                    "$startStr – $endStr$overnightSuffix • $daysText"
                }
            }

            SoundScheduleType.FIXED_TIME_WINDOW -> {
                val nowYear = ZonedDateTime.now(zoneId).year
                val startZdt = Instant.ofEpochMilli(rule.startEpochMillis).atZone(zoneId)
                val endZdt = Instant.ofEpochMilli(rule.endEpochMillis).atZone(zoneId)
                val fmtStart = if (startZdt.year == nowYear) dateTimeFormatter else fullDateTimeFormatter
                val fmtEnd = if (endZdt.year == nowYear) dateTimeFormatter else fullDateTimeFormatter
                "${startZdt.format(fmtStart)} → ${endZdt.format(fmtEnd)}"
            }
        }
    }

    fun formatNextTransitionLabel(
        nextEpochMillis: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ): String {
        val targetZdt = Instant.ofEpochMilli(nextEpochMillis).atZone(now.zone)
        val whenStr = when (targetZdt.toLocalDate()) {
            now.toLocalDate() -> "today at ${targetZdt.format(timeFormatter12h)}"
            now.toLocalDate().plusDays(1) -> "tomorrow at ${targetZdt.format(timeFormatter12h)}"
            else -> targetZdt.format(dateTimeFormatter)
        }
        return "Next switch $whenStr"
    }
}
