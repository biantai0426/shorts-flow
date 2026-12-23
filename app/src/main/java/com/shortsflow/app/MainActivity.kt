package com.shortsflow.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.shortsflow.app.data.extractor.YouTubeUrlParser
import com.shortsflow.app.ui.ShortsFlowRoot
import com.shortsflow.app.ui.theme.ShortsFlowTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val incomingVideoIdFlow = MutableStateFlow<String?>(null)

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
                    onConsumeIncomingVideoId = { incomingVideoIdFlow.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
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
