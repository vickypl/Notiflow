package com.notiflow.app.model

enum class SoundScheduleType {
    DAILY_RECURRING,
    FIXED_TIME_WINDOW
}

/**
 * Device ringer/sound mode for both In-Window and Outside-Window states.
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
        /**
         * Returns the two valid outside-window modes for a given [inWindowMode], ensuring the
         * user can pick any combination (Silent↔Sound, Silent↔Vibrate, Sound↔Vibrate) while
         * preventing identical in-window and outside-window modes.
         */
        fun allowedOutsideModesFor(inWindowMode: SoundMode): List<SoundMode> =
            entries.filter { it != inWindowMode }

        /**
         * Picks a sensible default outside-window mode guaranteed to differ from [inWindowMode].
         */
        fun defaultDistinctOutsideModeFor(inWindowMode: SoundMode): SoundMode =
            when (inWindowMode) {
                SILENT -> SOUND
                VIBRATE -> SOUND
                SOUND -> VIBRATE
            }

        /**
         * Ensures [candidateOutside] never equals [inWindowMode].
         */
        fun ensureDistinctOutsideMode(
            inWindowMode: SoundMode,
            candidateOutside: SoundMode
        ): SoundMode {
            return if (candidateOutside == inWindowMode) {
                defaultDistinctOutsideModeFor(inWindowMode)
            } else {
                candidateOutside
            }
        }
    }
}

data class SoundScheduleRule(
    val id: Long = 0L,
    val title: String,
    val scheduleType: SoundScheduleType,
    val targetMode: SoundMode = SoundMode.SILENT,
    val outsideMode: SoundMode = SoundMode.defaultDistinctOutsideModeFor(targetMode),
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

    /**
     * Guarantees [targetMode] and [outsideMode] are never identical.
     */
    fun sanitized(): SoundScheduleRule {
        val validOutside = SoundMode.ensureDistinctOutsideMode(targetMode, outsideMode)
        return if (validOutside == outsideMode) this else copy(outsideMode = validOutside)
    }
}

data class ActiveSoundRuleMatch(
    val rule: SoundScheduleRule,
    val endsAtMillis: Long,
    val remainingMillis: Long
)
