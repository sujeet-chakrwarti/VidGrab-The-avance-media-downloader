package com.videodownloader.app.ui.quickpopup

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.videodownloader.app.MainActivity
import com.videodownloader.app.VideoDownloaderApp
import com.videodownloader.app.data.engine.RouteResult
import com.videodownloader.app.data.model.AppSettings
import com.videodownloader.app.data.model.DownloadItem
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.model.StreamSelection
import com.videodownloader.app.data.notification.DetectionRegistry
import com.videodownloader.app.data.notification.EXTRA_DETECTION_ID
import com.videodownloader.app.data.vpn.DetectedMediaRequest
import com.videodownloader.app.service.DownloadForegroundService
import com.videodownloader.app.ui.theme.VideoDownloaderTheme
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Displays the Top-Floating Video Detected Popup Card matching the requested design:
 * - Floating top card with rounded corners and elevation
 * - Header row: Rounded gradient thumbnail with play button, "• Video detected in <Source> · now", video title, Close (X)
 * - Quality selector pill: "Quality" on left, "<Selected Quality> ▾" on right
 * - Expanded dropdown: List of stream options with highlighted selected option, checkmark, and size
 * - Collapsed action row: "More Options" outlined button + "↓ Download" solid primary button
 *
 * Can be opened via:
 *  - Background detection automatic popup
 *  - Background detection notification tap / action
 *  - System Share sheet (ACTION_SEND with EXTRA_TEXT)
 *  - Direct URL detection popup (ACTION_VIEW with "url")
 */
class ShareReceiverActivity : ComponentActivity() {

    private var currentDetectionId = mutableStateOf<String?>(null)
    private var currentRawUrl = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        parseIntent(intent)
        renderContent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIntent(intent)
    }

    private fun parseIntent(intent: Intent?) {
        val detectionId = intent?.getStringExtra(EXTRA_DETECTION_ID)
        val rawUrl = intent?.getStringExtra("url")
            ?: intent?.dataString
            ?: intent?.takeIf { it.action == Intent.ACTION_SEND }
                ?.getStringExtra(Intent.EXTRA_TEXT)
                ?.let { extractUrl(it) }

        currentDetectionId.value = detectionId
        currentRawUrl.value = rawUrl
    }

    private fun renderContent() {
        val app = application as VideoDownloaderApp

        setContent {
            val settings by app.settingsRepository.settingsFlow.collectAsState(initial = AppSettings())
            val detectionId by currentDetectionId
            val rawUrl by currentRawUrl

            // Look up in memory cache first
            val cachedDetection = remember(detectionId) {
                detectionId?.let { app.backgroundFetchListener.fetchCache[it] }
            }

            val targetUrl = remember(rawUrl, cachedDetection, detectionId) {
                rawUrl ?: cachedDetection?.result?.sourceUrl ?: detectionId?.let {
                    DetectionRegistry.get(it)?.first?.url
                }
            }

            var fetchResult by remember(detectionId, targetUrl) {
                mutableStateOf(cachedDetection?.result)
            }
            var request by remember(detectionId) {
                mutableStateOf(cachedDetection?.request)
            }
            var errorMessage by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(targetUrl) {
                if (fetchResult != null) return@LaunchedEffect
                val url = targetUrl
                if (url == null) {
                    finish()
                    return@LaunchedEffect
                }
                errorMessage = null

                when (val result = app.downloadRouter.fetch(url, RequestHeaders())) {
                    is RouteResult.Fetched -> {
                        fetchResult = result.result
                        if (request == null) {
                            val detectedSource = when {
                                url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true) -> "YouTube"
                                url.contains("instagram.com", ignoreCase = true) -> "Instagram"
                                url.contains("tiktok.com", ignoreCase = true) -> "TikTok"
                                url.contains("twitter.com", ignoreCase = true) || url.contains("x.com", ignoreCase = true) -> "X"
                                url.contains("reddit.com", ignoreCase = true) -> "Reddit"
                                url.contains("vimeo.com", ignoreCase = true) -> "Vimeo"
                                url.contains("soundcloud.com", ignoreCase = true) -> "SoundCloud"
                                else -> "Browser"
                            }
                            request = DetectedMediaRequest(
                                url = url,
                                headers = RequestHeaders(),
                                videoTitle = result.result.pageTitle,
                                thumbnailUrl = result.result.thumbnailUrl,
                                sourceAppLabel = detectedSource,
                            )
                        }
                    }
                    RouteResult.UnrecognizedLink -> errorMessage = "Couldn't recognize this link"
                    RouteResult.EmptyFormatList -> errorMessage = "No downloadable streams found"
                    is RouteResult.ExtractorError -> errorMessage = result.rawMessage
                }
            }

            VideoDownloaderTheme(darkTheme = settings.darkThemeEnabled) {
                val isDetection = detectionId != null || intent?.action != Intent.ACTION_SEND
                if (isDetection) {
                    QuickDownloadPopup(
                        fetchResult = fetchResult,
                        request = request,
                        errorMessage = errorMessage,
                        onDownload = { selectedStream ->
                            handleDownloadStream(selectedStream, fetchResult, app)
                        },
                        onMoreOptions = {
                            val result = fetchResult
                            if (result != null) {
                                val fetchId = System.currentTimeMillis().toString()
                                app.fetchResultCache[fetchId] = result
                                val mainIntent = Intent(this@ShareReceiverActivity, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    putExtra("open_fetch_id", fetchId)
                                }
                                startActivity(mainIntent)
                            }
                            finish()
                        },
                        onDismiss = { finish() },
                    )
                } else {
                    QuickDownloadSheet(
                        fetchResult = fetchResult,
                        errorMessage = errorMessage,
                        sourceLabel = request?.sourceAppLabel?.let { "from $it" },
                        onDownload = { selectedStream ->
                            handleDownloadStream(selectedStream, fetchResult, app)
                        },
                        onMoreOptions = { quickTab ->
                            val result = fetchResult
                            if (result != null) {
                                val fetchId = System.currentTimeMillis().toString()
                                app.fetchResultCache[fetchId] = result
                                val mainIntent = Intent(this@ShareReceiverActivity, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    putExtra("open_fetch_id", fetchId)
                                    putExtra("selected_tab", if (quickTab == QuickTab.AUDIO) "audio" else "video")
                                }
                                startActivity(mainIntent)
                            }
                            finish()
                        },
                        onDismiss = { finish() },
                    )
                }
            }
        }
    }

    private fun handleDownloadStream(
        selectedStream: StreamFormat,
        fetchResult: FetchResult?,
        app: VideoDownloaderApp,
    ) {
        lifecycleScope.launch {
            val result = fetchResult ?: return@launch
            val realStream = if (selectedStream.id.startsWith("popup_audio_") || selectedStream.id.startsWith("quick_audio_")) {
                selectedStream.copy(
                    id = selectedStream.id.removePrefix("popup_audio_").removePrefix("quick_audio_")
                )
            } else {
                selectedStream
            }

            val selection = if (realStream.kind == StreamKind.AUDIO_ONLY) {
                StreamSelection(mix = null, video = null, audio = listOf(realStream))
            } else {
                StreamSelection(mix = realStream)
            }

            val item = DownloadItem(
                id = UUID.randomUUID().toString(),
                title = result.pageTitle ?: result.sourceUrl,
                thumbnailUrl = result.thumbnailUrl,
                sourceUrl = result.sourceUrl,
                selection = selection,
                headers = RequestHeaders(),
                status = DownloadStatus.QUEUED,
            )
            app.downloadRepository.upsert(item)

            val serviceIntent = Intent(this@ShareReceiverActivity, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_START_QUEUE
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            android.widget.Toast.makeText(this@ShareReceiverActivity, "Added to downloads", android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun extractUrl(text: String): String? {
        val regex = Regex("""https?://[^\s<>"]+""")
        val raw = regex.find(text)?.value ?: return null
        return raw.trimEnd('.', ',', ';', ')', ']', '}')
    }
}
