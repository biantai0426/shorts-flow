package com.shortsflow.app.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records WebRTC VideoFrames (H.264) + optional microphone audio (AAC) simultaneously while
 * streaming live, writing to a temporary MP4 file that is then encrypted into SFENC v1.
 *
 * Lazily initializes MediaCodec from the exact first incoming VideoFrame dimensions and uses
 * the hardware codec's actual input ByteBuffer capacity alongside getInputImage() so hardware
 * stride/slice-height padding never corrupts chroma planes.
 */
class EncryptedMediaRecorder(
    private val outputMp4File: File,
    private val width: Int,
    private val height: Int,
    private val bitrateBps: Int,
    private val fps: Int,
    private val recordAudio: Boolean
) : VideoSink {

    private val isRecording = AtomicBoolean(false)
    private val muxerLock = Any()

    private val videoExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SfVideoEncThread")
    }
    private var audioThread: Thread? = null

    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var hasAudioTrackExpected = false
    private var orientationSet = false

    private var startTimeNs = -1L
    private var encodedWidth = 0
    private var encodedHeight = 0

    fun start() {
        if (!isRecording.compareAndSet(false, true)) return
        encodedWidth = (width / 2) * 2
        encodedHeight = (height / 2) * 2
        startTimeNs = -1L
        hasAudioTrackExpected = recordAudio

        muxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        if (recordAudio) {
            if (!startAudioPipeline()) {
                hasAudioTrackExpected = false
            }
        }
    }

    private fun ensureVideoEncoderInitialized(actualWidth: Int, actualHeight: Int): MediaCodec? {
        videoEncoder?.let { return it }
        val w = (actualWidth / 2) * 2
        val h = (actualHeight / 2) * 2
        if (w <= 0 || h <= 0) return null
        encodedWidth = w
        encodedHeight = h

        val videoFormat = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            encodedWidth,
            encodedHeight
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        videoEncoder = codec
        return codec
    }

    @SuppressLint("MissingPermission")
    private fun startAudioPipeline(): Boolean {
        return try {
            val sampleRate = 44_100
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioEncoding = AudioFormat.ENCODING_PCM_16BIT
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioEncoding)
            if (minBuf <= 0) return false

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioEncoding,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return false
            }

            val aacFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                1
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
            }

            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            audioRecord = recorder
            audioEncoder = encoder
            recorder.startRecording()

            audioThread = Thread({
                val pcm = ByteArray(minBuf)
                val info = MediaCodec.BufferInfo()
                while (isRecording.get()) {
                    val read = recorder.read(pcm, 0, pcm.size)
                    if (read > 0) {
                        feedAudioEncoder(encoder, pcm, read)
                        drainAudioEncoder(encoder, info)
                    }
                }
                drainAudioEncoder(encoder, info)
            }, "SfAudioEncThread").apply { start() }

            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun onFrame(frame: VideoFrame) {
        if (!isRecording.get()) return
        frame.retain()
        try {
            videoExecutor.execute {
                try {
                    if (isRecording.get()) {
                        encodeVideoFrame(frame)
                    }
                } catch (_: Throwable) {
                    // Ignore transient encoder errors on frame drop
                } finally {
                    frame.release()
                }
            }
        } catch (_: Throwable) {
            frame.release()
        }
    }

    private fun encodeVideoFrame(frame: VideoFrame) {
        val i420 = frame.buffer.toI420() ?: return
        try {
            val encoder = ensureVideoEncoderInitialized(i420.width, i420.height) ?: return

            if (!orientationSet) {
                orientationSet = true
                val normalizedRotation = ((frame.rotation % 360) + 360) % 360
                val validHint = when (normalizedRotation) {
                    0, 90, 180, 270 -> normalizedRotation
                    else -> 0
                }
                synchronized(muxerLock) {
                    if (!muxerStarted) {
                        runCatching { muxer?.setOrientationHint(validHint) }
                    }
                }
            }

            val inputIndex = encoder.dequeueInputBuffer(10_000L)
            if (inputIndex >= 0) {
                // Query the actual hardware-aligned input buffer size BEFORE calling getInputImage()
                val queueSize = encoder.getInputBuffer(inputIndex)?.capacity()
                    ?: (encodedWidth * encodedHeight * 3 / 2)
                val image = encoder.getInputImage(inputIndex)
                if (image != null) {
                    copyI420ToImage(i420, image, encodedWidth, encodedHeight)
                    val nowNs = System.nanoTime()
                    if (startTimeNs < 0L) startTimeNs = nowNs
                    val ptsUs = (nowNs - startTimeNs) / 1000L
                    encoder.queueInputBuffer(inputIndex, 0, queueSize, ptsUs, 0)
                } else {
                    encoder.queueInputBuffer(inputIndex, 0, 0, 0L, 0)
                }
            }
            drainVideoEncoder(encoder)
        } finally {
            i420.release()
        }
    }

    private fun copyI420ToImage(
        src: VideoFrame.I420Buffer,
        dst: Image,
        targetW: Int,
        targetH: Int
    ) {
        val planes = dst.planes
        if (planes.size < 3) return
        val copyW = minOf(src.width, targetW, dst.width)
        val copyH = minOf(src.height, targetH, dst.height)

        copyPlane(src.dataY, src.strideY, planes[0].buffer, planes[0].rowStride, planes[0].pixelStride, copyW, copyH)
        copyPlane(src.dataU, src.strideU, planes[1].buffer, planes[1].rowStride, planes[1].pixelStride, copyW / 2, copyH / 2)
        copyPlane(src.dataV, src.strideV, planes[2].buffer, planes[2].rowStride, planes[2].pixelStride, copyW / 2, copyH / 2)
    }

    private fun copyPlane(
        src: ByteBuffer,
        srcStride: Int,
        dst: ByteBuffer,
        dstRowStride: Int,
        dstPixelStride: Int,
        width: Int,
        height: Int
    ) {
        val rowBytes = ByteArray(width)
        val srcDup = src.duplicate()
        val dstDup = dst.duplicate()
        for (row in 0 until height) {
            val srcPos = row * srcStride
            if (srcPos + width > srcDup.limit()) break
            srcDup.position(srcPos)
            srcDup.get(rowBytes, 0, width)

            val dstRowStart = row * dstRowStride
            if (dstPixelStride == 1) {
                if (dstRowStart + width > dstDup.capacity()) break
                dstDup.position(dstRowStart)
                dstDup.put(rowBytes, 0, width)
            } else {
                for (col in 0 until width) {
                    val dstIdx = dstRowStart + col * dstPixelStride
                    if (dstIdx >= dstDup.capacity()) break
                    dstDup.put(dstIdx, rowBytes[col])
                }
            }
        }
    }

    private fun drainVideoEncoder(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIndex = encoder.dequeueOutputBuffer(info, 0L)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        if (videoTrackIndex < 0) {
                            videoTrackIndex = muxer?.addTrack(encoder.outputFormat) ?: -1
                            maybeStartMuxerLocked()
                        }
                    }
                }
                outIndex >= 0 -> {
                    val outBuf = encoder.getOutputBuffer(outIndex)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && videoTrackIndex >= 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer?.writeSampleData(videoTrackIndex, outBuf, info)
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
                else -> break
            }
        }
    }

    private fun feedAudioEncoder(encoder: MediaCodec, pcm: ByteArray, size: Int) {
        val inputIndex = encoder.dequeueInputBuffer(10_000L)
        if (inputIndex >= 0) {
            val inBuf = encoder.getInputBuffer(inputIndex) ?: return
            inBuf.clear()
            val toWrite = minOf(size, inBuf.remaining())
            inBuf.put(pcm, 0, toWrite)
            val nowNs = System.nanoTime()
            if (startTimeNs < 0L) startTimeNs = nowNs
            val ptsUs = (nowNs - startTimeNs) / 1000L
            encoder.queueInputBuffer(inputIndex, 0, toWrite, ptsUs, 0)
        }
    }

    private fun drainAudioEncoder(encoder: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val outIndex = encoder.dequeueOutputBuffer(info, 0L)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        if (audioTrackIndex < 0) {
                            audioTrackIndex = muxer?.addTrack(encoder.outputFormat) ?: -1
                            maybeStartMuxerLocked()
                        }
                    }
                }
                outIndex >= 0 -> {
                    val outBuf = encoder.getOutputBuffer(outIndex)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer?.writeSampleData(audioTrackIndex, outBuf, info)
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                }
                else -> break
            }
        }
    }

    private fun maybeStartMuxerLocked() {
        if (muxerStarted) return
        val videoReady = videoTrackIndex >= 0
        val audioReady = !hasAudioTrackExpected || audioTrackIndex >= 0
        if (videoReady && audioReady) {
            muxer?.start()
            muxerStarted = true
        }
    }

    /**
     * Stops recording and returns true if a valid non-empty MP4 file was finalized.
     */
    fun stopAndFinalize(): Boolean {
        if (!isRecording.compareAndSet(true, false)) {
            return outputMp4File.exists() && outputMp4File.length() > 0L
        }

        runCatching { audioThread?.join(1500L) }
        audioThread = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null

        videoExecutor.shutdown()
        runCatching { videoExecutor.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) }

        videoEncoder?.let { encoder ->
            runCatching {
                val eosIndex = encoder.dequeueInputBuffer(50_000L)
                if (eosIndex >= 0) {
                    val ptsUs = if (startTimeNs >= 0L) (System.nanoTime() - startTimeNs) / 1000L else 0L
                    encoder.queueInputBuffer(eosIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                drainVideoEncoder(encoder)
            }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
        videoEncoder = null

        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null

        synchronized(muxerLock) {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }

        return outputMp4File.exists() && outputMp4File.length() > 1024L
    }
}
