package com.notiflow.app.model

import java.time.DayOfWeek

enum class RuleType {
    RECURRING_TIME,
    ONE_TIME_UNTIL
}

enum class SuppressionBehavior(val title: String, val description: String) {
    DISMISS(
        title = "Dismiss Quietly",
        description = "Silently clears notifications while muted. Fresh notifications arrive normally once the schedule ends."
    ),
    SNOOZE_UNTIL_END(
        title = "Snooze & Deliver Later",
        description = "Asks Android to hold notifications and re-deliver them automatically when the mute window ends (up to 24h)."
    )
}

/**
 * Bitmask encoding for ISO DayOfWeek (Monday = bit 0 .. Sunday = bit 6).
 */
object DayMask {
    const val MONDAY = 1 shl 0
    const val TUESDAY = 1 shl 1
    const val WEDNESDAY = 1 shl 2
    const val THURSDAY = 1 shl 3
    const val FRIDAY = 1 shl 4
    const val SATURDAY = 1 shl 5
    const val SUNDAY = 1 shl 6

    const val WEEKDAYS = MONDAY or TUESDAY or WEDNESDAY or THURSDAY or FRIDAY
    const val WEEKENDS = SATURDAY or SUNDAY
    const val EVERY_DAY = WEEKDAYS or WEEKENDS

    fun bitFor(day: DayOfWeek): Int = 1 shl (day.value - 1)

    fun contains(mask: Int, day: DayOfWeek): Boolean = (mask and bitFor(day)) != 0

    fun toggle(mask: Int, day: DayOfWeek): Int = mask xor bitFor(day)

    fun formatSummary(mask: Int): String = when (mask and EVERY_DAY) {
        0 -> "No days selected"
        EVERY_DAY -> "Every day"
        WEEKDAYS -> "Weekdays"
        WEEKENDS -> "Weekends"
        else -> {
            val labels = listOf(
                DayOfWeek.MONDAY to "Mon",
                DayOfWeek.TUESDAY to "Tue",
                DayOfWeek.WEDNESDAY to "Wed",
                DayOfWeek.THURSDAY to "Thu",
                DayOfWeek.FRIDAY to "Fri",
                DayOfWeek.SATURDAY to "Sat",
                DayOfWeek.SUNDAY to "Sun"
            )
            labels.filter { (day, _) -> contains(mask, day) }
                .joinToString(", ") { it.second }
        }
    }
}

data class ScheduleRule(
    val id: Long = 0L,
    val title: String,
    val targetPackages: Set<String>,
    val ruleType: RuleType,
    val startMinuteOfDay: Int = 22 * 60,
    val endMinuteOfDay: Int = 7 * 60,
    val daysOfWeekMask: Int = DayMask.EVERY_DAY,
    val startEpochMillis: Long = 0L,
    val endEpochMillis: Long = 0L,
    val behavior: SuppressionBehavior = SuppressionBehavior.DISMISS,
    val isEnabled: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val suppressedCount: Int = 0,
    val bypassKeywords: List<String> = emptyList()
) {
    val isOvernightRecurring: Boolean
        get() = ruleType == RuleType.RECURRING_TIME && startMinuteOfDay > endMinuteOfDay

    fun isExpiredOneTime(nowMillis: Long): Boolean =
        ruleType == RuleType.ONE_TIME_UNTIL && endEpochMillis <= nowMillis
}

data class ActiveRuleMatch(
    val rule: ScheduleRule,
    val endsAtMillis: Long,
    val remainingMillis: Long
)

data class InstalledApp(
    val packageName: String,
    val label: String,
    val isInstalled: Boolean = true
)

data class SuppressionLogItem(
    val id: Long,
    val packageName: String,
    val appLabel: String,
    val ruleId: Long,
    val ruleTitle: String,
    val actionLabel: String,
    val timestampMillis: Long
)
