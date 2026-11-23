package com.videodownloader.app.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun BrowserOverflowMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    canGoForward: Boolean,
    isDesktopMode: Boolean,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onFetchThisPage: () -> Unit,
    onToggleDesktop: () -> Unit,
    onCopyLink: () -> Unit,
    onShareLink: () -> Unit,
    onOpenInExternalBrowser: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.width(220.dp)
    ) {
        // Icon row: Forward & Reload
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    onForward()
                    onDismissRequest()
                },
                enabled = canGoForward,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.ArrowForward,
                    contentDescription = "Forward"
                )
            }
            IconButton(
                onClick = {
                    onReload()
                    onDismissRequest()
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Reload"
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        // Fetch this page
        MenuRow(
            icon = Icons.Filled.Search,
            label = "Fetch this page",
            onClick = {
                onFetchThisPage()
                onDismissRequest()
            }
        )

        // Desktop site
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clickable {
                    onToggleDesktop()
                    onDismissRequest()
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.DesktopWindows,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "Desktop site",
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Switch(
                checked = isDesktopMode,
                onCheckedChange = {
                    onToggleDesktop()
                    onDismissRequest()
                },
                modifier = Modifier.scale(0.8f)
            )
        }

        // Copy link
        MenuRow(
            icon = Icons.Filled.ContentCopy,
            label = "Copy link",
            onClick = {
                onCopyLink()
                onDismissRequest()
            }
        )

        // Share link
        MenuRow(
            icon = Icons.Filled.Share,
            label = "Share link",
            onClick = {
                onShareLink()
                onDismissRequest()
            }
        )

        // Open in other browser
        MenuRow(
            icon = Icons.Filled.OpenInNew,
            label = "Open in other browser",
            onClick = {
                onOpenInExternalBrowser()
                onDismissRequest()
            }
        )
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge
        )
    }
}
