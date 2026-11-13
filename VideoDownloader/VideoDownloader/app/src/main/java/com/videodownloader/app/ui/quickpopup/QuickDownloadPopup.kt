package com.videodownloader.app.ui.quickpopup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.videodownloader.app.data.model.FetchResult
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.StreamKind
import com.videodownloader.app.data.vpn.DetectedMediaRequest

/**
 * Floating Top Popup Card matching the requested design:
 * design/image/Detected notification.png and design/unpacked_frames/Detected_notification.html:
 *
 * - Floating top card with 24dp rounded corners, border #DCD9EA, padding 12dp
 * - Header row:
 *     • 40dp thumbnail with gradient (#FF9A8B to #7A5CFF) and 20dp play button (or video thumbnail)
 *     • Purple dot #5B47FF, "Video detected in <Source>" #4A35E8, "· now" #66627C
 *     • Video title in 13sp bold #14121F
 *     • Close (X) circle button 32dp
 * - Quality selector pill (40dp): "Quality" #5E5A72, "<Selected Quality> ▾" #14121F
 * - Expanded dropdown (Image 1): List of stream options with highlighted selected option (#E6E1FF), checkmark, and size
 * - Collapsed action row (Image 2): "More Options" outlined button (#4A35E8) + "↓ Download" gradient button (#6A4DFF to #2B6FE0)
 */
@Composable
fun QuickDownloadPopup(
    fetchResult: FetchResult?,
    request: DetectedMediaRequest?,
    errorMessage: String?,
    onDownload: (StreamFormat) -> Unit,
    onMoreOptions: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Collect video and audio options
    val streamOptions = remember(fetchResult) {
        if (fetchResult == null) return@remember emptyList<StreamFormat>()
        val result = mutableListOf<StreamFormat>()

        val rawVideos = when {
            fetchResult.mixStreams.isNotEmpty() -> fetchResult.mixStreams
            fetchResult.videoOnlyStreams.isNotEmpty() -> fetchResult.videoOnlyStreams
            else -> emptyList()
        }

        // Sort video streams descending by effective resolution
        val sortedVideos = rawVideos.sortedByDescending { it.effectiveResolutionPx }

        // Deduplicate distinct resolutions to keep the popup concise (e.g. 1080p, 720p, 360p)
        val seenResolutions = mutableSetOf<Int>()
        sortedVideos.forEach { video ->
            if (video.effectiveResolutionPx > 0 && seenResolutions.add(video.effectiveResolutionPx)) {
                result.add(video)
            } else if (video.effectiveResolutionPx == 0 && result.none { it.qualityLabel == video.qualityLabel }) {
                result.add(video)
            }
        }

        val topVideos = result.take(3)
        val finalOptions = topVideos.toMutableList()

        // Best Audio option
        val bestAudio = fetchResult.audioOnlyStreams.maxByOrNull {
            it.effectiveResolutionPx.coerceAtLeast(
                Regex("(\\d+)").find(it.qualityLabel)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            )
        }
        if (bestAudio != null) {
            val cleanContainer = when (bestAudio.container.lowercase()) {
                "m4a", "aac" -> "M4A"
                "webm", "opus" -> "OPUS"
                "mp3" -> "MP3"
                else -> bestAudio.container.uppercase()
            }
            finalOptions.add(
                bestAudio.copy(
                    id = "popup_audio_${bestAudio.id}",
                    container = cleanContainer
                )
            )
        }

        if (finalOptions.isEmpty()) {
            finalOptions.addAll(rawVideos)
        }
        finalOptions
    }

    var selectedFormat by remember(streamOptions) { mutableStateOf(streamOptions.firstOrNull()) }
    var isExpanded by remember { mutableStateOf(false) }

    // Dim background scrim
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        // Floating Top Card matching §8 / Detected notification.png
        Card(
            modifier = Modifier
                .statusBarsPadding()
                .padding(top = 8.dp, start = 8.dp, end = 8.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* Swallow click inside the card */ }
                ),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Color(0xFFDCD9EA)),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                // ── Header Row ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: Gradient thumbnail with play button
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFFFF9A8B), Color(0xFF7A5CFF))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!fetchResult?.thumbnailUrl.isNullOrEmpty()) {
                            AsyncImage(
                                model = fetchResult?.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        // Play button badge
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFF4A35E8),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    // Center: Detected App & Video Title
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center
                    ) {
                        val sourceApp = request?.sourceAppLabel
                            ?: if (request?.url?.contains("youtube") == true || fetchResult?.sourceUrl?.contains("youtube") == true) "YouTube"
                            else "Browser"

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF5B47FF))
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Video detected in $sourceApp",
                                color = Color(0xFF4A35E8),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = " · now",
                                color = Color(0xFF66627C),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        val title = fetchResult?.pageTitle
                            ?: request?.videoTitle
                            ?: "Video detected"
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = Color(0xFF14121F),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(6.dp))

                    // Right: Close Button
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEFEDF7))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = Color(0xFF5E5A72),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (errorMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (fetchResult == null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color(0xFF4A35E8),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Analyzing video streams...",
                            color = Color(0xFF5E5A72),
                            fontSize = 12.sp
                        )
                    }
                } else {
                    Spacer(Modifier.height(8.dp))

                    // ── Quality Selector Pill (40dp) ──
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { isExpanded = !isExpanded },
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFFF7F6FB),
                        border = BorderStroke(1.dp, Color(0xFFDCD9EA))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SmartDisplay,
                                contentDescription = null,
                                tint = Color(0xFF4A35E8),
                                modifier = Modifier.size(16.dp)
                            )

                            Spacer(Modifier.width(8.dp))

                            Text(
                                text = "Quality",
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF5E5A72),
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.weight(1f))

                            val selectedLabel = selectedFormat?.let { format ->
                                if (format.kind == StreamKind.AUDIO_ONLY || format.id.startsWith("popup_audio_")) {
                                    "Audio · ${format.container.uppercase()}"
                                } else {
                                    "${cleanQualityLabel(format.qualityLabel)} · ${format.container.uppercase()}"
                                }
                            } ?: "Select"

                            Text(
                                text = selectedLabel,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF14121F),
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.width(4.dp))

                            Icon(
                                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = Color(0xFF5E5A72),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // ── Expanded Dropdown Menu (Image 1) ──
                    AnimatedVisibility(
                        visible = isExpanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column {
                            Spacer(Modifier.height(6.dp))

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, Color(0xFFDCD9EA)),
                                shadowElevation = 4.dp
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(6.dp)
                                ) {
                                    streamOptions.forEachIndexed { index, format ->
                                        val isSelected = format.id == selectedFormat?.id
                                        val isAudio = format.kind == StreamKind.AUDIO_ONLY || format.id.startsWith("popup_audio_")
                                        val isFirstVideo = !isAudio && index == 0

                                        val title = if (isAudio) {
                                            "Audio only · ${format.container.uppercase()}"
                                        } else {
                                            "${cleanQualityLabel(format.qualityLabel)} · ${format.container.uppercase()}"
                                        }

                                        val subtitle = formatStreamSubtitle(
                                            format = format,
                                            isFirstVideo = isFirstVideo
                                        )

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(36.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (isSelected) Color(0xFFE6E1FF) else Color.Transparent)
                                                .clickable {
                                                    selectedFormat = format
                                                    isExpanded = false
                                                }
                                                .padding(horizontal = 12.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = title,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                    color = Color(0xFF14121F)
                                                )

                                                Spacer(Modifier.weight(1f))

                                                if (subtitle.isNotEmpty()) {
                                                    Text(
                                                        text = subtitle,
                                                        color = Color(0xFF5E5A72),
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }

                                                if (isSelected) {
                                                    Spacer(Modifier.width(8.dp))
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = "Selected",
                                                        tint = Color(0xFF4A35E8),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ── Collapsed Action Buttons (Image 2) ──
                    AnimatedVisibility(
                        visible = !isExpanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column {
                            Spacer(Modifier.height(8.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // More Options Outlined Button
                                OutlinedButton(
                                    onClick = onMoreOptions,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                    shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, Color(0xFFDCD9EA)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = Color.White,
                                        contentColor = Color(0xFF4A35E8)
                                    ),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text(
                                        text = "More Options",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = Color(0xFF4A35E8)
                                    )
                                }

                                // Download Solid Gradient Button
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(Color(0xFF6A4DFF), Color(0xFF2B6FE0))
                                            )
                                        )
                                        .clickable {
                                            selectedFormat?.let { onDownload(it) }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowDownward,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Download",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = Color.White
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

private fun cleanQualityLabel(label: String): String {
    return label
        .replace(Regex("(?i)video only.*"), "")
        .trim()
        .ifEmpty { "Default" }
}

private fun formatStreamSubtitle(format: StreamFormat, isFirstVideo: Boolean): String {
    val sizeStr = format.estimatedSizeBytes?.let { bytes ->
        val mb = bytes / (1024.0 * 1024.0)
        "~%.0f MB".format(mb)
    }

    return when {
        isFirstVideo && sizeStr != null -> "Best · $sizeStr"
        isFirstVideo -> "Best"
        sizeStr != null -> sizeStr
        format.kind == StreamKind.AUDIO_ONLY -> {
            val kbps = Regex("(\\d+)").find(format.qualityLabel)?.value?.let { "$it kbps" } ?: ""
            if (sizeStr != null) "$kbps · $sizeStr" else kbps
        }
        else -> ""
    }
}
