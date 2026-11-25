package com.videodownloader.app.data.repository

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.videodownloader.app.data.model.AppSettings
import com.videodownloader.app.data.model.DEFAULT_THREAD_COUNT
import com.videodownloader.app.data.model.SearchEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Backs the entire §4.7 Settings screen and persistent UI prefs. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
        val MULTI_AUDIO = booleanPreferencesKey("multi_audio_track_enabled")
        val THREAD_COUNT = intPreferencesKey("thread_count")
        val STORAGE_URI = stringPreferencesKey("storage_location_uri")
        val SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val LAST_QUICK_TAB = stringPreferencesKey("last_quick_tab")
        val NOTIFICATION_PROMPTED = booleanPreferencesKey("notification_prompted")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val engineStr = prefs[Keys.SEARCH_ENGINE]
        val engine = if (engineStr != null) {
            try { SearchEngine.valueOf(engineStr) } catch (_: Exception) { SearchEngine.GOOGLE }
        } else {
            SearchEngine.GOOGLE
        }
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")

        AppSettings(
            darkThemeEnabled = prefs[Keys.DARK_THEME] ?: false,
            multiAudioTrackEnabled = prefs[Keys.MULTI_AUDIO] ?: false,
            threadCount = prefs[Keys.THREAD_COUNT] ?: DEFAULT_THREAD_COUNT,
            storageLocationUri = prefs[Keys.STORAGE_URI],
            appVersionName = versionName,
            searchEngine = engine,
            lastQuickTab = prefs[Keys.LAST_QUICK_TAB] ?: "VIDEO",
            notificationPrompted = prefs[Keys.NOTIFICATION_PROMPTED] ?: false,
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setMultiAudioTrack(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MULTI_AUDIO] = enabled }
    }

    suspend fun setThreadCount(count: Int) {
        context.dataStore.edit { it[Keys.THREAD_COUNT] = count.coerceIn(1, 32) }
    }

    suspend fun setStorageLocationUri(uri: String?) {
        context.dataStore.edit {
            if (uri.isNullOrBlank()) it.remove(Keys.STORAGE_URI) else it[Keys.STORAGE_URI] = uri
        }
    }

    suspend fun setSearchEngine(engine: SearchEngine) {
        context.dataStore.edit { it[Keys.SEARCH_ENGINE] = engine.name }
    }

    suspend fun setLastQuickTab(tab: String) {
        context.dataStore.edit { it[Keys.LAST_QUICK_TAB] = tab }
    }

    suspend fun setNotificationPrompted(prompted: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFICATION_PROMPTED] = prompted }
    }

    /** Clears browser cookies, web storage, and cache (§4.7 Clear browsing data). */
    fun clearBrowsingData() {
        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
        } catch (_: Exception) {}

        try {
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {}

        try {
            val webViewCache = context.cacheDir.resolve("WebView")
            if (webViewCache.exists()) {
                webViewCache.deleteRecursively()
            }
        } catch (_: Exception) {}
    }
}
