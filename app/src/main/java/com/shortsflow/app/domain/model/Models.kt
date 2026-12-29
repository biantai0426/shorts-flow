package com.shortsflow.app.domain.model

data class ShortVideo(
    val id: String,
    val title: String,
    val description: String = "",
    val uploaderName: String = "",
    val uploaderUrl: String = "",
    val uploaderAvatarUrl: String = "",
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$id/hq720_2.jpg",
    val viewCount: Long = -1L,
    val likeCount: Long = -1L,
    val durationSeconds: Long = -1L,
    val uploadDate: String = "",
    val isVerified: Boolean = false
) {
    val shortsUrl: String
        get() = "https://www.youtube.com/shorts/$id"

    val fallbackThumbnailUrl: String
        get() = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
}

data class VideoQualityOption(
    val label: String,
    val height: Int,
    val fps: Int = 30,
    val videoUrl: String,
    val audioUrl: String? = null,
    val isVideoOnly: Boolean = false,
    val mimeType: String = "video/mp4"
)

data class ResolvedStream(
    val videoId: String,
    val title: String,
    val description: String,
    val uploaderName: String,
    val uploaderUrl: String,
    val uploaderAvatarUrl: String,
    val viewCount: Long,
    val likeCount: Long,
    val durationSeconds: Long,
    val uploadDate: String,
    val isVerified: Boolean,
    val qualities: List<VideoQualityOption>,
    val hlsUrl: String? = null,
    val relatedShorts: List<ShortVideo> = emptyList()
)

data class ShortComment(
    val id: String,
    val authorName: String,
    val authorAvatarUrl: String,
    val authorUrl: String,
    val text: String,
    val likeCountText: String,
    val publishedTime: String,
    val isHearted: Boolean,
    val isPinned: Boolean,
    val isVerified: Boolean
)

data class ChannelProfile(
    val name: String,
    val url: String,
    val avatarUrl: String,
    val bannerUrl: String,
    val subscriberCount: Long,
    val description: String,
    val isVerified: Boolean,
    val shorts: List<ShortVideo>
)

enum class FeedTab(val label: String) {
    FOR_YOU("おすすめ"),
    TRENDING("急上昇"),
    FOLLOWING("フォロー中")
}

enum class PreferredQuality(val label: String, val maxHeight: Int) {
    AUTO("自動 (最高画質)", 2160),
    P1080("1080p HD", 1080),
    P720("720p HD", 720),
    P480("480p", 480),
    P360("360p (節約)", 360)
}

enum class ContentRegion(val label: String, val languageCode: String, val countryCode: String) {
    JP("日本 (JP)", "ja", "JP"),
    US("アメリカ (US)", "en", "US"),
    GB("イギリス (GB)", "en", "GB"),
    KR("韓国 (KR)", "ko", "KR")
}

data class AppPreferences(
    val preferredQuality: PreferredQuality = PreferredQuality.P720,
    val defaultPlaybackSpeed: Float = 1.0f,
    val autoAdvanceNext: Boolean = false,
    val region: ContentRegion = ContentRegion.JP,
    val showSeekBarAlways: Boolean = true,
    val volumeKeyNavigationEnabled: Boolean = true,
    val cameraFlashAllowed: Boolean = true,
    val cameraTypoCheckEnabled: Boolean = true,
    val cameraPassphraseVerifier: String = "",
    val vaultBiometricLockEnabled: Boolean = true,
    val lastCameraAddress: String = "",
    val cameraDisguise: DisguiseConfig = DisguiseConfig()
)
