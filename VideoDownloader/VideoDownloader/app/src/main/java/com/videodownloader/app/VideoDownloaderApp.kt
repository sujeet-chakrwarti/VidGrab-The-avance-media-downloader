package com.videodownloader.app

import android.app.Application
import androidx.room.Room
import com.videodownloader.app.data.engine.BackgroundFetchListener
import com.videodownloader.app.data.engine.BackgroundMediaRouter
import com.videodownloader.app.data.engine.DownloadRouter
import com.videodownloader.app.data.engine.N3u8DlEngine
import com.videodownloader.app.data.engine.NewPipeEngine
import com.videodownloader.app.data.engine.YtDlpEngine
import com.videodownloader.app.data.local.DownloadDatabase
import com.videodownloader.app.data.notification.registerNotificationChannels
import com.videodownloader.app.data.repository.DownloadRepository
import com.videodownloader.app.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VideoDownloaderApp : Application() {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var database: DownloadDatabase
        private set
    lateinit var downloadRepository: DownloadRepository
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var downloadRouter: DownloadRouter
        private set
    lateinit var backgroundMediaRouter: BackgroundMediaRouter
        private set
    lateinit var backgroundFetchListener: BackgroundFetchListener
        private set

    /** In-memory hand-off of a Fetch result from Home -> Fetch Results screen, keyed by fetchId (§4.3 "no re-fetch"). */
    val fetchResultCache = mutableMapOf<String, com.videodownloader.app.data.model.FetchResult>()

    override fun onCreate() {
        super.onCreate()
        registerNotificationChannels(this)

        database = Room.databaseBuilder(this, DownloadDatabase::class.java, "downloads.db").build()
        downloadRepository = DownloadRepository(database.downloadDao())
        settingsRepository = SettingsRepository(this)

        val ytDlpEngine = YtDlpEngine(this)
        val n3u8Engine = N3u8DlEngine(this)
        val newPipeEngine = NewPipeEngine(this)
        downloadRouter = DownloadRouter(ytDlpEngine, n3u8Engine, com.videodownloader.app.data.engine.FfmpegRemuxer(this), newPipeEngine)

        // Background fetching router + listener
        backgroundMediaRouter = BackgroundMediaRouter(newPipeEngine, ytDlpEngine, n3u8Engine, downloadRouter)
        backgroundFetchListener = BackgroundFetchListener(this, backgroundMediaRouter, applicationScope)

        applicationScope.launch {
            if (!com.videodownloader.app.service.DownloadForegroundService.isRunning) {
                downloadRepository.onAppStart()
            }
        }

        // Pre-initialize NewPipe Extractor in background so the very first extraction is instant
        applicationScope.launch(Dispatchers.IO) {
            try {
                NewPipeEngine.ensureInitialized()
            } catch (_: Exception) {}
        }

        // Auto-update yt-dlp on every app start to keep extractors fresh.
        // YouTube breaks old yt-dlp versions frequently; stale versions return
        // only 360p muxed streams instead of full HD/4K format lists.
        applicationScope.launch {
            try {
                ytDlpEngine.updateYtDlp()
            } catch (_: Exception) {
                // Non-fatal — yt-dlp will still work with the bundled version
            }
        }

        // Start the background fetch listener so it's ready when the VPN detects videos.
        // It listens on VideoDetectionBus which is only populated when VPN is running.
        backgroundFetchListener.start()
    }
}
