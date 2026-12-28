package com.shortsflow.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.TextureBufferImpl
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class RecordingSurfaceConfig(
    val width: Int,
    val height: Int,
    val orientationHint: Int
)

/**
 * Custom WebRTC VideoCapturer backed directly by Android Camera2.
 * Supports dual-surface output so Camera2 feeds BOTH:
 * 1. WebRTC SurfaceTexture (live preview + low-latency LAN streaming)
 * 2. Optional hardware MediaRecorder Surface (zero-copy GPU-direct high-bitrate MP4 recording)
 *
 * Also provides direct hardware control over rear LED torch, low-light exposure + 15fps boost,
 * high-quality ISP noise reduction / edge enhancement / stabilization, resolution, and lens switching.
 */
class ShortsCamera2Capturer(
    private val appContext: Context,
    initialFrontCamera: Boolean = false
) : VideoCapturer {

    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var capturerObserver: CapturerObserver? = null

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var recordingSurface: Surface? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null

    @Volatile
    var isFrontCamera: Boolean = initialFrontCamera
        private set

    @Volatile
    private var requestedWidth: Int = CameraQuality.P720.width

    @Volatile
    private var requestedHeight: Int = CameraQuality.P720.height

    @Volatile
    private var requestedFps: Int = 30

    @Volatile
    private var torchEnabled: Boolean = false

    @Volatile
    private var lowLightBoost: Boolean = false

    @Volatile
    private var isStarted: Boolean = false

    @Volatile
    private var activeCameraId: String? = null

    override fun initialize(
        surfaceTextureHelper: SurfaceTextureHelper?,
        applicationContext: Context?,
        capturerObserver: CapturerObserver?
    ) {
        this.surfaceTextureHelper = surfaceTextureHelper
        this.capturerObserver = capturerObserver
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        requestedWidth = width
        requestedHeight = height
        requestedFps = framerate
        isStarted = true
        ensureCameraThread()
        cameraHandler?.post { openCameraInternal() }
    }

    override fun stopCapture() {
        isStarted = false
        recordingSurface = null
        val handler = cameraHandler
        if (handler != null) {
            val latch = CountDownLatch(1)
            handler.post {
                closeCameraInternal()
                latch.countDown()
            }
            runCatching { latch.await(2, TimeUnit.SECONDS) }
        } else {
            closeCameraInternal()
        }
        capturerObserver?.onCapturerStopped()
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        requestedWidth = width
        requestedHeight = height
        requestedFps = framerate
        if (isStarted) {
            cameraHandler?.post {
                closeCameraInternal()
                openCameraInternal()
            }
        }
    }

    override fun dispose() {
        stopCapture()
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    override fun isScreencast(): Boolean = false

    /**
     * Resolves the best hardware-supported MediaRecorder resolution and exact MP4 orientation hint
     * for the currently active Camera2 device.
     */
    fun resolveRecordingConfig(preferredWidth: Int, preferredHeight: Int): RecordingSurfaceConfig {
        val camId = activeCameraId ?: findCameraId(isFrontCamera) ?: findCameraId(!isFrontCamera)
        val chars = camId?.let { runCatching { cameraManager.getCameraCharacteristics(it) }.getOrNull() }
        val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val recorderSizes = map?.getOutputSizes(MediaRecorder::class.java)
            ?.filter { it.width <= 1920 && it.height <= 1088 }
            .orEmpty()

        val chosen = if (recorderSizes.isNotEmpty()) {
            // Prefer exact 16:9 / matching aspect ratio sizes supported by MediaRecorder
            recorderSizes.minByOrNull { size ->
                abs(size.width - preferredWidth) + abs(size.height - preferredHeight)
            } ?: Size(preferredWidth, preferredHeight)
        } else {
            Size((preferredWidth / 2) * 2, (preferredHeight / 2) * 2)
        }

        val sensorOrientation = chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val frontFacing = chars?.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        val orientationHint = computeRecorderOrientationHint(sensorOrientation, frontFacing)

        return RecordingSurfaceConfig(
            width = (chosen.width / 2) * 2,
            height = (chosen.height / 2) * 2,
            orientationHint = orientationHint
        )
    }

    /**
     * Attaches or detaches a hardware MediaRecorder Surface to the live Camera2 capture session.
     * Blocks briefly (up to 2.5s) until the CameraCaptureSession has cleanly reconfigured so
     * MediaRecorder.start() / MediaRecorder.stop() never races with Camera2.
     */
    fun setRecordingSurfaceSync(surface: Surface?): Boolean {
        val handler = cameraHandler ?: return false
        if (!isStarted) {
            recordingSurface = null
            return false
        }
        val latch = CountDownLatch(1)
        var ok = false
        handler.post {
            recordingSurface = surface
            val camera = cameraDevice
            val helper = surfaceTextureHelper
            if (camera == null || helper == null) {
                ok = false
                latch.countDown()
            } else {
                reconfigureSessionInternal(camera, helper) { configured ->
                    ok = configured
                    latch.countDown()
                }
            }
        }
        runCatching { latch.await(2500, TimeUnit.MILLISECONDS) }
        return ok
    }

    fun switchCamera(front: Boolean) {
        if (isFrontCamera == front) return
        isFrontCamera = front
        if (front) {
            torchEnabled = false
        }
        if (isStarted) {
            cameraHandler?.post {
                closeCameraInternal()
                openCameraInternal()
            }
        }
    }

    fun setTorchEnabled(enabled: Boolean) {
        torchEnabled = enabled && !isFrontCamera
        cameraHandler?.post { updateRepeatingRequestInternal() }
    }

    fun setLowLightBoost(enabled: Boolean) {
        lowLightBoost = enabled
        requestedFps = if (enabled) 15 else 30
        cameraHandler?.post { updateRepeatingRequestInternal() }
    }

    private fun ensureCameraThread() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("ShortsCamera2Thread").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraInternal() {
        if (!isStarted) return
        val helper = surfaceTextureHelper ?: return
        val cameraId = findCameraId(isFrontCamera) ?: findCameraId(!isFrontCamera) ?: run {
            capturerObserver?.onCapturerStarted(false)
            return
        }
        activeCameraId = cameraId

        val characteristics = runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull()
        val chosenSize = chooseBestSize(characteristics, requestedWidth, requestedHeight)
        val sensorOrientation = characteristics?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val frontFacing = characteristics?.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT

        helper.stopListening()
        helper.setTextureSize(chosenSize.width, chosenSize.height)
        helper.setFrameRotation(0)
        helper.startListening { frame ->
            val texBuffer = frame.buffer as? TextureBufferImpl
            if (texBuffer != null) {
                // Undo the mirror and sensor orientation that Android Camera2 bakes into SurfaceTexture,
                // then report the live device-relative rotation in VideoFrame (canonical WebRTC Camera2Session logic).
                val transformMatrix = Matrix().apply {
                    preTranslate(0.5f, 0.5f)
                    if (frontFacing) {
                        preScale(-1f, 1f)
                    }
                    preRotate(-sensorOrientation.toFloat())
                    preTranslate(-0.5f, -0.5f)
                }
                val modifiedBuffer = texBuffer.applyTransformMatrix(
                    transformMatrix,
                    texBuffer.width,
                    texBuffer.height
                )
                val frameOrientation = computeFrameOrientation(sensorOrientation, frontFacing)
                val modifiedFrame = VideoFrame(modifiedBuffer, frameOrientation, frame.timestampNs)
                capturerObserver?.onFrameCaptured(modifiedFrame)
                modifiedFrame.release()
            } else {
                capturerObserver?.onFrameCaptured(frame)
            }
        }

        try {
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!isStarted) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        reconfigureSessionInternal(camera, helper) { success ->
                            capturerObserver?.onCapturerStarted(success)
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                        capturerObserver?.onCapturerStarted(false)
                    }
                },
                cameraHandler
            )
        } catch (_: Throwable) {
            capturerObserver?.onCapturerStarted(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun reconfigureSessionInternal(
        camera: CameraDevice,
        helper: SurfaceTextureHelper,
        onComplete: (Boolean) -> Unit
    ) {
        try {
            runCatching { captureSession?.stopRepeating() }
            runCatching { captureSession?.close() }
            captureSession = null

            if (previewSurface == null || previewSurface?.isValid != true) {
                previewSurface?.release()
                previewSurface = Surface(helper.surfaceTexture)
            }
            val pSurface = previewSurface!!
            val rSurface = recordingSurface?.takeIf { it.isValid }

            val outputs = if (rSurface != null) listOf(pSurface, rSurface) else listOf(pSurface)

            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(pSurface)
                if (rSurface != null) {
                    addTarget(rSurface)
                }
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                )
            }
            previewRequestBuilder = builder
            applyCameraSettings(builder)

            camera.createCaptureSession(
                outputs,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!isStarted || cameraDevice == null) {
                            runCatching { session.close() }
                            onComplete(false)
                            return
                        }
                        captureSession = session
                        try {
                            session.setRepeatingRequest(builder.build(), null, cameraHandler)
                            onComplete(true)
                        } catch (_: Throwable) {
                            onComplete(false)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onComplete(false)
                    }
                },
                cameraHandler
            )
        } catch (_: Throwable) {
            onComplete(false)
        }
    }

    private fun updateRepeatingRequestInternal() {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return
        applyCameraSettings(builder)
        runCatching {
            session.setRepeatingRequest(builder.build(), null, cameraHandler)
        }
    }

    private fun applyCameraSettings(builder: CaptureRequest.Builder) {
        val cameraId = activeCameraId ?: return
        val chars = runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return

        // 1. Rear LED Torch
        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        if (hasFlash && !isFrontCamera) {
            builder.set(
                CaptureRequest.FLASH_MODE,
                if (torchEnabled) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
            )
        } else {
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
        }

        // 2. Low-Light Exposure Compensation Boost
        val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        if (aeRange != null && aeRange.upper > 0) {
            val targetEv = if (lowLightBoost) {
                (aeRange.upper * 0.65f).toInt().coerceIn(aeRange.lower, aeRange.upper)
            } else {
                0.coerceIn(aeRange.lower, aeRange.upper)
            }
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, targetEv)
        }

        // 3. Target FPS Range (15fps for longer exposure in low-light boost vs 30fps standard)
        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        val desiredFps = if (lowLightBoost) 15 else requestedFps
        val bestRange = chooseBestFpsRange(fpsRanges, desiredFps)
        if (bestRange != null) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, bestRange)
        }

        // 4. High-quality ISP noise reduction, edge enhancement, and stabilization for crisp recording
        val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        if (nrModes != null) {
            when {
                nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) ->
                    builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_FAST) ->
                    builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
            }
        }

        val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
        if (edgeModes != null) {
            when {
                edgeModes.contains(CaptureRequest.EDGE_MODE_HIGH_QUALITY) ->
                    builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                edgeModes.contains(CaptureRequest.EDGE_MODE_FAST) ->
                    builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            }
        }

        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        when {
            oisModes?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true -> {
                builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
            eisModes?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true -> {
                builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }
        }
    }

    private fun closeCameraInternal() {
        runCatching { surfaceTextureHelper?.stopListening() }
        runCatching { captureSession?.close() }
        captureSession = null
        previewRequestBuilder = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { previewSurface?.release() }
        previewSurface = null
    }

    private fun findCameraId(front: Boolean): String? {
        val targetFacing = if (front) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val facing = cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)
                facing == targetFacing
            }
        }.getOrNull()
    }

    private fun chooseBestSize(chars: CameraCharacteristics?, reqW: Int, reqH: Int): Size {
        val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java)
        if (sizes.isNullOrEmpty()) return Size(reqW, reqH)

        return sizes.minByOrNull { size ->
            abs(size.width - reqW) + abs(size.height - reqH)
        } ?: Size(reqW, reqH)
    }

    private fun chooseBestFpsRange(ranges: Array<Range<Int>>?, targetFps: Int): Range<Int>? {
        if (ranges.isNullOrEmpty()) return null
        val scale = if (ranges.any { it.upper > 1000 }) 1000 else 1
        val scaledTarget = targetFps * scale
        return ranges.minByOrNull { range ->
            abs(range.upper - scaledTarget) + abs(range.lower - scaledTarget) / 2
        }
    }

    @Suppress("DEPRECATION")
    private fun getDisplayRotationDegrees(): Int {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        return when (wm?.defaultDisplay?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun computeFrameOrientation(sensorOrientation: Int, front: Boolean): Int {
        var rotation = getDisplayRotationDegrees()
        if (!front) {
            rotation = 360 - rotation
        }
        return (sensorOrientation + rotation) % 360
    }

    /**
     * Standard Android Camera2 -> MediaRecorder MP4 orientation hint (matches official Camera2Video).
     */
    private fun computeRecorderOrientationHint(sensorOrientation: Int, front: Boolean): Int {
        val displayDegrees = getDisplayRotationDegrees()
        return if (front) {
            (sensorOrientation + displayDegrees) % 360
        } else {
            (sensorOrientation - displayDegrees + 360) % 360
        }
    }
}
