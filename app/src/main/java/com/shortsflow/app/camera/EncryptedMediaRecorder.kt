package com.shortsflow.app.camera

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaRecorder
import android.os.Build
import android.view.Surface
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware zero-copy MP4 recorder backed by Android MediaRecorder + VideoSource.SURFACE.
 * Receives frames directly from the Camera2 ISP via a second capture output Surface
 * (simultaneously with WebRTC preview/streaming), encoding H.264 High Profile at high bitrate
 * with hardware A/V sync, then hands the finalized MP4 off for SFENC v1 hybrid PQ encryption.
 */
class EncryptedMediaRecorder(
    private val context: Context,
    private val outputMp4File: File,
    private val width: Int,
    private val height: Int,
    private val bitrateBps: Int,
    private val fps: Int,
    private val orientationHint: Int,
    private val recordAudio: Boolean
) {
    private val isStarted = AtomicBoolean(false)
    private var recorder: MediaRecorder? = null

    /**
     * Configures and prepares the hardware MediaRecorder and returns its input [Surface]
     * to be attached to the Camera2 capture session before calling [startRecording].
     */
    fun prepare(): Surface {
        // First try with explicit H.264 High Profile for maximum clarity per bit;
        // fall back cleanly to default profile if an OEM codec rejects explicit profile/level.
        return try {
            prepareInternal(useHighProfile = true)
        } catch (_: Throwable) {
            releaseInternal()
            outputMp4File.delete()
            prepareInternal(useHighProfile = false)
        }
    }

    private fun prepareInternal(useHighProfile: Boolean): Surface {
        val mr = createMediaRecorder()
        recorder = mr

        if (recordAudio) {
            mr.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
        }
        mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setOutputFile(outputMp4File.absolutePath)

        mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        mr.setVideoSize(width, height)
        mr.setVideoFrameRate(fps)
        mr.setVideoEncodingBitRate(bitrateBps)

        if (useHighProfile) {
            val level = when {
                width >= 1920 || height >= 1080 -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
                width >= 1280 || height >= 720 -> MediaCodecInfo.CodecProfileLevel.AVCLevel32
                else -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
            }
            mr.setVideoEncodingProfileLevel(
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                level
            )
        }

        if (recordAudio) {
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(48_000)
            mr.setAudioChannels(1)
        }

        val normalizedHint = ((orientationHint % 360) + 360) % 360
        mr.setOrientationHint(
            when (normalizedHint) {
                0, 90, 180, 270 -> normalizedHint
                else -> 0
            }
        )

        mr.prepare()
        return mr.surface
    }

    fun startRecording() {
        val mr = recorder ?: error("MediaRecorder not prepared")
        if (isStarted.compareAndSet(false, true)) {
            mr.start()
        }
    }

    /**
     * Stops the hardware recorder and finalizes the MP4 container.
     * Caller MUST detach the Surface from Camera2 BEFORE invoking this method.
     */
    fun stopAndFinalize(): Boolean {
        val wasStarted = isStarted.compareAndSet(true, false)
        val mr = recorder
        if (wasStarted && mr != null) {
            runCatching { mr.stop() }
        }
        releaseInternal()
        return outputMp4File.exists() && outputMp4File.length() > 1024L
    }

    fun abortAndRelease() {
        isStarted.set(false)
        releaseInternal()
        outputMp4File.delete()
    }

    private fun releaseInternal() {
        val mr = recorder
        recorder = null
        if (mr != null) {
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
    }

    @Suppress("DEPRECATION")
    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }
    }
}
