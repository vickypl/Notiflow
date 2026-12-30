package com.notiflow.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.notiflow.app.engine.VipBypassMatcher
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SoundMode
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SoundScheduleType
import com.notiflow.app.model.SuppressionBehavior
import com.notiflow.app.model.SuppressionLogItem

@Entity(tableName = "schedule_rules")
data class ScheduleRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val targetPackagesPipe: String,
    val ruleTypeName: String,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val daysOfWeekMask: Int,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val behaviorName: String,
    val isEnabled: Boolean,
    val createdAtMillis: Long,
    val suppressedCount: Int = 0,
    @ColumnInfo(name = "bypassKeywordsRaw", defaultValue = "")
    val bypassKeywordsRaw: String = ""
) {
    fun toDomain(): ScheduleRule {
        val packages = targetPackagesPipe
            .split('|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val parsedType = runCatching { RuleType.valueOf(ruleTypeName) }
            .getOrDefault(RuleType.RECURRING_TIME)

        val parsedBehavior = runCatching { SuppressionBehavior.valueOf(behaviorName) }
            .getOrDefault(SuppressionBehavior.DISMISS)

        return ScheduleRule(
            id = id,
            title = title,
            targetPackages = packages,
            ruleType = parsedType,
            startMinuteOfDay = startMinuteOfDay.coerceIn(0, 1439),
            endMinuteOfDay = endMinuteOfDay.coerceIn(0, 1439),
            daysOfWeekMask = daysOfWeekMask,
            startEpochMillis = startEpochMillis,
            endEpochMillis = endEpochMillis,
            behavior = parsedBehavior,
            isEnabled = isEnabled,
            createdAtMillis = createdAtMillis,
            suppressedCount = suppressedCount,
            bypassKeywords = VipBypassMatcher.deserializeFromStorage(bypassKeywordsRaw)
        )
    }

    companion object {
        fun fromDomain(rule: ScheduleRule): ScheduleRuleEntity = ScheduleRuleEntity(
            id = rule.id,
            title = rule.title.trim().ifEmpty { "Notification Schedule" },
            targetPackagesPipe = rule.targetPackages
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .sorted()
                .joinToString("|"),
            ruleTypeName = rule.ruleType.name,
            startMinuteOfDay = rule.startMinuteOfDay.coerceIn(0, 1439),
            endMinuteOfDay = rule.endMinuteOfDay.coerceIn(0, 1439),
            daysOfWeekMask = rule.daysOfWeekMask,
            startEpochMillis = rule.startEpochMillis,
            endEpochMillis = rule.endEpochMillis,
            behaviorName = rule.behavior.name,
            isEnabled = rule.isEnabled,
            createdAtMillis = rule.createdAtMillis,
            suppressedCount = rule.suppressedCount,
            bypassKeywordsRaw = VipBypassMatcher.serializeForStorage(rule.bypassKeywords)
        )
    }
}

@Entity(
    tableName = "suppression_logs",
    indices = [Index(value = ["timestampMillis"])]
)
data class SuppressionLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val packageName: String,
    val appLabel: String,
    val ruleId: Long,
    val ruleTitle: String,
    val actionLabel: String,
    val timestampMillis: Long
) {
    fun toDomain(): SuppressionLogItem = SuppressionLogItem(
        id = id,
        packageName = packageName,
        appLabel = appLabel,
        ruleId = ruleId,
        ruleTitle = ruleTitle,
        actionLabel = actionLabel,
        timestampMillis = timestampMillis
    )
}

@Entity(tableName = "sound_schedule_rules")
data class SoundScheduleRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val scheduleTypeName: String,
    val targetModeName: String,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val daysOfWeekMask: Int,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val isEnabled: Boolean,
    val createdAtMillis: Long
) {
    fun toDomain(): SoundScheduleRule {
        val parsedType = runCatching { SoundScheduleType.valueOf(scheduleTypeName) }
            .getOrDefault(SoundScheduleType.DAILY_RECURRING)
        val parsedMode = runCatching { SoundMode.valueOf(targetModeName) }
            .getOrDefault(SoundMode.SILENT)

        return SoundScheduleRule(
            id = id,
            title = title,
            scheduleType = parsedType,
            targetMode = parsedMode,
            startMinuteOfDay = startMinuteOfDay.coerceIn(0, 1439),
            endMinuteOfDay = endMinuteOfDay.coerceIn(0, 1439),
            daysOfWeekMask = daysOfWeekMask,
            startEpochMillis = startEpochMillis,
            endEpochMillis = endEpochMillis,
            isEnabled = isEnabled,
            createdAtMillis = createdAtMillis
        )
    }

    companion object {
        fun fromDomain(rule: SoundScheduleRule): SoundScheduleRuleEntity =
            SoundScheduleRuleEntity(
                id = rule.id,
                title = rule.title.trim().ifEmpty { "${rule.targetMode.title} Schedule" },
                scheduleTypeName = rule.scheduleType.name,
                targetModeName = rule.targetMode.name,
                startMinuteOfDay = rule.startMinuteOfDay.coerceIn(0, 1439),
                endMinuteOfDay = rule.endMinuteOfDay.coerceIn(0, 1439),
                daysOfWeekMask = rule.daysOfWeekMask,
                startEpochMillis = rule.startEpochMillis,
                endEpochMillis = rule.endEpochMillis,
                isEnabled = rule.isEnabled,
                createdAtMillis = rule.createdAtMillis
            )
    }
}
