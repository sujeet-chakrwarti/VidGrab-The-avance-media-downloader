package com.videodownloader.app.ui.playlist

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.videodownloader.app.data.engine.PlaylistStreamCache
import com.videodownloader.app.data.engine.RouteResult
import com.videodownloader.app.data.model.FetchHandoff
import com.videodownloader.app.data.model.PlaylistEntry
import com.videodownloader.app.data.model.PlaylistVideoState
import com.videodownloader.app.service.DownloadForegroundService
import com.videodownloader.app.ui.components.GradientButton
import com.videodownloader.app.ui.theme.LocalChipPalette
import com.videodownloader.app.ui.theme.ThumbnailGradient
import com.videodownloader.app.ui.theme.tabular
import com.videodownloader.app.util.currentApp
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Video-wise quality list screen (§2.5, §4.10, Design §14).
 */
@Composable
fun VideoWiseQualityScreen(
    sessionId: String,
    onOpenSingleFetchResults: (FetchHandoff) -> Unit,
    onStartDownload: (queuedCount: Int) -> Unit,
    onBack: () -> Unit,
) {
    val app = currentApp()
    val session = app.playlistSessions[sessionId]
    if (session == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val scope = rememberCoroutineScope()
    val chips = LocalChipPalette.current
    val view = LocalView.current

    var retryingEntryId by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    val entries = session.info.entries
    val common = session.selectedCommonQuality

    // Count how many videos lack any usable quality
    val noQualityCount = remember(refreshTick, common, session.perVideoOverrides.size) {
        entries.count { e ->
            val hasOverride = session.perVideoOverrides[e.id]?.isValid == true
            val state = session.analyses[e.id]?.state
            !hasOverride && (common == null || state == PlaylistVideoState.FAILED)
        }
    }
    val hasAtLeastOneReady = noQualityCount < entries.size

    fun openEntryFetchResults(entry: PlaylistEntry) {
        val cached = PlaylistStreamCache.get(entry.url) ?: session.analyses[entry.id]?.fetchResult
        if (cached != null) {
            onOpenSingleFetchResults(
                FetchHandoff(
                    result = cached,
                    playlistSessionId = session.id,
                    playlistEntryId = entry.id,
                )
            )
            return
        }
        retryingEntryId = entry.id
        scope.launch {
            val res = app.playlistEngine.extractSingleVideoYtDlpWithRetry(entry.url, session.headers, maxRetries = 1)
            retryingEntryId = null
            val hasStreams = res is RouteResult.Fetched &&
                (res.result.mixStreams.isNotEmpty() ||
                    res.result.videoOnlyStreams.isNotEmpty() ||
                    res.result.audioOnlyStreams.isNotEmpty())
            if (res is RouteResult.Fetched && hasStreams) {
                PlaylistStreamCache.put(entry.url, res.result)
                session.analyses[entry.id] = com.videodownloader.app.data.model.PlaylistVideoAnalysis(
                    entry = entry,
                    state = PlaylistVideoState.READY,
                    fetchResult = res.result,
                )
                refreshTick++
                onOpenSingleFetchResults(
                    FetchHandoff(
                        result = res.result,
                        playlistSessionId = session.id,
                        playlistEntryId = entry.id,
                    )
                )
            } else {
                snackbarHostState.showSnackbar("Couldn't read video streams")
            }
        }
    }

    BackHandler { onBack() }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Bar (§14)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Video-wise quality",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${entries.size} videos",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 112.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        val analysis = session.analyses[entry.id]
                        val override = session.perVideoOverrides[entry.id]
                        val isRetrying = retryingEntryId == entry.id

                        val chipLabel: String
                        val chipBg: Color
                        val chipFg: Color
                        val hasSavedCheck: Boolean
                        val isErrorChip: Boolean

                        when {
                            override != null && override.isValid -> {
                                hasSavedCheck = true
                                isErrorChip = false
                                chipLabel = when {
                                    override.mix != null -> override.mix.qualityLabel.replace(Regex("""(?i)\s*\(auto-merged\)"""), "").trim()
                                    override.video != null -> override.video.qualityLabel
                                    override.audio.isNotEmpty() -> override.audio.first().qualityLabel
                                    else -> "Custom"
                                }
                                chipBg = chips.primaryFill
                                chipFg = chips.primaryText
                            }
                            analysis?.state == PlaylistVideoState.FAILED -> {
                                hasSavedCheck = false
                                isErrorChip = true
                                chipLabel = "Couldn't read"
                                chipBg = chips.errorFill
                                chipFg = chips.errorText
                            }
                            common != null -> {
                                hasSavedCheck = false
                                isErrorChip = false
                                chipLabel = common.displayLabel
                                chipBg = chips.primaryFill
                                chipFg = chips.primaryText
                            }
                            else -> {
                                hasSavedCheck = false
                                isErrorChip = false
                                chipLabel = "Choose"
                                chipBg = chips.warningFill
                                chipFg = chips.warningText
                            }
                        }

                        val rowA11y = if (chipLabel == "Choose") {
                            "${entry.title}, no quality chosen"
                        } else {
                            "${entry.title}, $chipLabel chosen"
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 72.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .semantics(mergeDescendants = true) { contentDescription = rowA11y }
                                .clickable(enabled = !isRetrying) { openEntryFetchResults(entry) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 72.dp, height = 46.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ThumbnailGradient),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (!entry.thumbnailUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = entry.thumbnailUrl,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    entry.durationMs?.takeIf { it > 0 }?.let { ms ->
                                        val totalSec = ms / 1000
                                        val min = totalSec / 60
                                        val sec = totalSec % 60
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(3.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color.Black.copy(alpha = 0.72f))
                                                .padding(horizontal = 4.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = String.format(Locale.US, "%d:%02d", min, sec),
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.width(12.dp))

                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )

                                Spacer(Modifier.width(8.dp))

                                if (isRetrying) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Surface(
                                        shape = CircleShape,
                                        color = chipBg,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            AnimatedVisibility(visible = hasSavedCheck, enter = fadeIn()) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = chipFg,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                            }
                                            if (isErrorChip) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = null,
                                                    tint = chipFg,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                            }
                                            Text(
                                                text = chipLabel,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = chipFg,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sticky Bottom Bar (§14)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .shadow(elevation = 12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (noQualityCount > 0) {
                        val warnMsg = if (noQualityCount == 1) {
                            "1 video has no quality and will be skipped."
                        } else {
                            "$noQualityCount videos have no quality and will be skipped."
                        }
                        Text(
                            text = warnMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = chips.warningText,
                        )
                        Spacer(Modifier.height(6.dp))
                    }

                    GradientButton(
                        text = "Start download",
                        icon = Icons.Rounded.Download,
                        height = 56.dp,
                        enabled = hasAtLeastOneReady,
                        onClick = {
                            scope.launch {
                                val items = PlaylistQueueHelper.buildDownloadItemsFromPlan(session)
                                PlaylistQueueHelper.enqueueItems(app, items)
                                val intent = Intent(app, DownloadForegroundService::class.java).apply {
                                    action = DownloadForegroundService.ACTION_START_QUEUE
                                }
                                runCatching { ContextCompat.startForegroundService(app, intent) }
                                runCatching { view.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) }
                                onStartDownload(items.size)
                            }
                        }
                    )
                }
            }
        }
    }
}
