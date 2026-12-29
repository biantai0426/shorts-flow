package com.shortsflow.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FavoriteShortEntity::class,
        WatchHistoryEntity::class,
        SubscribedChannelEntity::class,
        SearchHistoryEntity::class,
        VaultRecordingEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class ShortsDatabase : RoomDatabase() {
    abstract fun favoriteShortDao(): FavoriteShortDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun subscribedChannelDao(): SubscribedChannelDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun vaultRecordingDao(): VaultRecordingDao

    companion object {
        @Volatile
        private var INSTANCE: ShortsDatabase? = null

        fun getInstance(context: Context): ShortsDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ShortsDatabase::class.java,
                    "shorts_flow.db"
                )
                    .fallbackToDestructiveMigration()
                    .build().also { INSTANCE = it }
            }
        }
    }
}
