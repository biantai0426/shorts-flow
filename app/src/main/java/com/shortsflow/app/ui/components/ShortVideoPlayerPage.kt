package com.shortsflow.app.ui.components

import android.content.Intent
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.shortsflow.app.domain.model.ResolvedStream
import com.shortsflow.app.domain.model.ShortVideo
import com.shortsflow.app.domain.model.VideoQualityOption
import com.shortsflow.app.player.PlayerUiState
import com.shortsflow.app.player.ShortsPlayerController
import com.shortsflow.app.ui.theme.ShortsCrimson
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun ShortVideoPlayerPage(
    video: ShortVideo,
    resolvedStream: ResolvedStream?,
    selectedQuality: VideoQualityOption?,
    isActive: Boolean,
    isLoadingStream: Boolean,
    streamError: String?,
    isFavorite: Boolean,
    isSubscribed: Boolean,
    showSeekBar: Boolean,
    playerController: ShortsPlayerController,
    playerState: PlayerUiState,
    onRetry: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDoubleTapFavorite: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onOpenChannel: (String, String) -> Unit,
    onOpenComments: () -> Unit,
    onOpenControlsSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showDescriptionExpanded by remember(video.id) { mutableStateOf(false) }
    var isSpeedBoosted by remember(video.id) { mutableStateOf(false) }
    var tapIndicatorPlaying by remember { mutableStateOf<Boolean?>(null) }
    var showDoubleTapHeart by remember { mutableStateOf(false) }
    val heartScale = remember { Animatable(0f) }

    // Seek bar progress polling only while active
    var currentPosMs by remember(video.id) { mutableLongStateOf(0L) }
    var durationMs by remember(video.id) { mutableLongStateOf(0L) }
    var isScrubbing by remember(video.id) { mutableStateOf(false) }
    var scrubProgress by remember(video.id) { mutableFloatStateOf(0f) }

    LaunchedEffect(isActive, video.id) {
        if (!isActive) return@LaunchedEffect
        while (true) {
            if (!isScrubbing && playerState.currentVideoId == video.id) {
                val dur = playerController.exoPlayer.duration.coerceAtLeast(0L)
                val pos = playerController.exoPlayer.currentPosition.coerceAtLeast(0L)
                durationMs = dur
                currentPosMs = pos
            }
            delay(200)
        }
    }

    LaunchedEffect(tapIndicatorPlaying) {
        if (tapIndicatorPlaying != null) {
            delay(550)
            tapIndicatorPlaying = null
        }
    }

    LaunchedEffect(showDoubleTapHeart) {
        if (showDoubleTapHeart) {
            heartScale.snapTo(0.4f)
            heartScale.animateTo(1.25f, tween(180))
            heartScale.animateTo(1.0f, tween(120))
            delay(450)
            showDoubleTapHeart = false
        }
    }

    val effectiveTitle = resolvedStream?.title?.ifBlank { video.title } ?: video.title
    val effectiveDescription = resolvedStream?.description?.ifBlank { video.description } ?: video.description
    val effectiveUploader = resolvedStream?.uploaderName?.ifBlank { video.uploaderName } ?: video.uploaderName
    val effectiveUploaderUrl = resolvedStream?.uploaderUrl?.ifBlank { video.uploaderUrl } ?: video.uploaderUrl
    val effectiveAvatar = resolvedStream?.uploaderAvatarUrl?.ifBlank { video.uploaderAvatarUrl } ?: video.uploaderAvatarUrl
    val effectiveViews = resolvedStream?.viewCount?.takeIf { it > 0 } ?: video.viewCount
    val effectiveLikes = resolvedStream?.likeCount?.takeIf { it > 0 } ?: video.likeCount
    val effectiveDate = resolvedStream?.uploadDate?.ifBlank { video.uploadDate } ?: video.uploadDate
    val effectiveVerified = resolvedStream?.isVerified ?: video.isVerified

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // 1) Thumbnail backdrop (prevents black flash while swiping or buffering)
        AsyncImage(
            model = video.thumbnailUrl.ifBlank { video.fallbackThumbnailUrl },
            contentDescription = effectiveTitle,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        // 2) Active Media3 PlayerView surface
        if (isActive) {
            var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

            DisposableEffect(playerController) {
                onDispose {
                    playerViewRef?.player = null
                }
            }

            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        player = playerController.exoPlayer
                        playerViewRef = this
                    }
                },
                update = { view ->
                    if (view.player !== playerController.exoPlayer) {
                        view.player = playerController.exoPlayer
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // 3) Gesture layer: single tap play/pause, double tap bookmark, hold for 2x speed
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(video.id, isActive) {
                    var longPressTriggered = false
                    detectTapGestures(
                        onTap = {
                            if (isActive) {
                                val nowPlaying = playerController.togglePlayPause()
                                tapIndicatorPlaying = nowPlaying
                            }
                        },
                        onDoubleTap = {
                            onDoubleTapFavorite()
                            showDoubleTapHeart = true
                        },
                        onLongPress = {
                            if (isActive) {
                                longPressTriggered = true
                                isSpeedBoosted = true
                                playerController.setTemporarySpeedBoost(true)
                            }
                        },
                        onPress = {
                            try {
                                tryAwaitRelease()
                            } finally {
                                if (longPressTriggered) {
                                    longPressTriggered = false
                                    isSpeedBoosted = false
                                    playerController.setTemporarySpeedBoost(false)
                                }
                            }
                        }
                    )
                }
        )

        // 4) Top & bottom subtle gradient scrims for readability
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x99000000), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(290.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xCC000000), Color(0xF0000000))
                    )
                )
        )

        // 5) Hold-to-2x-speed pill indicator
        AnimatedVisibility(
            visible = isSpeedBoosted,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 104.dp)
        ) {
            Surface(
                color = Color(0xCC121218),
                shape = RoundedCornerShape(999.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = ShortsCrimson,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "2.0x 早送り再生中",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
            }
        }

        // 6) Center play/pause animated feedback
        AnimatedVisibility(
            visible = tapIndicatorPlaying != null || (isActive && !playerState.isPlaying && !isLoadingStream && !playerState.isBuffering && streamError == null && playerState.playbackError == null && playerState.currentVideoId == video.id),
            enter = fadeIn(tween(120)) + scaleIn(tween(120), initialScale = 0.8f),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color(0x88000000)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (tapIndicatorPlaying == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(40.dp)
                )
            }
        }

        // 7) Double-tap crimson heart animation
        if (showDoubleTapHeart) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = null,
                tint = ShortsCrimson,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(96.dp)
                    .graphicsLayer(
                        scaleX = heartScale.value,
                        scaleY = heartScale.value
                    )
            )
        }

        // 8) Loading indicator while resolving or buffering
        if (isActive && (isLoadingStream || (playerState.isBuffering && playerState.currentVideoId == video.id)) && streamError == null && playerState.playbackError == null) {
            CircularProgressIndicator(
                color = ShortsCrimson,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(42.dp)
            )
        }

        // 9) Error overlay with retry
        val combinedError = streamError ?: if (playerState.currentVideoId == video.id) playerState.playbackError else null
        if (isActive && combinedError != null) {
            Surface(
                color = Color(0xDD16161E),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "動画を読み込めませんでした",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Text(
                        text = combinedError,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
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
                        Text("再試行")
                    }
                }
            }
        }

        // 10) Right-side floating action rail
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = if (showSeekBar) 60.dp else 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Channel avatar
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(enabled = effectiveUploaderUrl.isNotBlank()) {
                        onOpenChannel(effectiveUploaderUrl, effectiveUploader)
                    },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = effectiveAvatar.ifBlank { video.fallbackThumbnailUrl },
                    contentDescription = effectiveUploader,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, Color.White, CircleShape)
                        .background(Color(0xFF282834))
                )
            }

            ActionRailButton(
                icon = if (isFavorite) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                label = if (effectiveLikes > 0) Formatters.formatCount(effectiveLikes) else if (isFavorite) "保存済" else "保存",
                tint = if (isFavorite) ShortsCrimson else Color.White,
                onClick = onToggleFavorite
            )

            ActionRailButton(
                icon = Icons.Rounded.ChatBubbleOutline,
                label = "コメント",
                tint = Color.White,
                onClick = onOpenComments
            )

            ActionRailButton(
                icon = Icons.Rounded.Tune,
                label = selectedQuality?.label ?: Formatters.formatSpeed(playerState.playbackSpeed),
                tint = Color.White,
                onClick = onOpenControlsSheet
            )

            ActionRailButton(
                icon = if (playerState.isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                label = if (playerState.isMuted) "ミュート" else "音声",
                tint = if (playerState.isMuted) Color(0xFFFF9F0A) else Color.White,
                onClick = { playerController.toggleMute() }
            )

            ActionRailButton(
                icon = Icons.Rounded.Share,
                label = "共有",
                tint = Color.White,
                onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, effectiveTitle)
                        putExtra(Intent.EXTRA_TEXT, "$effectiveTitle\n${video.shortsUrl}")
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Shortを共有"))
                }
            )
        }

        // 11) Bottom-left channel info & expandable title/description
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.78f)
                .padding(start = 16.dp, bottom = if (showSeekBar) 56.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (effectiveUploader.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = effectiveUploaderUrl.isNotBlank()) {
                                onOpenChannel(effectiveUploaderUrl, effectiveUploader)
                            }
                            .padding(vertical = 2.dp)
                    ) {
                        Text(
                            text = effectiveUploader,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (effectiveVerified) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.Verified,
                                contentDescription = "認証済み",
                                tint = Color(0xFF64D2FF),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    if (effectiveUploaderUrl.isNotBlank()) {
                        Surface(
                            onClick = onToggleSubscribe,
                            color = if (isSubscribed) Color(0x44FFFFFF) else ShortsCrimson,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                if (isSubscribed) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = if (isSubscribed) "フォロー中" else "フォロー",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showDescriptionExpanded = !showDescriptionExpanded }
            ) {
                Text(
                    text = effectiveTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = Color.White,
                    maxLines = if (showDescriptionExpanded) 8 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (showDescriptionExpanded && effectiveDescription.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = effectiveDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Meta line: views, upload date, active speed pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (effectiveViews > 0) {
                    Text(
                        text = "${Formatters.formatCount(effectiveViews)} 回視聴",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
                if (effectiveDate.isNotBlank()) {
                    Text(
                        text = effectiveDate,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                }
                if (playerState.playbackSpeed != 1.0f && isActive) {
                    Surface(
                        color = Color(0x66FF2D55),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = Formatters.formatSpeed(playerState.playbackSpeed),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        // 12) Bottom interactive seek bar
        if (showSeekBar && isActive && durationMs > 0L) {
            val sliderValue = if (isScrubbing) {
                scrubProgress
            } else {
                (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                if (isScrubbing) {
                    val previewMs = (scrubProgress * durationMs).toLong()
                    Surface(
                        color = Color(0xCC121218),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text(
                            text = "${Formatters.formatDurationMs(previewMs)} / ${Formatters.formatDurationMs(durationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Slider(
                    value = sliderValue,
                    onValueChange = { value ->
                        isScrubbing = true
                        scrubProgress = value
                    },
                    onValueChangeFinished = {
                        val targetMs = (scrubProgress * durationMs).toLong()
                        playerController.seekTo(targetMs)
                        currentPosMs = targetMs
                        isScrubbing = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = ShortsCrimson,
                        activeTrackColor = ShortsCrimson,
                        inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                )
            }
        }
    }
}

@Composable
private fun ActionRailButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color(0x55000000)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1
        )
    }
}
