package com.shortsflow.app.ui.camera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * Composable wrapper around WebRTC's SurfaceViewRenderer.
 * Safely binds/unbinds [videoTrack] and releases EGL resources on dispose.
 */
@Composable
fun WebRtcVideoView(
    videoTrack: VideoTrack?,
    eglBaseContext: EglBase.Context,
    mirror: Boolean = false,
    zOrderMediaOverlay: Boolean = false,
    scalingType: RendererCommon.ScalingType = RendererCommon.ScalingType.SCALE_ASPECT_FIT,
    modifier: Modifier = Modifier
) {
    val attachedTrackHolder = remember { arrayOfNulls<VideoTrack>(1) }
    val rendererHolder = remember { arrayOfNulls<SurfaceViewRenderer>(1) }

    DisposableEffect(Unit) {
        onDispose {
            val renderer = rendererHolder[0]
            val track = attachedTrackHolder[0]
            if (renderer != null && track != null) {
                runCatching { track.removeSink(renderer) }
            }
            attachedTrackHolder[0] = null
            if (renderer != null) {
                runCatching { renderer.release() }
            }
            rendererHolder[0] = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglBaseContext, null)
                setEnableHardwareScaler(true)
                setScalingType(scalingType)
                setMirror(mirror)
                setZOrderMediaOverlay(zOrderMediaOverlay)
                rendererHolder[0] = this
                if (videoTrack != null) {
                    runCatching { videoTrack.addSink(this) }
                    attachedTrackHolder[0] = videoTrack
                }
            }
        },
        update = { renderer ->
            renderer.setMirror(mirror)
            renderer.setScalingType(scalingType)
            val prevTrack = attachedTrackHolder[0]
            if (prevTrack !== videoTrack) {
                if (prevTrack != null) {
                    runCatching { prevTrack.removeSink(renderer) }
                }
                if (videoTrack != null) {
                    runCatching { videoTrack.addSink(renderer) }
                }
                attachedTrackHolder[0] = videoTrack
            }
        }
    )
}
