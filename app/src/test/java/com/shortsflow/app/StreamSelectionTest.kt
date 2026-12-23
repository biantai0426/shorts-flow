package com.shortsflow.app

import com.shortsflow.app.data.extractor.ShortsExtractorService
import com.shortsflow.app.domain.model.PreferredQuality
import com.shortsflow.app.domain.model.VideoQualityOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamSelectionTest {

    private val sampleQualities = listOf(
        VideoQualityOption("1080p", 1080, 60, "https://example.com/1080.mp4", "https://example.com/a.m4a", true),
        VideoQualityOption("720p", 720, 30, "https://example.com/720.mp4", "https://example.com/a.m4a", true),
        VideoQualityOption("480p", 480, 30, "https://example.com/480.mp4", "https://example.com/a.m4a", true),
        VideoQualityOption("360p", 360, 30, "https://example.com/360.mp4", null, false)
    )

    @Test
    fun autoSelectsUpTo1080p() {
        val picked = ShortsExtractorService.selectPreferredQuality(sampleQualities, PreferredQuality.AUTO)
        assertEquals(1080, picked?.height)
    }

    @Test
    fun prefersClosestAtOrBelowTarget() {
        val picked720 = ShortsExtractorService.selectPreferredQuality(sampleQualities, PreferredQuality.P720)
        assertEquals(720, picked720?.height)

        val picked480 = ShortsExtractorService.selectPreferredQuality(sampleQualities, PreferredQuality.P480)
        assertEquals(480, picked480?.height)
    }

    @Test
    fun fallsBackToLowestWhenAllExceedPreferred() {
        val hdOnly = listOf(
            VideoQualityOption("1080p", 1080, 30, "https://example.com/1080.mp4", "https://example.com/a.m4a", true),
            VideoQualityOption("720p", 720, 30, "https://example.com/720.mp4", "https://example.com/a.m4a", true)
        )
        val picked = ShortsExtractorService.selectPreferredQuality(hdOnly, PreferredQuality.P360)
        assertEquals(720, picked?.height)
    }

    @Test
    fun returnsNullOnEmptyList() {
        assertNull(ShortsExtractorService.selectPreferredQuality(emptyList(), PreferredQuality.P720))
    }
}
