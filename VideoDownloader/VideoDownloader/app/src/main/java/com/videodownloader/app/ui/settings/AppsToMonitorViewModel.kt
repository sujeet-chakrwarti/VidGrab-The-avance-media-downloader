package com.videodownloader.app.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.videodownloader.app.data.model.MonitoredApp
import com.videodownloader.app.data.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// §7: apps known to pin certificates, so background sniffing will never fire for them
// regardless of picker selection — surfaced as a one-time note rather than a failure state.
private val KNOWN_UNRELIABLE_PACKAGES = setOf(
    "com.google.android.youtube",
    "com.instagram.android", // partial pinning on some endpoints; flagged conservatively
)

data class AppsToMonitorUiState(
    val searchQuery: String = "",
    val apps: List<MonitoredApp> = emptyList(),
)

class AppsToMonitorViewModel(
    private val appContext: Context,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val allApps = MutableStateFlow<List<MonitoredApp>>(emptyList())
    private val _uiState = MutableStateFlow(AppsToMonitorUiState())
    val uiState: StateFlow<AppsToMonitorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val monitored = settingsRepository.settingsFlow
            val installed = loadInstalledApps()
            monitored.collect { settings ->
                allApps.value = installed.map { it.copy(isSelected = settings.monitoredPackageNames.contains(it.packageName)) }
                applyFilter()
            }
        }
    }

    fun onSearchChanged(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
        applyFilter()
    }

    fun onToggleApp(app: MonitoredApp) {
        val newSelected = !app.isSelected
        val updated = allApps.value.map { if (it.packageName == app.packageName) it.copy(isSelected = newSelected) else it }
        allApps.value = updated
        applyFilter()
        viewModelScope.launch {
            val selectedPackages = updated.filter { it.isSelected }.map { it.packageName }.toSet()
            settingsRepository.setMonitoredPackages(selectedPackages)
        }
    }

    private fun applyFilter() {
        val query = _uiState.value.searchQuery.trim()
        val filtered = if (query.isBlank()) allApps.value else allApps.value.filter { it.label.contains(query, ignoreCase = true) }
        _uiState.value = _uiState.value.copy(apps = filtered)
    }

    private suspend fun loadInstalledApps(): List<MonitoredApp> = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        // §3.2: "Only apps holding the INTERNET permission are listed."
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { pm.checkPermission(android.Manifest.permission.INTERNET, it.packageName) == PackageManager.PERMISSION_GRANTED }
            .map {
                MonitoredApp(
                    packageName = it.packageName,
                    label = pm.getApplicationLabel(it).toString(),
                    isSelected = false,
                    isKnownUnreliable = it.packageName in KNOWN_UNRELIABLE_PACKAGES,
                )
            }
            .sortedBy { it.label }
    }
}
