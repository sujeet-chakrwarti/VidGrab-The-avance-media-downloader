package com.videodownloader.app.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import com.videodownloader.app.data.browser.CapturedVideo

@Composable
fun BrowserScreen(
    initialUrl: String? = null,
    onClose: () -> Unit,
    onNavigateToDownloads: () -> Unit,
    onNavigateToFetchResults: (String) -> Unit,
    onQuickDownloadForCapture: (CapturedVideo) -> Unit,
    viewModel: BrowserViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val focusManager = LocalFocusManager.current

    var isAddressEditing by remember { mutableStateOf(false) }
    var addressInput by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    var showNothingFoundSheet by remember { mutableStateOf(false) }
    var showFoundSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    // Initial URL loading
    LaunchedEffect(initialUrl) {
        if (!initialUrl.isNullOrBlank()) {
            viewModel.loadInput(initialUrl)
        }
    }

    // Snackbar event collection
    LaunchedEffect(Unit) {
        viewModel.snackbarEvent.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Keep address input in sync when not editing
    LaunchedEffect(uiState.url) {
        if (!isAddressEditing) {
            addressInput = uiState.url
        }
    }

    // Handle system back
    BackHandler {
        if (isAddressEditing) {
            isAddressEditing = false
            focusManager.clearFocus()
        } else if (!viewModel.goBack()) {
            onClose()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!uiState.isFullscreen) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Top Bar (56dp)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Close button (48dp touch target)
                            IconButton(
                                onClick = {
                                    if (!viewModel.goBack()) {
                                        onClose()
                                    }
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Close browser",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Address Field
                            val uri = try { Uri.parse(uiState.url) } catch (_: Exception) { null }
                            val isHttps = uri?.scheme?.equals("https", ignoreCase = true) == true
                            val hostDisplay = uri?.host ?: uiState.url

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .then(
                                        if (isAddressEditing) {
                                            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable {
                                        isAddressEditing = true
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (isAddressEditing) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        BasicTextField(
                                            value = addressInput,
                                            onValueChange = { addressInput = it },
                                            modifier = Modifier
                                                .weight(1f)
                                                .focusRequester(focusRequester)
                                                .onKeyEvent { keyEvent ->
                                                    if (keyEvent.type == KeyEventType.KeyUp &&
                                                        (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                                                    ) {
                                                        focusManager.clearFocus()
                                                        isAddressEditing = false
                                                        viewModel.loadInput(addressInput)
                                                        true
                                                    } else {
                                                        false
                                                    }
                                                },
                                            textStyle = TextStyle(
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontSize = 14.sp
                                            ),
                                            singleLine = true,
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                            keyboardActions = KeyboardActions(onGo = {
                                                focusManager.clearFocus()
                                                isAddressEditing = false
                                                viewModel.loadInput(addressInput)
                                            })
                                        )

                                        if (addressInput.isNotEmpty()) {
                                            IconButton(
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    isAddressEditing = false
                                                    viewModel.loadInput(addressInput)
                                                },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.ArrowForward,
                                                    contentDescription = "Go",
                                                    modifier = Modifier.size(16.dp),
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(4.dp))
                                            IconButton(
                                                onClick = { addressInput = "" },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Clear,
                                                    contentDescription = "Clear",
                                                    modifier = Modifier.size(16.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    LaunchedEffect(Unit) {
                                        focusRequester.requestFocus()
                                    }
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (uiState.url.isNotEmpty()) {
                                            Icon(
                                                imageVector = if (isHttps) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = if (isHttps) Color(0xFF1FB57A) else Color(0xFFF2A12E)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = hostDisplay.ifEmpty { "Search or enter link" },
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.Search,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Search or enter link",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            // Download icon with count
                            DownloadIconWithCount(
                                count = uiState.captureCount,
                                onClick = {
                                    when {
                                        uiState.captureCount <= 0 -> showNothingFoundSheet = true
                                        uiState.captureCount == 1 -> {
                                            uiState.activePageCaptures.firstOrNull()?.let {
                                                onQuickDownloadForCapture(it)
                                            }
                                        }
                                        else -> showFoundSheet = true
                                    }
                                },
                                modifier = Modifier.padding(horizontal = 2.dp)
                            )

                            // Overflow Menu button
                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = "More options",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                BrowserOverflowMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false },
                                    canGoForward = uiState.canGoForward,
                                    isDesktopMode = uiState.isDesktopMode,
                                    onForward = { viewModel.goForward() },
                                    onReload = { viewModel.reload() },
                                    onFetchThisPage = {
                                        if (uiState.url.isNotEmpty()) {
                                            onNavigateToFetchResults(uiState.url)
                                        }
                                    },
                                    onToggleDesktop = { viewModel.toggleDesktopMode() },
                                    onCopyLink = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("URL", uiState.url))
                                        viewModel.emitSnackbar("Link copied")
                                    },
                                    onShareLink = {
                                        if (uiState.url.isNotEmpty()) {
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, uiState.url)
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "Share link"))
                                        }
                                    },
                                    onOpenInExternalBrowser = {
                                        if (uiState.url.isNotEmpty()) {
                                            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(uiState.url))
                                            context.startActivity(browserIntent)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // Page load line (2dp determinate Primary color line)
                    if (uiState.isLoading && uiState.progress in 1..99) {
                        LinearProgressIndicator(
                            progress = { uiState.progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Fullscreen video overlay (Rule B13)
            if (uiState.isFullscreen && viewModel.fullscreenCustomView != null) {
                AndroidView(
                    factory = {
                        viewModel.fullscreenCustomView!!
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // Main WebView
                AndroidView(
                    factory = {
                        viewModel.session.updateContext(it)
                        viewModel.session.webView.apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Start Page (when no page loaded)
                if (uiState.url.isEmpty()) {
                    StartPageView(
                        onFocusAddress = {
                            isAddressEditing = true
                        }
                    )
                }

                // Error Views (§3a)
                uiState.error?.let { err ->
                    BrowserErrorView(
                        errorType = err,
                        errorMessage = uiState.errorMessage,
                        onRetry = { viewModel.reload() },
                        onGoBack = {
                            if (!viewModel.goBack()) {
                                onClose()
                            }
                        }
                    )
                }
            }
        }
    }

    // Bottom Sheets
    if (showNothingFoundSheet) {
        NothingFoundSheet(
            onDismiss = { showNothingFoundSheet = false },
            onFetchThisPage = {
                if (uiState.url.isNotEmpty()) {
                    onNavigateToFetchResults(uiState.url)
                }
            }
        )
    }

    if (showFoundSheet) {
        FoundOnPageSheet(
            captures = uiState.activePageCaptures,
            onDismiss = { showFoundSheet = false },
            onSelectCapture = { capture ->
                showFoundSheet = false
                onQuickDownloadForCapture(capture)
            }
        )
    }
}

@Composable
private fun StartPageView(onFocusAddress: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(onClick = onFocusAddress)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 64dp gradient circle with public/globe icon
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF6A4DFF), Color(0xFF2B6FE0))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Public,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(32.dp)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Open any video page",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Type a link or search above. Play a video and VidGrab will catch it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@Composable
private fun BrowserErrorView(
    errorType: BrowserErrorType,
    errorMessage: String?,
    onRetry: () -> Unit,
    onGoBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val icon = when (errorType) {
                BrowserErrorType.OFFLINE -> Icons.Filled.CloudOff
                BrowserErrorType.INVALID_CERTIFICATE -> Icons.Filled.GppBad
                BrowserErrorType.PAGE_ERROR -> Icons.Filled.Error
            }

            val title = when (errorType) {
                BrowserErrorType.OFFLINE -> "No internet connection"
                BrowserErrorType.INVALID_CERTIFICATE -> "This connection isn't private"
                BrowserErrorType.PAGE_ERROR -> "Couldn't open this page"
            }

            val body = when (errorType) {
                BrowserErrorType.OFFLINE -> "Check your connection and try again."
                BrowserErrorType.INVALID_CERTIFICATE -> "The site's security certificate can't be trusted, so VidGrab won't open it."
                BrowserErrorType.PAGE_ERROR -> errorMessage ?: "An error occurred while loading the page."
            }

            // 64dp Error container circle
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(32.dp)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            if (errorType == BrowserErrorType.INVALID_CERTIFICATE) {
                OutlinedButton(
                    onClick = onGoBack,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Go back")
                }
            } else {
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Retry")
                }
            }
        }
    }
}
