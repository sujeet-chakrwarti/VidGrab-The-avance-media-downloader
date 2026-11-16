package com.videodownloader.app.ui.downloadmanager

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.videodownloader.app.R
import com.videodownloader.app.data.model.DownloadItem
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.ui.components.PillChip
import com.videodownloader.app.ui.theme.LocalActionGradient
import com.videodownloader.app.ui.theme.ThumbnailGradient
import com.videodownloader.app.util.SimpleViewModelFactory
import com.videodownloader.app.util.currentApp
import java.io.File

@Composable
fun DownloadManagerScreen() {
    val app = currentApp()
    val viewModel: DownloadManagerViewModel = viewModel(
        factory = SimpleViewModelFactory { DownloadManagerViewModel(it.downloadRepository, it) }.also { SimpleViewModelFactory.appRef = app }
    )
    val state by viewModel.uiState.collectAsState()

    // Calculate count badges for Active and Failed
    val activeCount = remember(state.items) { state.items.count { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.QUEUED } }
    val failedCount = remember(state.items) { state.items.count { it.status == DownloadStatus.FAILED } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp, bottom = 90.dp), // extra space for floating bottom bar
        ) {
            // ── Top Bar: "Downloads" ──
            Text(
                text = "Downloads",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(Modifier.height(16.dp))

            // ── Filter Chips (All, Active, Completed, Failed) ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ManagerFilterChip(
                    label = "All",
                    isSelected = state.filter == DownloadFilter.ALL,
                    onClick = { viewModel.onFilterSelected(DownloadFilter.ALL) },
                )
                ManagerFilterChip(
                    label = "Active",
                    count = activeCount,
                    isSelected = state.filter == DownloadFilter.ACTIVE,
                    onClick = { viewModel.onFilterSelected(DownloadFilter.ACTIVE) },
                )
                ManagerFilterChip(
                    label = "Completed",
                    isSelected = state.filter == DownloadFilter.COMPLETED,
                    onClick = { viewModel.onFilterSelected(DownloadFilter.COMPLETED) },
                )
                ManagerFilterChip(
                    label = "Failed",
                    count = failedCount,
                    isErrorCount = true,
                    isSelected = state.filter == DownloadFilter.FAILED,
                    onClick = { viewModel.onFilterSelected(DownloadFilter.FAILED) },
                )
            }

            Spacer(Modifier.height(16.dp))

            // ── Downloads List / Empty state ──
            if (state.items.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(LocalActionGradient.current),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        val emptyTitle = if (state.filter == DownloadFilter.FAILED) "No failed downloads" else "No downloads yet"
                        Text(
                            text = emptyTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Paste a link on Home to get started",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(state.items, key = { it.id }) { item ->
                        DownloadCard(
                            item = item,
                            onPauseResume = { viewModel.onPauseResume(item) },
                            onRetry = { viewModel.onRetry(item) },
                            onCancelOrDelete = { viewModel.onCancelOrDelete(item) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Filter Chip matching Figma template EL-ca3947c9.
 */
@Composable
private fun ManagerFilterChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    count: Int = 0,
    isErrorCount: Boolean = false,
) {
    Surface(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            if (count > 0) {
                Spacer(Modifier.width(6.dp))
                val badgeColor = if (isErrorCount) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(badgeColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (count > 9) "9+" else count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = Color.White,
                    )
                }
            }
        }
    }
}

/**
 * Download item card matching Figma template EL-c8b18ec4.
 */
@Composable
private fun DownloadCard(
    item: DownloadItem,
    onPauseResume: () -> Unit,
    onRetry: () -> Unit,
    onCancelOrDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val gradient = LocalActionGradient.current

    val isAudio = item.selection.audio.isNotEmpty() && item.selection.video == null && item.selection.mix == null
    val typeContainer = item.outputContainer.uppercase().ifEmpty { if (isAudio) "M4A" else "MP4" }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable {
                if (item.status == DownloadStatus.COMPLETED && item.outputFilePath != null) {
                    val file = File(item.outputFilePath)
                    if (file.exists()) {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        val ext = file.extension.lowercase()
                        val mimeType = when (ext) {
                            "m4a", "aac" -> "audio/mp4"
                            "mp3" -> "audio/mpeg"
                            "opus", "ogg" -> "audio/ogg"
                            "wav" -> "audio/wav"
                            "flac" -> "audio/flac"
                            "webm" -> if (isAudio) "audio/webm" else "video/webm"
                            else -> if (ext in listOf("mp4", "mkv", "avi", "mov", "3gp")) "video/*" else "*/*"
                        }
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mimeType)
                            flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        }
                        context.startActivity(intent)
                    }
                } else if (item.status == DownloadStatus.FAILED) {
                    onRetry()
                }
            },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Thumbnail 88x56 dp
                Box(
                    modifier = Modifier
                        .size(width = 88.dp, height = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ThumbnailGradient),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!item.thumbnailUrl.isNullOrEmpty()) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.85f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isAudio) Icons.Rounded.MusicNote else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    PillChip(
                        text = typeContainer,
                        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.width(8.dp))

                // Action button (40dp circle) or overflow
                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Actions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        if (item.status == DownloadStatus.ACTIVE || item.status == DownloadStatus.PAUSED) {
                            DropdownMenuItem(
                                text = { Text(if (item.status == DownloadStatus.ACTIVE) "Pause" else "Resume") },
                                onClick = { onPauseResume(); menuOpen = false },
                            )
                        }
                        if (item.status == DownloadStatus.FAILED) {
                            DropdownMenuItem(
                                text = { Text("Retry") },
                                onClick = { onRetry(); menuOpen = false },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Cancel / Delete") },
                            onClick = { onCancelOrDelete(); menuOpen = false },
                        )
                    }
                }
            }

            // ── Progress Bar & Status Line ──
            if (item.status == DownloadStatus.ACTIVE) {
                Spacer(Modifier.height(10.dp))
                // Progress bar (6dp height, gradient brush)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val progressFraction = (item.progressPercent.coerceIn(0, 100)) / 100f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction = progressFraction)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp))
                            .background(gradient)
                    )
                }
            } else if (item.status == DownloadStatus.PAUSED) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val progressFraction = (item.progressPercent.coerceIn(0, 100)) / 100f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction = progressFraction)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.outline)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Status Line & Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = getStatusText(item),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Inline quick action button
                when (item.status) {
                    DownloadStatus.ACTIVE -> {
                        IconButton(
                            onClick = onPauseResume,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Pause,
                                contentDescription = "Pause",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    DownloadStatus.PAUSED -> {
                        IconButton(
                            onClick = onPauseResume,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Resume",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    DownloadStatus.FAILED -> {
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f)),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Retry",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    else -> {}
                }
            }
        }
    }
}

private fun getStatusText(item: DownloadItem): String = when (item.status) {
    DownloadStatus.ACTIVE -> {
        val speedMb = "%.1f".format(java.util.Locale.US, item.speedBytesPerSec / 1024.0 / 1024.0)
        val etaStr = item.etaSeconds?.let {
            val mins = it / 60
            val secs = it % 60
            "%d:%02d".format(java.util.Locale.US, mins, secs)
        } ?: "--:--"
        val totalBytes = resolveEstimatedSize(item)
        if (totalBytes > 0L) {
            val downloadedBytes = (totalBytes * (item.progressPercent.coerceIn(0, 100))) / 100
            "Downloading... ${item.progressPercent}% · ${formatDisplaySize(downloadedBytes)} / ${formatDisplaySize(totalBytes)} · $speedMb MB/s"
        } else {
            "Downloading... ${item.progressPercent}% · $speedMb MB/s · ETA $etaStr"
        }
    }
    DownloadStatus.COMPLETED -> {
        val realSize = resolveRealSize(item)
        if (realSize > 0L) {
            "Completed · ${formatDisplaySize(realSize)}"
        } else {
            "Completed"
        }
    }
    DownloadStatus.FAILED -> "Failed · Tap to retry"
    DownloadStatus.PAUSED -> {
        val totalBytes = resolveEstimatedSize(item)
        if (totalBytes > 0L) {
            val downloadedBytes = (totalBytes * (item.progressPercent.coerceIn(0, 100))) / 100
            "Paused · ${item.progressPercent}% · ${formatDisplaySize(downloadedBytes)} / ${formatDisplaySize(totalBytes)}"
        } else {
            "Paused · ${item.progressPercent}%"
        }
    }
    DownloadStatus.QUEUED -> "Queued"
}

private fun resolveRealSize(item: DownloadItem): Long {
    if ((item.finalSizeBytes ?: 0L) > 0L) return item.finalSizeBytes!!
    val path = item.outputFilePath
    if (!path.isNullOrBlank()) {
        val f = java.io.File(path)
        if (f.exists() && f.length() > 0L) return f.length()
    }
    return resolveEstimatedSize(item)
}

private fun resolveEstimatedSize(item: DownloadItem): Long {
    return item.selection.mix?.estimatedSizeBytes?.takeIf { it > 0 }
        ?: item.selection.video?.estimatedSizeBytes?.takeIf { it > 0 }
        ?: item.selection.audio.firstOrNull()?.estimatedSizeBytes?.takeIf { it > 0 }
        ?: 0L
}

private fun formatDisplaySize(bytes: Long): String {
    if (bytes <= 0L) return ""
    return when {
        bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(java.util.Locale.US, bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f MB".format(java.util.Locale.US, bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(java.util.Locale.US, bytes / 1024.0)
        else -> "$bytes B"
    }
}
