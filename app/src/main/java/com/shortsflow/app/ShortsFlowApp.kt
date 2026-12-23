package com.shortsflow.app

import android.app.Application
import com.shortsflow.app.camera.MonitoringCameraController
import com.shortsflow.app.camera.VaultRepository
import com.shortsflow.app.data.auth.AuthCookieStore
import com.shortsflow.app.data.extractor.InnerTubeClient
import com.shortsflow.app.data.extractor.NewPipeDownloader
import com.shortsflow.app.data.extractor.ShortsExtractorService
import com.shortsflow.app.data.local.PreferencesStore
import com.shortsflow.app.data.local.ShortsDatabase
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.player.MediaCacheManager
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ShortsFlowApp : Application() {

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var authCookieStore: AuthCookieStore
        private set

    lateinit var mediaCacheManager: MediaCacheManager
        private set

    lateinit var repository: ShortsRepository
        private set

    lateinit var vaultRepository: VaultRepository
        private set

    lateinit var cameraController: MonitoringCameraController
        private set

    override fun onCreate() {
        super.onCreate()
        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        authCookieStore = AuthCookieStore(this)
        mediaCacheManager = MediaCacheManager(this, okHttpClient)

        val downloader = NewPipeDownloader(okHttpClient, authCookieStore)
        val extractorService = ShortsExtractorService(downloader)
        val innerTubeClient = InnerTubeClient(okHttpClient, authCookieStore)
        val database = ShortsDatabase.getInstance(this)
        val preferencesStore = PreferencesStore(this)

        repository = ShortsRepository(
            innerTubeClient = innerTubeClient,
            extractorService = extractorService,
            database = database,
            preferencesStore = preferencesStore,
            authCookieStore = authCookieStore,
            mediaCacheManager = mediaCacheManager
        )

        vaultRepository = VaultRepository(this)
        cameraController = MonitoringCameraController(this, vaultRepository)
    }
}
