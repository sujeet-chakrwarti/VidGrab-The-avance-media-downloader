package com.videodownloader.app.ui.fetchresults

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.videodownloader.app.R
import com.videodownloader.app.data.model.StreamFormat
import com.videodownloader.app.data.model.SubtitleTrack
import com.videodownloader.app.ui.components.GradientButton
import com.videodownloader.app.ui.components.PillChip
import com.videodownloader.app.ui.theme.ThumbnailGradient
import com.videodownloader.app.util.SimpleViewModelFactory
import com.videodownloader.app.util.currentApp
import kotlinx.coroutines.launch

@Composable
fun FetchResultsScreen(
    fetchId: String,
    onDownloadStarted: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val app = currentApp()
    val viewModel: FetchResultsViewModel = viewModel(
        factory = SimpleViewModelFactory {
            FetchResultsViewModel(it.downloadRouter) { item ->
                app.applicationScope.launch { app.downloadRepository.upsert(item) }
            }
        }.also { SimpleViewModelFactory.appRef = app }
    )
    val state by viewModel.uiState.collectAsState()
    val settings by app.settingsRepository.settingsFlow.collectAsState(initial = com.videodownloader.app.data.model.AppSettings())

    LaunchedEffect(fetchId, settings.multiAudioTrackEnabled) {
        app.fetchResultCache[fetchId]?.let { viewModel.load(it, settings.multiAudioTrackEnabled) }
    }

    val result = state.result
    if (result == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }
        return
    }

    // Collapsible states
    var mixExpanded by remember { mutableStateOf(true) }
    var videoExpanded by remember { mutableStateOf(false) }
    var audioExpanded by remember { mutableStateOf(false) }
    var subsExpanded by remember { mutableStateOf(false) }

    val isMixSelected = state.selection.mix != null
    val isSeparateSelected = state.selection.video != null || state.selection.audio.isNotEmpty()

    val mixNote = remember(state.selection.mix) {
        state.selection.mix?.qualityLabel?.replace(Regex("""(?i)\s*\(auto-merged\)"""), "")?.trim()
    }
    val vidNote = remember(state.selection.video) {
        state.selection.video?.let { "${it.qualityLabel} ${getVideoFamily(it)}" }
    }
    val audNote = remember(state.selection.audio) {
        state.selection.audio.firstOrNull()?.let { "${it.qualityLabel} ${getAudioFamily(it)}" }
    }

    // Video codec filters
    var selectedVideoFilter by remember { mutableStateOf("ALL") }
    val videoFilters = remember(result.videoOnlyStreams) {
        val families = listOf("AVC", "VP9", "AV01").filter { fam ->
            result.videoOnlyStreams.any { getVideoFamily(it) == fam }
        }
        val otherFamilies = result.videoOnlyStreams.map { getVideoFamily(it) }.distinct()
            .filter { it !in listOf("AVC", "VP9", "AV01") }
        listOf("ALL") + families + otherFamilies
    }
    val filteredVideoStreams = remember(result.videoOnlyStreams, selectedVideoFilter) {
        if (selectedVideoFilter == "ALL") result.videoOnlyStreams
        else result.videoOnlyStreams.filter { getVideoFamily(it) == selectedVideoFilter }
    }

    // Audio format filters (OPUS, M4A)
    var selectedAudioFilter by remember { mutableStateOf("ALL") }
    val audioFilters = remember(result.audioOnlyStreams) {
        val families = listOf("OPUS", "M4A").filter { fam ->
            result.audioOnlyStreams.any { getAudioFamily(it) == fam }
        }
        val otherFamilies = result.audioOnlyStreams.map { getAudioFamily(it) }.distinct()
            .filter { it !in listOf("OPUS", "M4A") }
        listOf("ALL") + families + otherFamilies
    }
    val filteredAudioStreams = remember(result.audioOnlyStreams, selectedAudioFilter) {
        if (selectedAudioFilter == "ALL") result.audioOnlyStreams
        else result.audioOnlyStreams.filter { getAudioFamily(it) == selectedAudioFilter }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ── Top Bar with back button ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Text(
                    text = "Fetch Results",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            // ── Scroll Content ──
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Preview Card (Thumbnail 112x63, title, YouTube chip)
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 112.dp, height = 63.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ThumbnailGradient),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (!result.thumbnailUrl.isNullOrEmpty()) {
                                    AsyncImage(
                                        model = result.thumbnailUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.85f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            Spacer(Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = result.pageTitle ?: result.sourceUrl,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(6.dp))
                                PillChip(
                                    text = "YouTube",
                                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Block (a): Mix (Audio + Video)
                item {
                    CollapsibleCard(
                        title = "Mix (Audio + Video)",
                        icon = Icons.Rounded.Movie,
                        count = result.mixStreams.size,
                        isExpanded = mixExpanded,
                        onToggle = { mixExpanded = !mixExpanded },
                        isDimmed = isSeparateSelected,
                        dimmedHint = if (isSeparateSelected) "Video or Audio selected — choosing here replaces it." else null,
                        selectedNote = mixNote,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            result.mixStreams.forEach { stream ->
                                val isSelected = state.selection.mix?.id == stream.id
                                val isTop = stream == result.mixStreams.firstOrNull()
                                StreamSelectionRow(
                                    stream = stream,
                                    isSelected = isSelected,
                                    isBest = isTop,
                                    isAutoMerged = stream.isSynthesized,
                                    onClick = { viewModel.onSelectMix(stream) },
                                )
                            }
                            if (result.mixStreams.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.video_only_no_audio),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                    }
                }

                // Block (b): Video (Dimmed when Mix is selected)
                item {
                    CollapsibleCard(
                        title = "Video",
                        icon = Icons.Rounded.Videocam,
                        count = result.videoOnlyStreams.size,
                        isExpanded = videoExpanded,
                        onToggle = { videoExpanded = !videoExpanded },
                        isDimmed = isMixSelected,
                        dimmedHint = if (isMixSelected) "Mixed stream selected — choosing here replaces it." else null,
                        selectedNote = vidNote,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Codec filter chips (ALL, AVC, VP9, AV01)
                            if (videoFilters.size > 2) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 4.dp),
                                ) {
                                    items(videoFilters) { filter ->
                                        val count = if (filter == "ALL") result.videoOnlyStreams.size
                                        else result.videoOnlyStreams.count { getVideoFamily(it) == filter }
                                        FilterPill(
                                            label = filter,
                                            count = count,
                                            isSelected = filter == selectedVideoFilter,
                                            onClick = { selectedVideoFilter = filter },
                                        )
                                    }
                                }
                            }

                            filteredVideoStreams.forEach { stream ->
                                val isSelected = state.selection.video?.id == stream.id
                                val isTop = stream == filteredVideoStreams.firstOrNull()
                                StreamSelectionRow(
                                    stream = stream,
                                    isSelected = isSelected,
                                    isBest = isTop,
                                    isAutoMerged = false,
                                    onClick = {
                                        viewModel.onSelectVideo(if (isSelected) null else stream)
                                    },
                                )
                            }

                            Text(
                                text = "Video-only streams are merged with the best audio automatically.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                            )
                        }
                    }
                }

                // Block (c): Audio (Dimmed when Mix is selected)
                item {
                    CollapsibleCard(
                        title = "Audio",
                        icon = Icons.Rounded.MusicNote,
                        count = result.audioOnlyStreams.size,
                        isExpanded = audioExpanded,
                        onToggle = { audioExpanded = !audioExpanded },
                        isDimmed = isMixSelected,
                        dimmedHint = if (isMixSelected) "Mixed stream selected — choosing here replaces it." else null,
                        selectedNote = audNote,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Format filter chips (ALL, OPUS, M4A)
                            if (audioFilters.size > 2) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 4.dp),
                                ) {
                                    items(audioFilters) { filter ->
                                        val count = if (filter == "ALL") result.audioOnlyStreams.size
                                        else result.audioOnlyStreams.count { getAudioFamily(it) == filter }
                                        FilterPill(
                                            label = filter,
                                            count = count,
                                            isSelected = filter == selectedAudioFilter,
                                            onClick = { selectedAudioFilter = filter },
                                        )
                                    }
                                }
                            }

                            filteredAudioStreams.forEach { stream ->
                                val isSelected = state.selection.audio.any { it.id == stream.id }
                                val isTop = stream == filteredAudioStreams.firstOrNull()
                                StreamSelectionRow(
                                    stream = stream,
                                    isSelected = isSelected,
                                    isBest = isTop,
                                    isAutoMerged = false,
                                    onClick = { viewModel.onToggleAudio(stream) },
                                )
                            }

                            val activeAudioFam = state.selection.audio.firstOrNull()?.let { getAudioFamily(it) } ?: "the original format"
                            Text(
                                text = "Saved as $activeAudioFam — original quality, no conversion.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                            )
                        }
                    }
                }

                // Block (d): Subtitles
                if (result.subtitles.isNotEmpty()) {
                    item {
                        CollapsibleCard(
                            title = "Subtitles",
                            icon = Icons.Rounded.Subtitles,
                            count = result.subtitles.size,
                            isExpanded = subsExpanded,
                            onToggle = { subsExpanded = !subsExpanded },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                result.subtitles.forEach { track ->
                                    val isChecked = state.selection.subtitles.contains(track)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { viewModel.onToggleSubtitle(track) }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = isChecked,
                                            onCheckedChange = { viewModel.onToggleSubtitle(track) },
                                            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = track.languageLabel + if (track.isAutoGenerated) " (auto)" else "",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Block (e) & (f): Include Chapters & Thumbnail
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { viewModel.onToggleChapters(!state.selection.includeChapters) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = state.selection.includeChapters,
                                    onCheckedChange = viewModel::onToggleChapters,
                                    colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Include Chapters",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { viewModel.onToggleThumbnail(!state.selection.includeThumbnail) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = state.selection.includeThumbnail,
                                    onCheckedChange = viewModel::onToggleThumbnail,
                                    colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Include Thumbnail",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }

                item { Spacer(Modifier.height(100.dp)) }
            }
        }

        // ── Sticky Bottom Bar with Summary line & Download Button ──
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .shadow(elevation = 12.dp, ambientColor = Color(0x1414121F), spotColor = Color(0x1F14121F)),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Summary line
                val summaryText = remember(state.selection) {
                    when {
                        state.selection.mix != null -> {
                            val mix = state.selection.mix!!
                            val cleanQ = mix.qualityLabel.replace(Regex("""(?i)\s*\(auto-merged\)"""), "").trim()
                            val sizeStr = mix.estimatedSizeBytes?.let { " · ~%.1f MB".format(it / 1024.0 / 1024.0) } ?: ""
                            "$cleanQ · ${mix.container.uppercase()}$sizeStr"
                        }
                        state.selection.video != null && state.selection.audio.isNotEmpty() -> {
                            val v = state.selection.video!!
                            val a = state.selection.audio.first()
                            "${v.qualityLabel} ${getVideoFamily(v)} + ${a.qualityLabel} ${getAudioFamily(a)}"
                        }
                        state.selection.video != null -> {
                            val v = state.selection.video!!
                            val sizeStr = v.estimatedSizeBytes?.let { " · ~%.1f MB".format(it / 1024.0 / 1024.0) } ?: ""
                            "${v.qualityLabel} · ${getVideoFamily(v)}$sizeStr + best audio"
                        }
                        state.selection.audio.isNotEmpty() -> {
                            val a = state.selection.audio.first()
                            val sizeStr = a.estimatedSizeBytes?.let { " · ~%.1f MB".format(it / 1024.0 / 1024.0) } ?: ""
                            "${a.qualityLabel} · ${getAudioFamily(a)}$sizeStr"
                        }
                        else -> "Select a quality to download"
                    }
                }

                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(8.dp))

                GradientButton(
                    text = stringResource(R.string.action_download),
                    icon = Icons.Rounded.Download,
                    enabled = state.selection.isValid,
                    onClick = {
                        viewModel.onDownload(
                            outputDir = settings.storageLocationUri ?: "/storage/emulated/0/Download",
                            threadCount = settings.threadCount,
                            context = app,
                        )
                        onDownloadStarted()
                    },
                )
            }
        }
    }
}

/**
 * Collapsible section card matching Figma design.
 */
@Composable
private fun CollapsibleCard(
    title: String,
    icon: ImageVector,
    count: Int,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    isDimmed: Boolean = false,
    dimmedHint: String? = null,
    selectedNote: String? = null,
    content: @Composable () -> Unit,
) {
    val rotation by animateFloatAsState(targetValue = if (isExpanded) 180f else 0f, label = "card_chevron")

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (isDimmed) Modifier.alpha(0.45f) else Modifier),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Header row (56dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Spacer(Modifier.width(10.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Spacer(Modifier.width(8.dp))

                PillChip(
                    text = count.toString(),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.weight(1f))

                if (!selectedNote.isNullOrEmpty()) {
                    Text(
                        text = selectedNote,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                }

                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(rotation),
                )
            }

            if (isDimmed && dimmedHint != null) {
                Text(
                    text = dimmedHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 46.dp, top = 2.dp, bottom = 4.dp),
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    content()
                }
            }
        }
    }
}

/**
 * Stream row inside Fetch Results matching Figma template EL-6f60391e.
 */
@Composable
private fun StreamSelectionRow(
    stream: StreamFormat,
    isSelected: Boolean,
    isBest: Boolean,
    isAutoMerged: Boolean,
    onClick: () -> Unit,
) {
    val sizeLabel = stream.estimatedSizeBytes?.let { "~%.1f MB".format(it / 1024.0 / 1024.0) } ?: ""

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
                val cleanQualityLabel = remember(stream.qualityLabel) {
                    stream.qualityLabel.replace(Regex("""(?i)\s*\(auto-merged\)"""), "").trim()
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = cleanQualityLabel,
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
                    val codecInfo = if (stream.codec.isNotBlank()) "${stream.container.uppercase()} · ${stream.codec}" else stream.container.uppercase()
                    Text(
                        text = codecInfo,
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

            if (sizeLabel.isNotEmpty()) {
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    count: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            1.5.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = if (isSelected) Color.White else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.height(18.dp)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun getVideoFamily(stream: StreamFormat): String {
    val c = stream.codec.lowercase()
    return when {
        c.contains("av01") || c.contains("av1") -> "AV01"
        c.contains("vp9") || c.contains("vp09") -> "VP9"
        c.contains("avc") || c.contains("h264") || c.contains("h.264") -> "AVC"
        else -> stream.container.uppercase()
    }
}

private fun getAudioFamily(stream: StreamFormat): String {
    val c = stream.codec.lowercase()
    val cont = stream.container.lowercase()
    return when {
        c.contains("opus") || cont.contains("opus") || cont.contains("webm") -> "OPUS"
        c.contains("mp4a") || c.contains("aac") || cont.contains("m4a") -> "M4A"
        cont.contains("mp3") -> "MP3"
        else -> stream.container.uppercase()
    }
}
