package com.shortsflow.app

import com.shortsflow.app.data.extractor.YouTubeUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeUrlParserTest {

    @Test
    fun parsesStandardShortsUrl() {
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share")
        )
    }

    @Test
    fun parsesMobileShortsUrl() {
        assertEquals(
            "abc123_-XYZ",
            YouTubeUrlParser.extractVideoId("https://m.youtube.com/shorts/abc123_-XYZ")
        )
    }

    @Test
    fun parsesYoutuBeAndWatchUrl() {
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=12345")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=5s")
        )
    }

    @Test
    fun parsesSharedTextContainingUrl() {
        assertEquals(
            "9bZkp7q19f0",
            YouTubeUrlParser.extractVideoId("これ面白い！ https://youtube.com/shorts/9bZkp7q19f0?si=abc")
        )
    }

    @Test
    fun parsesRawVideoIdAndRejectsInvalidInput() {
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("dQw4w9WgXcQ"))
        assertNull(YouTubeUrlParser.extractVideoId("not a url"))
        assertNull(YouTubeUrlParser.extractVideoId(""))
        assertNull(YouTubeUrlParser.extractVideoId(null))
    }
}
