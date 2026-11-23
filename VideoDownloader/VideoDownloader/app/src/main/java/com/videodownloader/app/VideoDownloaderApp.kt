package com.videodownloader.app

import android.app.Application
import android.os.Environment
import androidx.room.Room
import com.videodownloader.app.data.browser.CapturedVideoDao
import com.videodownloader.app.data.engine.DownloadRouter
import com.videodownloader.app.data.engine.FfmpegRemuxer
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
import java.io.File
import java.security.KeyStore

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
    val capturedVideoDao: CapturedVideoDao
        get() = database.capturedVideoDao()

    /** In-memory hand-off of a Fetch result from Home -> Fetch Results screen, keyed by fetchId (§4.3 "no re-fetch"). */
    val fetchResultCache = mutableMapOf<String, com.videodownloader.app.data.model.FetchResult>()

    override fun onCreate() {
        super.onCreate()
        registerNotificationChannels(this)

        database = Room.databaseBuilder(this, DownloadDatabase::class.java, "downloads.db")
            .fallbackToDestructiveMigration()
            .build()
        downloadRepository = DownloadRepository(database.downloadDao())
        settingsRepository = SettingsRepository(this)

        val ytDlpEngine = YtDlpEngine(this)
        val n3u8Engine = N3u8DlEngine(this)
        val newPipeEngine = NewPipeEngine(this)
        downloadRouter = DownloadRouter(ytDlpEngine, n3u8Engine, FfmpegRemuxer(this), newPipeEngine)

        applicationScope.launch {
            if (!com.videodownloader.app.service.DownloadForegroundService.isRunning) {
                downloadRepository.onAppStart()
            }
        }

        // Clean up legacy v2 files and stale captures (> 7 days) (§3.4, §3.11)
        applicationScope.launch(Dispatchers.IO) {
            runV3Cleanup()
        }

        // Pre-initialize NewPipe Extractor in background so the very first extraction is instant
        applicationScope.launch(Dispatchers.IO) {
            try {
                NewPipeEngine.ensureInitialized()
            } catch (_: Exception) {}
        }

        // Auto-update yt-dlp on every app start to keep extractors fresh.
        applicationScope.launch {
            try {
                ytDlpEngine.updateYtDlp()
            } catch (_: Exception) {}
        }
    }

    private suspend fun runV3Cleanup() {
        try {
            // Delete legacy noBackupFilesDir/ca/
            val caDir = File(noBackupFilesDir, "ca")
            if (caDir.exists()) {
                caDir.deleteRecursively()
            }

            // Delete legacy keystore key
            try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (ks.containsAlias("vidgrab_ca_wrap")) {
                    ks.deleteEntry("vidgrab_ca_wrap")
                }
            } catch (_: Exception) {}

            // Delete exported legacy cert from public downloads
            try {
                val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val certFile = File(publicDownloads, "VidGrab_CA.crt")
                if (certFile.exists()) {
                    certFile.delete()
                }
            } catch (_: Exception) {}

            // 7-day capture retention cleanup
            val sevenDaysAgo = System.currentTimeMillis() - (7L * 24 * 60 * 60 * 1000)
            capturedVideoDao.deleteOlderThan(sevenDaysAgo)
            capturedVideoDao.trimGlobal(200)
        } catch (_: Exception) {}
    }
}
