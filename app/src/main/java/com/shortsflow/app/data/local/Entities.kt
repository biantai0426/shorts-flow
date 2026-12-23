package com.shortsflow.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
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
