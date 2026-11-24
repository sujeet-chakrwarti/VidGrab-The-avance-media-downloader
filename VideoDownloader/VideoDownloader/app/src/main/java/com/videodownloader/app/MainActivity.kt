package com.videodownloader.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.videodownloader.app.data.browser.CaptureKind
import com.videodownloader.app.data.browser.CapturedVideo
import com.videodownloader.app.data.browser.HeaderEncryption
import com.videodownloader.app.data.model.CustomHeader
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.ui.browser.BrowserScreen
import com.videodownloader.app.ui.components.BottomNavItem
import com.videodownloader.app.ui.components.FloatingBottomBar
import com.videodownloader.app.ui.detected.DetectedVideosScreen
import com.videodownloader.app.ui.downloadmanager.DownloadManagerScreen
import com.videodownloader.app.ui.fetchresults.FetchResultsScreen
import com.videodownloader.app.ui.home.HomeScreen
import com.videodownloader.app.ui.navigation.Screen
import com.videodownloader.app.ui.settings.SettingsScreen
import com.videodownloader.app.ui.settings.UpdatesScreen
import com.videodownloader.app.ui.theme.VideoDownloaderTheme
import com.videodownloader.app.util.currentApp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.net.URLDecoder

class MainActivity : ComponentActivity() {

    private val _navigationCommands = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 1)

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val app = application as VideoDownloaderApp
        kotlinx.coroutines.MainScope().launch {
            app.settingsRepository.setStorageLocationUri(uri.toString())
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VideoDownloaderApp

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        handleIncomingIntent(intent)

        setContent {
            val settings by app.settingsRepository.settingsFlow.collectAsState(
                initial = com.videodownloader.app.data.model.AppSettings()
            )
            VideoDownloaderTheme(darkTheme = settings.darkThemeEnabled) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AppScaffold(
                        navigationCommands = _navigationCommands.asSharedFlow(),
                        onPickFolder = { folderPickerLauncher.launch(null) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        intent ?: return

        // 1. Direct browser URL (from share chooser or Detected screen)
        val browserUrl = intent.getStringExtra("browser_url")
        if (!browserUrl.isNullOrEmpty()) {
            _navigationCommands.tryEmit(Screen.Browser.createRoute(browserUrl))
            return
        }

        // 2. Notification tap -> Downloads screen
        if (intent.getBooleanExtra("open_downloads", false)) {
            _navigationCommands.tryEmit(Screen.DownloadManager.route)
            return
        }

        // 3. More Options flow -> FetchResults
        val fetchId = intent.getStringExtra("fetch_id") ?: intent.getStringExtra("open_fetch_id")
        if (fetchId != null) {
            _navigationCommands.tryEmit(Screen.FetchResults.createRoute(fetchId))
            return
        }
    }
}

@Composable
private fun AppScaffold(
    navigationCommands: kotlinx.coroutines.flow.SharedFlow<String>,
    onPickFolder: () -> Unit,
) {
    val app = currentApp()
    val navController = rememberNavController()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        navigationCommands.collect { route ->
            while (navController.currentDestination == null) {
                kotlinx.coroutines.delay(50)
            }
            runCatching {
                if (route.startsWith("browser")) {
                    navController.navigate(route)
                } else {
                    navController.navigate(route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }.onFailure {
                android.util.Log.w("MainActivity", "Failed to navigate to $route: ${it.message}")
            }
        }
    }

    // Active downloads count for badge
    val allDownloads by app.downloadRepository.allItems.collectAsState(initial = emptyList())
    val activeDownloadsCount = remember(allDownloads) {
        allDownloads.count {
            it.status == DownloadStatus.ACTIVE ||
            it.status == DownloadStatus.QUEUED
        }
    }

    // Detected videos count for badge (§3.4 & §4.5 from Room DB)
    val unseenCount by app.capturedVideoDao.observeUnseenCount().collectAsState(initial = 0)

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val navItems = remember(activeDownloadsCount, unseenCount) {
        listOf(
            BottomNavItem(Screen.Home.route, "Home", Icons.Filled.Home),
            BottomNavItem(Screen.Detected.route, "Detected", Icons.Filled.Radar, badgeCount = unseenCount),
            BottomNavItem(Screen.DownloadManager.route, "Downloads", Icons.Filled.CloudDownload, badgeCount = activeDownloadsCount),
            BottomNavItem(Screen.Settings.route, "Settings", Icons.Filled.Settings),
        )
    }

    // Bottom bar hides on FetchResults, Browser and Settings sub-screens (§2)
    val showBottomBar = currentRoute in listOf(
        Screen.Home.route,
        Screen.Detected.route,
        Screen.DownloadManager.route,
        Screen.Settings.route,
    )

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Screen.Home.route) {
                HomeScreen(
                    onFetched = { fetchId ->
                        navController.navigate(Screen.FetchResults.createRoute(fetchId)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenInBrowser = { url ->
                        navController.navigate(Screen.Browser.createRoute(url)) {
                            launchSingleTop = true
                        }
                    }
                )
            }

            composable(Screen.Detected.route) {
                DetectedVideosScreen(
                    onVideoTap = { video ->
                        coroutineScope.launch {
                            handleCaptureToFetch(app, video) { fetchId ->
                                navController.navigate(Screen.FetchResults.createRoute(fetchId)) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    },
                    onOpenInBrowser = { pageUrl ->
                        navController.navigate(Screen.Browser.createRoute(pageUrl)) {
                            launchSingleTop = true
                        }
                    }
                )
            }

            composable(Screen.DownloadManager.route) {
                DownloadManagerScreen()
            }

            composable(Screen.Settings.route) {
                SettingsScreen(
                    onOpenUpdates = {
                        navController.navigate(Screen.Updates.route) {
                            launchSingleTop = true
                        }
                    },
                    onPickFolder = onPickFolder,
                )
            }

            composable(Screen.FetchResults.route) { entry ->
                val fetchId = entry.arguments?.getString("fetchId").orEmpty()
                FetchResultsScreen(
                    fetchId = fetchId,
                    onDownloadStarted = {
                        navController.navigate(Screen.DownloadManager.route) {
                            popUpTo(Screen.Home.route)
                            launchSingleTop = true
                        }
                    },
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Screen.Updates.route) {
                UpdatesScreen(onBack = { navController.popBackStack() })
            }

            composable(
                route = Screen.Browser.route,
                arguments = listOf(
                    navArgument("url") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = ""
                    }
                )
            ) { entry ->
                val rawUrl = entry.arguments?.getString("url").orEmpty()
                val decodedUrl = try { URLDecoder.decode(rawUrl, "UTF-8") } catch (_: Exception) { rawUrl }

                BrowserScreen(
                    initialUrl = decodedUrl,
                    onClose = { navController.popBackStack() },
                    onNavigateToDownloads = {
                        navController.navigate(Screen.DownloadManager.route) {
                            popUpTo(Screen.Home.route)
                            launchSingleTop = true
                        }
                    },
                    onNavigateToFetchResults = { pageUrl ->
                        coroutineScope.launch {
                            try {
                                when (val res = app.downloadRouter.fetch(pageUrl, RequestHeaders())) {
                                    is com.videodownloader.app.data.engine.RouteResult.Fetched -> {
                                        val id = System.currentTimeMillis().toString()
                                        app.fetchResultCache[id] = res.result
                                        navController.navigate(Screen.FetchResults.createRoute(id)) {
                                            launchSingleTop = true
                                        }
                                    }
                                    else -> {
                                        Toast.makeText(app, "No streams found on this page", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    },
                    onQuickDownloadForCapture = { capture ->
                        coroutineScope.launch {
                            handleCaptureToFetch(app, capture) { fetchId ->
                                navController.navigate(Screen.FetchResults.createRoute(fetchId)) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    }
                )
            }
        }

        // Floating Bottom Navigation Bar (§2)
        AnimatedVisibility(
            visible = showBottomBar,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        ) {
            FloatingBottomBar(
                items = navItems,
                currentRoute = currentRoute,
                onNavigate = { route ->
                    if (route == currentRoute) return@FloatingBottomBar
                    if (route == Screen.Home.route) {
                        val popped = navController.popBackStack(Screen.Home.route, inclusive = false)
                        if (!popped) {
                            navController.navigate(Screen.Home.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = true
                                }
                                launchSingleTop = true
                            }
                        }
                    } else {
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                },
            )
        }
    }
}

/**
 * Handles routing a capture to FetchResultsScreen with decrypted headers (§3.5).
 */
private suspend fun handleCaptureToFetch(
    app: VideoDownloaderApp,
    capture: CapturedVideo,
    onSuccess: (String) -> Unit
) {
    try {
        val decrypted = HeaderEncryption.decrypt(capture.headersEnc)
        // §3.5: PAGE on NewPipe stream page passes no headers so NewPipe stays eligible
        val headers = if (capture.kind == CaptureKind.PAGE &&
            com.videodownloader.app.data.browser.MediaDetector.isNewPipeStreamPage(capture.url)) {
            RequestHeaders()
        } else {
            RequestHeaders(
                origin = decrypted["Origin"],
                referer = decrypted["Referer"],
                userAgent = decrypted["User-Agent"],
                cookie = decrypted["Cookie"],
                custom = decrypted.filterKeys {
                    it !in setOf("Origin", "Referer", "User-Agent", "Cookie")
                }.map { CustomHeader(it.key, it.value) }
            )
        }

        when (val result = app.downloadRouter.fetch(capture.url, headers)) {
            is com.videodownloader.app.data.engine.RouteResult.Fetched -> {
                val id = System.currentTimeMillis().toString()
                app.fetchResultCache[id] = result.result
                onSuccess(id)
            }
            is com.videodownloader.app.data.engine.RouteResult.ExtractorError -> {
                Toast.makeText(app, result.rawMessage, Toast.LENGTH_LONG).show()
            }
            is com.videodownloader.app.data.engine.RouteResult.UnrecognizedLink -> {
                Toast.makeText(app, "Couldn't recognize this link", Toast.LENGTH_SHORT).show()
            }
            is com.videodownloader.app.data.engine.RouteResult.EmptyFormatList -> {
                Toast.makeText(app, "No downloadable streams found", Toast.LENGTH_SHORT).show()
            }
        }
    } catch (e: Exception) {
        Toast.makeText(app, e.message ?: "Failed to process video", Toast.LENGTH_LONG).show()
    }
}
