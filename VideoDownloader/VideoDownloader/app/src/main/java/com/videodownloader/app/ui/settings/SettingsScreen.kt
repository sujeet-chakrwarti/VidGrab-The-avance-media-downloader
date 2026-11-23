package com.videodownloader.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.videodownloader.app.data.model.MAX_THREAD_COUNT
import com.videodownloader.app.data.model.MIN_THREAD_COUNT
import com.videodownloader.app.data.model.SearchEngine
import com.videodownloader.app.ui.components.PillChip
import com.videodownloader.app.util.SimpleViewModelFactory
import com.videodownloader.app.util.currentApp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onPickFolder: () -> Unit = {},
    onOpenUpdates: () -> Unit = {},
) {
    val app = currentApp()
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(
        factory = SimpleViewModelFactory { SettingsViewModel(it.settingsRepository, it) }.also { SimpleViewModelFactory.appRef = app }
    )
    val settings by viewModel.settings.collectAsState()
    val isOldCertPresent by viewModel.isOldCertPresent.collectAsState()

    var showSearchEngineDialog by remember { mutableStateOf(false) }
    var showClearDataDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showContactDialog by remember { mutableStateOf(false) }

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

        // ── One-time Old Certificate Card (§3.11, §4.7) ──────────────────────
        if (isOldCertPresent && !settings.oldCertDismissed) {
            item {
                OldCertificateCard(
                    onOpenSecuritySettings = {
                        val intent = Intent(AndroidSettings.ACTION_SECURITY_SETTINGS)
                        context.startActivity(intent)
                    },
                    onDismiss = {
                        viewModel.onDismissOldCertCard()
                    }
                )
            }
        }

        // ── Card 1: Browser (§4.7) ───────────────────────────────────────────
        item {
            SettingsGroupCard {
                // Search engine
                SettingsRow(
                    icon = Icons.Filled.Search,
                    title = "Search engine",
                    subtitle = settings.searchEngine.displayName,
                    onClick = { showSearchEngineDialog = true },
                    trailing = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                )

                // Clear browsing data
                SettingsRow(
                    icon = Icons.Filled.DeleteSweep,
                    title = "Clear browsing data",
                    subtitle = "Cookies, cache and site data",
                    onClick = { showClearDataDialog = true },
                    trailing = {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }
        }

        // ── Card 2: Preferences (§4.7) ───────────────────────────────────────
        item {
            SettingsGroupCard {
                // Multiple Audio Tracks
                SettingsRow(
                    icon = Icons.Filled.GraphicEq,
                    title = "Multiple Audio Tracks",
                    subtitle = "Allow more than one audio track in Fetch Results and Mix",
                    trailing = {
                        Switch(
                            checked = settings.multiAudioTrackEnabled,
                            onCheckedChange = viewModel::onToggleMultiAudio,
                        )
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Theme
                SettingsRow(
                    icon = Icons.Filled.Contrast,
                    title = "Theme",
                    subtitle = if (settings.darkThemeEnabled) "Dark" else "Light",
                    trailing = {
                        SingleChoiceSegmentedButtonRow {
                            SegmentedButton(
                                selected = !settings.darkThemeEnabled,
                                onClick = { viewModel.onToggleDarkTheme(false) },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            ) {
                                Text("Light", fontSize = 12.sp)
                            }
                            SegmentedButton(
                                selected = settings.darkThemeEnabled,
                                onClick = { viewModel.onToggleDarkTheme(true) },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            ) {
                                Text("Dark", fontSize = 12.sp)
                            }
                        }
                    },
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                )

                // Number of Threads
                SettingsRow(
                    icon = Icons.Filled.Speed,
                    title = "Number of Threads",
                    subtitle = "${settings.threadCount} threads · Recommended: 4",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Slider(
                                value = settings.threadCount.toFloat(),
                                onValueChange = { viewModel.onThreadCountChanged(it.toInt()) },
                                valueRange = MIN_THREAD_COUNT.toFloat()..MAX_THREAD_COUNT.toFloat(),
                                steps = MAX_THREAD_COUNT - MIN_THREAD_COUNT - 1,
                                modifier = Modifier.width(130.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${settings.threadCount}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(24.dp),
                            )
                        }
                    },
                )
            }
        }

        // ── Card 3: Storage and Support (§4.7) ────────────────────────────────
        item {
            SettingsGroupCard {
                // Storage Location
                val storageDisplayName = remember(settings.storageLocationUri) {
                    settings.storageLocationUri?.let { uriStr ->
                        try {
                            val uri = Uri.parse(uriStr)
                            val path = uri.path.orEmpty()
                            if (path.contains(":")) path.substringAfterLast(":") else path
                        } catch (_: Exception) {
                            "Custom Folder"
                        }
                    } ?: "Downloads (Default)"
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

                // Updates
                SettingsRow(
                    icon = Icons.Filled.SystemUpdate,
                    title = "Updates",
                    subtitle = "Check for engine and app updates",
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

                // Contact Us
                SettingsRow(
                    icon = Icons.Filled.Mail,
                    title = "Contact Us",
                    subtitle = "Send feedback or report an issue",
                    onClick = { showContactDialog = true },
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

                // About
                SettingsRow(
                    icon = Icons.Filled.Info,
                    title = "About",
                    subtitle = "VidGrab v${settings.appVersionName} · Licenses",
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

    // ── Dialogs ──────────────────────────────────────────────────────────

    // Search Engine Dialog
    if (showSearchEngineDialog) {
        AlertDialog(
            onDismissRequest = { showSearchEngineDialog = false },
            title = { Text("Search engine") },
            text = {
                Column {
                    SearchEngine.entries.forEach { engine ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.onSearchEngineChanged(engine)
                                    showSearchEngineDialog = false
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.searchEngine == engine,
                                onClick = {
                                    viewModel.onSearchEngineChanged(engine)
                                    showSearchEngineDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(text = engine.displayName, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    // Clear Browsing Data Dialog
    if (showClearDataDialog) {
        AlertDialog(
            onDismissRequest = { showClearDataDialog = false },
            title = { Text("Clear browsing data?") },
            text = {
                Text("You'll be signed out of sites in the browser. Your Detected list and downloads aren't affected.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.onClearBrowsingData()
                        showClearDataDialog = false
                        Toast.makeText(context, "Browsing data cleared", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDataDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // About Dialog with WebView version
    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = { Text("About VidGrab") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("VidGrab v${settings.appVersionName}", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("Components & Engine Versions:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("• yt-dlp: Embedded Python runtime (0.18.1)", fontSize = 12.sp)
                    Text("• NewPipe Extractor: v0.27.0", fontSize = 12.sp)
                    Text("• N_m3u8DL-RE: arm64-v8a binary", fontSize = 12.sp)
                    Text("• FFmpeg: LGPL muxer binary", fontSize = 12.sp)
                    Text("• WebView: ${viewModel.getWebViewVersion()}", fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // Contact Us Dialog
    if (showContactDialog) {
        var subject by remember { mutableStateOf("App Feedback — v${settings.appVersionName}") }
        var body by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showContactDialog = false },
            title = { Text("Contact Us") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = subject,
                        onValueChange = { subject = it },
                        label = { Text("Subject") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Describe the issue or suggestion...") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:")
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "$body\n\nApp: VidGrab v${settings.appVersionName}\nAndroid: ${android.os.Build.VERSION.RELEASE}\nDevice: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
                            )
                        }
                        try {
                            context.startActivity(mailIntent)
                        } catch (_: Exception) {}
                        showContactDialog = false
                    },
                    enabled = body.isNotBlank()
                ) {
                    Text("Send")
                }
            },
            dismissButton = {
                TextButton(onClick = { showContactDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun OldCertificateCard(
    onOpenSecuritySettings: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFFFDF1DC),
        border = BorderStroke(1.dp, Color(0xFFF2A12E).copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Remove the old certificate",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF8A5A00)
            )

            Text(
                text = "VidGrab no longer needs its certificate. Remove \"VidGrab Local CA\" in Android Settings: Security & privacy → More security & privacy → Encryption & credentials → User credentials.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF8A5A00)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Dismiss", color = Color(0xFF8A5A00))
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onOpenSecuritySettings,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF8A5A00).copy(alpha = 0.15f),
                        contentColor = Color(0xFF8A5A00)
                    )
                ) {
                    Text("Open security settings")
                }
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content,
        )
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    val rowModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    } else {
        Modifier.fillMaxWidth()
    }

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
                modifier = Modifier.size(20.dp),
            )
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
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

        Spacer(Modifier.width(8.dp))
        trailing()
    }
}
