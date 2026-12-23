package com.shortsflow.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shortsflow.app.ShortsFlowApp
import com.shortsflow.app.VolumeNavDirection
import com.shortsflow.app.player.ShortsPlayerController
import com.shortsflow.app.ui.auth.GoogleLoginScreen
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
    val scope = rememberCoroutineScope()

    val playerController = remember {
        ShortsPlayerController(context.applicationContext, app.mediaCacheManager)
    }

    val feedViewModel: FeedViewModel = viewModel(factory = FeedViewModel.Factory(repository))
    val searchViewModel: SearchViewModel = viewModel(factory = SearchViewModel.Factory(repository))
    val channelViewModel: ChannelViewModel = viewModel(factory = ChannelViewModel.Factory(repository))
    val libraryViewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory(repository))
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(repository))

    val preferences by feedViewModel.preferences.collectAsState()

    var selectedDestination by remember { mutableStateOf(MainDestination.FEED) }
    var activeChannel by remember { mutableStateOf<ChannelRouteTarget?>(null) }
    var showGoogleLogin by remember { mutableStateOf(false) }
    var isFeedModalOpen by remember { mutableStateOf(false) }

    val isOverlayOpen = activeChannel != null || showGoogleLogin
    val isFeedVisible = selectedDestination == MainDestination.FEED && !isOverlayOpen

    // Enable hardware volume button navigation ONLY when Feed is visible, no modal is open, and setting is ON
    val shouldInterceptVolumeKeys = isFeedVisible && !isFeedModalOpen && preferences.volumeKeyNavigationEnabled
    LaunchedEffect(shouldInterceptVolumeKeys) {
        onVolumeKeyInterceptChanged(shouldInterceptVolumeKeys)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, isFeedVisible) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_PAUSE -> playerController.pause()
                Lifecycle.Event.ON_RESUME -> if (isFeedVisible) playerController.resume()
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
            selectedDestination = MainDestination.FEED
            feedViewModel.openDirectVideoId(id)
            onConsumeIncomingVideoId()
        }
    }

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
                        NavigationBarItem(
                            selected = selected,
                            onClick = { selectedDestination = dest },
                            icon = {
                                Icon(
                                    imageVector = dest.icon,
                                    contentDescription = dest.label
                                )
                            },
                            label = { Text(dest.label) },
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

                else -> {
                    when (selectedDestination) {
                        MainDestination.FEED -> {
                            FeedScreen(
                                viewModel = feedViewModel,
                                playerController = playerController,
                                isScreenVisible = isFeedVisible,
                                volumeNavEvents = volumeNavEvents,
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
        }
    }
}
