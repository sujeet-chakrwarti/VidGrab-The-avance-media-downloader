package com.videodownloader.app.ui.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.videodownloader.app.R
import com.videodownloader.app.data.model.MAX_THREAD_COUNT
import com.videodownloader.app.data.model.MIN_THREAD_COUNT
import com.videodownloader.app.ui.components.PillChip
import com.videodownloader.app.util.SimpleViewModelFactory
import com.videodownloader.app.util.currentApp

@Composable
fun SettingsScreen(
    onOpenAppsToMonitor: () -> Unit,
    onPickFolder: () -> Unit = {},
    onOpenUpdates: () -> Unit = {},
) {
    val app = currentApp()
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(
        factory = SimpleViewModelFactory { SettingsViewModel(it.settingsRepository, it) }.also { SimpleViewModelFactory.appRef = app }
    )
    val settings by viewModel.settings.collectAsState()

    // VPN permission launcher: prompts the system VPN consent dialog
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onToggleBackgroundFetching(true)
        } else {
            viewModel.onToggleBackgroundFetching(false)
        }
    }

    val vpnError by viewModel.vpnError.collectAsState()
    val certExported by viewModel.certExported.collectAsState()
    val certStatus by viewModel.certStatus.collectAsState()
    var showCertInstructions by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ── Top Title ────────────────────────────────────────────────────────
        item {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        // ── Group 1: Background Fetching ─────────────────────────────────────
        item {
            SettingsGroupCard {
                // Row 1: Enable Background Fetching
                SettingsRow(
                    icon = Icons.Filled.Sensors,
                    title = "Enable Background Fetching",
                    subtitle = "Detect video streams across monitored apps",
                    trailing = {
                        Switch(
                            checked = settings.backgroundFetchingEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    val prepareIntent = VpnService.prepare(context)
                                    if (prepareIntent != null) {
                                        vpnPermissionLauncher.launch(prepareIntent)
                                    } else {
                                        viewModel.onToggleBackgroundFetching(true)
                                    }
                                } else {
                                    viewModel.onToggleBackgroundFetching(false)
                                }
                            },
                        )
                    },
                )

                // Warning / Error banners if applicable
                if (viewModel.isAnotherVpnActive()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Background Fetching is off — another VPN connection is active",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                vpnError?.let { error ->
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                // If Background Fetching is enabled, show Apps to Monitor and Enhanced Detection
                AnimatedVisibility(visible = settings.backgroundFetchingEnabled) {
                    Column {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        )

                        // Apps to Monitor
                        SettingsRow(
                            icon = Icons.Filled.Apps,
                            title = "Apps to Monitor",
                            subtitle = "Watch selected apps for video links",
                            onClick = onOpenAppsToMonitor,
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    val count = settings.monitoredPackageNames.size
                                    PillChip(
                                        text = "$count ${if (count == 1) "app" else "apps"}",
                                        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    PillChip(
                                        text = "Active",
                                        backgroundColor = Color(0xFF1FB57A).copy(alpha = 0.15f),
                                        contentColor = Color(0xFF1FB57A),
                                    )
                                    Icon(
                                        Icons.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            },
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        )

                        // Top Popup Permission (SYSTEM_ALERT_WINDOW)
                        val hasOverlay = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                            AndroidSettings.canDrawOverlays(context)
                        } else true

                        SettingsRow(
                            icon = Icons.Filled.Layers,
                            title = "Display Over Other Apps",
                            subtitle = if (hasOverlay) "Granted — top popup displays over apps" else "Required to display top popup card over Chrome & YouTube",
                            trailing = {
                                if (hasOverlay) {
                                    PillChip(
                                        text = "Granted",
                                        backgroundColor = Color(0xFF1FB57A).copy(alpha = 0.15f),
                                        contentColor = Color(0xFF1FB57A),
                                    )
                                } else {
                                    Button(
                                        onClick = {
                                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                                                val intent = Intent(
                                                    AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:${context.packageName}")
                                                )
                                                context.startActivity(intent)
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        shape = RoundedCornerShape(16.dp),
                                    ) {
                                        Text("Grant", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            },
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        )

                        // Media Detection (Accessibility)
                        val am = context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
                        val hasA11y = am?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                            ?.any { it.resolveInfo.serviceInfo.packageName == context.packageName } == true

                        SettingsRow(
                            icon = Icons.Filled.Accessibility,
                            title = "Media Detection (Accessibility)",
                            subtitle = if (hasA11y) "Active — instant detection in Chrome & YouTube" else "Enable for automatic video detection in Chrome & YouTube",
                            trailing = {
                                if (hasA11y) {
                                    PillChip(
                                        text = "Enabled",
                                        backgroundColor = Color(0xFF1FB57A).copy(alpha = 0.15f),
                                        contentColor = Color(0xFF1FB57A),
                                    )
                                } else {
                                    Button(
                                        onClick = {
                                            val intent = Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
                                            context.startActivity(intent)
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        shape = RoundedCornerShape(16.dp),
                                    ) {
                                        Text("Enable", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            },
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        )

                        // Enhanced Detection (CA Certificate)
                        SettingsRow(
                            icon = Icons.Filled.Security,
                            title = "Enhanced Detection (CA Cert)",
                            subtitle = if (certExported) "Certificate ready in Downloads" else "Install local CA cert for HTTPS links",
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (!certExported) {
                                        Button(
                                            onClick = { viewModel.exportCertificate() },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(16.dp),
                                        ) {
                                            Text("Save Cert", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    IconButton(
                                        onClick = { showCertInstructions = true },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Info,
                                            contentDescription = "Installation instructions",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            },
                        )

                        certStatus?.let { status ->
                            Text(
                                text = status,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp, start = 52.dp),
                            )
                        }
                    }
                }
            }
        }

        // ── Group 2: Preferences ─────────────────────────────────────────────
        item {
            SettingsGroupCard {
                // Row 1: Multiple Audio Tracks
                SettingsRow(
                    icon = Icons.Filled.GraphicEq,
                    title = "Multiple Audio Tracks",
                    subtitle = "Allow more than one audio track in Fetch Results",
                    trailing = {
                        Switch(
                            checked = settings.multiAudioTrackEnabled,
                            onCheckedChange = { viewModel.onToggleMultiAudio(it) },
                        )
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Row 2: Theme
                SettingsRow(
                    icon = Icons.Filled.Brightness4,
                    title = "Theme",
                    subtitle = if (settings.darkThemeEnabled) "Dark mode active" else "Light mode active",
                    trailing = {
                        ThemeSegmentedControl(
                            isDark = settings.darkThemeEnabled,
                            onSelectDark = { viewModel.onToggleDarkTheme(it) },
                        )
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Row 3: Number of Threads
                Column {
                    SettingsRow(
                        icon = Icons.Filled.Speed,
                        title = "Number of Threads",
                        subtitle = "Parallel download threads",
                        trailing = {
                            PillChip(
                                text = "${settings.threadCount} threads",
                                backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary,
                            )
                        },
                    )

                    Spacer(Modifier.height(8.dp))

                    Slider(
                        value = settings.threadCount.toFloat(),
                        onValueChange = { viewModel.onThreadCountChanged(it.toInt()) },
                        valueRange = MIN_THREAD_COUNT.toFloat()..MAX_THREAD_COUNT.toFloat(),
                        steps = MAX_THREAD_COUNT - MIN_THREAD_COUNT - 1,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = "Higher values may speed up downloads but use more bandwidth and CPU. Recommended: 4.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        // ── Group 3: Storage and Support ─────────────────────────────────────
        item {
            SettingsGroupCard {
                // Row 1: Storage Location
                val storageDisplayName = remember(settings.storageLocationUri) {
                    val uri = settings.storageLocationUri
                    if (uri.isNullOrEmpty()) {
                        "Downloads"
                    } else {
                        runCatching {
                            Uri.parse(uri).lastPathSegment?.substringAfterLast(':') ?: "Downloads"
                        }.getOrDefault("Downloads")
                    }
                }

                SettingsRow(
                    icon = Icons.Filled.Folder,
                    title = "Storage Location",
                    subtitle = storageDisplayName,
                    onClick = onPickFolder,
                    trailing = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Row 2: Contact Us
                SettingsRow(
                    icon = Icons.Filled.Email,
                    title = "Contact Us",
                    subtitle = "Send feedback or report an issue",
                    onClick = {
                        val subject = context.getString(R.string.contact_subject_format, settings.appVersionName)
                        val body = context.getString(R.string.contact_body_placeholder) +
                            "\n\nApp version: ${settings.appVersionName}" +
                            "\nAndroid version: ${android.os.Build.VERSION.RELEASE}" +
                            "\nDevice: ${android.os.Build.MODEL}"
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:")
                            putExtra(Intent.EXTRA_EMAIL, arrayOf("support@example.com"))
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, body)
                        }
                        runCatching { context.startActivity(intent) }
                    },
                    trailing = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Row: Updates
                SettingsRow(
                    icon = Icons.Filled.SystemUpdate,
                    title = "Updates",
                    subtitle = "Update yt-dlp, NewPipe, N_m3u8DL-RE & App",
                    onClick = onOpenUpdates,
                    trailing = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Row 3: About
                SettingsRow(
                    icon = Icons.Filled.Info,
                    title = "About",
                    subtitle = "Version ${settings.appVersionName}",
                    onClick = { showAboutDialog = true },
                    trailing = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
            }
        }
    }

    // ── Certificate Installation Instructions Dialog ─────────────────────────
    if (showCertInstructions) {
        CertInstallInstructionsDialog(
            onDismiss = { showCertInstructions = false },
            onOpenSecuritySettings = {
                try {
                    context.startActivity(Intent(AndroidSettings.ACTION_SECURITY_SETTINGS))
                } catch (_: Exception) {
                    context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS))
                }
            },
        )
    }

    // ── About Dialog ─────────────────────────────────────────────────────────
    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("About VidGrab", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "VidGrab Video Downloader",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Version: ${settings.appVersionName}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                    Text(
                        "Engines & Libraries:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "• yt-dlp & NewPipe Extractor (Media extraction)\n" +
                        "• FFmpeg (Demuxing & lossless stream copy)\n" +
                        "• OkHttp (Concurrent chunk downloading)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                    Text(
                        "Privacy First:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "VidGrab processes everything on-device. No telemetry, no external tracking.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

/**
 * Reusable grouped card container for Settings (§7).
 */
@Composable
private fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content,
        )
    }
}

/**
 * 64dp high setting row with a 40dp icon circle, title, subtitle, and trailing control.
 */
@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(clickableModifier)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 40dp circle in Primary container
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }

        Spacer(Modifier.width(14.dp))

        // Title and Subtitle
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        // Trailing control
        trailing()
    }
}

/**
 * Segmented control for Light / Dark mode toggle matching spec §7 & §10.
 */
@Composable
private fun ThemeSegmentedControl(
    isDark: Boolean,
    onSelectDark: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.height(36.dp),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Light option
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(17.dp))
                    .background(if (!isDark) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelectDark(false) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Light",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (!isDark) FontWeight.Bold else FontWeight.Normal,
                    color = if (!isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Dark option
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(17.dp))
                    .background(if (isDark) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onSelectDark(true) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Dark",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isDark) FontWeight.Bold else FontWeight.Normal,
                    color = if (isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CertInstallInstructionsDialog(
    onDismiss: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Install VidGrab Certificate")
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Follow these steps to install the VidGrab CA certificate:",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )

                InstructionStep(1, "Tap \"Save Cert\" to save VidGrab_CA.cer to Downloads")
                InstructionStep(2, "Open phone Settings → Security & Privacy")
                InstructionStep(3, "Find \"Encryption & Credentials\" or \"More security settings\"")
                InstructionStep(4, "Tap \"Install a certificate\" → \"CA certificate\"")
                InstructionStep(5, "Tap \"Install anyway\" on the warning dialog")
                InstructionStep(6, "Select the VidGrab_CA.cer file from Downloads")

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Text(
                    "Note: Standard DNS detection already works without this certificate. " +
                    "This certificate is only needed if you want deep HTTPS traffic inspection on supported browsers.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onOpenSecuritySettings) {
                Text("Open Settings")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}

@Composable
private fun InstructionStep(stepNumber: Int, instruction: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(24.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "$stepNumber",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = instruction,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
