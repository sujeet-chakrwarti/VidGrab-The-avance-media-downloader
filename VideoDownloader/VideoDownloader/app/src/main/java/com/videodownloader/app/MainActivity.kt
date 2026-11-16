package com.videodownloader.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.videodownloader.app.data.model.DownloadStatus
import com.videodownloader.app.data.notification.EXTRA_DETECTION_ID
import com.videodownloader.app.data.vpn.VideoDetectionBus
import com.videodownloader.app.ui.components.BottomNavItem
import com.videodownloader.app.ui.components.FloatingBottomBar
import com.videodownloader.app.ui.detected.DetectedVideosScreen
import com.videodownloader.app.ui.downloadmanager.DownloadManagerScreen
import com.videodownloader.app.ui.fetchresults.FetchResultsScreen
import com.videodownloader.app.ui.home.HomeScreen
import com.videodownloader.app.ui.navigation.Screen
import com.videodownloader.app.ui.settings.AppsToMonitorScreen
import com.videodownloader.app.ui.settings.SettingsScreen
import com.videodownloader.app.ui.settings.UpdatesScreen
import com.videodownloader.app.ui.theme.VideoDownloaderTheme
import com.videodownloader.app.util.currentApp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /** Emits navigation commands from intent handling into the Compose world. */
    private val _navigationCommands = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 1)

    /** SAF folder picker result — updates the storage location setting. */
    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        // Persist the permission so we can write to this folder across app restarts.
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

    /** Proactively requests notification permission on Android 13+ (API 33+) at app launch. */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission response handled by system */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VideoDownloaderApp

        // Request notification permission immediately if required (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // Handle the initial launch intent
        handleIncomingIntent(intent)

        // Re-start background detection if it's enabled but the service isn't running
        // (e.g. after reboot, app update, or the process being killed).
        kotlinx.coroutines.MainScope().launch {
            val s = app.settingsRepository.settingsFlow.first()
            val effectivePackages = if (s.monitoredPackageNames.isEmpty()) {
                val defaults = setOf("com.android.chrome", "com.google.android.youtube")
                app.settingsRepository.setMonitoredPackages(defaults)
                defaults
            } else {
                s.monitoredPackageNames
            }

            val consentGranted = android.net.VpnService.prepare(this@MainActivity) == null
            if (s.backgroundFetchingEnabled && consentGranted &&
                !com.videodownloader.app.data.vpn.SniffVpnService.isRunning
            ) {
                val vpnIntent = Intent(this@MainActivity, com.videodownloader.app.data.vpn.SniffVpnService::class.java)
                    .putStringArrayListExtra(
                        com.videodownloader.app.data.vpn.SniffVpnService.EXTRA_MONITORED_PACKAGES,
                        ArrayList(effectivePackages)
                    )
                runCatching { startForegroundService(vpnIntent) }
            }
        }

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

    /**
     * Routes incoming intents to the correct screen:
     * - "open_downloads": From download notification tap → Downloads Screen
     * - "open_fetch_id": From ShareReceiverActivity's "More Options" → FetchResults
     * - EXTRA_DETECTION_ID + "open_more_options": From notification tap → FetchResults
     */
    private fun handleIncomingIntent(intent: Intent?) {
        intent ?: return
        val app = application as VideoDownloaderApp

        // Notification deep link: tap on active download notification -> Downloads screen
        if (intent.getBooleanExtra("open_downloads", false)) {
            _navigationCommands.tryEmit(Screen.DownloadManager.route)
            return
        }

        // Share receiver "More Options" flow
        val fetchId = intent.getStringExtra("open_fetch_id")
        if (fetchId != null) {
            _navigationCommands.tryEmit(Screen.FetchResults.createRoute(fetchId))
            return
        }

        // Notification deep link: with a detection ID
        val detectionId = intent.getStringExtra(EXTRA_DETECTION_ID)
        if (detectionId != null) {
            if (intent.getBooleanExtra("open_more_options", false)) {
                val cached = app.backgroundFetchListener.fetchCache[detectionId]?.result
                if (cached != null) {
                    val id = System.currentTimeMillis().toString()
                    app.fetchResultCache[id] = cached
                    _navigationCommands.tryEmit(Screen.FetchResults.createRoute(id))
                    return
                }
                val detection = com.videodownloader.app.data.notification.DetectionRegistry.get(detectionId)
                if (detection != null) {
                    val (request, _) = detection
                    kotlinx.coroutines.MainScope().launch {
                        val result = app.backgroundMediaRouter.fetch(request.url, request.headers)
                        if (result is com.videodownloader.app.data.engine.RouteResult.Fetched) {
                            val id = System.currentTimeMillis().toString()
                            app.fetchResultCache[id] = result.result
                            _navigationCommands.tryEmit(Screen.FetchResults.createRoute(id))
                        }
                    }
                }
            } else {
                // Design spec §2a: Tapping Video Detected notification opens the Detected screen
                _navigationCommands.tryEmit(Screen.Detected.route)
            }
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

    // Observe navigation commands from intent handling
    LaunchedEffect(Unit) {
        navigationCommands.collect { route ->
            while (navController.currentDestination == null) {
                kotlinx.coroutines.delay(50)
            }
            runCatching {
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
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

    // Detected videos count for badge
    val detections by VideoDetectionBus.history.collectAsState()
    var seenDetectionsCount by remember { mutableIntStateOf(0) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // Clear badge when user navigates to Detected tab
    LaunchedEffect(currentRoute, detections.size) {
        if (currentRoute == Screen.Detected.route) {
            seenDetectionsCount = detections.size
        }
    }

    val unseenDetectionsCount = (detections.size - seenDetectionsCount).coerceAtLeast(0)

    val navItems = remember(activeDownloadsCount, unseenDetectionsCount) {
        listOf(
            BottomNavItem(Screen.Home.route, "Home", Icons.Filled.Home),
            BottomNavItem(Screen.Detected.route, "Detected", Icons.Filled.Sensors, badgeCount = unseenDetectionsCount),
            BottomNavItem(Screen.DownloadManager.route, "Downloads", Icons.Filled.CloudDownload, badgeCount = activeDownloadsCount),
            BottomNavItem(Screen.Settings.route, "Settings", Icons.Filled.Settings),
        )
    }

    // The bottom bar hides on Fetch Results and inside Settings sub-screens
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
                        val entry = navController.currentBackStackEntry
                        if (entry?.lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true &&
                            entry.destination.route == Screen.Home.route
                        ) {
                            runCatching {
                                navController.navigate(Screen.FetchResults.createRoute(fetchId)) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    }
                )
            }

            composable(Screen.Detected.route) {
                var isFetchingDetected by remember { mutableStateOf(false) }

                DetectedVideosScreen(
                    onVideoTap = { detection ->
                        if (isFetchingDetected) return@DetectedVideosScreen
                        val cached = app.backgroundFetchListener.fetchCache[detection.url.hashCode().toString()]?.result
                        if (cached != null) {
                            val id = System.currentTimeMillis().toString()
                            app.fetchResultCache[id] = cached
                            navController.navigate(Screen.FetchResults.createRoute(id)) {
                                launchSingleTop = true
                            }
                            return@DetectedVideosScreen
                        }
                        isFetchingDetected = true
                        coroutineScope.launch {
                            try {
                                when (val result = app.backgroundMediaRouter.fetch(detection.url, detection.headers)) {
                                    is com.videodownloader.app.data.engine.RouteResult.Fetched -> {
                                        val id = System.currentTimeMillis().toString()
                                        app.fetchResultCache[id] = result.result
                                        navController.navigate(Screen.FetchResults.createRoute(id)) {
                                            launchSingleTop = true
                                        }
                                    }
                                    is com.videodownloader.app.data.engine.RouteResult.ExtractorError -> {
                                        android.widget.Toast.makeText(app, result.rawMessage, android.widget.Toast.LENGTH_LONG).show()
                                    }
                                    is com.videodownloader.app.data.engine.RouteResult.UnrecognizedLink -> {
                                        android.widget.Toast.makeText(app, "Couldn't recognize this link", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    is com.videodownloader.app.data.engine.RouteResult.EmptyFormatList -> {
                                        android.widget.Toast.makeText(app, "No downloadable streams found", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } finally {
                                isFetchingDetected = false
                            }
                        }
                    },
                    onOpenSettings = {
                        navController.navigate(Screen.Settings.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onOpenAppsToMonitor = {
                        navController.navigate(Screen.AppsToMonitor.route) {
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(Screen.DownloadManager.route) {
                DownloadManagerScreen()
            }

            composable(Screen.Settings.route) {
                SettingsScreen(
                    onOpenAppsToMonitor = {
                        navController.navigate(Screen.AppsToMonitor.route) {
                            launchSingleTop = true
                        }
                    },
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

            composable(Screen.AppsToMonitor.route) {
                AppsToMonitorScreen(onBack = { navController.popBackStack() })
            }

            composable(Screen.Updates.route) {
                UpdatesScreen(onBack = { navController.popBackStack() })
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
                    navController.navigate(route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        }
    }
}
