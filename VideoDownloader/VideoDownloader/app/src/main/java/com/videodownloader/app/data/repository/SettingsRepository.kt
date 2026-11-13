package com.videodownloader.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.videodownloader.app.data.model.AppSettings
import com.videodownloader.app.data.model.DEFAULT_THREAD_COUNT
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Backs the entire §4.7 Settings screen. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
        val BACKGROUND_FETCHING = booleanPreferencesKey("background_fetching_enabled")
        val MONITORED_PACKAGES = stringSetPreferencesKey("monitored_packages")
        val MULTI_AUDIO = booleanPreferencesKey("multi_audio_track_enabled")
        val THREAD_COUNT = intPreferencesKey("thread_count")
        val STORAGE_URI = stringPreferencesKey("storage_location_uri")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            darkThemeEnabled = prefs[Keys.DARK_THEME] ?: false,
            backgroundFetchingEnabled = prefs[Keys.BACKGROUND_FETCHING] ?: false,
            monitoredPackageNames = prefs[Keys.MONITORED_PACKAGES] ?: emptySet(),
            multiAudioTrackEnabled = prefs[Keys.MULTI_AUDIO] ?: false,
            threadCount = prefs[Keys.THREAD_COUNT] ?: DEFAULT_THREAD_COUNT,
            storageLocationUri = prefs[Keys.STORAGE_URI],
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setBackgroundFetching(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BACKGROUND_FETCHING] = enabled }
    }

    suspend fun setMonitoredPackages(packages: Set<String>) {
        context.dataStore.edit { it[Keys.MONITORED_PACKAGES] = packages }
    }

    suspend fun setMultiAudioTrack(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MULTI_AUDIO] = enabled }
    }

    suspend fun setThreadCount(count: Int) {
        context.dataStore.edit { it[Keys.THREAD_COUNT] = count.coerceIn(1, 32) }
    }

    suspend fun setStorageLocationUri(uri: String) {
        context.dataStore.edit { it[Keys.STORAGE_URI] = uri }
    }
}
