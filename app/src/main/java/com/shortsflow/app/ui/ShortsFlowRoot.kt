package com.shortsflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shortsflow.app.ShortsFlowApp
import com.shortsflow.app.VolumeNavDirection
import com.shortsflow.app.camera.CameraMode
import com.shortsflow.app.player.ShortsPlayerController
import com.shortsflow.app.ui.auth.GoogleLoginScreen
import com.shortsflow.app.ui.camera.CameraScreen
import com.shortsflow.app.ui.camera.CameraViewModel
import com.shortsflow.app.ui.camera.WebRtcVideoView
import com.shortsflow.app.ui.camera.formatCameraElapsed
import com.shortsflow.app.ui.channel.ChannelScreen
import com.shortsflow.app.ui.channel.ChannelViewModel
import com.shortsflow.app.ui.feed.FeedScreen
import com.shortsflow.app.ui.feed.FeedViewModel
import com.shortsflow.app.ui.library.LibraryScreen
import com.shortsflow.app.ui.library.LibraryViewModel
import com.shortsflow.app.ui.search.SearchScreen
import com.shortsflow.app.ui.search.SearchViewModel
import com.shortsflow.app.ui.settings.SettingsScreen
import com.shortsflow.app.ui.settings.SettingsViewModel
import com.shortsflow.app.ui.theme.ShortsCrimson
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private enum class MainDestination(
    val label: String,
    val icon: ImageVector
) {
    FEED("フィード", Icons.Rounded.PlayCircle),
    SEARCH("検索", Icons.Rounded.Search),
    LIBRARY("ライブラリ", Icons.Rounded.Bookmark),
    SETTINGS("設定", Icons.Rounded.Settings)
}

private data class ChannelRouteTarget(
    val url: String,
    val title: String
)

@Composable
fun ShortsFlowRoot(
    incomingVideoIdFlow: StateFlow<String?>,
    onConsumeIncomingVideoId: () -> Unit,
    volumeNavEvents: SharedFlow<VolumeNavDirection>,
    onVolumeKeyInterceptChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as ShortsFlowApp
    val repository = app.repository
    val cameraController = app.cameraController
    val scope = rememberCoroutineScope()

    val playerController = remember {
        ShortsPlayerController(context.applicationContext, app.mediaCacheManager)
    }

    val feedViewModel: FeedViewModel = viewModel(factory = FeedViewModel.Factory(repository))
    val searchViewModel: SearchViewModel = viewModel(factory = SearchViewModel.Factory(repository))
    val channelViewModel: ChannelViewModel = viewModel(factory = ChannelViewModel.Factory(repository))
    val libraryViewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory(repository))
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(repository))
    val cameraViewModel: CameraViewModel = viewModel(
        factory = CameraViewModel.Factory(repository, cameraController)
    )

    val preferences by feedViewModel.preferences.collectAsState()
    val cameraState by cameraViewModel.uiState.collectAsState()
    val remoteVideoTrack by cameraViewModel.remoteVideoTrack.collectAsState()

    var selectedDestination by remember { mutableStateOf(MainDestination.FEED) }
    var activeChannel by remember { mutableStateOf<ChannelRouteTarget?>(null) }
    var showGoogleLogin by remember { mutableStateOf(false) }
    var isFeedModalOpen by remember { mutableStateOf(false) }
    var isPeekingLiveCamera by remember { mutableStateOf(false) }
    var showCameraScreen by remember { mutableStateOf(false) }
    var searchLongPressHandled by remember { mutableStateOf(false) }

    val isOverlayOpen = activeChannel != null || showGoogleLogin
    val isFeedVisible = selectedDestination == MainDestination.FEED && !isOverlayOpen
    // Camera Client controls are active whenever connected to a camera (regardless of live peek)
    val isCameraClientConnected =
        !isOverlayOpen &&
            cameraState.activeMode == CameraMode.CLIENT &&
            cameraState.isClientConnected

    val feedVolumeEvents = remember { MutableSharedFlow<VolumeNavDirection>(extraBufferCapacity = 4) }

    // Route hardware volume keys to:
    // 1. Camera Client controls (Up = Record toggle, Down = Send notification) whenever connected — takes priority
    // 2. Shorts Feed navigation when Feed is visible (and enabled in settings)
    val shouldInterceptFeedVolume =
        isFeedVisible && !isFeedModalOpen && preferences.volumeKeyNavigationEnabled
    val shouldInterceptVolumeKeys = shouldInterceptFeedVolume || isCameraClientConnected

    LaunchedEffect(shouldInterceptVolumeKeys) {
        onVolumeKeyInterceptChanged(shouldInterceptVolumeKeys)
    }

    LaunchedEffect(volumeNavEvents, shouldInterceptFeedVolume, isCameraClientConnected) {
        volumeNavEvents.collect { direction ->
            when {
                isCameraClientConnected -> {
                    when (direction) {
                        VolumeNavDirection.PREVIOUS -> cameraController.handleClientVolumeUp()
                        VolumeNavDirection.NEXT -> cameraController.handleClientVolumeDown()
                    }
                }

                shouldInterceptFeedVolume -> {
                    feedVolumeEvents.tryEmit(direction)
                }
            }
        }
    }

    // Pause Shorts while peeking live camera on Feed tab long-press, resume immediately on release
    LaunchedEffect(isPeekingLiveCamera) {
        if (isPeekingLiveCamera) {
            playerController.pause()
        } else if (!isOverlayOpen) {
            playerController.resume()
        }
    }

    // Automatically close peek overlay if client disconnects
    LaunchedEffect(cameraState.isClientConnected) {
        if (!cameraState.isClientConnected && isPeekingLiveCamera) {
            isPeekingLiveCamera = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, isFeedVisible) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_PAUSE -> playerController.pause()
                Lifecycle.Event.ON_RESUME -> if (!isOverlayOpen) playerController.resume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            playerController.release()
        }
    }

    val incomingVideoId by incomingVideoIdFlow.collectAsState()
    LaunchedEffect(incomingVideoId) {
        val id = incomingVideoId
        if (!id.isNullOrBlank()) {
            activeChannel = null
            showGoogleLogin = false
            isPeekingLiveCamera = false
            selectedDestination = MainDestination.FEED
            feedViewModel.openDirectVideoId(id)
            onConsumeIncomingVideoId()
        }
    }

    val isCameraBadgeActive = cameraState.activeMode == CameraMode.STANDALONE ||
        cameraState.activeMode == CameraMode.BROADCAST ||
        cameraState.isClientConnected

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (!isOverlayOpen) {
                NavigationBar(
                    containerColor = Color(0xFF0E0E12),
                    contentColor = Color.White
                ) {
                    MainDestination.entries.forEach { dest ->
                        val selected = selectedDestination == dest
                        val itemModifier = when (dest) {
                            MainDestination.FEED -> Modifier.pointerInput(cameraState.isClientConnected) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    val holdJob = if (cameraState.isClientConnected) {
                                        scope.launch {
                                            delay(220L)
                                            isPeekingLiveCamera = true
                                        }
                                    } else {
                                        null
                                    }
                                    waitForUpOrCancellation()
                                    holdJob?.cancel()
                                    if (isPeekingLiveCamera) {
                                        isPeekingLiveCamera = false
                                    }
                                }
                            }

                            MainDestination.SEARCH -> Modifier.pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    searchLongPressHandled = false
                                    val holdJob = scope.launch {
                                        delay(400L)
                                        searchLongPressHandled = true
                                        showCameraScreen = true
                                    }
                                    waitForUpOrCancellation()
                                    holdJob.cancel()
                                }
                            }

                            else -> Modifier
                        }

                        NavigationBarItem(
                            modifier = itemModifier,
                            selected = selected,
                            onClick = {
                                if (dest == MainDestination.SEARCH && searchLongPressHandled) {
                                    searchLongPressHandled = false
                                } else if (!isPeekingLiveCamera) {
                                    showCameraScreen = false
                                    selectedDestination = dest
                                }
                            },
                            icon = {
                                if (dest == MainDestination.FEED && isCameraBadgeActive) {
                                    BadgedBox(
                                        badge = {
                                            Badge(
                                                containerColor = if (cameraState.cameraStatus.isRecording) {
                                                    Color(0xFFE53935)
                                                } else {
                                                    Color(0xFF4CD964)
                                                }
                                            )
                                        }
                                    ) {
                                        Icon(
                                            imageVector = dest.icon,
                                            contentDescription = dest.label
                                        )
                                    }
                                } else {
                                    Icon(
                                        imageVector = dest.icon,
                                        contentDescription = dest.label
                                    )
                                }
                            },
                            label = { Text(dest.label, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                selectedTextColor = Color.White,
                                indicatorColor = ShortsCrimson.copy(alpha = 0.25f),
                                unselectedIconColor = Color(0xFF8E8E9E),
                                unselectedTextColor = Color(0xFF8E8E9E)
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            when {
                showGoogleLogin -> {
                    GoogleLoginScreen(
                        onBack = { showGoogleLogin = false },
                        onCookiesCaptured = { cookieHeader ->
                            scope.launch {
                                val ok = repository.completeGoogleLogin(cookieHeader)
                                showGoogleLogin = false
                                if (ok) {
                                    feedViewModel.onAuthChanged()
                                    selectedDestination = MainDestination.FEED
                                }
                            }
                        }
                    )
                }

                activeChannel != null -> {
                    val channelTarget = activeChannel!!
                    ChannelScreen(
                        channelUrl = channelTarget.url,
                        fallbackTitle = channelTarget.title,
                        viewModel = channelViewModel,
                        onBack = { activeChannel = null },
                        onPlayShortsQueue = { title, videos, startIndex ->
                            activeChannel = null
                            selectedDestination = MainDestination.FEED
                            feedViewModel.openCustomQueue(title, videos, startIndex)
                        }
                    )
                }

                showCameraScreen -> {
                    CameraScreen(viewModel = cameraViewModel)
                }

                else -> {
                    when (selectedDestination) {
                        MainDestination.FEED -> {
                            FeedScreen(
                                viewModel = feedViewModel,
                                playerController = playerController,
                                isScreenVisible = isFeedVisible,
                                volumeNavEvents = feedVolumeEvents,
                                onModalOpenChanged = { open -> isFeedModalOpen = open },
                                onOpenChannel = { url, name ->
                                    playerController.pause()
                                    activeChannel = ChannelRouteTarget(url = url, title = name)
                                }
                            )
                        }

                        MainDestination.SEARCH -> {
                            SearchScreen(
                                viewModel = searchViewModel,
                                onPlayShortsQueue = { title, videos, startIndex ->
                                    selectedDestination = MainDestination.FEED
                                    feedViewModel.openCustomQueue(title, videos, startIndex)
                                },
                                onPlayDirectVideoId = { videoId ->
                                    selectedDestination = MainDestination.FEED
                                    feedViewModel.openDirectVideoId(videoId)
                                }
                            )
                        }

                        MainDestination.LIBRARY -> {
                            LibraryScreen(
                                viewModel = libraryViewModel,
                                onPlayShortsQueue = { title, videos, startIndex ->
                                    selectedDestination = MainDestination.FEED
                                    feedViewModel.openCustomQueue(title, videos, startIndex)
                                },
                                onOpenChannel = { url, name ->
                                    activeChannel = ChannelRouteTarget(url = url, title = name)
                                }
                            )
                        }

                        MainDestination.SETTINGS -> {
                            SettingsScreen(
                                viewModel = settingsViewModel,
                                onOpenGoogleLogin = {
                                    playerController.pause()
                                    showGoogleLogin = true
                                },
                                onLoggedOut = { feedViewModel.onAuthChanged() },
                                onRegionChanged = { feedViewModel.refreshFeed() }
                            )
                        }
                    }
                }
            }

            // Live Camera Peek Overlay while holding the Feed tab (Client Mode connected only)
            if (isPeekingLiveCamera) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (remoteVideoTrack != null) {
                        WebRtcVideoView(
                            videoTrack = remoteVideoTrack,
                            eglBaseContext = cameraViewModel.eglBaseContext,
                            mirror = false,
                            zOrderMediaOverlay = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = "ライブ映像を取得中...",
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(14.dp)
                            .align(Alignment.TopCenter),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = if (cameraState.cameraStatus.isRecording) {
                                Color(0xFFD32F2F)
                            } else {
                                Color.Black.copy(alpha = 0.72f)
                            },
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (cameraState.cameraStatus.isRecording) Color.White else Color(0xFF4CD964)
                                        )
                                )
                                Text(
                                    text = if (cameraState.cameraStatus.isRecording) {
                                        "LIVE ・ REC ${formatCameraElapsed(cameraState.cameraStatus.recordingElapsedSec)}"
                                    } else {
                                        "見守りカメラ LIVE"
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                            }
                        }

                        Surface(
                            color = Color.Black.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (cameraState.isClientConnected) "指を離すとショートに戻ります" else "指を離すとカメラ設定に戻ります",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
