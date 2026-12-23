package com.shortsflow.app.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.shortsflow.app.data.extractor.NewPipeDownloader
import com.shortsflow.app.domain.model.VideoQualityOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

data class PlayerUiState(
    val currentVideoId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackError: String? = null,
    val playbackSpeed: Float = 1.0f,
    val isMuted: Boolean = false
)

@OptIn(UnstableApi::class)
class ShortsPlayerController(
    context: Context,
    okHttpClient: OkHttpClient
) {
    private val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        .setUserAgent(NewPipeDownloader.USER_AGENT)

    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 3_000,
            /* maxBufferMs = */ 15_000,
            /* bufferForPlaybackMs = */ 800,
            /* bufferForPlaybackAfterRebufferMs = */ 1_500
        )
        .build()

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setLoadControl(loadControl)
        .build()
        .apply {
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
        }

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    var onVideoEnded: (() -> Unit)? = null
    var onPlaybackError: ((String) -> Unit)? = null

    private var activeVideoId: String? = null
    private var activeQualityKey: String? = null
    private var baseSpeed: Float = 1.0f

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.value = _state.value.copy(
                isBuffering = playbackState == Player.STATE_BUFFERING
            )
            if (playbackState == Player.STATE_ENDED && exoPlayer.repeatMode == Player.REPEAT_MODE_OFF) {
                onVideoEnded?.invoke()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val message = error.localizedMessage ?: "再生エラーが発生しました"
            _state.value = _state.value.copy(playbackError = message, isBuffering = false)
            onPlaybackError?.invoke(message)
        }
    }

    init {
        exoPlayer.addListener(listener)
    }

    fun playQuality(
        videoId: String,
        quality: VideoQualityOption?,
        hlsUrl: String?,
        autoAdvance: Boolean,
        speed: Float,
        preservePosition: Boolean = false
    ) {
        val targetKey = "${videoId}:${quality?.videoUrl ?: hlsUrl.orEmpty()}"
        if (activeVideoId == videoId && activeQualityKey == targetKey && _state.value.playbackError == null) {
            setAutoAdvance(autoAdvance)
            setBaseSpeed(speed)
            if (!exoPlayer.isPlaying && exoPlayer.playbackState != Player.STATE_IDLE) {
                exoPlayer.play()
            }
            return
        }

        val savedPosition = if (preservePosition && activeVideoId == videoId) {
            exoPlayer.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }

        activeVideoId = videoId
        activeQualityKey = targetKey
        _state.value = _state.value.copy(
            currentVideoId = videoId,
            playbackError = null,
            isBuffering = true
        )

        setAutoAdvance(autoAdvance)
        setBaseSpeed(speed)

        val mediaSource = when {
            quality != null && quality.isVideoOnly && !quality.audioUrl.isNullOrBlank() -> {
                val videoSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(quality.videoUrl))
                val audioSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(quality.audioUrl))
                MergingMediaSource(videoSource, audioSource)
            }
            quality != null -> {
                ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(quality.videoUrl))
            }
            !hlsUrl.isNullOrBlank() -> {
                HlsMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(hlsUrl))
            }
            else -> null
        }

        if (mediaSource == null) {
            _state.value = _state.value.copy(
                playbackError = "再生可能なストリームが見つかりませんでした",
                isBuffering = false
            )
            return
        }

        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.setMediaSource(mediaSource)
        if (savedPosition > 0L) {
            exoPlayer.seekTo(savedPosition)
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun togglePlayPause(): Boolean {
        return if (exoPlayer.isPlaying) {
            exoPlayer.pause()
            false
        } else {
            exoPlayer.play()
            true
        }
    }

    fun pause() {
        exoPlayer.pause()
    }

    fun resume() {
        if (activeVideoId != null && _state.value.playbackError == null) {
            exoPlayer.play()
        }
    }

    fun seekTo(positionMs: Long) {
        exoPlayer.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun setAutoAdvance(enabled: Boolean) {
        exoPlayer.repeatMode = if (enabled) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
    }

    fun setBaseSpeed(speed: Float) {
        baseSpeed = speed
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        _state.value = _state.value.copy(playbackSpeed = speed)
    }

    fun setTemporarySpeedBoost(boosted: Boolean) {
        val target = if (boosted) 2.0f else baseSpeed
        exoPlayer.playbackParameters = PlaybackParameters(target)
        _state.value = _state.value.copy(playbackSpeed = target)
    }

    fun toggleMute() {
        val nextMuted = !_state.value.isMuted
        exoPlayer.volume = if (nextMuted) 0f else 1f
        _state.value = _state.value.copy(isMuted = nextMuted)
    }

    fun clearActiveVideo() {
        activeVideoId = null
        activeQualityKey = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        _state.value = _state.value.copy(currentVideoId = null, isPlaying = false, isBuffering = false)
    }

    fun release() {
        exoPlayer.removeListener(listener)
        exoPlayer.release()
    }
}
