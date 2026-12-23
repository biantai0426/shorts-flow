package com.shortsflow.app.data.extractor

import com.shortsflow.app.domain.model.ContentRegion
import com.shortsflow.app.domain.model.ShortVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class InnerTubeFeedPage(
    val items: List<ShortVideo>,
    val continuation: String? = null
)

/**
 * Direct YouTube InnerTube client for discovering infinite Shorts feeds
 * (reel_watch_sequence, FEshorts browse, Shorts-filtered search).
 */
class InnerTubeClient(
    private val client: OkHttpClient
) {
    companion object {
        private const val BASE_URL = "https://www.youtube.com/youtubei/v1"
        private const val CLIENT_NAME = "WEB"
        private const val CLIENT_VERSION = "2.20261201.01.00"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private fun buildContext(region: ContentRegion): JSONObject = JSONObject().apply {
        put(
            "client",
            JSONObject().apply {
                put("clientName", CLIENT_NAME)
                put("clientVersion", CLIENT_VERSION)
                put("hl", region.languageCode)
                put("gl", region.countryCode)
                put("utcOffsetMinutes", 540)
            }
        )
    }

    @Throws(IOException::class)
    private fun postJson(endpoint: String, payload: JSONObject, region: ContentRegion): JSONObject {
        val request = Request.Builder()
            .url("$BASE_URL/$endpoint?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", NewPipeDownloader.USER_AGENT)
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/shorts")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", CLIENT_VERSION)
            .header("Accept-Language", "${region.languageCode}-${region.countryCode},${region.languageCode};q=0.9")
            .header("Cookie", "SOCS=CAI")
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful || body.isBlank()) {
                throw IOException("InnerTube $endpoint failed: HTTP ${response.code}")
            }
            return JSONObject(body)
        }
    }

    /**
     * Fetches a sequence of Shorts recommendations using InnerTube's reel_watch_sequence.
     */
    suspend fun fetchReelWatchSequence(
        seedVideoId: String? = null,
        continuation: String? = null,
        region: ContentRegion = ContentRegion.JP
    ): InnerTubeFeedPage = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("context", buildContext(region))
            if (!continuation.isNullOrBlank()) {
                put("sequenceParams", continuation)
            } else if (!seedVideoId.isNullOrBlank()) {
                put("videoId", seedVideoId)
                put("inputType", "REEL_WATCH_INPUT_TYPE_SEEDLESS")
            } else {
                put("inputType", "REEL_WATCH_INPUT_TYPE_SEEDLESS")
            }
        }

        val json = postJson("reel/reel_watch_sequence", payload, region)
        val items = mutableListOf<ShortVideo>()
        val seenIds = mutableSetOf<String>()

        val entries = json.optJSONArray("entries")
        if (entries != null) {
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                val command = entry.optJSONObject("command") ?: continue
                val reelEndpoint = command.optJSONObject("reelWatchEndpoint") ?: continue
                val videoId = reelEndpoint.optString("videoId")
                if (videoId.isBlank() || !seenIds.add(videoId)) continue

                val thumbUrl = extractBestThumbnail(reelEndpoint.optJSONObject("thumbnail"))
                    ?: "https://i.ytimg.com/vi/$videoId/hq720_2.jpg"

                val overlay = reelEndpoint.optJSONObject("overlay")
                    ?.optJSONObject("reelPlayerOverlayRenderer")
                val header = overlay?.optJSONObject("reelPlayerHeaderSupportedRenderers")
                    ?.optJSONObject("reelPlayerHeaderRenderer")

                val title = extractText(header?.optJSONObject("reelTitleText"))
                    .ifBlank { extractText(reelEndpoint.optJSONObject("title")) }
                    .ifBlank { "YouTube Short" }

                val uploaderName = extractText(header?.optJSONObject("channelTitleText"))
                val uploaderUrl = header?.optJSONObject("channelNavigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("canonicalBaseUrl")
                    ?.let { if (it.startsWith("http")) it else "https://www.youtube.com$it" }
                    .orEmpty()
                val avatarUrl = extractBestThumbnail(header?.optJSONObject("channelThumbnail")).orEmpty()

                items.add(
                    ShortVideo(
                        id = videoId,
                        title = title,
                        uploaderName = uploaderName,
                        uploaderUrl = uploaderUrl,
                        uploaderAvatarUrl = avatarUrl,
                        thumbnailUrl = thumbUrl
                    )
                )
            }
        }

        val nextContinuation = json.optString("continuation").takeIf { it.isNotBlank() }
            ?: json.optString("continuationEndpoint").takeIf { it.isNotBlank() }

        InnerTubeFeedPage(items = items, continuation = nextContinuation)
    }

    /**
     * Discovers Shorts from YouTube's browse endpoints (home / trending / shorts shelves).
     */
    suspend fun browseShorts(
        browseId: String = "FEwhat_to_watch",
        region: ContentRegion = ContentRegion.JP
    ): List<ShortVideo> = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("context", buildContext(region))
            put("browseId", browseId)
        }
        val json = postJson("browse", payload, region)
        val collected = LinkedHashMap<String, ShortVideo>()
        collectShortsRecursively(json, collected)
        collected.values.toList()
    }

    /**
     * Searches specifically for Shorts using InnerTube search + Shorts shelf/lockup extraction.
     */
    suspend fun searchShorts(
        query: String,
        region: ContentRegion = ContentRegion.JP
    ): List<ShortVideo> = withContext(Dispatchers.IO) {
        val effectiveQuery = if (query.contains("short", ignoreCase = true)) {
            query
        } else {
            "$query #shorts"
        }
        val payload = JSONObject().apply {
            put("context", buildContext(region))
            put("query", effectiveQuery)
            // sp for short duration videos (<4 min) + videos only
            put("params", "EgIQAQ%3D%3D")
        }
        val json = postJson("search", payload, region)
        val collected = LinkedHashMap<String, ShortVideo>()
        collectShortsRecursively(json, collected)
        collected.values.toList()
    }

    private fun collectShortsRecursively(node: Any?, out: LinkedHashMap<String, ShortVideo>) {
        when (node) {
            is JSONObject -> {
                // 1) Modern Shorts lockup view model
                val lockup = node.optJSONObject("shortsLockupViewModel")
                if (lockup != null) {
                    parseShortsLockup(lockup)?.let { out.putIfAbsent(it.id, it) }
                }

                // 2) Legacy reelItemRenderer
                val reelItem = node.optJSONObject("reelItemRenderer")
                if (reelItem != null) {
                    parseReelItemRenderer(reelItem)?.let { out.putIfAbsent(it.id, it) }
                }

                // 3) videoRenderer that links to a reelWatchEndpoint or has Shorts badge
                val videoRenderer = node.optJSONObject("videoRenderer")
                if (videoRenderer != null) {
                    parseShortVideoRenderer(videoRenderer)?.let { out.putIfAbsent(it.id, it) }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key == "shortsLockupViewModel" || key == "reelItemRenderer" || key == "videoRenderer") {
                        continue
                    }
                    collectShortsRecursively(node.opt(key), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectShortsRecursively(node.opt(i), out)
                }
            }
        }
    }

    private fun parseShortsLockup(lockup: JSONObject): ShortVideo? {
        val reelEndpoint = lockup.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("reelWatchEndpoint")
            ?: return null

        val videoId = reelEndpoint.optString("videoId")
        if (videoId.isBlank()) return null

        val overlayMetadata = lockup.optJSONObject("overlayMetadata")
        val title = overlayMetadata?.optJSONObject("primaryText")?.optString("content").orEmpty()
            .ifBlank { lockup.optString("accessibilityText").substringBefore(",") }
            .ifBlank { "YouTube Short" }

        val viewText = overlayMetadata?.optJSONObject("secondaryText")?.optString("content").orEmpty()
        val thumb = extractBestThumbnail(lockup.optJSONObject("thumbnail"))
            ?: extractBestThumbnail(reelEndpoint.optJSONObject("thumbnail"))
            ?: "https://i.ytimg.com/vi/$videoId/hq720_2.jpg"

        return ShortVideo(
            id = videoId,
            title = title,
            thumbnailUrl = thumb,
            uploadDate = viewText
        )
    }

    private fun parseReelItemRenderer(item: JSONObject): ShortVideo? {
        val videoId = item.optString("videoId").ifBlank {
            item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("reelWatchEndpoint")
                ?.optString("videoId")
                .orEmpty()
        }
        if (videoId.isBlank()) return null

        val title = extractText(item.optJSONObject("headline")).ifBlank { "YouTube Short" }
        val thumb = extractBestThumbnail(item.optJSONObject("thumbnail"))
            ?: "https://i.ytimg.com/vi/$videoId/hq720_2.jpg"
        val viewText = extractText(item.optJSONObject("viewCountText"))

        return ShortVideo(
            id = videoId,
            title = title,
            thumbnailUrl = thumb,
            uploadDate = viewText
        )
    }

    private fun parseShortVideoRenderer(renderer: JSONObject): ShortVideo? {
        val videoId = renderer.optString("videoId")
        if (videoId.isBlank()) return null

        val nav = renderer.optJSONObject("navigationEndpoint")
        val hasReelEndpoint = nav?.has("reelWatchEndpoint") == true
        val lengthText = extractText(renderer.optJSONObject("lengthText"))
        val durationSeconds = parseDurationText(lengthText)

        // Include if explicitly a Short reel OR <= 180s (YouTube Shorts max length is 3 min)
        if (!hasReelEndpoint && (durationSeconds <= 0 || durationSeconds > 180)) {
            return null
        }

        val title = extractText(renderer.optJSONObject("title")).ifBlank { "YouTube Short" }
        val uploaderName = extractText(renderer.optJSONObject("ownerText"))
            .ifBlank { extractText(renderer.optJSONObject("longBylineText")) }
        val uploaderPath = renderer.optJSONObject("ownerText")
            ?.optJSONArray("runs")
            ?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("canonicalBaseUrl")
            .orEmpty()
        val uploaderUrl = if (uploaderPath.isNotBlank()) "https://www.youtube.com$uploaderPath" else ""
        val thumb = extractBestThumbnail(renderer.optJSONObject("thumbnail"))
            ?: "https://i.ytimg.com/vi/$videoId/hq720_2.jpg"
        val avatar = extractBestThumbnail(
            renderer.optJSONObject("channelThumbnailSupportedRenderers")
                ?.optJSONObject("channelThumbnailWithLinkRenderer")
                ?.optJSONObject("thumbnail")
        ).orEmpty()

        return ShortVideo(
            id = videoId,
            title = title,
            uploaderName = uploaderName,
            uploaderUrl = uploaderUrl,
            uploaderAvatarUrl = avatar,
            thumbnailUrl = thumb,
            durationSeconds = durationSeconds,
            uploadDate = extractText(renderer.optJSONObject("publishedTimeText"))
        )
    }

    private fun extractText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val content = obj.optString("content")
        if (content.isNotBlank()) return content
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun extractBestThumbnail(obj: JSONObject?): String? {
        if (obj == null) return null
        val sources = obj.optJSONArray("sources") ?: obj.optJSONArray("thumbnails") ?: return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until sources.length()) {
            val item = sources.optJSONObject(i) ?: continue
            val url = item.optString("url")
            val width = item.optInt("width", 0)
            if (url.isNotBlank() && width >= bestWidth) {
                bestWidth = width
                bestUrl = if (url.startsWith("//")) "https:$url" else url
            }
        }
        return bestUrl
    }

    private fun parseDurationText(text: String): Long {
        if (text.isBlank()) return -1L
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> -1L
        }
    }
}
