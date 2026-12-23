package com.shortsflow.app.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.shortsflow.app.data.extractor.NewPipeDownloader
import com.shortsflow.app.domain.model.VideoQualityOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages a shared 200 MB Media3 SimpleCache and background head-chunk pre-caching
 * so upcoming Shorts start playing from local disk cache with near-zero network latency.
 */
@OptIn(UnstableApi::class)
class MediaCacheManager(
    context: Context,
    okHttpClient: OkHttpClient
) {
    companion object {
        private const val MAX_CACHE_BYTES = 200L * 1024L * 1024L // 200 MB LRU cache
        private const val VIDEO_PRELOAD_BYTES = 2L * 1024L * 1024L // First ~2 MB (~3-6s of vertical HD)
        private const val AUDIO_PRELOAD_BYTES = 512L * 1024L // First 512 KB of audio track
    }

    private val cacheDir = File(context.applicationContext.cacheDir, "shorts_media_cache")
    private val databaseProvider = StandaloneDatabaseProvider(context.applicationContext)
    private val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)

    val simpleCache: SimpleCache = SimpleCache(cacheDir, evictor, databaseProvider)

    private val upstreamFactory = OkHttpDataSource.Factory(okHttpClient)
        .setUserAgent(NewPipeDownloader.USER_AGENT)

    val cacheDataSourceFactory: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(simpleCache)
        .setUpstreamDataSourceFactory(upstreamFactory)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private val preloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preloadSemaphore = Semaphore(2)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val completedUrls = ConcurrentHashMap.newKeySet<String>()

    /**
     * Pre-downloads the head bytes of both video and audio streams into SimpleCache.
     */
    fun preloadQuality(videoId: String, quality: VideoQualityOption?) {
        if (quality == null) return
        val key = "$videoId:${quality.videoUrl}"
        if (completedUrls.contains(key) || activeJobs.containsKey(key)) return

        val job = preloadScope.launch {
            preloadSemaphore.withPermit {
                try {
                    cacheHeadBytes(quality.videoUrl, VIDEO_PRELOAD_BYTES)
                    if (!quality.audioUrl.isNullOrBlank()) {
                        cacheHeadBytes(quality.audioUrl, AUDIO_PRELOAD_BYTES)
                    }
                    completedUrls.add(key)
                } catch (_: CancellationException) {
                    // Normal cancellation when user scrolls away
                } catch (_: Throwable) {
                    // Ignore best-effort prefetch failures
                } finally {
                    activeJobs.remove(key)
                }
            }
        }
        activeJobs[key] = job
    }

    private fun cacheHeadBytes(url: String, maxBytes: Long) {
        if (url.isBlank()) return
        val dataSource = cacheDataSourceFactory.createDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(url))
            .setPosition(0L)
            .setLength(maxBytes)
            .build()
        val writer = CacheWriter(
            dataSource,
            dataSpec,
            ByteArray(32 * 1024),
            null
        )
        writer.cache()
    }

    fun cancelAllPreloads() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }

    fun clearDiskCache() {
        cancelAllPreloads()
        completedUrls.clear()
        preloadScope.launch {
            runCatching {
                simpleCache.keys.toList().forEach { key ->
                    simpleCache.removeResource(key)
                }
            }
        }
    }
}
