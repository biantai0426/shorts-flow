package com.shortsflow.app.ui.components

import java.util.Locale

object Formatters {
    fun formatCount(count: Long): String {
        if (count < 0) return ""
        return when {
            count >= 100_000_000 -> String.format(Locale.US, "%.1f億", count / 100_000_000.0)
            count >= 10_000 -> String.format(Locale.US, "%.1f万", count / 10_000.0)
            count >= 1_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
            else -> count.toString()
        }
    }

    fun formatDurationMs(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSeconds = ms / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    fun formatSpeed(speed: Float): String {
        return if (speed == speed.toInt().toFloat()) {
            "${speed.toInt()}.0x"
        } else {
            "${speed}x"
        }
    }
}
