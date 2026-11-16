package com.videodownloader.app.data.model

/** Row in the Apps-to-Monitor picker (§3.2). */
data class MonitoredApp(
    val packageName: String,
    val label: String,
    val isSelected: Boolean,
    val isKnownUnreliable: Boolean = false, // certificate-pinning apps (e.g. YouTube), §7
)

data class AppSettings(
    val darkThemeEnabled: Boolean = false,          // §4.7 Theme — light is default
    val backgroundFetchingEnabled: Boolean = true,   // Default to enabled for immediate detection
    val monitoredPackageNames: Set<String> = setOf("com.android.chrome", "com.google.android.youtube"),
    val multiAudioTrackEnabled: Boolean = false,      // §4.7 Multiple Audio Tracks
    val threadCount: Int = 4,                         // §4.7 Number of Threads, range 1-32
    val storageLocationUri: String? = null,           // §4.7 Storage Location (SAF tree URI)
    val appVersionName: String = "1.0.0",
)

const val MIN_THREAD_COUNT = 1
const val MAX_THREAD_COUNT = 32
const val DEFAULT_THREAD_COUNT = 4
