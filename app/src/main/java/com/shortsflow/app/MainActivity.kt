package com.shortsflow.app

import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.shortsflow.app.data.extractor.YouTubeUrlParser
import com.shortsflow.app.ui.ShortsFlowRoot
import com.shortsflow.app.ui.theme.ShortsFlowTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

enum class VolumeNavDirection {
    PREVIOUS,
    NEXT
}

class MainActivity : FragmentActivity() {

    private val incomingVideoIdFlow = MutableStateFlow<String?>(null)
    private val volumeNavEvents = MutableSharedFlow<VolumeNavDirection>(extraBufferCapacity = 4)

    @Volatile
    private var interceptVolumeKeys: Boolean = true

    private var volumeKeyDownTimeMs: Long = 0L
    private var activeVolumeKeyCode: Int = -1
    private var volumeLongPressHandled: Boolean = false

    companion object {
        private const val VOLUME_LONG_PRESS_MS = 350L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleIntent(intent)

        setContent {
            ShortsFlowTheme {
                ShortsFlowRoot(
                    incomingVideoIdFlow = incomingVideoIdFlow,
                    onConsumeIncomingVideoId = { incomingVideoIdFlow.value = null },
                    volumeNavEvents = volumeNavEvents,
                    onVolumeKeyInterceptChanged = { enabled -> interceptVolumeKeys = enabled }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * Intercepts hardware Volume Up / Volume Down when watching the Shorts feed:
     * - Short press: Volume Up = previous Short, Volume Down = next Short (no system volume bar)
     * - Long press (>= 350ms): adjusts normal Android media volume smoothly
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (!interceptVolumeKeys ||
            (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return super.dispatchKeyEvent(event)
        }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    activeVolumeKeyCode = keyCode
                    volumeKeyDownTimeMs = event.eventTime
                    volumeLongPressHandled = false
                } else if (activeVolumeKeyCode == keyCode) {
                    val heldMs = event.eventTime - volumeKeyDownTimeMs
                    if (heldMs >= VOLUME_LONG_PRESS_MS) {
                        volumeLongPressHandled = true
                        adjustMediaVolume(keyCode)
                    }
                }
                return true
            }

            KeyEvent.ACTION_UP -> {
                val wasSameKey = activeVolumeKeyCode == keyCode
                val wasLongPress = volumeLongPressHandled
                activeVolumeKeyCode = -1
                volumeLongPressHandled = false

                if (wasSameKey && !wasLongPress) {
                    val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                        VolumeNavDirection.PREVIOUS
                    } else {
                        VolumeNavDirection.NEXT
                    }
                    volumeNavEvents.tryEmit(direction)
                }
                return true
            }
        }

        return super.dispatchKeyEvent(event)
    }

    private fun adjustMediaVolume(keyCode: Int) {
        val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            AudioManager.ADJUST_RAISE
        } else {
            AudioManager.ADJUST_LOWER
        }
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val candidate = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        val videoId = YouTubeUrlParser.extractVideoId(candidate)
        if (videoId != null) {
            incomingVideoIdFlow.value = videoId
        }
    }
}
