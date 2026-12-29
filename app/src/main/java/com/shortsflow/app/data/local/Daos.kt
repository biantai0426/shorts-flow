package com.shortsflow.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteShortDao {
    @Query("SELECT * FROM favorite_shorts ORDER BY savedAt DESC")
    fun observeAll(): Flow<List<FavoriteShortEntity>>

    @Query("SELECT videoId FROM favorite_shorts")
    fun observeAllIds(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_shorts WHERE videoId = :videoId)")
    suspend fun isFavorite(videoId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FavoriteShortEntity)

    @Query("DELETE FROM favorite_shorts WHERE videoId = :videoId")
    suspend fun deleteById(videoId: String)

    @Query("DELETE FROM favorite_shorts")
    suspend fun clearAll()
}

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY watchedAt DESC LIMIT 200")
    fun observeAll(): Flow<List<WatchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchHistoryEntity)

    @Query("DELETE FROM watch_history WHERE videoId = :videoId")
    suspend fun deleteById(videoId: String)

    @Query("DELETE FROM watch_history")
    suspend fun clearAll()
}

@Dao
interface SubscribedChannelDao {
    @Query("SELECT * FROM subscribed_channels ORDER BY subscribedAt DESC")
    fun observeAll(): Flow<List<SubscribedChannelEntity>>

    @Query("SELECT channelUrl FROM subscribed_channels")
    fun observeAllUrls(): Flow<List<String>>

    @Query("SELECT * FROM subscribed_channels ORDER BY subscribedAt DESC")
    suspend fun getAllNow(): List<SubscribedChannelEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM subscribed_channels WHERE channelUrl = :channelUrl)")
    suspend fun isSubscribed(channelUrl: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SubscribedChannelEntity)

    @Query("DELETE FROM subscribed_channels WHERE channelUrl = :channelUrl")
    suspend fun deleteByUrl(channelUrl: String)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC LIMIT 20")
    fun observeRecent(): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE query = :query")
    suspend fun delete(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearAll()
}

@Dao
interface VaultRecordingDao {
    @Query("SELECT * FROM vault_recordings ORDER BY encryptedAt DESC")
    fun observeAll(): Flow<List<VaultRecordingEntity>>

    @Query("SELECT * FROM vault_recordings ORDER BY encryptedAt DESC")
    suspend fun getAllNow(): List<VaultRecordingEntity>

    @Query("SELECT * FROM vault_recordings WHERE filePath = :filePath LIMIT 1")
    suspend fun findByFilePath(filePath: String): VaultRecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VaultRecordingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<VaultRecordingEntity>)

    @Query("DELETE FROM vault_recordings WHERE filePath = :filePath")
    suspend fun deleteByFilePath(filePath: String)

    @Query("DELETE FROM vault_recordings")
    suspend fun clearAll()
}
