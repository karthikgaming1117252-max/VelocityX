package com.velocityx.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DownloadEntity::class,
        ChunkEntity::class,
        SpeedHistoryEntity::class,
        BookmarkEntity::class,
        BrowserHistoryEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class VelocityDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun analyticsDao(): AnalyticsDao
    abstract fun browserDao(): BrowserDao

    companion object {
        @Volatile
        private var instance: VelocityDatabase? = null

        fun getInstance(context: Context): VelocityDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VelocityDatabase::class.java,
                    "velocity_x.db"
                ).fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
