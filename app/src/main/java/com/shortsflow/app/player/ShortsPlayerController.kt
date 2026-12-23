package com.shortsflow.app.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.shortsflow.app.domain.model.VideoQualityOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerUiState(
    val currentVideoId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackError: String? = null,
    val playbackSpeed: Float = 1.0f,
    val isMuted: Boolean = false,
    val poolVersion: Int = 0
)

/**
 * 3-slot ExoPlayer pool (prev / current / next) backed by shared SimpleCache.
 * Pre-warms adjacent Shorts in advance so swiping starts playback with near-zero delay.
 */
@OptIn(UnstableApi::class)
class ShortsPlayerController(
    context: Context,
    private val mediaCacheManager: MediaCacheManager
) {
    private class PlayerSlot(
        val index: Int,
        val player: ExoPlayer,
        var videoId: String? = null,
        var mediaKey: String? = null,
        var lastUsedSeq: Long = 0L,
        var hasError: Boolean = false
    )

    companion object {
        private const val POOL_SIZE = 3
    }

    private val dataSourceFactory = mediaCacheManager.cacheDataSourceFactory

    private fun buildLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 2_000,
            /* maxBufferMs = */ 12_000,
            /* bufferForPlaybackMs = */ 250,
            /* bufferForPlaybackAfterRebufferMs = */ 600
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    private val slots: List<PlayerSlot> = List(POOL_SIZE) { idx ->
        val player = ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(buildLoadControl())
            .build()
            .apply {
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
            }
        PlayerSlot(index = idx, player = player)
    }

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    var onVideoEnded: (() -> Unit)? = null
    var onPlaybackError: ((String) -> Unit)? = null

    private var activeSlotIndex: Int = -1
    private var usageCounter: Long = 0L
    private var baseSpeed: Float = 1.0f

    private val slotListeners = slots.map { slot ->
        object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (slot.index == activeSlotIndex) {
                    _state.value = _state.value.copy(isPlaying = isPlaying)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (slot.index == activeSlotIndex) {
                    _state.value = _state.value.copy(
                        isBuffering = playbackState == Player.STATE_BUFFERING
                    )
                    if (playbackState == Player.STATE_ENDED &&
                        slot.player.repeatMode == Player.REPEAT_MODE_OFF
                    ) {
                        onVideoEnded?.invoke()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                slot.hasError = true
                if (slot.index == activeSlotIndex) {
                    val message = error.localizedMessage ?: "再生エラーが発生しました"
                    _state.value = _state.value.copy(playbackError = message, isBuffering = false)
                    onPlaybackError?.invoke(message)
                }
            }
        }
    }

    init {
        slots.forEachIndexed { idx, slot ->
            slot.player.addListener(slotListeners[idx])
        }
    }

    val activePlayer: ExoPlayer?
        get() = slots.getOrNull(activeSlotIndex)?.player

    /**
     * Returns the ExoPlayer currently bound to [videoId] (active OR pre-warmed adjacent slot),
     * allowing TextureView to display the already-decoded first frame while swiping.
     */
    fun playerFor(videoId: String): ExoPlayer? {
        return slots.firstOrNull { it.videoId == videoId }?.player
    }

    /**
     * Pre-warms a background ExoPlayer slot for an upcoming or previous Short so its
     * first frame is decoded and ready before the user completes the swipe.
     */
    fun prewarm(
        videoId: String,
        quality: VideoQualityOption?,
        hlsUrl: String?,
        autoAdvance: Boolean,
        speed: Float
    ) {
        val targetKey = buildMediaKey(videoId, quality, hlsUrl) ?: return
        val existing = slots.firstOrNull { it.videoId == videoId }
        if (existing != null) {
            if (existing.mediaKey == targetKey && !existing.hasError) {
                return
            }
            if (existing.index == activeSlotIndex) {
                return
            }
        }

        val slot = existing ?: pickEvictionSlot(protectedVideoId = slots.getOrNull(activeSlotIndex)?.videoId)
            ?: return

        val mediaSource = buildMediaSource(quality, hlsUrl) ?: return
        slot.videoId = videoId
        slot.mediaKey = targetKey
        slot.hasError = false
        slot.lastUsedSeq = ++usageCounter

        slot.player.apply {
            stop()
            clearMediaItems()
            repeatMode = if (autoAdvance) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            playbackParameters = PlaybackParameters(speed)
            volume = if (_state.value.isMuted) 0f else 1f
            playWhenReady = false
            setMediaSource(mediaSource)
            prepare()
        }
        notifyPoolChanged()
    }

    /**
     * Activates and plays [videoId] immediately, reusing its pre-warmed slot if available.
     */
    fun playQuality(
        videoId: String,
        quality: VideoQualityOption?,
        hlsUrl: String?,
        autoAdvance: Boolean,
        speed: Float,
        preservePosition: Boolean = false
    ) {
        val targetKey = buildMediaKey(videoId, quality, hlsUrl)
        if (targetKey == null) {
            _state.value = _state.value.copy(
                currentVideoId = videoId,
                playbackError = "再生可能なストリームが見つかりませんでした",
                isBuffering = false
            )
            return
        }

        // Pause all other slots immediately so only the active Short plays audio
        slots.forEach { slot ->
            if (slot.videoId != videoId) {
                slot.player.playWhenReady = false
                slot.player.pause()
            }
        }

        val existing = slots.firstOrNull { it.videoId == videoId }
        val targetSlot = existing ?: pickEvictionSlot(protectedVideoId = null) ?: slots.first()
        val wasSameMedia = targetSlot.videoId == videoId &&
            targetSlot.mediaKey == targetKey &&
            !targetSlot.hasError

        val savedPosition = if (preservePosition && targetSlot.videoId == videoId) {
            targetSlot.player.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }

        activeSlotIndex = targetSlot.index
        baseSpeed = speed
        targetSlot.lastUsedSeq = ++usageCounter

        if (wasSameMedia) {
            // Instant 0ms resume from pre-warmed / already-buffered slot!
            targetSlot.player.apply {
                repeatMode = if (autoAdvance) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                playbackParameters = PlaybackParameters(speed)
                volume = if (_state.value.isMuted) 0f else 1f
                if (playbackState == Player.STATE_ENDED) {
                    seekTo(0L)
                }
                playWhenReady = true
                play()
            }
            _state.value = _state.value.copy(
                currentVideoId = videoId,
                playbackError = null,
                isBuffering = targetSlot.player.playbackState == Player.STATE_BUFFERING,
                isPlaying = targetSlot.player.isPlaying,
                playbackSpeed = speed
            )
            notifyPoolChanged()
            return
        }

        val mediaSource = buildMediaSource(quality, hlsUrl)
        if (mediaSource == null) {
            _state.value = _state.value.copy(
                currentVideoId = videoId,
                playbackError = "再生可能なストリームが見つかりませんでした",
                isBuffering = false
            )
            return
        }

        targetSlot.videoId = videoId
        targetSlot.mediaKey = targetKey
        targetSlot.hasError = false

        _state.value = _state.value.copy(
            currentVideoId = videoId,
            playbackError = null,
            isBuffering = true,
            playbackSpeed = speed
        )

        targetSlot.player.apply {
            stop()
            clearMediaItems()
            repeatMode = if (autoAdvance) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            playbackParameters = PlaybackParameters(speed)
            volume = if (_state.value.isMuted) 0f else 1f
            setMediaSource(mediaSource)
            if (savedPosition > 0L) {
                seekTo(savedPosition)
            }
            prepare()
            playWhenReady = true
        }
        notifyPoolChanged()
    }

    private fun pickEvictionSlot(protectedVideoId: String?): PlayerSlot? {
        val candidates = slots.filter { slot ->
            slot.index != activeSlotIndex && (protectedVideoId == null || slot.videoId != protectedVideoId)
        }
        return candidates.firstOrNull { it.videoId == null }
            ?: candidates.minByOrNull { it.lastUsedSeq }
    }

    private fun buildMediaKey(videoId: String, quality: VideoQualityOption?, hlsUrl: String?): String? {
        val url = quality?.videoUrl ?: hlsUrl
        return if (url.isNullOrBlank()) null else "$videoId:$url"
    }

    private fun buildMediaSource(quality: VideoQualityOption?, hlsUrl: String?): MediaSource? {
        return when {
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
    }

    private fun notifyPoolChanged() {
        _state.value = _state.value.copy(poolVersion = _state.value.poolVersion + 1)
    }

    fun togglePlayPause(): Boolean {
        val player = activePlayer ?: return false
        return if (player.isPlaying) {
            player.pause()
            false
        } else {
            player.play()
            true
        }
    }

    fun pause() {
        slots.forEach { slot ->
            slot.player.playWhenReady = false
            slot.player.pause()
        }
    }

    fun resume() {
        val player = activePlayer ?: return
        if (_state.value.currentVideoId != null && _state.value.playbackError == null) {
            player.playWhenReady = true
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        activePlayer?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun setAutoAdvance(enabled: Boolean) {
        val mode = if (enabled) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        slots.forEach { it.player.repeatMode = mode }
    }

    fun setBaseSpeed(speed: Float) {
        baseSpeed = speed
        slots.forEach { it.player.playbackParameters = PlaybackParameters(speed) }
        _state.value = _state.value.copy(playbackSpeed = speed)
    }

    fun setTemporarySpeedBoost(boosted: Boolean) {
        val target = if (boosted) 2.0f else baseSpeed
        activePlayer?.playbackParameters = PlaybackParameters(target)
        _state.value = _state.value.copy(playbackSpeed = target)
    }

    fun toggleMute() {
        val nextMuted = !_state.value.isMuted
        val vol = if (nextMuted) 0f else 1f
        slots.forEach { it.player.volume = vol }
        _state.value = _state.value.copy(isMuted = nextMuted)
    }

    fun release() {
        slots.forEachIndexed { idx, slot ->
            slot.player.removeListener(slotListeners[idx])
            slot.player.release()
        }
    }
}
