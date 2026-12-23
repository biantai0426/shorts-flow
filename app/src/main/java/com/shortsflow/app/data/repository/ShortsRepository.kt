package com.shortsflow.app.data.repository

import com.shortsflow.app.data.extractor.ChannelShortsResult
import com.shortsflow.app.data.extractor.CommentsPageResult
import com.shortsflow.app.data.extractor.InnerTubeClient
import com.shortsflow.app.data.extractor.ShortsExtractorService
import com.shortsflow.app.data.local.FavoriteShortEntity
import com.shortsflow.app.data.local.PreferencesStore
import com.shortsflow.app.data.local.SearchHistoryEntity
import com.shortsflow.app.data.local.ShortsDatabase
import com.shortsflow.app.data.local.SubscribedChannelEntity
import com.shortsflow.app.data.local.WatchHistoryEntity
import com.shortsflow.app.domain.model.AppPreferences
import com.shortsflow.app.domain.model.ContentRegion
import com.shortsflow.app.domain.model.FeedTab
import com.shortsflow.app.domain.model.PreferredQuality
import com.shortsflow.app.domain.model.ResolvedStream
import com.shortsflow.app.domain.model.ShortVideo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import java.util.concurrent.ConcurrentHashMap

data class FeedBatch(
    val items: List<ShortVideo>,
    val continuation: String? = null
)

class ShortsRepository(
    private val innerTubeClient: InnerTubeClient,
    private val extractorService: ShortsExtractorService,
    private val database: ShortsDatabase,
    private val preferencesStore: PreferencesStore
) {
    private data class CachedStream(
        val stream: ResolvedStream,
        val fetchedAtMs: Long
    )

    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val inflightResolves = ConcurrentHashMap<String, CompletableDeferred<ResolvedStream>>()
    private val streamTtlMs = 45L * 60L * 1000L // 45 minutes

    val preferencesFlow: Flow<AppPreferences> = preferencesStore.preferencesFlow

    val favoritesFlow: Flow<List<ShortVideo>> =
        database.favoriteShortDao().observeAll().map { list -> list.map { it.toShortVideo() } }

    val favoriteIdsFlow: Flow<Set<String>> =
        database.favoriteShortDao().observeAllIds().map { it.toSet() }

    val watchHistoryFlow: Flow<List<ShortVideo>> =
        database.watchHistoryDao().observeAll().map { list -> list.map { it.toShortVideo() } }

    val subscribedChannelsFlow: Flow<List<SubscribedChannelEntity>> =
        database.subscribedChannelDao().observeAll()

    val subscribedUrlsFlow: Flow<Set<String>> =
        database.subscribedChannelDao().observeAllUrls().map { it.toSet() }

    val searchHistoryFlow: Flow<List<String>> =
        database.searchHistoryDao().observeRecent().map { list -> list.map { it.query } }

    suspend fun currentRegion(): ContentRegion = preferencesFlow.first().region

    /**
     * Loads a batch of Shorts for the given FeedTab with multi-tier fallback
     * so the user always gets fresh playable vertical videos.
     */
    suspend fun loadFeedBatch(
        tab: FeedTab,
        continuation: String? = null,
        seedVideoId: String? = null,
        pageIndex: Int = 0
    ): FeedBatch = withContext(Dispatchers.IO) {
        val region = currentRegion()
        when (tab) {
            FeedTab.FOR_YOU -> loadForYouFeed(region, continuation, seedVideoId, pageIndex)
            FeedTab.TRENDING -> loadTrendingFeed(region, pageIndex)
            FeedTab.FOLLOWING -> loadFollowingFeed(region)
        }
    }

    private suspend fun loadForYouFeed(
        region: ContentRegion,
        continuation: String?,
        seedVideoId: String?,
        pageIndex: Int
    ): FeedBatch {
        // Tier 1: InnerTube reel_watch_sequence (native Shorts infinite recommendation sequence)
        val reelResult = runCatching {
            innerTubeClient.fetchReelWatchSequence(
                seedVideoId = seedVideoId,
                continuation = continuation,
                region = region
            )
        }.getOrNull()

        if (reelResult != null && reelResult.items.isNotEmpty()) {
            return FeedBatch(items = reelResult.items, continuation = reelResult.continuation)
        }

        // Tier 2: Browse YouTube home Shorts shelves (FEwhat_to_watch)
        if (pageIndex == 0) {
            val browseItems = runCatching {
                innerTubeClient.browseShorts("FEwhat_to_watch", region)
            }.getOrDefault(emptyList())
            if (browseItems.isNotEmpty()) {
                return FeedBatch(items = browseItems.shuffled(), continuation = null)
            }
        }

        // Tier 3: Region-aware rotating Shorts discovery queries
        val discoveryQueries = if (region == ContentRegion.JP) {
            listOf("おすすめ #shorts", "バズった #shorts", "面白い #shorts", "雑学 #shorts", "料理 #shorts", "猫 #shorts")
        } else {
            listOf("viral #shorts", "trending #shorts", "funny #shorts", "satisfying #shorts", "amazing #shorts")
        }
        val query = discoveryQueries[pageIndex % discoveryQueries.size]
        val searched = searchShortsInternal(query, region)
        return FeedBatch(items = searched.shuffled(), continuation = null)
    }

    private suspend fun loadTrendingFeed(
        region: ContentRegion,
        pageIndex: Int
    ): FeedBatch {
        if (pageIndex == 0) {
            val trendingBrowse = runCatching {
                innerTubeClient.browseShorts("FEtrending", region)
            }.getOrDefault(emptyList())
            if (trendingBrowse.size >= 4) {
                return FeedBatch(items = trendingBrowse, continuation = null)
            }
        }
        val queries = if (region == ContentRegion.JP) {
            listOf("急上昇 #shorts", "人気 #shorts", "話題 #shorts", "最新トレンド #shorts")
        } else {
            listOf("trending today #shorts", "popular #shorts", "top viral #shorts")
        }
        val query = queries[pageIndex % queries.size]
        val items = searchShortsInternal(query, region)
        return FeedBatch(items = items, continuation = null)
    }

    private suspend fun loadFollowingFeed(region: ContentRegion): FeedBatch {
        val channels = database.subscribedChannelDao().getAllNow()
        if (channels.isEmpty()) {
            return FeedBatch(items = emptyList(), continuation = null)
        }
        val lists = coroutineScope {
            channels.take(8).map { channel ->
                async(Dispatchers.IO) {
                    runCatching {
                        extractorService.fetchChannelShorts(channel.channelUrl, region).profile.shorts
                    }.getOrDefault(emptyList())
                }
            }.awaitAll()
        }

        // Interleave Shorts across followed channels so every creator gets airtime
        val interleaved = mutableListOf<ShortVideo>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        val seen = HashSet<String>()
        for (i in 0 until maxLen) {
            for (channelShorts in lists) {
                val item = channelShorts.getOrNull(i) ?: continue
                if (seen.add(item.id)) {
                    interleaved.add(item)
                }
            }
        }
        return FeedBatch(items = interleaved, continuation = null)
    }

    suspend fun searchShorts(query: String): List<ShortVideo> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()
        database.searchHistoryDao().upsert(SearchHistoryEntity(query = clean))
        val region = currentRegion()
        searchShortsInternal(clean, region)
    }

    private suspend fun searchShortsInternal(query: String, region: ContentRegion): List<ShortVideo> {
        val innerTubeItems = runCatching {
            innerTubeClient.searchShorts(query, region)
        }.getOrDefault(emptyList())

        if (innerTubeItems.size >= 6) {
            return innerTubeItems
        }

        val newPipeItems = runCatching {
            extractorService.searchShorts(query, region)
        }.getOrDefault(emptyList())

        val merged = LinkedHashMap<String, ShortVideo>()
        innerTubeItems.forEach { merged.putIfAbsent(it.id, it) }
        newPipeItems.forEach { merged.putIfAbsent(it.id, it) }
        return merged.values.toList()
    }

    suspend fun resolveStream(videoId: String, forceRefresh: Boolean = false): ResolvedStream {
        if (!forceRefresh) {
            val cached = streamCache[videoId]
            if (cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < streamTtlMs) {
                return cached.stream
            }
        } else {
            streamCache.remove(videoId)
        }

        val existing = inflightResolves[videoId]
        if (existing != null) {
            return existing.await()
        }

        val deferred = CompletableDeferred<ResolvedStream>()
        val prev = inflightResolves.putIfAbsent(videoId, deferred)
        if (prev != null) {
            return prev.await()
        }

        return try {
            val region = currentRegion()
            val resolved = extractorService.resolveStream(videoId, region)
            streamCache[videoId] = CachedStream(resolved, System.currentTimeMillis())
            deferred.complete(resolved)
            resolved
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inflightResolves.remove(videoId, deferred)
        }
    }

    suspend fun prefetchStream(videoId: String) {
        runCatching { resolveStream(videoId) }
    }

    suspend fun fetchComments(videoId: String): CommentsPageResult {
        return extractorService.fetchComments(videoId, currentRegion())
    }

    suspend fun fetchMoreComments(videoId: String, nextPage: Page): CommentsPageResult {
        return extractorService.fetchMoreComments(videoId, nextPage, currentRegion())
    }

    suspend fun fetchChannelShorts(channelUrl: String): ChannelShortsResult {
        return extractorService.fetchChannelShorts(channelUrl, currentRegion())
    }

    suspend fun fetchMoreChannelShorts(
        tabHandler: ListLinkHandler,
        nextPage: Page,
        channelName: String,
        channelUrl: String,
        channelAvatar: String
    ): Pair<List<ShortVideo>, Page?> {
        return extractorService.fetchMoreChannelShorts(
            tabHandler = tabHandler,
            nextPage = nextPage,
            channelName = channelName,
            channelUrl = channelUrl,
            channelAvatar = channelAvatar,
            region = currentRegion()
        )
    }

    suspend fun toggleFavorite(video: ShortVideo): Boolean {
        val dao = database.favoriteShortDao()
        return if (dao.isFavorite(video.id)) {
            dao.deleteById(video.id)
            false
        } else {
            dao.upsert(
                FavoriteShortEntity(
                    videoId = video.id,
                    title = video.title,
                    uploaderName = video.uploaderName,
                    uploaderUrl = video.uploaderUrl,
                    uploaderAvatarUrl = video.uploaderAvatarUrl,
                    thumbnailUrl = video.thumbnailUrl,
                    viewCount = video.viewCount,
                    durationSeconds = video.durationSeconds
                )
            )
            true
        }
    }

    suspend fun ensureFavorite(video: ShortVideo) {
        database.favoriteShortDao().upsert(
            FavoriteShortEntity(
                videoId = video.id,
                title = video.title,
                uploaderName = video.uploaderName,
                uploaderUrl = video.uploaderUrl,
                uploaderAvatarUrl = video.uploaderAvatarUrl,
                thumbnailUrl = video.thumbnailUrl,
                viewCount = video.viewCount,
                durationSeconds = video.durationSeconds
            )
        )
    }

    suspend fun recordWatchHistory(video: ShortVideo) {
        database.watchHistoryDao().upsert(
            WatchHistoryEntity(
                videoId = video.id,
                title = video.title,
                uploaderName = video.uploaderName,
                uploaderUrl = video.uploaderUrl,
                uploaderAvatarUrl = video.uploaderAvatarUrl,
                thumbnailUrl = video.thumbnailUrl,
                viewCount = video.viewCount,
                durationSeconds = video.durationSeconds
            )
        )
    }

    suspend fun toggleSubscription(
        channelUrl: String,
        name: String,
        avatarUrl: String,
        subscriberCount: Long = -1L
    ): Boolean {
        if (channelUrl.isBlank()) return false
        val dao = database.subscribedChannelDao()
        return if (dao.isSubscribed(channelUrl)) {
            dao.deleteByUrl(channelUrl)
            false
        } else {
            dao.upsert(
                SubscribedChannelEntity(
                    channelUrl = channelUrl,
                    name = name.ifBlank { "Channel" },
                    avatarUrl = avatarUrl,
                    subscriberCount = subscriberCount
                )
            )
            true
        }
    }

    suspend fun removeFavorite(videoId: String) = database.favoriteShortDao().deleteById(videoId)
    suspend fun removeHistoryItem(videoId: String) = database.watchHistoryDao().deleteById(videoId)
    suspend fun clearHistory() = database.watchHistoryDao().clearAll()
    suspend fun clearFavorites() = database.favoriteShortDao().clearAll()
    suspend fun deleteSearchHistory(query: String) = database.searchHistoryDao().delete(query)
    suspend fun clearSearchHistory() = database.searchHistoryDao().clearAll()
    fun clearStreamCache() = streamCache.clear()

    suspend fun setPreferredQuality(quality: PreferredQuality) = preferencesStore.setPreferredQuality(quality)
    suspend fun setDefaultSpeed(speed: Float) = preferencesStore.setDefaultSpeed(speed)
    suspend fun setAutoAdvanceNext(enabled: Boolean) = preferencesStore.setAutoAdvanceNext(enabled)
    suspend fun setRegion(region: ContentRegion) {
        preferencesStore.setRegion(region)
        streamCache.clear()
    }
    suspend fun setShowSeekBarAlways(enabled: Boolean) = preferencesStore.setShowSeekBarAlways(enabled)
}
