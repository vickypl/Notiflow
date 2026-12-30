package com.notiflow.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ScheduleRuleEntity::class, SuppressionLogEntity::class],
    version = 2,
    exportSchema = false
)
abstract class NotiflowDatabase : RoomDatabase() {

    abstract fun scheduleRuleDao(): ScheduleRuleDao
    abstract fun suppressionLogDao(): SuppressionLogDao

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

        @Volatile
        private var instance: NotiflowDatabase? = null

        fun getInstance(context: Context): NotiflowDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NotiflowDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
