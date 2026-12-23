package com.notiflow.app.engine

import com.notiflow.app.model.DayMask
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SuppressionBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RuleEvaluationEngineTest {

    private val istZone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun zdt(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): ZonedDateTime = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, istZone)

    @Test
    fun `scenario 1 - Twitter overnight daily 8 PM to 8 AM works across midnight and resumes at 8 AM`() {
        val twitterNightRule = ScheduleRule(
            id = 1L,
            title = "X Night Mode",
            targetPackages = setOf("com.twitter.android"),
            ruleType = RuleType.RECURRING_TIME,
            startMinuteOfDay = 20 * 60, // 8:00 PM
            endMinuteOfDay = 8 * 60,    // 8:00 AM
            daysOfWeekMask = DayMask.EVERY_DAY
        )

        // Exact start 8:00 PM -> ACTIVE
        assertNotNull(RuleEvaluationEngine.evaluateRuleAt(twitterNightRule, zdt(2026, 12, 23, 20, 0)))

        // Late evening 11:15 PM -> ACTIVE
        val eveningMatch = RuleEvaluationEngine.evaluateRuleAt(twitterNightRule, zdt(2026, 12, 23, 23, 15))
        assertNotNull(eveningMatch)

        // Post-midnight 2:45 AM -> ACTIVE
        val earlyMorningMatch = RuleEvaluationEngine.evaluateRuleAt(twitterNightRule, zdt(2026, 12, 24, 2, 45))
        assertNotNull(earlyMorningMatch)

        // Exact end 8:00 AM -> AUTOMATIC RESUME (INACTIVE)
        assertNull(RuleEvaluationEngine.evaluateRuleAt(twitterNightRule, zdt(2026, 12, 24, 8, 0)))

        // Afternoon 2:00 PM -> INACTIVE
        assertNull(RuleEvaluationEngine.evaluateRuleAt(twitterNightRule, zdt(2026, 12, 24, 14, 0)))
    }

    @Test
    fun `scenario 2 - Instagram weekday working hours 9 AM to 6 PM skips weekends`() {
        val workHoursRule = ScheduleRule(
            id = 2L,
            title = "Instagram Work Focus",
            targetPackages = setOf("com.instagram.android"),
            ruleType = RuleType.RECURRING_TIME,
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 18 * 60,
            daysOfWeekMask = DayMask.WEEKDAYS
        )

        // Wednesday 2026-12-23 at 10:30 AM -> ACTIVE
        assertNotNull(RuleEvaluationEngine.evaluateRuleAt(workHoursRule, zdt(2026, 12, 23, 10, 30)))

        // Wednesday 2026-12-23 at 6:00 PM -> RESUMED (INACTIVE)
        assertNull(RuleEvaluationEngine.evaluateRuleAt(workHoursRule, zdt(2026, 12, 23, 18, 0)))

        // Saturday 2026-12-26 at 11:00 AM -> INACTIVE
        assertNull(RuleEvaluationEngine.evaluateRuleAt(workHoursRule, zdt(2026, 12, 26, 11, 0)))
    }

    @Test
    fun `weekday overnight rule covers Saturday morning tail of Friday night but not Monday morning tail of Sunday`() {
        val weekdayOvernight = ScheduleRule(
            id = 3L,
            title = "Weeknight Sleep",
            targetPackages = setOf("com.snapchat.android"),
            ruleType = RuleType.RECURRING_TIME,
            startMinuteOfDay = 21 * 60, // 9:00 PM
            endMinuteOfDay = 7 * 60,    // 7:00 AM
            daysOfWeekMask = DayMask.WEEKDAYS
        )

        // Friday 2026-12-25 10:30 PM -> ACTIVE (Friday is in WEEKDAYS)
        assertNotNull(RuleEvaluationEngine.evaluateRuleAt(weekdayOvernight, zdt(2026, 12, 25, 22, 30)))

        // Saturday 2026-12-26 6:15 AM -> ACTIVE (tail of Friday 9 PM shift!)
        assertNotNull(RuleEvaluationEngine.evaluateRuleAt(weekdayOvernight, zdt(2026, 12, 26, 6, 15)))

        // Saturday 2026-12-26 10:30 PM -> INACTIVE (Saturday night excluded)
        assertNull(RuleEvaluationEngine.evaluateRuleAt(weekdayOvernight, zdt(2026, 12, 26, 22, 30)))

        // Monday 2026-12-28 6:15 AM -> INACTIVE (tail of Sunday night, which was excluded!)
        assertNull(RuleEvaluationEngine.evaluateRuleAt(weekdayOvernight, zdt(2026, 12, 28, 6, 15)))

        // Monday 2026-12-28 9:30 PM -> ACTIVE (Monday night starts!)
        assertNotNull(RuleEvaluationEngine.evaluateRuleAt(weekdayOvernight, zdt(2026, 12, 28, 21, 30)))
    }

    @Test
    fun `scenario 3 - temporary and date-time mute expires automatically`() {
        val start = zdt(2026, 12, 23, 16, 0)
        val end = zdt(2026, 12, 25, 10, 0)
        val holidayMute = ScheduleRule(
            id = 4L,
            title = "Shopping Mute Until Dec 25",
            targetPackages = setOf("com.amazon.mShop.android.shopping"),
            ruleType = RuleType.ONE_TIME_UNTIL,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = end.toInstant().toEpochMilli()
        )

        val midPoint = zdt(2026, 12, 24, 12, 0)
        val active = RuleEvaluationEngine.evaluateRuleAt(holidayMute, midPoint)
        assertNotNull(active)
        assertTrue((active?.remainingMillis ?: 0L) > 20L * 60L * 60_000L)

        // Exact expiration Dec 25 at 10:00 AM -> AUTOMATIC RESUME
        assertNull(RuleEvaluationEngine.evaluateRuleAt(holidayMute, end))
    }

    @Test
    fun `overlapping active rules pick most restrictive behavior and latest ending window`() {
        val now = zdt(2026, 12, 23, 21, 0)
        val shortSnooze = ScheduleRule(
            id = 10L,
            title = "1h Snooze",
            targetPackages = setOf("com.instagram.android"),
            ruleType = RuleType.ONE_TIME_UNTIL,
            startEpochMillis = now.minusMinutes(10).toInstant().toEpochMilli(),
            endEpochMillis = now.plusHours(1).toInstant().toEpochMilli(),
            behavior = SuppressionBehavior.SNOOZE_UNTIL_END
        )
        val overnightDismiss = ScheduleRule(
            id = 11L,
            title = "Overnight Dismiss",
            targetPackages = setOf("com.instagram.android"),
            ruleType = RuleType.RECURRING_TIME,
            startMinuteOfDay = 20 * 60,
            endMinuteOfDay = 8 * 60,
            daysOfWeekMask = DayMask.EVERY_DAY,
            behavior = SuppressionBehavior.DISMISS
        )

        val winner = RuleEvaluationEngine.findWinningMatchForPackage(
            packageName = "com.instagram.android",
            rules = listOf(shortSnooze, overnightDismiss),
            globalPaused = false,
            now = now
        )
        assertNotNull(winner)
        assertEquals(11L, winner?.rule?.id)

        // Master global pause suspends matching without deleting rules
        val pausedResult = RuleEvaluationEngine.findWinningMatchForPackage(
            packageName = "com.instagram.android",
            rules = listOf(shortSnooze, overnightDismiss),
            globalPaused = true,
            now = now
        )
        assertNull(pausedResult)
    }
}
