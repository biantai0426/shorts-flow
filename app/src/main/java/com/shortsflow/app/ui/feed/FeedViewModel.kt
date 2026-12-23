package com.shortsflow.app.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.shortsflow.app.data.auth.AuthState
import com.shortsflow.app.data.extractor.ShortsExtractorService
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.domain.model.AppPreferences
import com.shortsflow.app.domain.model.FeedTab
import com.shortsflow.app.domain.model.ResolvedStream
import com.shortsflow.app.domain.model.ShortComment
import com.shortsflow.app.domain.model.ShortVideo
import com.shortsflow.app.domain.model.VideoQualityOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.schabi.newpipe.extractor.Page

data class CommentsUiState(
    val videoId: String? = null,
    val comments: List<ShortComment> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val nextPage: Page? = null
)

data class FeedUiState(
    val selectedTab: FeedTab = FeedTab.FOR_YOU,
    val customQueueTitle: String? = null,
    val videos: List<ShortVideo> = emptyList(),
    val initialScrollIndex: Int = 0,
    val queueVersion: Int = 0,
    val isLoadingFeed: Boolean = false,
    val isLoadingMore: Boolean = false,
    val feedError: String? = null,
    val resolvedStreams: Map<String, ResolvedStream> = emptyMap(),
    val loadingStreamIds: Set<String> = emptySet(),
    val streamErrors: Map<String, String> = emptyMap(),
    val selectedQualities: Map<String, VideoQualityOption> = emptyMap(),
    val likedVideoIds: Set<String> = emptySet(),
    val currentSpeed: Float = 1.0f,
    val commentsState: CommentsUiState = CommentsUiState()
)

class FeedViewModel(
    private val repository: ShortsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    val authState: StateFlow<AuthState> = repository.authStateFlow

    val preferences: StateFlow<AppPreferences> = repository.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppPreferences()
    )

    val favoriteIds: StateFlow<Set<String>> = repository.favoriteIdsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptySet()
    )

    val subscribedUrls: StateFlow<Set<String>> = repository.subscribedUrlsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptySet()
    )

    private val prefetchSemaphore = Semaphore(3)
    private var continuationToken: String? = null
    private var pageCounter = 0

    init {
        viewModelScope.launch {
            repository.preferencesFlow.collect { prefs ->
                _uiState.update { it.copy(currentSpeed = prefs.defaultPlaybackSpeed) }
            }
        }
        loadInitialFeed(FeedTab.FOR_YOU)
    }

    fun selectTab(tab: FeedTab) {
        if (_uiState.value.customQueueTitle == null && _uiState.value.selectedTab == tab && _uiState.value.videos.isNotEmpty()) {
            return
        }
        loadInitialFeed(tab)
    }

    fun refreshFeed() {
        val current = _uiState.value
        if (current.customQueueTitle != null) {
            return
        }
        loadInitialFeed(current.selectedTab)
    }

    fun onAuthChanged() {
        _uiState.update {
            it.copy(
                resolvedStreams = emptyMap(),
                streamErrors = emptyMap(),
                likedVideoIds = emptySet()
            )
        }
        loadInitialFeed(_uiState.value.selectedTab)
    }

    fun exitCustomQueue() {
        loadInitialFeed(_uiState.value.selectedTab)
    }

    fun openCustomQueue(title: String, videos: List<ShortVideo>, startIndex: Int = 0) {
        if (videos.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, videos.lastIndex)
        continuationToken = null
        pageCounter = 0
        _uiState.update {
            it.copy(
                customQueueTitle = title,
                videos = videos,
                initialScrollIndex = safeIndex,
                queueVersion = it.queueVersion + 1,
                isLoadingFeed = false,
                isLoadingMore = false,
                feedError = null
            )
        }
        onPageChanged(safeIndex)
    }

    fun openDirectVideoId(videoId: String) {
        val seedVideo = ShortVideo(
            id = videoId,
            title = "読み込み中..."
        )
        openCustomQueue(
            title = "直接再生",
            videos = listOf(seedVideo),
            startIndex = 0
        )
        viewModelScope.launch {
            val batch = runCatching {
                repository.loadFeedBatch(
                    tab = FeedTab.FOR_YOU,
                    seedVideoId = videoId,
                    pageIndex = 0
                )
            }.getOrNull()
            if (batch != null && batch.items.isNotEmpty()) {
                continuationToken = batch.continuation
                _uiState.update { state ->
                    val existingIds = state.videos.map { it.id }.toSet()
                    val appended = batch.items.filter { it.id !in existingIds }
                    state.copy(videos = state.videos + appended)
                }
                prefetchWindowAround(0)
            }
        }
    }

    private fun loadInitialFeed(tab: FeedTab) {
        continuationToken = null
        pageCounter = 0
        _uiState.update {
            it.copy(
                selectedTab = tab,
                customQueueTitle = null,
                videos = emptyList(),
                initialScrollIndex = 0,
                queueVersion = it.queueVersion + 1,
                isLoadingFeed = true,
                isLoadingMore = false,
                feedError = null
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.loadFeedBatch(tab = tab, continuation = null, pageIndex = 0)
            }.onSuccess { batch ->
                continuationToken = batch.continuation
                pageCounter = 1
                _uiState.update { state ->
                    state.copy(
                        videos = batch.items,
                        isLoadingFeed = false,
                        feedError = if (batch.items.isEmpty() && tab != FeedTab.FOLLOWING) {
                            "Shorts フィードを取得できませんでした。ネットワーク接続を確認して再試行してください。"
                        } else {
                            null
                        }
                    )
                }
                if (batch.items.isNotEmpty()) {
                    onPageChanged(0)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingFeed = false,
                        feedError = err.localizedMessage ?: "フィードの読み込みに失敗しました"
                    )
                }
            }
        }
    }

    fun loadMoreIfNeeded(currentIndex: Int) {
        val state = _uiState.value
        if (state.isLoadingMore || state.isLoadingFeed) return
        if (state.videos.isEmpty()) return
        if (state.selectedTab == FeedTab.FOLLOWING && state.customQueueTitle == null) return
        if (currentIndex < state.videos.size - 5) return

        val lastVideoId = state.videos.lastOrNull()?.id
        _uiState.update { it.copy(isLoadingMore = true) }

        viewModelScope.launch {
            runCatching {
                repository.loadFeedBatch(
                    tab = if (state.customQueueTitle != null) FeedTab.FOR_YOU else state.selectedTab,
                    continuation = continuationToken,
                    seedVideoId = lastVideoId,
                    pageIndex = pageCounter
                )
            }.onSuccess { batch ->
                continuationToken = batch.continuation
                pageCounter += 1
                _uiState.update { current ->
                    val existingIds = current.videos.map { it.id }.toSet()
                    val fresh = batch.items.filter { it.id !in existingIds }
                    current.copy(
                        videos = current.videos + fresh,
                        isLoadingMore = false
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun onPageChanged(index: Int) {
        val videos = _uiState.value.videos
        val current = videos.getOrNull(index) ?: return

        resolveVideo(current, forceRefresh = false, recordHistory = true)
        prefetchWindowAround(index)
        loadMoreIfNeeded(index)
    }

    /**
     * Aggressively resolves stream URLs for the next 5 Shorts (and previous 1) in parallel,
     * and pre-downloads head bytes into Media3 SimpleCache for the next 3 Shorts.
     */
    private fun prefetchWindowAround(index: Int) {
        val videos = _uiState.value.videos
        val upcomingIndices = listOf(index + 1, index + 2, index + 3, index + 4, index + 5, index - 1)
            .filter { it in videos.indices }

        upcomingIndices.forEachIndexed { priority, targetIndex ->
            val target = videos[targetIndex]
            val shouldPreloadDiskBytes = priority < 3 // Pre-cache actual video+audio bytes for N+1, N+2, N+3
            val cachedStream = _uiState.value.resolvedStreams[target.id]
            if (cachedStream != null) {
                if (shouldPreloadDiskBytes) {
                    val quality = _uiState.value.selectedQualities[target.id]
                        ?: ShortsExtractorService.selectPreferredQuality(
                            cachedStream.qualities,
                            preferences.value.preferredQuality
                        )
                    repository.preloadVideoHead(target.id, quality)
                }
                return@forEachIndexed
            }

            viewModelScope.launch {
                prefetchSemaphore.withPermit {
                    if (_uiState.value.resolvedStreams.containsKey(target.id)) return@withPermit
                    runCatching {
                        repository.resolveStream(target.id)
                    }.onSuccess { resolved ->
                        val selected = cacheResolvedStream(resolved)
                        if (shouldPreloadDiskBytes) {
                            repository.preloadVideoHead(target.id, selected)
                        }
                    }
                }
            }
        }
    }

    fun retryVideo(video: ShortVideo) {
        resolveVideo(video, forceRefresh = true, recordHistory = false)
    }

    private fun resolveVideo(video: ShortVideo, forceRefresh: Boolean, recordHistory: Boolean) {
        val state = _uiState.value
        val existing = state.resolvedStreams[video.id]
        if (!forceRefresh && existing != null) {
            if (recordHistory) {
                recordHistoryWithMetadata(video, existing)
            }
            return
        }
        if (video.id in state.loadingStreamIds) return

        _uiState.update {
            it.copy(
                loadingStreamIds = it.loadingStreamIds + video.id,
                streamErrors = it.streamErrors - video.id
            )
        }

        viewModelScope.launch {
            runCatching {
                repository.resolveStream(video.id, forceRefresh = forceRefresh)
            }.onSuccess { resolved ->
                cacheResolvedStream(resolved)
                if (recordHistory) {
                    recordHistoryWithMetadata(video, resolved)
                }
                if (_uiState.value.videos.size <= 2 && resolved.relatedShorts.isNotEmpty()) {
                    _uiState.update { cur ->
                        val ids = cur.videos.map { it.id }.toSet()
                        val extra = resolved.relatedShorts.filter { it.id !in ids }
                        cur.copy(videos = cur.videos + extra)
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        loadingStreamIds = it.loadingStreamIds - video.id,
                        streamErrors = it.streamErrors + (video.id to (err.localizedMessage ?: "ストリームの解析に失敗しました"))
                    )
                }
            }
        }
    }

    private fun cacheResolvedStream(resolved: ResolvedStream): VideoQualityOption? {
        val preferred = preferences.value.preferredQuality
        var chosen: VideoQualityOption? = null
        _uiState.update { state ->
            val selected = state.selectedQualities[resolved.videoId]
                ?: ShortsExtractorService.selectPreferredQuality(resolved.qualities, preferred)
            chosen = selected
            val updatedVideos = state.videos.map { item ->
                if (item.id == resolved.videoId) {
                    item.copy(
                        title = resolved.title.ifBlank { item.title },
                        description = resolved.description,
                        uploaderName = resolved.uploaderName.ifBlank { item.uploaderName },
                        uploaderUrl = resolved.uploaderUrl.ifBlank { item.uploaderUrl },
                        uploaderAvatarUrl = resolved.uploaderAvatarUrl.ifBlank { item.uploaderAvatarUrl },
                        viewCount = resolved.viewCount.takeIf { it > 0 } ?: item.viewCount,
                        likeCount = resolved.likeCount.takeIf { it > 0 } ?: item.likeCount,
                        durationSeconds = resolved.durationSeconds.takeIf { it > 0 } ?: item.durationSeconds,
                        uploadDate = resolved.uploadDate.ifBlank { item.uploadDate },
                        isVerified = resolved.isVerified
                    )
                } else {
                    item
                }
            }
            state.copy(
                videos = updatedVideos,
                resolvedStreams = state.resolvedStreams + (resolved.videoId to resolved),
                loadingStreamIds = state.loadingStreamIds - resolved.videoId,
                streamErrors = state.streamErrors - resolved.videoId,
                selectedQualities = if (selected != null) {
                    state.selectedQualities + (resolved.videoId to selected)
                } else {
                    state.selectedQualities
                }
            )
        }
        return chosen
    }

    private fun recordHistoryWithMetadata(video: ShortVideo, resolved: ResolvedStream) {
        viewModelScope.launch {
            repository.recordWatchHistory(
                video.copy(
                    title = resolved.title.ifBlank { video.title },
                    uploaderName = resolved.uploaderName.ifBlank { video.uploaderName },
                    uploaderUrl = resolved.uploaderUrl.ifBlank { video.uploaderUrl },
                    uploaderAvatarUrl = resolved.uploaderAvatarUrl.ifBlank { video.uploaderAvatarUrl },
                    viewCount = resolved.viewCount.takeIf { it > 0 } ?: video.viewCount,
                    durationSeconds = resolved.durationSeconds.takeIf { it > 0 } ?: video.durationSeconds
                )
            )
        }
    }

    fun selectQualityForVideo(videoId: String, option: VideoQualityOption) {
        _uiState.update {
            it.copy(selectedQualities = it.selectedQualities + (videoId to option))
        }
        repository.preloadVideoHead(videoId, option)
    }

    fun selectSpeed(speed: Float) {
        _uiState.update { it.copy(currentSpeed = speed) }
    }

    fun setAutoAdvance(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoAdvanceNext(enabled)
        }
    }

    fun toggleYouTubeLike(video: ShortVideo) {
        if (!authState.value.isLoggedIn) return
        val currentlyLiked = video.id in _uiState.value.likedVideoIds
        val nextLiked = !currentlyLiked
        _uiState.update { state ->
            val updated = if (nextLiked) state.likedVideoIds + video.id else state.likedVideoIds - video.id
            state.copy(likedVideoIds = updated)
        }
        viewModelScope.launch {
            val ok = repository.syncLikeToYouTube(video.id, nextLiked)
            if (!ok) {
                // Revert optimistic state on failure
                _uiState.update { state ->
                    val reverted = if (currentlyLiked) state.likedVideoIds + video.id else state.likedVideoIds - video.id
                    state.copy(likedVideoIds = reverted)
                }
            }
        }
    }

    fun toggleFavorite(video: ShortVideo) {
        viewModelScope.launch {
            val enriched = enrichVideo(video)
            repository.toggleFavorite(enriched)
        }
    }

    fun ensureFavorite(video: ShortVideo) {
        viewModelScope.launch {
            repository.ensureFavorite(enrichVideo(video))
        }
        if (authState.value.isLoggedIn && video.id !in _uiState.value.likedVideoIds) {
            toggleYouTubeLike(video)
        }
    }

    fun toggleSubscribe(video: ShortVideo) {
        val enriched = enrichVideo(video)
        if (enriched.uploaderUrl.isBlank()) return
        viewModelScope.launch {
            repository.toggleSubscription(
                channelUrl = enriched.uploaderUrl,
                name = enriched.uploaderName,
                avatarUrl = enriched.uploaderAvatarUrl
            )
        }
    }

    private fun enrichVideo(video: ShortVideo): ShortVideo {
        val resolved = _uiState.value.resolvedStreams[video.id] ?: return video
        return video.copy(
            title = resolved.title.ifBlank { video.title },
            uploaderName = resolved.uploaderName.ifBlank { video.uploaderName },
            uploaderUrl = resolved.uploaderUrl.ifBlank { video.uploaderUrl },
            uploaderAvatarUrl = resolved.uploaderAvatarUrl.ifBlank { video.uploaderAvatarUrl },
            viewCount = resolved.viewCount.takeIf { it > 0 } ?: video.viewCount,
            durationSeconds = resolved.durationSeconds.takeIf { it > 0 } ?: video.durationSeconds
        )
    }

    fun openComments(videoId: String) {
        _uiState.update {
            it.copy(
                commentsState = CommentsUiState(
                    videoId = videoId,
                    isLoading = true
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.fetchComments(videoId)
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        commentsState = CommentsUiState(
                            videoId = videoId,
                            comments = result.comments,
                            isLoading = false,
                            nextPage = result.nextPage
                        )
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        commentsState = CommentsUiState(
                            videoId = videoId,
                            isLoading = false,
                            error = err.localizedMessage ?: "コメントを読み込めませんでした"
                        )
                    )
                }
            }
        }
    }

    fun loadMoreComments() {
        val cs = _uiState.value.commentsState
        val videoId = cs.videoId ?: return
        val page = cs.nextPage ?: return
        if (cs.isLoading) return

        _uiState.update { it.copy(commentsState = cs.copy(isLoading = true)) }
        viewModelScope.launch {
            runCatching {
                repository.fetchMoreComments(videoId, page)
            }.onSuccess { result ->
                _uiState.update { state ->
                    val current = state.commentsState
                    if (current.videoId != videoId) return@update state
                    state.copy(
                        commentsState = current.copy(
                            comments = (current.comments + result.comments).distinctBy { it.id },
                            isLoading = false,
                            nextPage = result.nextPage
                        )
                    )
                }
            }.onFailure {
                _uiState.update { state ->
                    state.copy(commentsState = state.commentsState.copy(isLoading = false))
                }
            }
        }
    }

    fun closeComments() {
        _uiState.update { it.copy(commentsState = CommentsUiState()) }
    }

    class Factory(private val repository: ShortsRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FeedViewModel(repository) as T
        }
    }
}
