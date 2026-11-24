package com.videodownloader.app.ui.quickpopup

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.videodownloader.app.MainActivity
import com.videodownloader.app.VideoDownloaderApp
import com.videodownloader.app.data.engine.RouteResult
import com.videodownloader.app.data.model.*
import com.videodownloader.app.service.DownloadForegroundService
import com.videodownloader.app.ui.theme.VideoDownloaderTheme
import kotlinx.coroutines.launch
import java.util.UUID

enum class ShareStep {
    CHOOSER,
    QUICK_DOWNLOAD
}

/**
 * Translucent activity implementing §4.4 Share-Intent Flow:
 * Step 1: Chooser ("Quick Download" vs "Open in Internal Browser")
 * Step 2: Quick Download view (or opens MainActivity with browser_url)
 */
class ShareReceiverActivity : ComponentActivity() {

    private var sharedUrl: String? = null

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
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent?.dataString
            ?: intent?.getStringExtra("url")

        sharedUrl = text?.let { extractUrl(it) }
    }

    private fun renderContent() {
        val app = application as VideoDownloaderApp

        setContent {
            val settings by app.settingsRepository.settingsFlow.collectAsState(initial = AppSettings())
            val targetUrl = sharedUrl

            VideoDownloaderTheme(darkTheme = settings.darkThemeEnabled) {
                val directQuickDownload = intent?.getBooleanExtra("direct_quick_download", true) ?: true
                var currentStep by remember {
                    mutableStateOf(if (directQuickDownload) ShareStep.QUICK_DOWNLOAD else ShareStep.CHOOSER)
                }
                var fetchResult by remember { mutableStateOf<FetchResult?>(null) }
                var isFetching by remember { mutableStateOf(false) }
                var errorMessage by remember { mutableStateOf<String?>(null) }

                fun startFetch(url: String) {
                    if (isFetching || fetchResult != null) return
                    isFetching = true
                    errorMessage = null
                    lifecycleScope.launch {
                        try {
                            val res = app.downloadRouter.fetch(url, RequestHeaders())
                            when (res) {
                                is RouteResult.Fetched -> {
                                    fetchResult = res.result
                                }
                                is RouteResult.ExtractorError -> {
                                    errorMessage = res.rawMessage
                                }
                                RouteResult.EmptyFormatList -> {
                                    errorMessage = "No downloadable streams found"
                                }
                                RouteResult.UnrecognizedLink -> {
                                    errorMessage = "Couldn't recognize this link"
                                }
                            }
                        } catch (e: Exception) {
                            errorMessage = e.message ?: "Failed to fetch media formats"
                        } finally {
                            isFetching = false
                        }
                    }
                }

                LaunchedEffect(targetUrl, currentStep) {
                    if (!targetUrl.isNullOrBlank() && currentStep == ShareStep.QUICK_DOWNLOAD && fetchResult == null && !isFetching) {
                        startFetch(targetUrl)
                    }
                }

                BackHandler {
                    if (currentStep == ShareStep.QUICK_DOWNLOAD && !directQuickDownload) {
                        currentStep = ShareStep.CHOOSER
                    } else {
                        finish()
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.4f))
                        .clickable { finish() },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = false) {}
                    ) {
                        if (targetUrl.isNullOrBlank()) {
                            // No link found in what you shared (§4.4)
                            NoLinkCard(onClose = { finish() })
                        } else {
                            val isMediaFile = remember(targetUrl) { isDirectMediaOrManifest(targetUrl) }

                            Crossfade(targetState = currentStep, label = "ShareFlow") { step ->
                                when (step) {
                                    ShareStep.CHOOSER -> {
                                        ShareChooserSheet(
                                            url = targetUrl,
                                            isMediaFile = isMediaFile,
                                            onQuickDownload = {
                                                currentStep = ShareStep.QUICK_DOWNLOAD
                                                startFetch(targetUrl)
                                            },
                                            onOpenInBrowser = {
                                                val mainIntent = Intent(this@ShareReceiverActivity, MainActivity::class.java).apply {
                                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                    putExtra("browser_url", targetUrl)
                                                }
                                                startActivity(mainIntent)
                                                finish()
                                            },
                                            onClose = { finish() }
                                        )
                                    }
                                    ShareStep.QUICK_DOWNLOAD -> {
                                        QuickDownloadSheet(
                                            fetchResult = fetchResult,
                                            errorMessage = errorMessage,
                                            onDownload = { stream ->
                                                val id = UUID.randomUUID().toString()
                                                val item = DownloadItem(
                                                    id = id,
                                                    title = fetchResult?.pageTitle ?: "Video",
                                                    thumbnailUrl = fetchResult?.thumbnailUrl,
                                                    sourceUrl = targetUrl,
                                                    selection = StreamSelection(
                                                        mix = stream.takeIf { it.kind == StreamKind.MIX },
                                                        video = stream.takeIf { it.kind == StreamKind.VIDEO_ONLY },
                                                        audio = listOfNotNull(stream.takeIf { it.kind == StreamKind.AUDIO_ONLY }),
                                                    ),
                                                    headers = RequestHeaders(),
                                                    status = DownloadStatus.QUEUED,
                                                    outputContainer = stream.container,
                                                )
                                                lifecycleScope.launch {
                                                    app.downloadRepository.upsert(item)
                                                    val svcIntent = Intent(this@ShareReceiverActivity, DownloadForegroundService::class.java).apply {
                                                        action = DownloadForegroundService.ACTION_START_QUEUE
                                                    }
                                                    androidx.core.content.ContextCompat.startForegroundService(this@ShareReceiverActivity, svcIntent)
                                                }
                                                Toast.makeText(this@ShareReceiverActivity, "Added to downloads", Toast.LENGTH_SHORT).show()
                                                finish()
                                            },
                                            onMoreOptions = { _ ->
                                                fetchResult?.let { res ->
                                                    val fetchId = System.currentTimeMillis().toString()
                                                    app.fetchResultCache[fetchId] = res
                                                    val intent = Intent(this@ShareReceiverActivity, MainActivity::class.java).apply {
                                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                                        putExtra("fetch_id", fetchId)
                                                    }
                                                    startActivity(intent)
                                                    finish()
                                                }
                                            },
                                            onDismiss = { finish() }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun extractUrl(text: String): String? {
    val regex = Regex("https?://[a-zA-Z0-9.-]+(?:/[^\\s]*)?")
    return regex.find(text)?.value
}

internal fun isDirectMediaOrManifest(url: String): Boolean {
    val lower = url.lowercase()
    val path = try { Uri.parse(url).path?.lowercase() ?: "" } catch (_: Exception) { "" }
    if (lower.contains(".m3u8") || lower.contains(".mpd")) return true
    val extensions = listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac")
    return extensions.any { path.endsWith(it) }
}

@Composable
private fun ShareChooserSheet(
    url: String,
    isMediaFile: Boolean,
    onQuickDownload: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onClose: () -> Unit
) {
    val uri = try { Uri.parse(url) } catch (_: Exception) { null }
    val host = uri?.host ?: "link"

    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Drag handle
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Shared link",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Link row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = host,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Option 1: Quick Download
            ChooserOptionCard(
                icon = Icons.Filled.Bolt,
                title = "Quick Download",
                subtitle = "Choose quality and save now",
                enabled = true,
                onClick = onQuickDownload
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Option 2: Open in Internal Browser
            ChooserOptionCard(
                icon = Icons.Filled.Public,
                title = "Open in Internal Browser",
                subtitle = if (isMediaFile) "This link is a video file. Use Quick Download." else "Play the page and catch the video",
                enabled = !isMediaFile,
                onClick = onOpenInBrowser
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ChooserOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val alpha = if (enabled) 1f else 0.38f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NoLinkCard(onClose: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "No link found in what you shared",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedButton(
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Close")
            }
        }
    }
}
