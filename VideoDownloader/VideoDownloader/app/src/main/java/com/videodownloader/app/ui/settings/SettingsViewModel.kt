package com.videodownloader.app.ui.settings

import android.content.Context
import android.os.Build
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.WebViewCompat
import com.videodownloader.app.data.model.AppSettings
import com.videodownloader.app.data.model.SearchEngine
import com.videodownloader.app.data.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.cert.X509Certificate

class SettingsViewModel(
    private val repository: SettingsRepository,
    private val appContext: Context,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _isOldCertPresent = MutableStateFlow(false)
    val isOldCertPresent: StateFlow<Boolean> = _isOldCertPresent.asStateFlow()

    init {
        checkOldCertificate()
    }

    private fun checkOldCertificate() {
        viewModelScope.launch(Dispatchers.IO) {
            val present = try {
                val ks = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
                var found = false
                val aliases = ks.aliases()
                while (aliases.hasMoreElements()) {
                    val alias = aliases.nextElement()
                    if (alias.startsWith("user:")) {
                        val cert = ks.getCertificate(alias) as? X509Certificate
                        if (cert?.subjectDN?.name?.contains("VidGrab") == true) {
                            found = true
                            break
                        }
                    }
                }
                found
            } catch (_: Exception) {
                false
            }
            _isOldCertPresent.value = present
        }
    }

    fun onToggleDarkTheme(enabled: Boolean) = viewModelScope.launch {
        repository.setDarkTheme(enabled)
    }

    fun onToggleMultiAudio(enabled: Boolean) = viewModelScope.launch {
        repository.setMultiAudioTrack(enabled)
    }

    fun onThreadCountChanged(count: Int) = viewModelScope.launch {
        repository.setThreadCount(count)
    }

    fun onStorageLocationChanged(uri: String) = viewModelScope.launch {
        repository.setStorageLocationUri(uri)
    }

    fun onSearchEngineChanged(engine: SearchEngine) = viewModelScope.launch {
        repository.setSearchEngine(engine)
    }

    fun onClearBrowsingData() {
        repository.clearBrowsingData()
    }

    fun onDismissOldCertCard() = viewModelScope.launch {
        repository.setOldCertDismissed(true)
    }

    fun getWebViewVersion(): String {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WebView.getCurrentWebViewPackage()?.versionName ?: "System default"
            } else {
                WebViewCompat.getCurrentWebViewPackage(appContext)?.versionName ?: "System default"
            }
        } catch (_: Exception) {
            "System default"
        }
    }
}
