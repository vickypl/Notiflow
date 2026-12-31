package com.notiflow.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ScheduleRuleEntity::class,
        SuppressionLogEntity::class,
        SoundScheduleRuleEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class NotiflowDatabase : RoomDatabase() {

    abstract fun scheduleRuleDao(): ScheduleRuleDao
    abstract fun suppressionLogDao(): SuppressionLogDao
    abstract fun soundScheduleRuleDao(): SoundScheduleRuleDao

    companion object {
        private const val DB_NAME = "notiflow_production.db"

        /**
         * Non-destructive upgrade from v1.0.x -> v1.1.0 adding VIP bypass keywords column
         * while preserving all existing user schedules and activity logs.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `schedule_rules` ADD COLUMN `bypassKeywordsRaw` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * Non-destructive upgrade from v1.1.0 -> v1.2.0 adding Scheduled Sound Mode Profiles table
         * while keeping all existing notification schedules and logs untouched.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sound_schedule_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `scheduleTypeName` TEXT NOT NULL,
                        `targetModeName` TEXT NOT NULL,
                        `startMinuteOfDay` INTEGER NOT NULL,
                        `endMinuteOfDay` INTEGER NOT NULL,
                        `daysOfWeekMask` INTEGER NOT NULL,
                        `startEpochMillis` INTEGER NOT NULL,
                        `endEpochMillis` INTEGER NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Non-destructive upgrade from v1.2.0 -> v1.2.1 adding per-schedule [outsideModeName]
         * column and guaranteeing in-window != outside-window mode for any pre-existing rows.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `sound_schedule_rules` ADD COLUMN `outsideModeName` TEXT NOT NULL DEFAULT 'SOUND'"
                )
                db.execSQL(
                    "UPDATE `sound_schedule_rules` SET `outsideModeName` = 'VIBRATE' " +
                        "WHERE `targetModeName` = 'SOUND' AND `outsideModeName` = 'SOUND'"
                )
                db.execSQL(
                    "UPDATE `sound_schedule_rules` SET `outsideModeName` = 'SOUND' " +
                        "WHERE `targetModeName` != 'SOUND' AND `outsideModeName` = `targetModeName`"
                )
            }
        }

        @Volatile
        private var instance: NotiflowDatabase? = null

        fun getInstance(context: Context): NotiflowDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NotiflowDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
