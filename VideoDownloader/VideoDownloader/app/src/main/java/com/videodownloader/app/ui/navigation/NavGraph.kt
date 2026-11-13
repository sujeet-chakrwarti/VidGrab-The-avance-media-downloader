package com.videodownloader.app.ui.navigation

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object FetchResults : Screen("fetch_results/{fetchId}") {
        fun createRoute(fetchId: String) = "fetch_results/$fetchId"
    }
    object DownloadManager : Screen("download_manager")
    object Detected : Screen("detected")
    object Settings : Screen("settings")
    object AppsToMonitor : Screen("apps_to_monitor")
    object Updates : Screen("updates")
}
