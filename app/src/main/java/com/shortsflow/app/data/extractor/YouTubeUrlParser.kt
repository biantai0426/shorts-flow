package com.shortsflow.app.data.extractor

object YouTubeUrlParser {

    private val videoIdPattern = Regex("^[A-Za-z0-9_-]{11}$")

    private val urlPatterns = listOf(
        Regex("""(?:https?://)?(?:www\.|m\.)?youtube\.com/shorts/([A-Za-z0-9_-]{11})"""),
        Regex("""(?:https?://)?(?:www\.|m\.)?youtube\.com/watch\?(?:[^#\s]*&)?v=([A-Za-z0-9_-]{11})"""),
        Regex("""(?:https?://)?youtu\.be/([A-Za-z0-9_-]{11})"""),
        Regex("""(?:https?://)?(?:www\.|m\.)?youtube\.com/embed/([A-Za-z0-9_-]{11})"""),
        Regex("""(?:https?://)?(?:www\.|m\.)?youtube\.com/v/([A-Za-z0-9_-]{11})""")
    )

    /**
     * Extracts a YouTube 11-character video ID from a Shorts URL, watch URL,
     * youtu.be link, shared text snippet, or raw video ID.
     */
    fun extractVideoId(input: String?): String? {
        if (input.isNullOrBlank()) return null
        val trimmed = input.trim()
        if (videoIdPattern.matches(trimmed)) {
            return trimmed
        }
        for (pattern in urlPatterns) {
            val match = pattern.find(trimmed)
            if (match != null) {
                return match.groupValues[1]
            }
        }
        return null
    }

    fun canonicalWatchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"

    fun canonicalShortsUrl(videoId: String): String = "https://www.youtube.com/shorts/$videoId"
}
