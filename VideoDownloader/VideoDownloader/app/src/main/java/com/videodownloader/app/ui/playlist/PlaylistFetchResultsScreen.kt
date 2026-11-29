package com.videodownloader.app.ui.playlist

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.videodownloader.app.data.engine.PlaylistCommonQualities
import com.videodownloader.app.data.engine.PlaylistEngine
import com.videodownloader.app.data.engine.PlaylistSessionState
import com.videodownloader.app.data.model.PlaylistQualityChoice
import com.videodownloader.app.data.model.PlaylistQualityKind
import com.videodownloader.app.data.model.PlaylistVideoState
import com.videodownloader.app.service.DownloadForegroundService
import com.videodownloader.app.ui.components.GradientButton
import com.videodownloader.app.ui.components.PillChip
import com.videodownloader.app.ui.theme.LocalActionGradient
import com.videodownloader.app.ui.theme.LocalChipPalette
import com.videodownloader.app.ui.theme.ThumbnailGradient
import com.videodownloader.app.ui.theme.tabular
import com.videodownloader.app.util.currentApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Full-screen Playlist Fetch Results (§2.5, §4.10, Design §14).
 * Runs bounded 3-concurrent analysis with 10-minute cache and builds the common quality intersection.
 */
@Composable
fun PlaylistFetchResultsScreen(
    sessionId: String,
    onOpenVideoWise: () -> Unit,
    onDownloadQueued: (queuedCount: Int) -> Unit,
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

    var isAnalyzing by remember { mutableStateOf(!session.analysisCompleted) }
    var doneCount by remember { mutableIntStateOf(session.analyzedDone) }
    val totalCount = session.info.entries.size

    var commonQualities by remember {
        mutableStateOf(PlaylistEngine.computeCommonQualities(session.analyses.values.toList()))
    }
    var selectedQuality by remember { mutableStateOf(session.selectedCommonQuality) }
    var includeChapters by remember { mutableStateOf(session.includeChapters) }
    var includeThumbnail by remember { mutableStateOf(session.includeThumbnail) }

    var videoExpanded by rememberSaveable { mutableStateOf(true) }
    var audioExpanded by rememberSaveable { mutableStateOf(false) }

    var analysisJob by remember { mutableStateOf<Job?>(null) }

    fun applyDefaultSelectionAfterAnalysis(common: PlaylistCommonQualities) {
        if (session.selectedCommonQuality != null) {
            selectedQuality = session.selectedCommonQuality
            return
        }
        val preferred = if (!session.sheetIsAudioTab) {
            common.videoQualities.firstOrNull { it.heightPx == session.sheetVideoHeight }
                ?: common.videoQualities.firstOrNull()
        } else {
            common.audioQualities.minByOrNull { kotlin.math.abs(it.bitrateKbps - session.sheetAudioKbps) }
                ?: common.videoQualities.firstOrNull()
        }
        selectedQuality = preferred
        session.selectedCommonQuality = preferred
    }

    fun startAnalysis(retryFailedOnly: Boolean = false) {
        analysisJob?.cancel()
        if (retryFailedOnly) {
            session.analyses.values.filter { it.state == PlaylistVideoState.FAILED }.forEach {
                session.analyses[it.entry.id] = it.copy(state = PlaylistVideoState.PENDING, error = null)
            }
        }
        isAnalyzing = true
        session.isAnalyzing = true
        analysisJob = scope.launch {
            try {
                app.playlistEngine.analyzePlaylist(session) { done, _ ->
                    doneCount = done
                    session.analyzedDone = done
                }
                val computed = PlaylistEngine.computeCommonQualities(session.analyses.values.toList())
                commonQualities = computed
                session.analysisCompleted = true
                session.isAnalyzing = false
                isAnalyzing = false
                applyDefaultSelectionAfterAnalysis(computed)
            } catch (_: CancellationException) {
                session.isAnalyzing = false
                isAnalyzing = false
            }
        }
    }

    LaunchedEffect(sessionId) {
        if (!session.analysisCompleted) {
            startAnalysis(retryFailedOnly = false)
        } else {
            commonQualities = PlaylistEngine.computeCommonQualities(session.analyses.values.toList())
            applyDefaultSelectionAfterAnalysis(commonQualities)
        }
    }

    fun cancelAndBack() {
        analysisJob?.cancel()
        onBack()
    }

    BackHandler {
        cancelAndBack()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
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
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = ::cancelAndBack,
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
                    Text(
                        text = "Playlist Fetch Results",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Header Card (§14: 16:9 preview card with playlist_play badge, no duration chip)
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(ThumbnailGradient),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (!session.info.firstThumbnailUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = session.info.firstThumbnailUrl,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(8.dp)
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = session.info.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillChip(
                                        text = session.info.sourceLabel,
                                        backgroundColor = chips.neutralFill,
                                        contentColor = chips.neutralText,
                                    )
                                    PillChip(
                                        text = "${session.info.entries.size} videos",
                                        backgroundColor = chips.neutralFill,
                                        contentColor = chips.neutralText,
                                    )
                                }
                            }
                        }
                    }

                    if (isAnalyzing) {
                        item {
                            val announceBucket = (doneCount / 10) * 10
                            val progress = if (totalCount > 0) (doneCount.toFloat() / totalCount).coerceIn(0f, 1f) else 0f
                            val gradient = LocalActionGradient.current
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics {
                                        liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                                        contentDescription = "Analyzing $announceBucket of $totalCount videos"
                                    },
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Analyzing $doneCount of $totalCount videos...",
                                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold).tabular(),
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = "Qualities available in every video will be listed here.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        TextButton(onClick = ::cancelAndBack) {
                                            Text("Cancel")
                                        }
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(progress)
                                                .fillMaxHeight()
                                                .background(gradient),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        if (commonQualities.failedCount > 0) {
                            item {
                                val k = commonQualities.failedCount
                                val msg = if (k == 1) {
                                    "1 video couldn't be read and will be skipped."
                                } else {
                                    "$k videos couldn't be read and will be skipped."
                                }
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                    color = chips.warningFill,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Warning,
                                            contentDescription = null,
                                            tint = chips.warningText,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = chips.warningText,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = { startAnalysis(retryFailedOnly = true) }) {
                                            Text("Retry", fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }

                        // Common Video block
                        item {
                            PlaylistQualityBlockCard(
                                title = "Video",
                                count = commonQualities.videoQualities.size,
                                expanded = videoExpanded,
                                onToggle = { videoExpanded = !videoExpanded },
                            ) {
                                if (commonQualities.videoQualities.isEmpty()) {
                                    Text(
                                        text = "No video quality is available in every video.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "Use Video-wise quality to choose for each video.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        commonQualities.videoQualities.forEachIndexed { idx, choice ->
                                            val isSelected = selectedQuality == choice
                                            CommonQualityRow(
                                                title = choice.displayLabel,
                                                subtitle = "${choice.containerLabel} · In all ${commonQualities.analyzedCount} videos",
                                                isBest = idx == 0,
                                                isSelected = isSelected,
                                                onClick = {
                                                    selectedQuality = choice
                                                    session.selectedCommonQuality = choice
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Common Audio block
                        item {
                            PlaylistQualityBlockCard(
                                title = "Audio",
                                count = commonQualities.audioQualities.size,
                                expanded = audioExpanded,
                                onToggle = { audioExpanded = !audioExpanded },
                            ) {
                                if (commonQualities.audioQualities.isEmpty()) {
                                    Text(
                                        text = "No audio quality is available in every video.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "Use Video-wise quality to choose for each video.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        commonQualities.audioQualities.forEachIndexed { idx, choice ->
                                            val isSelected = selectedQuality == choice
                                            CommonQualityRow(
                                                title = choice.displayLabel,
                                                subtitle = "${choice.containerLabel} · In all ${commonQualities.analyzedCount} videos",
                                                isBest = idx == 0,
                                                isSelected = isSelected,
                                                onClick = {
                                                    selectedQuality = choice
                                                    session.selectedCommonQuality = choice
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Include Chapters & Include Thumbnail (§14: No Subtitles block)
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                includeChapters = !includeChapters
                                                session.includeChapters = includeChapters
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = includeChapters,
                                            onCheckedChange = {
                                                includeChapters = it
                                                session.includeChapters = it
                                            },
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Include Chapters",
                                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                includeThumbnail = !includeThumbnail
                                                session.includeThumbnail = includeThumbnail
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = includeThumbnail,
                                            onCheckedChange = {
                                                includeThumbnail = it
                                                session.includeThumbnail = it
                                            },
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Include Thumbnail",
                                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item { Spacer(Modifier.height(108.dp)) }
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
                    val summaryText = selectedQuality?.let { q ->
                        "${q.displayLabel} · ${q.containerLabel.substringBefore(" ·")} · ${session.info.entries.size} videos"
                    } ?: "Select a quality to continue"

                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenVideoWise,
                            enabled = !isAnalyzing,
                            modifier = Modifier
                                .weight(0.4f)
                                .height(56.dp),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Text(
                                text = "Video-wise quality",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(modifier = Modifier.weight(0.6f)) {
                            GradientButton(
                                text = "Download",
                                icon = Icons.Rounded.Download,
                                height = 56.dp,
                                enabled = !isAnalyzing && selectedQuality != null,
                                onClick = {
                                    scope.launch {
                                        val items = PlaylistQueueHelper.buildDownloadItemsFromPlan(session)
                                        PlaylistQueueHelper.enqueueItems(app, items)
                                        val intent = Intent(app, DownloadForegroundService::class.java).apply {
                                            action = DownloadForegroundService.ACTION_START_QUEUE
                                        }
                                        runCatching { ContextCompat.startForegroundService(app, intent) }
                                        runCatching { view.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) }
                                        onDownloadQueued(items.size)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistQualityBlockCard(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                PillChip(text = count.toString())
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

@Composable
private fun CommonQualityRow(
    title: String,
    subtitle: String,
    isBest: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val chips = LocalChipPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else MaterialTheme.colorScheme.surfaceVariant,
        border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = isSelected, onClick = onClick)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (isBest) {
                        PillChip(
                            text = "Best",
                            backgroundColor = chips.primaryFill,
                            contentColor = chips.primaryText,
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
