package com.shortsflow.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.shortsflow.app.camera.CameraQuality
import com.shortsflow.app.camera.VaultRecordingItem
import com.shortsflow.app.domain.model.ShortVideo

@Entity(tableName = "favorite_shorts")
data class FavoriteShortEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val uploaderName: String,
    val uploaderUrl: String,
    val uploaderAvatarUrl: String,
    val thumbnailUrl: String,
    val viewCount: Long,
    val durationSeconds: Long,
    val savedAt: Long = System.currentTimeMillis()
) {
    fun toShortVideo(): ShortVideo = ShortVideo(
        id = videoId,
        title = title,
        uploaderName = uploaderName,
        uploaderUrl = uploaderUrl,
        uploaderAvatarUrl = uploaderAvatarUrl,
        thumbnailUrl = thumbnailUrl,
        viewCount = viewCount,
        durationSeconds = durationSeconds
    )
}

@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val uploaderName: String,
    val uploaderUrl: String,
    val uploaderAvatarUrl: String,
    val thumbnailUrl: String,
    val viewCount: Long,
    val durationSeconds: Long,
    val watchedAt: Long = System.currentTimeMillis()
) {
    fun toShortVideo(): ShortVideo = ShortVideo(
        id = videoId,
        title = title,
        uploaderName = uploaderName,
        uploaderUrl = uploaderUrl,
        uploaderAvatarUrl = uploaderAvatarUrl,
        thumbnailUrl = thumbnailUrl,
        viewCount = viewCount,
        durationSeconds = durationSeconds
    )
}

@Entity(tableName = "subscribed_channels")
data class SubscribedChannelEntity(
    @PrimaryKey val channelUrl: String,
    val name: String,
    val avatarUrl: String,
    val subscriberCount: Long,
    val subscribedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "vault_recordings")
data class VaultRecordingEntity(
    @PrimaryKey val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val qualityName: String,
    val isEncrypted: Boolean = true,
    val encryptedAt: Long = System.currentTimeMillis()
) {
    fun toVaultRecordingItem(): VaultRecordingItem = VaultRecordingItem(
        fileName = fileName,
        filePath = filePath,
        sizeBytes = sizeBytes,
        lastModifiedMs = lastModifiedMs
    )

    companion object {
        fun fromVaultRecordingItem(item: VaultRecordingItem, quality: CameraQuality): VaultRecordingEntity = VaultRecordingEntity(
            filePath = item.filePath,
            fileName = item.fileName,
            sizeBytes = item.sizeBytes,
            lastModifiedMs = item.lastModifiedMs,
            qualityName = quality.name,
            isEncrypted = true,
            encryptedAt = System.currentTimeMillis()
        )
    }
}
