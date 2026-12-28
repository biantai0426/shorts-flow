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
import kotlin.math.abs

/**
 * Custom WebRTC VideoCapturer backed directly by Android Camera2.
 * Provides first-class hardware control over rear LED torch, low-light exposure + 15fps boost,
 * resolution switching, and front/back camera switching without CAMERA_IN_USE conflicts.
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
        val handler = cameraHandler
        if (handler != null) {
            val latch = java.util.concurrent.CountDownLatch(1)
            handler.post {
                closeCameraInternal()
                latch.countDown()
            }
            runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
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

    fun switchCamera(front: Boolean) {
        if (isFrontCamera == front) return
        isFrontCamera = front
        if (front) {
            // Front camera does not have a rear LED torch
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
                        createSessionInternal(camera, helper)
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
    private fun createSessionInternal(camera: CameraDevice, helper: SurfaceTextureHelper) {
        try {
            previewSurface?.release()
            val surface = Surface(helper.surfaceTexture)
            previewSurface = surface

            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                )
            }
            previewRequestBuilder = builder
            applyCameraSettings(builder)

            camera.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!isStarted || cameraDevice == null) {
                            runCatching { session.close() }
                            return
                        }
                        captureSession = session
                        try {
                            session.setRepeatingRequest(builder.build(), null, cameraHandler)
                            capturerObserver?.onCapturerStarted(true)
                        } catch (_: Throwable) {
                            capturerObserver?.onCapturerStarted(false)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        capturerObserver?.onCapturerStarted(false)
                    }
                },
                cameraHandler
            )
        } catch (_: Throwable) {
            capturerObserver?.onCapturerStarted(false)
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
        // Some OEMs report FPS scaled by 1000 (e.g., 15000..30000)
        val scale = if (ranges.any { it.upper > 1000 }) 1000 else 1
        val scaledTarget = targetFps * scale
        return ranges.minByOrNull { range ->
            abs(range.upper - scaledTarget) + abs(range.lower - scaledTarget) / 2
        }
    }

    @Suppress("DEPRECATION")
    private fun computeFrameOrientation(sensorOrientation: Int, front: Boolean): Int {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        var rotation = when (wm?.defaultDisplay?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        if (!front) {
            rotation = 360 - rotation
        }
        return (sensorOrientation + rotation) % 360
    }
}
