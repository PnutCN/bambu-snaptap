package com.bambusnaptap.ui.snap

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.domain.MatchCandidate
import com.bambusnaptap.domain.MatchMode
import com.bambusnaptap.domain.SnapQuery
import com.bambusnaptap.domain.VariantCapacity
import com.bambusnaptap.vision.SnapAnalysisPipeline
import com.bambusnaptap.vision.SnapLiveState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SnapUiState(
    val isLoadingCatalog: Boolean = true,
    val catalogLoadError: String? = null,
    val totalVariantCount: Int = 0,
    val variantsById: Map<String, FilamentVariant> = emptyMap(),
    val live: SnapLiveState = SnapLiveState(),
    val showCandidateSheet: Boolean = false,
    val frozenPrimaryHex: String? = null,
    val frozenSecondaryHex: String? = null,
    val frozenQuery: SnapQuery? = null,
    val selectedMaterialOverride: String? = null,
    val sheetCandidates: List<MatchCandidate> = emptyList(),
    val sheetMode: MatchMode = MatchMode.COLOR_ONLY,
    val sheetStickerAutoDeprioritized: Boolean = false,
    val sheetStickerReason: String? = null,
    val materialOverrideChips: List<String> = emptyList(),
    val capacities: Map<String, VariantCapacity> = emptyMap(),
)

class SnapViewModel(
    private val container: AppContainer,
) : ViewModel() {

    val pipeline = SnapAnalysisPipeline(matcher = container.filamentMatcher)

    @Volatile
    private var allVariants: List<FilamentVariant> = emptyList()

    @Volatile
    private var hapticsEnabled: Boolean = true

    private var loadJob: Job? = null
    private var lastObservedPillSeq: Int = 0
    private var torchInitializedFromSettings: Boolean = false

    private val _uiState = MutableStateFlow(SnapUiState())
    val uiState: StateFlow<SnapUiState> = _uiState.asStateFlow()

    init {
        loadCatalog()

        // Observe pipeline live output
        viewModelScope.launch {
            pipeline.state.collectLatest { liveState ->
                if (liveState.pillLatchEventSeq > lastObservedPillSeq) {
                    lastObservedPillSeq = liveState.pillLatchEventSeq
                    container.feedbackController.onOcrPillLatch(hapticsEnabled)
                }
                _uiState.update { it.copy(live = liveState) }
            }
        }

        // Observe settings for torch default and haptics
        viewModelScope.launch {
            container.settingsDataStore.settingsFlow.collectLatest { settings ->
                hapticsEnabled = settings.hapticsEnabled
                if (!torchInitializedFromSettings) {
                    torchInitializedFromSettings = true
                    pipeline.setTorchOn(settings.torchDefaultOn)
                }
            }
        }

        // Refresh capacity map whenever ledger changes
        viewModelScope.launch(Dispatchers.IO) {
            container.database.spoolLedgerDao().observeActiveSpools().collectLatest {
                refreshCapacitiesAndImports()
            }
        }

        // Refresh capacity map & matcher writable hints whenever user imports a genuine dump
        viewModelScope.launch(Dispatchers.IO) {
            container.uidAllocator.observeImportedDumpCount().collectLatest {
                refreshCapacitiesAndImports()
            }
        }
    }

    fun retryLoadCatalog() {
        loadCatalog()
    }

    private fun loadCatalog() {
        loadJob?.cancel()
        _uiState.update { it.copy(isLoadingCatalog = true, catalogLoadError = null) }
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val variants = container.catalogRepository.getVariants()
                val importedIds = container.uidAllocator.getImportedVariantIds()
                allVariants = variants
                pipeline.setImportedVariantIds(importedIds)
                pipeline.setCatalog(variants)
                val chips = buildPopularMaterialChips(variants)
                val caps = container.uidAllocator.computeCapacityMap(variants)
                _uiState.update {
                    it.copy(
                        isLoadingCatalog = false,
                        catalogLoadError = null,
                        totalVariantCount = variants.size,
                        variantsById = variants.associateBy { v -> v.id },
                        materialOverrideChips = chips,
                        capacities = caps,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingCatalog = false,
                        catalogLoadError = "离线色卡库加载失败：${e.message ?: "请点击重试"}",
                    )
                }
            }
        }
    }

    private suspend fun refreshCapacitiesAndImports() {
        val variants = allVariants
        if (variants.isEmpty()) return
        val importedIds = runCatching { container.uidAllocator.getImportedVariantIds() }.getOrDefault(emptySet())
        pipeline.setImportedVariantIds(importedIds)
        val caps = runCatching { container.uidAllocator.computeCapacityMap(variants) }.getOrNull() ?: return
        _uiState.update { it.copy(capacities = caps) }
    }

    fun toggleTorch() {
        val next = !_uiState.value.live.torchOn
        pipeline.setTorchOn(next)
    }

    fun toggleOcrOnlyMode(enabled: Boolean? = null) {
        pipeline.toggleOcrOnlyMode(enabled)
    }

    fun captureSecondColor() {
        pipeline.captureSecondColor()
        container.feedbackController.onOcrPillLatch(hapticsEnabled)
    }

    fun clearSecondColor() {
        pipeline.clearSecondColor()
    }

    fun dismissOcrPill(tokenId: String) {
        pipeline.dismissOcrPill(tokenId)
    }

    fun resetSignals() {
        pipeline.resetSignals()
    }

    fun freezeAndOpenCandidates() {
        val variants = allVariants
        if (variants.isEmpty()) return
        val live = _uiState.value.live
        val query = pipeline.snapshotQuery(materialOverride = null, topK = 5)
        val result = container.filamentMatcher.match(variants, query)
        pipeline.setPaused(true)
        _uiState.update {
            it.copy(
                showCandidateSheet = true,
                frozenPrimaryHex = if (live.ocrOnlyMode) null else live.liveSample?.hexRgb,
                frozenSecondaryHex = if (live.ocrOnlyMode) null else live.secondarySample?.hexRgb,
                frozenQuery = query,
                selectedMaterialOverride = null,
                sheetCandidates = result.candidates,
                sheetMode = result.mode,
                sheetStickerAutoDeprioritized = result.stickerSurfaceAutoDeprioritized,
                sheetStickerReason = result.stickerSurfaceReason,
            )
        }
    }

    fun selectMaterialOverride(material: String?) {
        val query = _uiState.value.frozenQuery ?: return
        val updated = query.copy(materialOverride = material)
        val result = container.filamentMatcher.match(allVariants, updated)
        _uiState.update {
            it.copy(
                selectedMaterialOverride = material,
                frozenQuery = updated,
                sheetCandidates = result.candidates,
                sheetMode = result.mode,
                sheetStickerAutoDeprioritized = result.stickerSurfaceAutoDeprioritized,
                sheetStickerReason = result.stickerSurfaceReason,
            )
        }
    }

    fun closeCandidateSheet() {
        pipeline.setPaused(false)
        _uiState.update { it.copy(showCandidateSheet = false) }
    }

    fun setAnalysisPaused(paused: Boolean) {
        pipeline.setPaused(paused || _uiState.value.showCandidateSheet)
    }

    fun resetForNextSpool() {
        pipeline.resetSignals()
        pipeline.setPaused(false)
        _uiState.update { it.copy(showCandidateSheet = false) }
    }

    fun buildCatalogSearchSeed(): String {
        val pills = _uiState.value.live.ocrSignals.pills
        return pills.joinToString(" ") { it.canonical }
    }

    override fun onCleared() {
        pipeline.close()
        super.onCleared()
    }

    private fun buildPopularMaterialChips(variants: List<FilamentVariant>): List<String> {
        val presentMaterials = variants.map { it.material }.toSet()
        val presentCategories = variants.map { it.category }.toSet()
        val pinned = listOf(
            "PLA Basic",
            "PLA Matte",
            "PLA Silk",
            "PLA Silk+",
            "PETG HF",
            "PETG Translucent",
            "ABS",
            "ASA",
            "TPU",
            "PA",
            "PC",
            "Support Material",
        )
        val result = LinkedHashSet<String>()
        for (p in pinned) {
            if (p in presentMaterials || p in presentCategories) result += p
        }
        variants.map { it.material }.distinct().sorted().forEach { result += it }
        return result.toList()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = SnapViewModel(container) as T
    }
}
