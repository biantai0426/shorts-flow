package com.shortsflow.app.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shortsflow.app.VolumeNavDirection
import com.shortsflow.app.domain.model.FeedTab
import com.shortsflow.app.player.ShortsPlayerController
import com.shortsflow.app.ui.components.CommentsBottomSheet
import com.shortsflow.app.ui.components.DirectUrlDialog
import com.shortsflow.app.ui.components.QualitySpeedSheet
import com.shortsflow.app.ui.components.ShortVideoPlayerPage
import com.shortsflow.app.ui.theme.ShortsCrimson
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

@Composable
fun FeedScreen(
    viewModel: FeedViewModel,
    playerController: ShortsPlayerController,
    isScreenVisible: Boolean,
    volumeNavEvents: SharedFlow<VolumeNavDirection>,
    onModalOpenChanged: (Boolean) -> Unit,
    onOpenChannel: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val authState by viewModel.authState.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val favoriteIds by viewModel.favoriteIds.collectAsState()
    val subscribedUrls by viewModel.subscribedUrls.collectAsState()
    val playerState by playerController.state.collectAsState()
    val scope = rememberCoroutineScope()

    var showUrlDialog by remember { mutableStateOf(false) }
    var controlsSheetVideoId by remember { mutableStateOf<String?>(null) }

    val hasAnyModal = showUrlDialog || controlsSheetVideoId != null || uiState.commentsState.videoId != null
    LaunchedEffect(hasAnyModal) {
        onModalOpenChanged(hasAnyModal)
    }

    LaunchedEffect(isScreenVisible) {
        if (isScreenVisible) {
            playerController.resume()
        } else {
            playerController.pause()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when {
            uiState.isLoadingFeed -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(color = ShortsCrimson)
                    Text(
                        text = "Shorts を読み込み中...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }

            uiState.videos.isEmpty() -> {
                EmptyFeedState(
                    tab = uiState.selectedTab,
                    errorMessage = uiState.feedError,
                    onRetry = { viewModel.refreshFeed() },
                    onSwitchToForYou = { viewModel.selectTab(FeedTab.FOR_YOU) },
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            else -> {
                key(uiState.queueVersion) {
                    val pagerState = rememberPagerState(
                        initialPage = uiState.initialScrollIndex.coerceIn(0, (uiState.videos.size - 1).coerceAtLeast(0)),
                        pageCount = { uiState.videos.size }
                    )

                    // Handle Volume Up (previous) / Volume Down (next) hardware button events
                    LaunchedEffect(pagerState, uiState.videos.size, isScreenVisible) {
                        if (!isScreenVisible) return@LaunchedEffect
                        volumeNavEvents.collect { direction ->
                            val target = when (direction) {
                                VolumeNavDirection.PREVIOUS -> (pagerState.currentPage - 1).coerceAtLeast(0)
                                VolumeNavDirection.NEXT -> (pagerState.currentPage + 1).coerceAtMost((uiState.videos.size - 1).coerceAtLeast(0))
                            }
                            if (target != pagerState.currentPage) {
                                pagerState.animateScrollToPage(target)
                            }
                        }
                    }

                    // Wire auto-advance callback
                    DisposableEffect(pagerState, uiState.videos.size) {
                        playerController.onVideoEnded = {
                            val nextPage = pagerState.currentPage + 1
                            if (nextPage < uiState.videos.size) {
                                scope.launch {
                                    pagerState.animateScrollToPage(nextPage)
                                }
                            }
                        }
                        onDispose {
                            playerController.onVideoEnded = null
                        }
                    }

                    // Trigger prefetch & stream resolution IMMEDIATELY on currentPage change (not waiting for settledPage!)
                    LaunchedEffect(pagerState.currentPage, uiState.videos.size) {
                        viewModel.onPageChanged(pagerState.currentPage)
                    }

                    // Activate current Short immediately
                    val activeVideo = uiState.videos.getOrNull(pagerState.currentPage)
                    val activeResolved = activeVideo?.let { uiState.resolvedStreams[it.id] }
                    val activeQuality = activeVideo?.let { uiState.selectedQualities[it.id] }

                    LaunchedEffect(
                        activeVideo?.id,
                        activeResolved?.videoId,
                        activeQuality?.videoUrl,
                        preferences.autoAdvanceNext,
                        uiState.currentSpeed,
                        isScreenVisible
                    ) {
                        if (!isScreenVisible) {
                            playerController.pause()
                            return@LaunchedEffect
                        }
                        if (activeVideo != null && activeResolved != null) {
                            playerController.playQuality(
                                videoId = activeVideo.id,
                                quality = activeQuality,
                                hlsUrl = activeResolved.hlsUrl,
                                autoAdvance = preferences.autoAdvanceNext,
                                speed = uiState.currentSpeed,
                                preservePosition = playerState.currentVideoId == activeVideo.id
                            )
                        }
                    }

                    // Pre-warm NEXT (N+1) and PREVIOUS (N-1) ExoPlayer slots in the 3-slot pool
                    // so first frames are already decoded in RAM before the user swipes!
                    val nextVideo = uiState.videos.getOrNull(pagerState.currentPage + 1)
                    val nextResolved = nextVideo?.let { uiState.resolvedStreams[it.id] }
                    val nextQuality = nextVideo?.let { uiState.selectedQualities[it.id] }

                    LaunchedEffect(
                        nextVideo?.id,
                        nextResolved?.videoId,
                        nextQuality?.videoUrl,
                        isScreenVisible
                    ) {
                        if (isScreenVisible && nextVideo != null && nextResolved != null) {
                            playerController.prewarm(
                                videoId = nextVideo.id,
                                quality = nextQuality,
                                hlsUrl = nextResolved.hlsUrl,
                                autoAdvance = preferences.autoAdvanceNext,
                                speed = uiState.currentSpeed
                            )
                        }
                    }

                    val prevVideo = uiState.videos.getOrNull(pagerState.currentPage - 1)
                    val prevResolved = prevVideo?.let { uiState.resolvedStreams[it.id] }
                    val prevQuality = prevVideo?.let { uiState.selectedQualities[it.id] }

                    LaunchedEffect(
                        prevVideo?.id,
                        prevResolved?.videoId,
                        prevQuality?.videoUrl,
                        isScreenVisible
                    ) {
                        if (isScreenVisible && prevVideo != null && prevResolved != null) {
                            playerController.prewarm(
                                videoId = prevVideo.id,
                                quality = prevQuality,
                                hlsUrl = prevResolved.hlsUrl,
                                autoAdvance = preferences.autoAdvanceNext,
                                speed = uiState.currentSpeed
                            )
                        }
                    }

                    VerticalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize()
                    ) { pageIndex ->
                        val video = uiState.videos[pageIndex]
                        val resolved = uiState.resolvedStreams[video.id]
                        val selectedQuality = uiState.selectedQualities[video.id]
                        val isActive = isScreenVisible && pagerState.currentPage == pageIndex
                        val isAdjacent = isScreenVisible && kotlin.math.abs(pagerState.currentPage - pageIndex) <= 1
                        val effectiveUploaderUrl = resolved?.uploaderUrl?.ifBlank { video.uploaderUrl } ?: video.uploaderUrl

                        ShortVideoPlayerPage(
                            video = video,
                            resolvedStream = resolved,
                            selectedQuality = selectedQuality,
                            isActive = isActive,
                            isPrewarmedVisible = isAdjacent,
                            isLoadingStream = video.id in uiState.loadingStreamIds,
                            streamError = uiState.streamErrors[video.id],
                            isFavorite = video.id in favoriteIds,
                            isLoggedIn = authState.isLoggedIn,
                            isYouTubeLiked = video.id in uiState.likedVideoIds,
                            isSubscribed = effectiveUploaderUrl.isNotBlank() && effectiveUploaderUrl in subscribedUrls,
                            showSeekBar = preferences.showSeekBarAlways,
                            playerController = playerController,
                            playerState = playerState,
                            onRetry = { viewModel.retryVideo(video) },
                            onToggleYouTubeLike = { viewModel.toggleYouTubeLike(video) },
                            onToggleFavorite = { viewModel.toggleFavorite(video) },
                            onDoubleTapFavorite = { viewModel.ensureFavorite(video) },
                            onToggleSubscribe = { viewModel.toggleSubscribe(video) },
                            onOpenChannel = onOpenChannel,
                            onOpenComments = { viewModel.openComments(video.id) },
                            onOpenControlsSheet = { controlsSheetVideoId = video.id }
                        )
                    }
                }
            }
        }

        // Top floating bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (uiState.customQueueTitle != null) {
                Surface(
                    color = Color(0x88000000),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clickable { viewModel.exitCustomQueue() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "フィードに戻る",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = uiState.customQueueTitle.orEmpty(),
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White
                        )
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FeedTab.entries.forEach { tab ->
                        val selected = uiState.selectedTab == tab
                        Surface(
                            onClick = { viewModel.selectTab(tab) },
                            color = if (selected) ShortsCrimson else Color(0x66000000),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = { showUrlDialog = true },
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0x66000000))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = "URLから再生",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (uiState.customQueueTitle == null) {
                    IconButton(
                        onClick = { viewModel.refreshFeed() },
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "更新",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    if (showUrlDialog) {
        DirectUrlDialog(
            onDismiss = { showUrlDialog = false },
            onPlayVideoId = { videoId -> viewModel.openDirectVideoId(videoId) }
        )
    }

    val commentsState = uiState.commentsState
    if (commentsState.videoId != null) {
        CommentsBottomSheet(
            comments = commentsState.comments,
            isLoading = commentsState.isLoading,
            errorMessage = commentsState.error,
            hasMore = commentsState.nextPage != null,
            onLoadMore = { viewModel.loadMoreComments() },
            onDismiss = { viewModel.closeComments() }
        )
    }

    val sheetVideoId = controlsSheetVideoId
    if (sheetVideoId != null) {
        val resolved = uiState.resolvedStreams[sheetVideoId]
        val video = uiState.videos.firstOrNull { it.id == sheetVideoId }
        QualitySpeedSheet(
            videoUrl = video?.shortsUrl ?: "https://www.youtube.com/shorts/$sheetVideoId",
            qualities = resolved?.qualities.orEmpty(),
            selectedQuality = uiState.selectedQualities[sheetVideoId],
            currentSpeed = uiState.currentSpeed,
            autoAdvanceNext = preferences.autoAdvanceNext,
            onSelectQuality = { option -> viewModel.selectQualityForVideo(sheetVideoId, option) },
            onSelectSpeed = { speed ->
                viewModel.selectSpeed(speed)
                playerController.setBaseSpeed(speed)
            },
            onToggleAutoAdvance = { enabled ->
                viewModel.setAutoAdvance(enabled)
                playerController.setAutoAdvance(enabled)
            },
            onDismiss = { controlsSheetVideoId = null }
        )
    }
}

@Composable
private fun EmptyFeedState(
    tab: FeedTab,
    errorMessage: String?,
    onRetry: () -> Unit,
    onSwitchToForYou: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (tab == FeedTab.FOLLOWING && errorMessage == null) {
            Icon(
                imageVector = Icons.Rounded.Subscriptions,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.size(48.dp)
            )
            Text(
                text = "フォロー中のチャンネルがありません",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Text(
                text = "チャンネルをフォローするか、設定から Google ログインすると登録チャンネルの最新 Shorts が表示されます。",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onSwitchToForYou,
                colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
            ) {
                Text("おすすめを見る")
            }
        } else {
            Text(
                text = errorMessage ?: "動画が見つかりませんでした",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("再読み込み")
            }
        }
    }
}
