package com.notiflow.app.engine

import com.notiflow.app.data.local.SoundScheduleRuleEntity
import com.notiflow.app.model.DayMask
import com.notiflow.app.model.SoundMode
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SoundScheduleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SoundRuleEvaluationEngineTest {

    private val istZone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun zdt(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): ZonedDateTime = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, istZone)

    @Test
    fun `daily recurring overnight silent schedule transitions across midnight and computes exact next alarms`() {
        val sleepSilent = SoundScheduleRule(
            id = 1L,
            title = "Sleep Silent",
            scheduleType = SoundScheduleType.DAILY_RECURRING,
            targetMode = SoundMode.SILENT,
            startMinuteOfDay = 22 * 60, // 10:00 PM
            endMinuteOfDay = 7 * 60,    // 7:00 AM
            daysOfWeekMask = DayMask.EVERY_DAY
        )

        // 9:30 PM -> Not active yet; next transition is tonight 10:00 PM
        val beforeStart = zdt(2026, 12, 30, 21, 30)
        assertNull(SoundRuleEvaluationEngine.evaluateRuleAt(sleepSilent, beforeStart))
        assertEquals(
            zdt(2026, 12, 30, 22, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(sleepSilent), false, beforeStart)
        )

        // 10:00 PM -> Active SILENT; next transition is tomorrow 7:00 AM
        val exactStart = zdt(2026, 12, 30, 22, 0)
        val activeEvening = SoundRuleEvaluationEngine.evaluateRuleAt(sleepSilent, exactStart)
        assertNotNull(activeEvening)
        assertEquals(SoundMode.SILENT, activeEvening?.rule?.targetMode)
        assertEquals(
            zdt(2026, 12, 31, 7, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(sleepSilent), false, exactStart)
        )

        // 2:15 AM next morning -> Still active SILENT; next transition still 7:00 AM
        val postMidnight = zdt(2026, 12, 31, 2, 15)
        assertNotNull(SoundRuleEvaluationEngine.evaluateRuleAt(sleepSilent, postMidnight))
        assertEquals(
            zdt(2026, 12, 31, 7, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(sleepSilent), false, postMidnight)
        )

        // 7:00 AM -> Reverts outside window (null); next transition is tonight 10:00 PM
        val exactEnd = zdt(2026, 12, 31, 7, 0)
        assertNull(SoundRuleEvaluationEngine.evaluateRuleAt(sleepSilent, exactEnd))
        assertEquals(
            zdt(2026, 12, 31, 22, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(sleepSilent), false, exactEnd)
        )
    }

    @Test
    fun `fixed time window handles upcoming start, active window, and expiration accurately`() {
        val start = zdt(2026, 12, 31, 14, 0) // 2:00 PM
        val end = zdt(2026, 12, 31, 16, 0)   // 4:00 PM
        val examVibrate = SoundScheduleRule(
            id = 2L,
            title = "Exam Window",
            scheduleType = SoundScheduleType.FIXED_TIME_WINDOW,
            targetMode = SoundMode.VIBRATE,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = end.toInstant().toEpochMilli()
        )

        // 12:00 PM -> Upcoming
        val noon = zdt(2026, 12, 31, 12, 0)
        assertTrue(examVibrate.isUpcomingFixedWindow(noon.toInstant().toEpochMilli()))
        assertNull(SoundRuleEvaluationEngine.evaluateRuleAt(examVibrate, noon))
        assertEquals(
            start.toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(examVibrate), false, noon)
        )

        // 3:00 PM -> Active VIBRATE
        val midExam = zdt(2026, 12, 31, 15, 0)
        val match = SoundRuleEvaluationEngine.findWinningActiveMatch(listOf(examVibrate), false, midExam)
        assertNotNull(match)
        assertEquals(SoundMode.VIBRATE, match?.rule?.targetMode)
        assertEquals(
            end.toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(examVibrate), false, midExam)
        )

        // 4:00 PM -> Expired; no more transitions
        assertTrue(examVibrate.isExpiredFixedWindow(end.toInstant().toEpochMilli()))
        assertNull(SoundRuleEvaluationEngine.evaluateRuleAt(examVibrate, end))
        assertNull(SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(examVibrate), false, end))
    }

    @Test
    fun `weekday overnight schedule skips weekend nights and jumps next alarm to Monday`() {
        val workweekNight = SoundScheduleRule(
            id = 3L,
            title = "Weeknight Silent",
            scheduleType = SoundScheduleType.DAILY_RECURRING,
            targetMode = SoundMode.SILENT,
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 7 * 60,
            daysOfWeekMask = DayMask.WEEKDAYS
        )

        // Saturday 2026-12-26 6:30 AM -> Active (Friday night's morning leg)
        assertNotNull(SoundRuleEvaluationEngine.evaluateRuleAt(workweekNight, zdt(2026, 12, 26, 6, 30)))

        // Saturday 2026-12-26 10:00 AM -> Inactive; next start is Monday 2026-12-28 10:00 PM!
        val satMorning = zdt(2026, 12, 26, 10, 0)
        assertNull(SoundRuleEvaluationEngine.evaluateRuleAt(workweekNight, satMorning))
        assertEquals(
            zdt(2026, 12, 28, 22, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(listOf(workweekNight), false, satMorning)
        )
    }

    @Test
    fun `overlapping sound profiles prioritize SILENT over VIBRATE over SOUND and step through boundaries`() {
        val eveningVibrate = SoundScheduleRule(
            id = 10L,
            title = "Evening Vibrate",
            scheduleType = SoundScheduleType.DAILY_RECURRING,
            targetMode = SoundMode.VIBRATE,
            startMinuteOfDay = 20 * 60, // 8:00 PM
            endMinuteOfDay = 8 * 60,    // 8:00 AM
            daysOfWeekMask = DayMask.EVERY_DAY
        )
        val deepSleepSilent = SoundScheduleRule(
            id = 11L,
            title = "Deep Sleep Silent",
            scheduleType = SoundScheduleType.DAILY_RECURRING,
            targetMode = SoundMode.SILENT,
            startMinuteOfDay = 23 * 60, // 11:00 PM
            endMinuteOfDay = 6 * 60,    // 6:00 AM
            daysOfWeekMask = DayMask.EVERY_DAY
        )
        val rules = listOf(eveningVibrate, deepSleepSilent)

        // 9:00 PM -> Vibrate active; next transition is 11:00 PM when Deep Sleep Silent kicks in
        val ninePm = zdt(2026, 12, 30, 21, 0)
        assertEquals(
            SoundMode.VIBRATE,
            SoundRuleEvaluationEngine.findWinningActiveMatch(rules, false, ninePm)?.rule?.targetMode
        )
        assertEquals(
            zdt(2026, 12, 30, 23, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(rules, false, ninePm)
        )

        // 11:30 PM -> Silent overrides Vibrate; next transition is 6:00 AM
        val elevenThirtyPm = zdt(2026, 12, 30, 23, 30)
        assertEquals(
            SoundMode.SILENT,
            SoundRuleEvaluationEngine.findWinningActiveMatch(rules, false, elevenThirtyPm)?.rule?.targetMode
        )
        assertEquals(
            zdt(2026, 12, 31, 6, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(rules, false, elevenThirtyPm)
        )

        // 6:30 AM -> Drops back to Vibrate until 8:00 AM
        val sixThirtyAm = zdt(2026, 12, 31, 6, 30)
        assertEquals(
            SoundMode.VIBRATE,
            SoundRuleEvaluationEngine.findWinningActiveMatch(rules, false, sixThirtyAm)?.rule?.targetMode
        )
        assertEquals(
            zdt(2026, 12, 31, 8, 0).toInstant().toEpochMilli(),
            SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(rules, false, sixThirtyAm)
        )

        // Pausing sound schedules suspends both active match and upcoming alarm
        assertNull(SoundRuleEvaluationEngine.findWinningActiveMatch(rules, true, elevenThirtyPm))
        assertNull(SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(rules, true, elevenThirtyPm))
    }

    @Test
    fun `SoundScheduleRuleEntity round-trips all 6 distinct In-Window and Outside-Window combinations`() {
        val allSixValidPairs = listOf(
            SoundMode.SILENT to SoundMode.SOUND,
            SoundMode.SILENT to SoundMode.VIBRATE,
            SoundMode.VIBRATE to SoundMode.SOUND,
            SoundMode.VIBRATE to SoundMode.SILENT,
            SoundMode.SOUND to SoundMode.VIBRATE,
            SoundMode.SOUND to SoundMode.SILENT
        )

        allSixValidPairs.forEachIndexed { idx, (inMode, outMode) ->
            assertTrue(SoundMode.allowedOutsideModesFor(inMode).contains(outMode))
            assertFalse(SoundMode.allowedOutsideModesFor(inMode).contains(inMode))

            val original = SoundScheduleRule(
                id = 100L + idx,
                title = "Combo ${inMode.title} to ${outMode.title}",
                scheduleType = SoundScheduleType.DAILY_RECURRING,
                targetMode = inMode,
                outsideMode = outMode,
                startMinuteOfDay = 4 * 60,
                endMinuteOfDay = 22 * 60 + 30,
                daysOfWeekMask = DayMask.EVERY_DAY,
                isEnabled = true,
                createdAtMillis = 123456789L
            )
            val restored = SoundScheduleRuleEntity.fromDomain(original).toDomain()
            assertEquals(inMode, restored.targetMode)
            assertEquals(outMode, restored.outsideMode)
            assertNotEquals(restored.targetMode, restored.outsideMode)
        }
    }

    @Test
    fun `sanitized rule and entity prevent identical in-window and outside-window modes`() {
        SoundMode.entries.forEach { mode ->
            val invalidSameMode = SoundScheduleRule(
                id = 200L,
                title = "Invalid Same Mode",
                scheduleType = SoundScheduleType.DAILY_RECURRING,
                targetMode = mode,
                outsideMode = mode
            )

            val sanitized = invalidSameMode.sanitized()
            assertEquals(mode, sanitized.targetMode)
            assertNotEquals(sanitized.targetMode, sanitized.outsideMode)

            // Also verify legacy/corrupt entity deserialization auto-sanitizes
            val corruptEntity = SoundScheduleRuleEntity.fromDomain(sanitized)
                .copy(targetModeName = mode.name, outsideModeName = mode.name)
            val fromEntity = corruptEntity.toDomain()
            assertEquals(mode, fromEntity.targetMode)
            assertNotEquals(fromEntity.targetMode, fromEntity.outsideMode)
        }
    }
}
