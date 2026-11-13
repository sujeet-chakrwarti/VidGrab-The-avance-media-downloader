package com.videodownloader.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.data.model.AppSettings
import com.videodownloader.app.data.repository.SettingsRepository
import com.videodownloader.app.data.vpn.CertificateManager
import com.videodownloader.app.data.vpn.SniffVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val repository: SettingsRepository,
    private val appContext: Context,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _vpnError = MutableStateFlow<String?>(null)
    val vpnError: StateFlow<String?> = _vpnError.asStateFlow()

    /** True after the cert is saved to Downloads. */
    private val _certExported = MutableStateFlow(false)
    val certExported: StateFlow<Boolean> = _certExported.asStateFlow()

    /** Status message after cert export attempt. */
    private val _certStatus = MutableStateFlow<String?>(null)
    val certStatus: StateFlow<String?> = _certStatus.asStateFlow()

    private val certManager = CertificateManager(appContext)

    init {
        // Check if cert was already exported
        viewModelScope.launch(Dispatchers.IO) {
            _certExported.value = certManager.isCertExportedToDownloads()
        }

        // Auto-sync VPN service when monitored packages or background fetching status change
        viewModelScope.launch {
            var prevEnabled: Boolean? = null
            var prevPackages: Set<String>? = null
            repository.settingsFlow.collect { s ->
                val changed = s.backgroundFetchingEnabled != prevEnabled || s.monitoredPackageNames != prevPackages
                if (changed && prevEnabled != null) {
                    if (s.backgroundFetchingEnabled) {
                        startVpnService()
                    } else {
                        stopVpnService()
                    }
                }
                prevEnabled = s.backgroundFetchingEnabled
                prevPackages = s.monitoredPackageNames
            }
        }
    }

    /**
     * §3.4: another VPN app already active blocks Background Fetching.
     * Queries ConnectivityManager for active VPN transport not owned by this app.
     */
    fun isAnotherVpnActive(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        // If a VPN transport is detected, check if it's ours
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            // If background fetching is enabled, the VPN is likely ours
            // If it's disabled, the VPN belongs to another app
            return !settings.value.backgroundFetchingEnabled
        }
        return false
    }

    fun onToggleBackgroundFetching(enabled: Boolean) = viewModelScope.launch {
        repository.setBackgroundFetching(enabled)
        if (enabled) {
            startVpnService()
        } else {
            stopVpnService()
        }
    }

    private suspend fun startVpnService() {
        val currentSettings = repository.settingsFlow.first()
        val monitoredPackages = currentSettings.monitoredPackageNames.toList()

        if (monitoredPackages.isEmpty()) {
            _vpnError.value = "No apps selected to monitor. Add apps in 'Apps to Monitor' first."
            stopVpnService()
            return
        }

        val intent = Intent(appContext, SniffVpnService::class.java).apply {
            putStringArrayListExtra(
                SniffVpnService.EXTRA_MONITORED_PACKAGES,
                ArrayList(monitoredPackages)
            )
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
            _vpnError.value = null
        } catch (e: Exception) {
            _vpnError.value = "Failed to start VPN service: ${e.message}"
        }
    }

    private fun stopVpnService() {
        val intent = Intent(appContext, SniffVpnService::class.java)
        appContext.stopService(intent)
        _vpnError.value = null
    }

    fun clearVpnError() {
        _vpnError.value = null
    }

    // ─── Certificate ─────────────────────────────────────────────────────

    /**
     * Generate the CA cert, export it to Downloads as VidGrab_CA.cer,
     * and update status.
     */
    fun exportCertificate() = viewModelScope.launch(Dispatchers.IO) {
        _certStatus.value = "Generating certificate…"
        try {
            certManager.ensureCaGenerated()
            val fileName = certManager.exportCertToDownloads()
            if (fileName != null) {
                _certExported.value = true
                _certStatus.value = "Certificate saved to Downloads/$fileName"
            } else {
                _certStatus.value = "Failed to save certificate to Downloads"
            }
        } catch (e: Exception) {
            _certStatus.value = "Error: ${e.message}"
        }
    }

    fun clearCertStatus() { _certStatus.value = null }

    // ─── Other settings ──────────────────────────────────────────────────

    fun onToggleMultiAudio(enabled: Boolean) = viewModelScope.launch {
        repository.setMultiAudioTrack(enabled)
    }

    fun onToggleDarkTheme(enabled: Boolean) = viewModelScope.launch {
        repository.setDarkTheme(enabled)
    }

    fun onThreadCountChanged(count: Int) = viewModelScope.launch {
        repository.setThreadCount(count)
    }

    fun onStorageLocationChanged(uri: String) = viewModelScope.launch {
        repository.setStorageLocationUri(uri)
    }
}
