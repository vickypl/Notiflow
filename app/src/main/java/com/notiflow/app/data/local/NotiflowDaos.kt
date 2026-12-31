package com.notiflow.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduleRuleDao {

    @Query("SELECT * FROM schedule_rules ORDER BY isEnabled DESC, createdAtMillis DESC")
    fun observeAllRules(): Flow<List<ScheduleRuleEntity>>

    @Query("SELECT * FROM schedule_rules")
    suspend fun getAllRulesOnce(): List<ScheduleRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(entity: ScheduleRuleEntity): Long

    @Query("UPDATE schedule_rules SET isEnabled = :enabled WHERE id = :ruleId")
    suspend fun setRuleEnabled(ruleId: Long, enabled: Boolean)

    @Query("UPDATE schedule_rules SET suppressedCount = suppressedCount + 1 WHERE id = :ruleId")
    suspend fun incrementSuppressedCount(ruleId: Long)

    @Query(
        "UPDATE schedule_rules SET isEnabled = 0 " +
            "WHERE ruleTypeName = 'ONE_TIME_UNTIL' AND endEpochMillis <= :nowMillis AND isEnabled = 1"
    )
    suspend fun disableExpiredOneTimeRules(nowMillis: Long)

    @Query("DELETE FROM schedule_rules WHERE id = :ruleId")
    suspend fun deleteRuleById(ruleId: Long)

    @Query("DELETE FROM schedule_rules WHERE ruleTypeName = 'ONE_TIME_UNTIL' AND targetPackagesPipe = :singlePackage")
    suspend fun deleteTemporaryRulesForSinglePackage(singlePackage: String)
}

@Dao
interface SuppressionLogDao {

    @Query("SELECT * FROM suppression_logs ORDER BY timestampMillis DESC LIMIT 100")
    fun observeRecentLogs(): Flow<List<SuppressionLogEntity>>

    @Query("SELECT COUNT(*) FROM suppression_logs WHERE timestampMillis >= :sinceMillis")
    fun observeCountSince(sinceMillis: Long): Flow<Int>

    @Insert
    suspend fun insertLog(entity: SuppressionLogEntity)

    @Query(
        "DELETE FROM suppression_logs WHERE id NOT IN " +
            "(SELECT id FROM suppression_logs ORDER BY timestampMillis DESC LIMIT 250)"
    )
    suspend fun trimOldLogs()

    @Query("DELETE FROM suppression_logs")
    suspend fun clearAllLogs()
}

@Dao
interface SoundScheduleRuleDao {

    @Query("SELECT * FROM sound_schedule_rules ORDER BY isEnabled DESC, createdAtMillis DESC")
    fun observeAllSoundRules(): Flow<List<SoundScheduleRuleEntity>>

    @Query("SELECT * FROM sound_schedule_rules")
    suspend fun getAllSoundRulesOnce(): List<SoundScheduleRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSoundRule(entity: SoundScheduleRuleEntity): Long

    @Query("UPDATE sound_schedule_rules SET isEnabled = :enabled WHERE id = :ruleId")
    suspend fun setSoundRuleEnabled(ruleId: Long, enabled: Boolean)

    @Query(
        "UPDATE sound_schedule_rules SET isEnabled = 0 " +
            "WHERE scheduleTypeName = 'FIXED_TIME_WINDOW' AND endEpochMillis <= :nowMillis AND isEnabled = 1"
    )
    suspend fun disableExpiredFixedWindows(nowMillis: Long)

    @Query("DELETE FROM sound_schedule_rules WHERE id = :ruleId")
    suspend fun deleteSoundRuleById(ruleId: Long)
}
