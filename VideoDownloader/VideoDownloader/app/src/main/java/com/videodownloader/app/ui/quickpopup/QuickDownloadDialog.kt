package com.videodownloader.app.ui.quickpopup

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.videodownloader.app.R
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.ui.components.GradientButton
import com.videodownloader.app.ui.components.PillChip
import com.videodownloader.app.ui.theme.ThumbnailGradient

enum class QuickTab { VIDEO, AUDIO }

/**
 * Quick Download bottom sheet popup matching §5 of the design spec and Figma design.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickDownloadSheet(
    fetchResult: FetchResult?,
    errorMessage: String?,
    sourceLabel: String? = null,
    onDownload: (StreamFormat) -> Unit,
    onMoreOptions: (QuickTab) -> Unit,
    onDismiss: () -> Unit,
) {
    var activeTab by remember { mutableStateOf(QuickTab.VIDEO) }

    // Video streams (Mix streams or VideoOnly streams >= 360p, sorted by resolution descending)
    val videoStreams = remember(fetchResult) {
        val streams = when {
            !fetchResult?.mixStreams.isNullOrEmpty() -> fetchResult?.mixStreams.orEmpty()
            !fetchResult?.videoOnlyStreams.isNullOrEmpty() -> fetchResult?.videoOnlyStreams.orEmpty()
            else -> emptyList()
        }
        val above360 = streams.filter { it.effectiveResolutionPx >= 360 }
        if (above360.isNotEmpty()) above360 else streams
    }

    // Audio streams sorted strictly by highest bitrate descending (160 kbps Opus gets Best over 128/48 kbps)
    val audioStreams = remember(fetchResult) {
        val audioList = fetchResult?.audioOnlyStreams.orEmpty()
        val sortedList = audioList.sortedWith(
            compareByDescending<StreamFormat> {
                Regex("(\\d+)").find(it.qualityLabel)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }.thenByDescending { it.estimatedSizeBytes ?: 0L }
        )
        val result = mutableListOf<StreamFormat>()
        sortedList.forEach { audio ->
            val cleanContainer = when (audio.container.lowercase()) {
                "m4a", "aac" -> "m4a"
                "webm", "opus" -> "opus"
                "mp3" -> "mp3"
                else -> audio.container
            }
            if (result.none { it.qualityLabel == audio.qualityLabel && it.container.equals(cleanContainer, ignoreCase = true) }) {
                result.add(
                    audio.copy(
                        id = "quick_audio_${audio.id}",
                        qualityLabel = audio.qualityLabel,
                        container = cleanContainer,
                    )
                )
            }
        }
        result
    }

    var selectedVideo by remember(videoStreams) { mutableStateOf(videoStreams.firstOrNull()) }
    var selectedAudio by remember(audioStreams) { mutableStateOf(audioStreams.firstOrNull()) }

    // If there are no video streams but audio streams exist, default to AUDIO tab
    LaunchedEffect(videoStreams, audioStreams) {
        if (videoStreams.isEmpty() && audioStreams.isNotEmpty()) {
            activeTab = QuickTab.AUDIO
        }
    }

    val displaySource = sourceLabel?.takeIf { it.isNotBlank() } ?: remember(fetchResult?.sourceUrl) {
        val url = fetchResult?.sourceUrl.orEmpty()
        when {
            url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true) -> "from YouTube"
            url.contains("instagram.com", ignoreCase = true) -> "from Instagram"
            url.contains("tiktok.com", ignoreCase = true) -> "from TikTok"
            url.contains("twitter.com", ignoreCase = true) || url.contains("x.com", ignoreCase = true) -> "from X"
            url.contains("reddit.com", ignoreCase = true) -> "from Reddit"
            url.contains("vimeo.com", ignoreCase = true) -> "from Vimeo"
            url.contains("soundcloud.com", ignoreCase = true) -> "from SoundCloud"
            else -> {
                val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()
                if (!host.isNullOrBlank()) "from $host" else "from Shared Link"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline)
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            // ── Top label: "Quick Download" ──
            Text(
                text = "Quick Download",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )

            Spacer(Modifier.height(8.dp))

            // ── Header Row: Thumbnail (56dp, 14dp radius), Title, Source, Close button ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Thumbnail
                Box(
                    modifier = Modifier
                        .size(width = 64.dp, height = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ThumbnailGradient),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!fetchResult?.thumbnailUrl.isNullOrEmpty()) {
                        AsyncImage(
                            model = fetchResult?.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fetchResult?.pageTitle ?: "Video Downloader",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = displaySource,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.width(8.dp))

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // ── Segmented Control: Video | Audio (44dp high, fully rounded 22dp) ──
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(3.dp),
                ) {
                    // Video segment
                    val isVideo = activeTab == QuickTab.VIDEO
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(20.dp))
                            .then(
                                if (isVideo) Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                                else Modifier
                            )
                            .clickable { activeTab = QuickTab.VIDEO },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Movie,
                                contentDescription = null,
                                tint = if (isVideo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Video",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isVideo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // Audio segment
                    val isAudio = activeTab == QuickTab.AUDIO
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(20.dp))
                            .then(
                                if (isAudio) Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                                else Modifier
                            )
                            .clickable { activeTab = QuickTab.AUDIO },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = if (isAudio) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Audio",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isAudio) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ── Stream list (Max 4 items visible, scrollable) ──
            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else if (fetchResult == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.5.dp,
                    )
                }
            } else {
                Crossfade(targetState = activeTab, label = "tab_fade") { tab ->
                    when (tab) {
                        QuickTab.VIDEO -> {
                            LazyColumn(
                                modifier = Modifier.heightIn(max = 240.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(videoStreams) { stream ->
                                    val isSelected = stream.id == selectedVideo?.id
                                    val isTop = stream == videoStreams.firstOrNull()
                                    QuickStreamRow(
                                        title = stream.qualityLabel,
                                        subtitle = "${stream.container.uppercase()} · ${stream.codec.ifBlank { "H.264" }}",
                                        sizeText = stream.estimatedSizeBytes?.let { " · %.1f MB".format(it / 1024.0 / 1024.0) } ?: "",
                                        isSelected = isSelected,
                                        isBest = isTop,
                                        isAutoMerged = stream.isSynthesized,
                                        onClick = { selectedVideo = stream },
                                    )
                                }
                            }
                        }
                        QuickTab.AUDIO -> {
                            Column {
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 210.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(audioStreams) { stream ->
                                        val isSelected = stream.id == selectedAudio?.id
                                        val isTop = stream == audioStreams.firstOrNull()
                                        val containerLabel = if (stream.container.equals("m4a", ignoreCase = true)) "M4A · AAC" else "WebM · OPUS"
                                        QuickStreamRow(
                                            title = stream.qualityLabel,
                                            subtitle = containerLabel,
                                            sizeText = stream.estimatedSizeBytes?.let { " · %.1f MB".format(it / 1024.0 / 1024.0) } ?: "",
                                            isSelected = isSelected,
                                            isBest = isTop,
                                            isAutoMerged = false,
                                            onClick = { selectedAudio = stream },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                val audioType = if (selectedAudio?.container?.equals("opus", ignoreCase = true) == true) "OPUS" else "M4A"
                                Text(
                                    text = "Saved as $audioType — original quality, no conversion.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // ── Button Row: More Options (40% width) + Download (60% width) ──
            val currentSelected = if (activeTab == QuickTab.VIDEO) selectedVideo else selectedAudio
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { onMoreOptions(activeTab) },
                    enabled = fetchResult != null,
                    modifier = Modifier
                        .weight(0.42f)
                        .height(52.dp),
                    shape = RoundedCornerShape(26.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.action_more_options),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                GradientButton(
                    text = stringResource(R.string.action_download),
                    icon = Icons.Rounded.Download,
                    height = 52.dp,
                    enabled = currentSelected != null,
                    onClick = { currentSelected?.let(onDownload) },
                    modifier = Modifier.weight(0.58f),
                )
            }
        }
    }
}

/**
 * Individual stream option row matching Figma template EL-6f60391e.
 */
@Composable
private fun QuickStreamRow(
    title: String,
    subtitle: String,
    sizeText: String,
    isSelected: Boolean,
    isBest: Boolean,
    isAutoMerged: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = androidx.compose.foundation.BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Radio button indicator
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(
                        width = 2.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                val cleanTitle = remember(title) {
                    title.replace(Regex("""(?i)\s*\(auto-merged\)"""), "").trim()
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = cleanTitle,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (isBest) {
                        Spacer(Modifier.width(6.dp))
                        PillChip(
                            text = "Best",
                            backgroundColor = Color(0xFF1FB57A).copy(alpha = 0.15f),
                            contentColor = Color(0xFF1FB57A),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (isAutoMerged) {
                        Spacer(Modifier.width(6.dp))
                        PillChip(
                            text = "Auto-merged",
                            backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            if (sizeText.isNotEmpty()) {
                Text(
                    text = sizeText.removePrefix(" · "),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
