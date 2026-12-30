package com.notiflow.app.model

enum class SoundScheduleType {
    DAILY_RECURRING,
    FIXED_TIME_WINDOW
}

/**
 * Target device ringer/sound mode.
 * Lower [priorityRank] wins when multiple active sound schedules overlap (SILENT > VIBRATE > SOUND).
 */
enum class SoundMode(
    val title: String,
    val subtitle: String,
    val priorityRank: Int
) {
    SILENT(
        title = "Silent",
        subtitle = "Mutes ringtone and notification sounds completely",
        priorityRank = 0
    ),
    VIBRATE(
        title = "Vibrate",
        subtitle = "Silences ringtone audio and vibrates only",
        priorityRank = 1
    ),
    SOUND(
        title = "Sound",
        subtitle = "Normal ringtone and notification audio enabled",
        priorityRank = 2
    );

    companion object {
        val DEFAULT_OUTSIDE_MODES: List<SoundMode> = listOf(SOUND, VIBRATE)
    }
}

data class SoundScheduleRule(
    val id: Long = 0L,
    val title: String,
    val scheduleType: SoundScheduleType,
    val targetMode: SoundMode = SoundMode.SILENT,
    val startMinuteOfDay: Int = 22 * 60,
    val endMinuteOfDay: Int = 7 * 60,
    val daysOfWeekMask: Int = DayMask.EVERY_DAY,
    val startEpochMillis: Long = 0L,
    val endEpochMillis: Long = 0L,
    val isEnabled: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val isOvernightRecurring: Boolean
        get() = scheduleType == SoundScheduleType.DAILY_RECURRING &&
            startMinuteOfDay > endMinuteOfDay

    fun isExpiredFixedWindow(nowMillis: Long): Boolean =
        scheduleType == SoundScheduleType.FIXED_TIME_WINDOW && endEpochMillis <= nowMillis

    fun isUpcomingFixedWindow(nowMillis: Long): Boolean =
        scheduleType == SoundScheduleType.FIXED_TIME_WINDOW && startEpochMillis > nowMillis
}

data class ActiveSoundRuleMatch(
    val rule: SoundScheduleRule,
    val endsAtMillis: Long,
    val remainingMillis: Long
)
