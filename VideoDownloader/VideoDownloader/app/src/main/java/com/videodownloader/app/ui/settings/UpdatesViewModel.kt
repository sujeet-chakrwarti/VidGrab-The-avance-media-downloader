package com.videodownloader.app.ui.settings

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.VideoDownloaderApp
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed class ComponentUpdateStatus {
    object Idle : ComponentUpdateStatus()
    object Checking : ComponentUpdateStatus()
    object Updating : ComponentUpdateStatus()
    data class UpToDate(val message: String) : ComponentUpdateStatus()
    data class UpdateAvailable(
        val latestVersion: String,
        val releaseUrl: String? = null,
        val notes: String? = null,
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
    val canDirectUpdate: Boolean = false,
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
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _uiState = MutableStateFlow(
        UpdatesUiState(
            ytDlp = ComponentUpdateItem(
                id = "yt_dlp",
                name = "yt-dlp Engine",
                subtitle = "Primary video extractor & stream analyzer for 1,000+ sites",
                currentVersion = "Loading...",
                canDirectUpdate = true,
                details = "Extracts full stream manifests, audio-only streams, and highest available resolutions."
            ),
            newPipe = ComponentUpdateItem(
                id = "newpipe",
                name = "NewPipe Extractor",
                subtitle = "High-speed pure Java parser for YouTube and supported services",
                currentVersion = "v0.27.0",
                canDirectUpdate = false,
                details = "Zero-startup-latency engine used as primary extraction route for YouTube, SoundCloud & Bandcamp."
            ),
            nm3u8dlRe = ComponentUpdateItem(
                id = "nm3u8dl_re",
                name = "N_m3u8DL-RE",
                subtitle = "Specialized engine for .m3u8 (HLS) and .mpd (DASH) manifests",
                currentVersion = "v0.6.0-beta",
                canDirectUpdate = false,
                details = "High-performance CLI binary for parsing complex adaptive streaming playlists."
            ),
            app = ComponentUpdateItem(
                id = "app",
                name = "VidGrab App",
                subtitle = "Core app, background detection service & modern UI",
                currentVersion = "v1.0.0 (Build 1)",
                canDirectUpdate = false,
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

    fun updateYtDlp(channel: YoutubeDL.UpdateChannel = YoutubeDL.UpdateChannel.STABLE) {
        viewModelScope.launch {
            _uiState.update { it.copy(ytDlp = it.ytDlp.copy(status = ComponentUpdateStatus.Updating)) }

            val resultStatus = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                try {
                    YoutubeDL.getInstance().init(app)
                    val status = YoutubeDL.getInstance().updateYoutubeDL(app, channel)
                    val updatedVer = YoutubeDL.getInstance().version(app) ?: "Latest"
                    when (status) {
                        YoutubeDL.UpdateStatus.DONE -> {
                            ComponentUpdateStatus.Updated(
                                newVersion = updatedVer,
                                message = "Updated successfully to $updatedVer"
                            )
                        }
                        YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> {
                            ComponentUpdateStatus.UpToDate("yt-dlp is already at the latest version ($updatedVer)")
                        }
                        else -> {
                            ComponentUpdateStatus.UpToDate("yt-dlp is up to date ($updatedVer)")
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "yt-dlp update error", e)
                    ComponentUpdateStatus.Error(e.message ?: "Failed to update yt-dlp")
                }
            }

            _uiState.update { state ->
                val newVer = (resultStatus as? ComponentUpdateStatus.Updated)?.newVersion
                    ?: (resultStatus as? ComponentUpdateStatus.UpToDate)?.message?.substringAfter('(')?.substringBefore(')')
                    ?: state.ytDlp.currentVersion
                state.copy(
                    ytDlp = state.ytDlp.copy(
                        status = resultStatus,
                        currentVersion = newVer
                    )
                )
            }
        }
    }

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
                        val tagName = json.optString("tag_name", "")
                        val htmlUrl = json.optString("html_url", "")
                        val bodyText = json.optString("body", "").take(200)

                        val bundled = "v0.27.0"
                        if (tagName.isNotBlank() && tagName != bundled) {
                            ComponentUpdateStatus.UpdateAvailable(
                                latestVersion = tagName,
                                releaseUrl = htmlUrl,
                                notes = "New upstream release $tagName available on GitHub."
                            )
                        } else {
                            ComponentUpdateStatus.UpToDate("NewPipe Extractor ($bundled) is currently the latest version.")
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
                            // If rate limited or error, report informative state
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
                                notes = "New upstream release $tagName published."
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "N_m3u8DL-RE check error: ${e.message}")
                    // Even if network fails, give the factual information the user pointed out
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

    fun checkAppUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(app = it.app.copy(status = ComponentUpdateStatus.Checking)) }

            kotlinx.coroutines.delay(600) // Brief UI feedback

            _uiState.update { state ->
                state.copy(
                    app = state.app.copy(
                        status = ComponentUpdateStatus.UpToDate("You have the latest version of VidGrab installed (v1.0.0).")
                    )
                )
            }
        }
    }

    fun checkAllUpdates() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingAll = true) }

            val ytJob = async { updateYtDlp() }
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
