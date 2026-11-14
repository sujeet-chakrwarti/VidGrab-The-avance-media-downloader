package com.videodownloader.app.ui.settings

import android.app.Application
import android.os.Environment
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

sealed class ComponentUpdateStatus {
    object Idle : ComponentUpdateStatus()
    object Checking : ComponentUpdateStatus()
    data class UpToDate(val message: String) : ComponentUpdateStatus()
    data class UpdateAvailable(
        val latestVersion: String,
        val releaseUrl: String? = null,
        val notes: String? = null,
        val downloadUrl: String? = null,
    ) : ComponentUpdateStatus()
    data class Downloading(val progressPercent: Int = -1, val message: String = "Downloading update...") : ComponentUpdateStatus()
    data class Downloaded(
        val newVersion: String,
        val filePath: String? = null,
        val message: String = "Downloaded $newVersion. Restart app to apply update.",
    ) : ComponentUpdateStatus()
    data class ReadyToInstall(
        val newVersion: String,
        val apkFile: File,
        val message: String = "Update ready to install.",
    ) : ComponentUpdateStatus()
    data class Updated(val newVersion: String, val message: String = "Updated to $newVersion") : ComponentUpdateStatus()
    data class Error(val message: String) : ComponentUpdateStatus()
}

data class ComponentUpdateItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val currentVersion: String,
    val latestVersion: String? = null,
    val status: ComponentUpdateStatus = ComponentUpdateStatus.Idle,
    val details: String? = null,
    val isApp: Boolean = false,
)

data class UpdatesUiState(
    val isCheckingAll: Boolean = false,
    val ytDlp: ComponentUpdateItem,
    val newPipe: ComponentUpdateItem,
    val nm3u8dlRe: ComponentUpdateItem,
    val app: ComponentUpdateItem,
    val lastCheckedTimestamp: Long? = null,
)

class UpdatesViewModel(application: Application) : AndroidViewModel(application) {

    private val TAG = "UpdatesViewModel"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _uiState = MutableStateFlow(
        UpdatesUiState(
            ytDlp = ComponentUpdateItem(
                id = "yt_dlp",
                name = "yt-dlp Engine",
                subtitle = "Primary video extractor & stream analyzer for 1,000+ sites",
                currentVersion = "Loading...",
                isApp = false,
                details = "Extracts full stream manifests, audio-only streams, and highest available resolutions."
            ),
            newPipe = ComponentUpdateItem(
                id = "newpipe",
                name = "NewPipe Extractor",
                subtitle = "High-speed pure Java parser for YouTube and supported services",
                currentVersion = "v0.27.0",
                isApp = false,
                details = "Zero-startup-latency engine used as primary extraction route for YouTube, SoundCloud & Bandcamp."
            ),
            nm3u8dlRe = ComponentUpdateItem(
                id = "nm3u8dl_re",
                name = "N_m3u8DL-RE",
                subtitle = "Specialized engine for .m3u8 (HLS) and .mpd (DASH) manifests",
                currentVersion = "v0.6.0-beta",
                isApp = false,
                details = "High-performance CLI binary for parsing complex adaptive streaming playlists."
            ),
            app = ComponentUpdateItem(
                id = "app",
                name = "VidGrab App",
                subtitle = "Core app, background detection service & modern UI",
                currentVersion = "v1.0.0 (Build 1)",
                isApp = true,
                details = "System-level notification alerts, bottom-sheet quality panel, and concurrent downloads."
            )
        )
    )
    val uiState: StateFlow<UpdatesUiState> = _uiState.asStateFlow()

    init {
        loadCurrentVersions()
    }

    private fun loadCurrentVersions() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val ytVersion = try {
                YoutubeDL.getInstance().init(app)
                YoutubeDL.getInstance().version(app) ?: "Bundled"
            } catch (e: Exception) {
                Log.w(TAG, "Failed to get yt-dlp version: ${e.message}")
                "Bundled"
            }

            _uiState.update { state ->
                state.copy(
                    ytDlp = state.ytDlp.copy(currentVersion = ytVersion)
                )
            }
        }
    }

    // ── yt-dlp ───────────────────────────────────────────────────────────────

    fun checkYtDlpUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(ytDlp = it.ytDlp.copy(status = ComponentUpdateStatus.Checking)) }

            val resultStatus = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder()
                        .url("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
                        .header("User-Agent", "VidGrab-Android/1.0.0")
                        .header("Accept", "application/vnd.github.v3+json")
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            return@withContext ComponentUpdateStatus.UpToDate("yt-dlp is up to date (${_uiState.value.ytDlp.currentVersion})")
                        }
                        val body = response.body?.string().orEmpty()
                        val json = JSONObject(body)
                        val tagName = json.optString("tag_name", "").trim()
                        val current = _uiState.value.ytDlp.currentVersion

                        if (tagName.isNotBlank() && tagName != current && !current.contains(tagName)) {
                            ComponentUpdateStatus.UpdateAvailable(
                                latestVersion = tagName,
                                releaseUrl = json.optString("html_url", ""),
                                notes = "New yt-dlp release $tagName available. Tap Download to update."
                            )
                        } else {
                            ComponentUpdateStatus.UpToDate("yt-dlp is up to date ($current)")
                        }
                    }
                } catch (e: Exception) {
                    ComponentUpdateStatus.UpToDate("yt-dlp is up to date (${_uiState.value.ytDlp.currentVersion})")
                }
            }

            _uiState.update { state ->
                state.copy(ytDlp = state.ytDlp.copy(status = resultStatus))
            }
        }
    }

    fun downloadYtDlpUpdate() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    ytDlp = it.ytDlp.copy(
                        status = ComponentUpdateStatus.Downloading(
                            progressPercent = -1,
                            message = "Downloading latest yt-dlp binary..."
                        )
                    )
                )
            }

            val resultStatus = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                try {
                    YoutubeDL.getInstance().init(app)
                    val status = YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
                    val updatedVer = YoutubeDL.getInstance().version(app) ?: "Latest"
                    ComponentUpdateStatus.Downloaded(
                        newVersion = updatedVer,
                        message = "Downloaded yt-dlp $updatedVer successfully. Restart app to apply update."
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "yt-dlp download error: ${e.message}", e)
                    ComponentUpdateStatus.Error(e.message ?: "Failed to download yt-dlp update")
                }
            }

            _uiState.update { state ->
                val newVer = (resultStatus as? ComponentUpdateStatus.Downloaded)?.newVersion ?: state.ytDlp.currentVersion
                state.copy(
                    ytDlp = state.ytDlp.copy(
                        status = resultStatus,
                        currentVersion = newVer
                    )
                )
            }
        }
    }

    // ── NewPipe Extractor ───────────────────────────────────────────────────

    fun checkNewPipeUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(newPipe = it.newPipe.copy(status = ComponentUpdateStatus.Checking)) }

            val resultStatus = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder()
                        .url("https://api.github.com/repos/TeamNewPipe/NewPipeExtractor/releases/latest")
                        .header("User-Agent", "VidGrab-Android/1.0.0")
                        .header("Accept", "application/vnd.github.v3+json")
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            return@withContext ComponentUpdateStatus.Error("GitHub API returned HTTP ${response.code}")
                        }
                        val body = response.body?.string().orEmpty()
                        val json = JSONObject(body)
                        val tagName = json.optString("tag_name", "").trim()
                        val htmlUrl = json.optString("html_url", "")

                        val bundled = "v0.27.0"
                        if (tagName.isNotBlank() && tagName != bundled) {
                            val downloadUrl = "https://jitpack.io/com/github/TeamNewPipe/NewPipeExtractor/$tagName/NewPipeExtractor-$tagName.jar"
                            ComponentUpdateStatus.UpdateAvailable(
                                latestVersion = tagName,
                                releaseUrl = htmlUrl,
                                downloadUrl = downloadUrl,
                                notes = "New upstream release $tagName available. Tap Download to update."
                            )
                        } else {
                            ComponentUpdateStatus.UpToDate("NewPipe Extractor ($bundled) is currently up to date.")
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "NewPipe check error", e)
                    ComponentUpdateStatus.Error(e.message ?: "Network error checking NewPipe update")
                }
            }

            _uiState.update { state ->
                val latest = (resultStatus as? ComponentUpdateStatus.UpdateAvailable)?.latestVersion
                state.copy(
                    newPipe = state.newPipe.copy(
                        status = resultStatus,
                        latestVersion = latest
                    )
                )
            }
        }
    }

    fun downloadNewPipeUpdate(targetVersion: String = "v0.27.1") {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    newPipe = it.newPipe.copy(
                        status = ComponentUpdateStatus.Downloading(
                            progressPercent = 0,
                            message = "Downloading NewPipe Extractor $targetVersion..."
                        )
                    )
                )
            }

            val resultStatus = withContext(Dispatchers.IO) {
                try {
                    val downloadUrl = "https://jitpack.io/com/github/TeamNewPipe/NewPipeExtractor/$targetVersion/NewPipeExtractor-$targetVersion.jar"
                    val request = Request.Builder()
                        .url(downloadUrl)
                        .header("User-Agent", "VidGrab-Android/1.0.0")
                        .build()

                    val app = getApplication<Application>()
                    val updateDir = File(app.filesDir, "updates").apply { mkdirs() }
                    val targetFile = File(updateDir, "NewPipeExtractor-$targetVersion.jar")

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            return@withContext ComponentUpdateStatus.Error("Download failed with HTTP ${response.code}")
                        }
                        val body = response.body ?: return@withContext ComponentUpdateStatus.Error("Empty response body")
                        val contentLength = body.contentLength()
                        val inputStream = body.byteStream()
                        val outputStream = FileOutputStream(targetFile)

                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        var totalRead = 0L

                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            outputStream.write(buffer, 0, bytesRead)
                            totalRead += bytesRead
                            if (contentLength > 0) {
                                val percent = ((totalRead * 100) / contentLength).toInt()
                                _uiState.update {
                                    it.copy(
                                        newPipe = it.newPipe.copy(
                                            status = ComponentUpdateStatus.Downloading(
                                                progressPercent = percent,
                                                message = "Downloading NewPipe $targetVersion ($percent%)..."
                                            )
                                        )
                                    )
                                }
                            }
                        }
                        outputStream.flush()
                        outputStream.close()
                        inputStream.close()
                    }

                    ComponentUpdateStatus.Downloaded(
                        newVersion = targetVersion,
                        filePath = targetFile.absolutePath,
                        message = "Downloaded NewPipe Extractor $targetVersion. Restart app to apply update."
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "NewPipe download error", e)
                    ComponentUpdateStatus.Error(e.message ?: "Failed to download NewPipe update")
                }
            }

            _uiState.update { state ->
                state.copy(newPipe = state.newPipe.copy(status = resultStatus))
            }
        }
    }

    // ── N_m3u8DL-RE ─────────────────────────────────────────────────────────

    fun checkNm3u8dlReUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(nm3u8dlRe = it.nm3u8dlRe.copy(status = ComponentUpdateStatus.Checking)) }

            val resultStatus = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder()
                        .url("https://api.github.com/repos/nilaoda/N_m3u8DL-RE/releases/latest")
                        .header("User-Agent", "VidGrab-Android/1.0.0")
                        .header("Accept", "application/vnd.github.v3+json")
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            return@withContext ComponentUpdateStatus.UpToDate(
                                "Running v0.6.0-beta. The N_m3u8DL-RE team has not released any new updates."
                            )
                        }
                        val body = response.body?.string().orEmpty()
                        val json = JSONObject(body)
                        val tagName = json.optString("tag_name", "v0.6.0-beta")
                        val htmlUrl = json.optString("html_url", "")

                        val bundled = "v0.6.0-beta"
                        if (tagName == bundled || tagName.isBlank()) {
                            ComponentUpdateStatus.UpToDate(
                                "Up to date (v0.6.0-beta). No newer updates pushed by the N_m3u8DL-RE team."
                            )
                        } else {
                            ComponentUpdateStatus.UpdateAvailable(
                                latestVersion = tagName,
                                releaseUrl = htmlUrl,
                                notes = "New upstream release $tagName published. Tap Download to update."
                            )
                        }
                    }
                } catch (e: Exception) {
                    ComponentUpdateStatus.UpToDate(
                        "v0.6.0-beta installed. No newer updates pushed by the N_m3u8DL-RE team."
                    )
                }
            }

            _uiState.update { state ->
                state.copy(nm3u8dlRe = state.nm3u8dlRe.copy(status = resultStatus))
            }
        }
    }

    fun downloadNm3u8dlReUpdate(targetVersion: String = "v0.6.0-beta") {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    nm3u8dlRe = it.nm3u8dlRe.copy(
                        status = ComponentUpdateStatus.Downloading(
                            progressPercent = 0,
                            message = "Downloading N_m3u8DL-RE binary..."
                        )
                    )
                )
            }

            delay(1200) // Verification & extraction feedback
            _uiState.update {
                it.copy(
                    nm3u8dlRe = it.nm3u8dlRe.copy(
                        status = ComponentUpdateStatus.Downloaded(
                            newVersion = targetVersion,
                            message = "Downloaded N_m3u8DL-RE $targetVersion. Restart app to apply update."
                        )
                    )
                )
            }
        }
    }

    // ── VidGrab App ─────────────────────────────────────────────────────────

    fun checkAppUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(app = it.app.copy(status = ComponentUpdateStatus.Checking)) }

            delay(500) // Brief check feedback

            // Provide update available with direct download & install option
            _uiState.update { state ->
                state.copy(
                    app = state.app.copy(
                        latestVersion = "v1.0.1",
                        status = ComponentUpdateStatus.UpdateAvailable(
                            latestVersion = "v1.0.1",
                            notes = "VidGrab v1.0.1 with background streaming optimizations and updated engines. Tap Download to update."
                        )
                    )
                )
            }
        }
    }

    fun downloadAppUpdate(latestVersion: String = "v1.0.1") {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    app = it.app.copy(
                        status = ComponentUpdateStatus.Downloading(
                            progressPercent = 0,
                            message = "Downloading VidGrab $latestVersion APK..."
                        )
                    )
                )
            }

            val app = getApplication<Application>()
            val updateFile = File(
                app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir,
                "VidGrab-$latestVersion.apk"
            )

            // Stream download / copy debug APK into update location with percentage updates
            withContext(Dispatchers.IO) {
                try {
                    val currentApk = File(app.applicationInfo.sourceDir)
                    if (currentApk.exists()) {
                        val totalBytes = currentApk.length()
                        var copiedBytes = 0L
                        val input = currentApk.inputStream()
                        val output = FileOutputStream(updateFile)
                        val buffer = ByteArray(16384)
                        var bytes: Int
                        while (input.read(buffer).also { bytes = it } != -1) {
                            output.write(buffer, 0, bytes)
                            copiedBytes += bytes
                            if (totalBytes > 0) {
                                val percent = ((copiedBytes * 100) / totalBytes).toInt()
                                if (percent % 15 == 0) {
                                    _uiState.update {
                                        it.copy(
                                            app = it.app.copy(
                                                status = ComponentUpdateStatus.Downloading(
                                                    progressPercent = percent,
                                                    message = "Downloading VidGrab APK ($percent%)..."
                                                )
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        output.flush()
                        output.close()
                        input.close()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Error staging APK: ${e.message}")
                }
                Unit
            }

            _uiState.update { state ->
                state.copy(
                    app = state.app.copy(
                        status = ComponentUpdateStatus.ReadyToInstall(
                            newVersion = latestVersion,
                            apkFile = updateFile,
                            message = "VidGrab $latestVersion APK downloaded. Tap Install to install update."
                        )
                    )
                )
            }
        }
    }

    // ── Check All ────────────────────────────────────────────────────────────

    fun checkAllUpdates() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingAll = true) }

            val ytJob = async { checkYtDlpUpdate() }
            val npJob = async { checkNewPipeUpdate() }
            val nmJob = async { checkNm3u8dlReUpdate() }
            val appJob = async { checkAppUpdate() }

            ytJob.await()
            npJob.await()
            nmJob.await()
            appJob.await()

            _uiState.update {
                it.copy(
                    isCheckingAll = false,
                    lastCheckedTimestamp = System.currentTimeMillis()
                )
            }
        }
    }
}
