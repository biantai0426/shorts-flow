package com.shortsflow.app

import android.app.Application
import com.shortsflow.app.data.extractor.InnerTubeClient
import com.shortsflow.app.data.extractor.NewPipeDownloader
import com.shortsflow.app.data.extractor.ShortsExtractorService
import com.shortsflow.app.data.local.PreferencesStore
import com.shortsflow.app.data.local.ShortsDatabase
import com.shortsflow.app.data.repository.ShortsRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ShortsFlowApp : Application() {

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var repository: ShortsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val downloader = NewPipeDownloader(okHttpClient)
        val extractorService = ShortsExtractorService(downloader)
        val innerTubeClient = InnerTubeClient(okHttpClient)
        val database = ShortsDatabase.getInstance(this)
        val preferencesStore = PreferencesStore(this)

        repository = ShortsRepository(
            innerTubeClient = innerTubeClient,
            extractorService = extractorService,
            database = database,
            preferencesStore = preferencesStore
        )
    }
}
