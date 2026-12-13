package com.bambusnaptap.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.data.CatalogStats
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val stats: CatalogStats? = null,
    val importedDumpCount: Int = 0,
    val upstreamNotice: String = "",
    val rfidLicenseText: String = "",
)

class SettingsViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            container.settingsDataStore.settingsFlow.collectLatest { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            container.uidAllocator.observeImportedDumpCount().collectLatest { count ->
                _uiState.update { it.copy(importedDumpCount = count) }
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val stats = runCatching { container.catalogRepository.getStats() }.getOrNull()
            val notice = runCatching { container.catalogRepository.getUpstreamNotice() }.getOrDefault("")
            val license = runCatching { container.catalogRepository.getRfidLibraryLicense() }.getOrDefault("")
            _uiState.update {
                it.copy(
                    stats = stats,
                    upstreamNotice = notice,
                    rfidLicenseText = license,
                )
            }
        }
    }

    fun setSelectedEcosystem(ecosystem: PrinterEcosystem) {
        viewModelScope.launch { container.settingsDataStore.setSelectedEcosystem(ecosystem) }
    }

    fun setTagType(type: TargetTagType) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setTagType(type) }
    }

    fun setCuidAccessMode(mode: CuidAccessMode) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setCuidAccessMode(mode) }
    }

    fun setConfirmFullLockCuid(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setConfirmFullLockCuid(enabled) }
    }

    fun setDefaultTagCount(count: Int) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setDefaultTagCount(count) }
    }

    fun setAllowSameSpoolMirror(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setAllowSameSpoolMirror(enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setHapticsEnabled(enabled) }
    }

    fun setSoundEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setSoundEnabled(enabled) }
    }

    fun setTorchDefaultOn(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { container.settingsDataStore.setTorchDefaultOn(enabled) }
    }

    fun clearCachedUnsupportedMifareFlag() {
        viewModelScope.launch(Dispatchers.IO) {
            container.settingsDataStore.setUnsupportedMifareHardware(false)
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(container) as T
    }
}
