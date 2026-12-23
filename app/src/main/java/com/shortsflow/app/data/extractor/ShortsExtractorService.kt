package com.shortsflow.app.data.extractor

import com.shortsflow.app.domain.model.ChannelProfile
import com.shortsflow.app.domain.model.ContentRegion
import com.shortsflow.app.domain.model.PreferredQuality
import com.shortsflow.app.domain.model.ResolvedStream
import com.shortsflow.app.domain.model.ShortComment
import com.shortsflow.app.domain.model.ShortVideo
import com.shortsflow.app.domain.model.VideoQualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream

data class CommentsPageResult(
    val comments: List<ShortComment>,
    val nextPage: Page?
)

data class ChannelShortsResult(
    val profile: ChannelProfile,
    val tabHandler: ListLinkHandler?,
    val nextPage: Page?
)

/**
 * Wraps NewPipeExtractor for reliable YouTube stream URL extraction,
 * comments pagination, channel Shorts tabs, and search fallback.
 */
class ShortsExtractorService(
    private val downloader: NewPipeDownloader
) {
    @Volatile
    private var initializedRegion: ContentRegion? = null

    fun ensureInitialized(region: ContentRegion = ContentRegion.JP) {
        if (initializedRegion != region) {
            synchronized(this) {
                if (initializedRegion != region) {
                    NewPipe.init(
                        downloader,
                        Localization(region.languageCode, region.countryCode),
                        ContentCountry(region.countryCode)
                    )
                    initializedRegion = region
                }
            }
        }
    }

    suspend fun resolveStream(
        videoId: String,
        region: ContentRegion = ContentRegion.JP
    ): ResolvedStream = withContext(Dispatchers.IO) {
        ensureInitialized(region)
        val info = StreamInfo.getInfo(
            ServiceList.YouTube,
            YouTubeUrlParser.canonicalWatchUrl(videoId)
        )

        val bestAudio = selectBestAudioStream(info.audioStreams)
        val qualities = buildQualityOptions(
            videoOnlyStreams = info.videoOnlyStreams,
            muxedStreams = info.videoStreams,
            bestAudio = bestAudio
        )

        val relatedShorts = info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter { item ->
                item.isShortFormContent || (item.duration in 1..180)
            }
            .mapNotNull { it.toShortVideo() }
            .distinctBy { it.id }

        ResolvedStream(
            videoId = videoId,
            title = info.name.orEmpty().ifBlank { "YouTube Short" },
            description = info.description?.content.orEmpty(),
            uploaderName = info.uploaderName.orEmpty(),
            uploaderUrl = info.uploaderUrl.orEmpty(),
            uploaderAvatarUrl = pickBestImageUrl(info.uploaderAvatars),
            viewCount = info.viewCount,
            likeCount = info.likeCount,
            durationSeconds = info.duration,
            uploadDate = info.textualUploadDate.orEmpty(),
            isVerified = info.isUploaderVerified,
            qualities = qualities,
            hlsUrl = info.hlsUrl.takeIf { !it.isNullOrBlank() },
            relatedShorts = relatedShorts
        )
    }

    suspend fun fetchComments(
        videoId: String,
        region: ContentRegion = ContentRegion.JP
    ): CommentsPageResult = withContext(Dispatchers.IO) {
        ensureInitialized(region)
        val url = YouTubeUrlParser.canonicalWatchUrl(videoId)
        val commentsInfo = CommentsInfo.getInfo(ServiceList.YouTube, url)
        CommentsPageResult(
            comments = commentsInfo.relatedItems.map { it.toShortComment() },
            nextPage = commentsInfo.nextPage
        )
    }

    suspend fun fetchMoreComments(
        videoId: String,
        nextPage: Page,
        region: ContentRegion = ContentRegion.JP
    ): CommentsPageResult = withContext(Dispatchers.IO) {
        ensureInitialized(region)
        val url = YouTubeUrlParser.canonicalWatchUrl(videoId)
        val page = CommentsInfo.getMoreItems(ServiceList.YouTube, url, nextPage)
        CommentsPageResult(
            comments = page.items.map { it.toShortComment() },
            nextPage = page.nextPage
        )
    }

    suspend fun fetchChannelShorts(
        channelUrl: String,
        region: ContentRegion = ContentRegion.JP
    ): ChannelShortsResult = withContext(Dispatchers.IO) {
        ensureInitialized(region)
        val channelInfo = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)

        val shortsTab = channelInfo.tabs.firstOrNull { tab ->
            tab.contentFilters.any { it.equals(ChannelTabs.SHORTS, ignoreCase = true) }
        } ?: channelInfo.tabs.firstOrNull { tab ->
            tab.contentFilters.any { it.equals(ChannelTabs.VIDEOS, ignoreCase = true) }
        }

        var shortsList = emptyList<ShortVideo>()
        var nextPage: Page? = null

        if (shortsTab != null) {
            val tabInfo = ChannelTabInfo.getInfo(ServiceList.YouTube, shortsTab)
            val isDedicatedShortsTab = shortsTab.contentFilters.any {
                it.equals(ChannelTabs.SHORTS, ignoreCase = true)
            }
            shortsList = tabInfo.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { item ->
                    isDedicatedShortsTab || item.isShortFormContent || (item.duration in 1..180)
                }
                .mapNotNull { it.toShortVideo(defaultUploaderName = channelInfo.name, defaultUploaderUrl = channelInfo.url, defaultAvatar = pickBestImageUrl(channelInfo.avatars)) }
            nextPage = tabInfo.nextPage
        }

        val profile = ChannelProfile(
            name = channelInfo.name.orEmpty(),
            url = channelInfo.url.orEmpty().ifBlank { channelUrl },
            avatarUrl = pickBestImageUrl(channelInfo.avatars),
            bannerUrl = pickBestImageUrl(channelInfo.banners),
            subscriberCount = channelInfo.subscriberCount,
            description = channelInfo.description.orEmpty(),
            isVerified = channelInfo.isVerified,
            shorts = shortsList
        )

        ChannelShortsResult(
            profile = profile,
            tabHandler = shortsTab,
            nextPage = nextPage
        )
    }

    suspend fun fetchMoreChannelShorts(
        tabHandler: ListLinkHandler,
        nextPage: Page,
        channelName: String,
        channelUrl: String,
        channelAvatar: String,
        region: ContentRegion = ContentRegion.JP
    ): Pair<List<ShortVideo>, Page?> = withContext(Dispatchers.IO) {
        ensureInitialized(region)
        val isDedicatedShortsTab = tabHandler.contentFilters.any {
            it.equals(ChannelTabs.SHORTS, ignoreCase = true)
        }
        val page = ChannelTabInfo.getMoreItems(ServiceList.YouTube, tabHandler, nextPage)
        val items = page.items
            .filterIsInstance<StreamInfoItem>()
            .filter { item ->
                isDedicatedShortsTab || item.isShortFormContent || (item.duration in 1..180)
            }
            .mapNotNull { it.toShortVideo(channelName, channelUrl, channelAvatar) }
        items to page.nextPage
    }

    suspend fun searchShorts(
        query: String,
        region: ContentRegion = ContentRegion.JP
    ): List<ShortVideo> = withContext(Dispatchers.IO) {
        ensureInitialized(region)
        val searchQuery = if (query.contains("short", ignoreCase = true)) query else "$query #shorts"
        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(
            searchQuery,
            listOf("videos"),
            ""
        )
        val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
        info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter { it.isShortFormContent || (it.duration in 1..180) }
            .mapNotNull { it.toShortVideo() }
            .distinctBy { it.id }
    }

    private fun selectBestAudioStream(streams: List<AudioStream>): AudioStream? {
        return streams
            .filter { !it.content.isNullOrBlank() && it.isUrl }
            .sortedWith(
                compareByDescending<AudioStream> {
                    it.format?.mimeType?.contains("mp4", ignoreCase = true) == true
                }.thenByDescending { it.averageBitrate }
            )
            .firstOrNull()
    }

    private fun buildQualityOptions(
        videoOnlyStreams: List<VideoStream>,
        muxedStreams: List<VideoStream>,
        bestAudio: AudioStream?
    ): List<VideoQualityOption> {
        val byHeight = LinkedHashMap<Int, VideoQualityOption>()

        // 1) Adaptive video-only paired with best audio for HD (up to 1080p/2160p)
        if (bestAudio != null) {
            videoOnlyStreams
                .filter { !it.content.isNullOrBlank() && it.isUrl }
                .sortedWith(
                    compareByDescending<VideoStream> { parseHeight(it) }
                        .thenByDescending { it.format?.mimeType?.contains("mp4", ignoreCase = true) == true }
                        .thenByDescending { it.fps }
                        .thenByDescending { it.bitrate }
                )
                .forEach { stream ->
                    val height = parseHeight(stream)
                    if (height > 0 && !byHeight.containsKey(height)) {
                        byHeight[height] = VideoQualityOption(
                            label = formatQualityLabel(height, stream.fps),
                            height = height,
                            fps = stream.fps.coerceAtLeast(30),
                            videoUrl = stream.content,
                            audioUrl = bestAudio.content,
                            isVideoOnly = true,
                            mimeType = stream.format?.mimeType ?: "video/mp4"
                        )
                    }
                }
        }

        // 2) Muxed progressive streams (great compatibility fallback)
        muxedStreams
            .filter { !it.content.isNullOrBlank() && it.isUrl }
            .sortedByDescending { parseHeight(it) }
            .forEach { stream ->
                val height = parseHeight(stream)
                if (height > 0 && !byHeight.containsKey(height)) {
                    byHeight[height] = VideoQualityOption(
                        label = "${height}p",
                        height = height,
                        fps = stream.fps.coerceAtLeast(30),
                        videoUrl = stream.content,
                        audioUrl = null,
                        isVideoOnly = false,
                        mimeType = stream.format?.mimeType ?: "video/mp4"
                    )
                }
            }

        return byHeight.values.sortedByDescending { it.height }
    }

    private fun parseHeight(stream: VideoStream): Int {
        if (stream.height > 0) return stream.height
        val digits = Regex("(\\d{3,4})p").find(stream.resolution.orEmpty())?.groupValues?.get(1)
        return digits?.toIntOrNull() ?: 0
    }

    private fun formatQualityLabel(height: Int, fps: Int): String {
        return if (fps >= 50) "${height}p${fps}" else "${height}p"
    }

    private fun StreamInfoItem.toShortVideo(
        defaultUploaderName: String = "",
        defaultUploaderUrl: String = "",
        defaultAvatar: String = ""
    ): ShortVideo? {
        val videoId = YouTubeUrlParser.extractVideoId(url) ?: return null
        return ShortVideo(
            id = videoId,
            title = name.orEmpty().ifBlank { "YouTube Short" },
            description = shortDescription.orEmpty(),
            uploaderName = uploaderName.orEmpty().ifBlank { defaultUploaderName },
            uploaderUrl = uploaderUrl.orEmpty().ifBlank { defaultUploaderUrl },
            uploaderAvatarUrl = pickBestImageUrl(uploaderAvatars).ifBlank { defaultAvatar },
            thumbnailUrl = pickBestImageUrl(thumbnails).ifBlank {
                "https://i.ytimg.com/vi/$videoId/hq720_2.jpg"
            },
            viewCount = viewCount,
            durationSeconds = duration,
            uploadDate = textualUploadDate.orEmpty(),
            isVerified = isUploaderVerified
        )
    }

    private fun CommentsInfoItem.toShortComment(): ShortComment {
        return ShortComment(
            id = commentId.orEmpty().ifBlank { "${uploaderName}_${commentText.content.hashCode()}" },
            authorName = uploaderName.orEmpty().ifBlank { "Unknown" },
            authorAvatarUrl = pickBestImageUrl(uploaderAvatars),
            authorUrl = uploaderUrl.orEmpty(),
            text = commentText?.content.orEmpty(),
            likeCountText = textualLikeCount.orEmpty().ifBlank {
                if (likeCount > 0) likeCount.toString() else ""
            },
            publishedTime = textualUploadDate.orEmpty(),
            isHearted = isHeartedByUploader,
            isPinned = isPinned,
            isVerified = isUploaderVerified
        )
    }

    private fun pickBestImageUrl(images: List<Image>?): String {
        if (images.isNullOrEmpty()) return ""
        return images.maxByOrNull { it.width }?.url.orEmpty()
    }

    companion object {
        fun selectPreferredQuality(
            qualities: List<VideoQualityOption>,
            preferred: PreferredQuality
        ): VideoQualityOption? {
            if (qualities.isEmpty()) return null
            val sorted = qualities.sortedByDescending { it.height }
            if (preferred == PreferredQuality.AUTO) {
                return sorted.firstOrNull { it.height <= 1080 } ?: sorted.first()
            }
            return sorted.firstOrNull { it.height <= preferred.maxHeight } ?: sorted.last()
        }
    }
}
