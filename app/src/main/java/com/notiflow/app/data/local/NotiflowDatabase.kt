package com.notiflow.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ScheduleRuleEntity::class, SuppressionLogEntity::class],
    version = 1,
    exportSchema = false
)
abstract class NotiflowDatabase : RoomDatabase() {

    abstract fun scheduleRuleDao(): ScheduleRuleDao
    abstract fun suppressionLogDao(): SuppressionLogDao

    companion object {
        private const val DB_NAME = "notiflow_production.db"

        @Volatile
        private var instance: NotiflowDatabase? = null

        fun getInstance(context: Context): NotiflowDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NotiflowDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
