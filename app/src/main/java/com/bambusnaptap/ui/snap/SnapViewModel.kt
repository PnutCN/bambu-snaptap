package com.bambusnaptap.ui.snap

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.UserImportedDumpEntity
import com.bambusnaptap.domain.MatchCandidate
import com.bambusnaptap.domain.MatchMode
import com.bambusnaptap.domain.SnapQuery
import com.bambusnaptap.domain.StickerSurfaceReasonKind
import com.bambusnaptap.domain.TokenKind
import com.bambusnaptap.domain.VariantCapacity
import com.bambusnaptap.ui.i18n.UiText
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

/**
 * Structured handoff from Snap -> Catalog (`APP-P1-3` fix):
 * avoids raw multi-token joins like `"PLA hf 红色 red"` that return 0 results or hide flagships.
 */
data class SnapCatalogSeed(
    val categoryFilter: String? = null,
    val finishToken: String? = null,
    val colorToken: String? = null,
    val exactCode: String? = null,
) {
    val isEmpty: Boolean
        get() = categoryFilter.isNullOrBlank() &&
            finishToken.isNullOrBlank() &&
            colorToken.isNullOrBlank() &&
            exactCode.isNullOrBlank()
}

data class SnapUiState(
    val isLoadingCatalog: Boolean = true,
    val catalogLoadError: UiText? = null,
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
    val sheetStickerReasonKind: StickerSurfaceReasonKind? = null,
    val materialOverrideChips: List<String> = emptyList(),
    val capacities: Map<String, VariantCapacity> = emptyMap(),
    val sampleWeightByVariant: Map<String, Int> = emptyMap(),
)

class SnapViewModel(
    private val container: AppContainer,
) : ViewModel() {

    val pipeline = SnapAnalysisPipeline(matcher = container.filamentMatcher)

    @Volatile
    private var allVariants: List<FilamentVariant> = emptyList()

    @Volatile
    private var latestImportedDumps: List<UserImportedDumpEntity> = emptyList()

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

        // Refresh capacity map, imported sample weights & matcher writable hints whenever user imports a genuine dump
        viewModelScope.launch(Dispatchers.IO) {
            container.uidAllocator.observeImportedDumps().collectLatest { imported ->
                latestImportedDumps = imported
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
                val sampleWeights = computeSampleWeightFallbackMap(variants, caps, latestImportedDumps)
                _uiState.update {
                    it.copy(
                        isLoadingCatalog = false,
                        catalogLoadError = null,
                        totalVariantCount = variants.size,
                        variantsById = variants.associateBy { v -> v.id },
                        materialOverrideChips = chips,
                        capacities = caps,
                        sampleWeightByVariant = sampleWeights,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail: Any = e.message?.takeIf { it.isNotBlank() } ?: UiText.Res(R.string.snap_retry_generic)
                _uiState.update {
                    it.copy(
                        isLoadingCatalog = false,
                        catalogLoadError = UiText.Res(R.string.snap_catalog_load_error_msg, detail),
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
        val sampleWeights = computeSampleWeightFallbackMap(variants, caps, latestImportedDumps)
        _uiState.update {
            it.copy(
                capacities = caps,
                sampleWeightByVariant = sampleWeights,
            )
        }
    }

    fun toggleTorch() {
        val next = !_uiState.value.live.torchOn
        pipeline.setTorchOn(next)
    }

    fun toggleOcrOnlyMode(enabled: Boolean? = null) {
        pipeline.toggleOcrOnlyMode(enabled)
    }

    fun captureSecondColor() {
        // APP-P2 Fix: Do not trigger haptic feedback when no live color sample exists yet
        if (_uiState.value.live.liveSample == null) return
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
                sheetStickerReasonKind = result.stickerSurfaceReasonKind,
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
                sheetStickerReasonKind = result.stickerSurfaceReasonKind,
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

    /**
     * Builds a clean, structured Catalog handoff seed (`APP-P1-3` fix):
     * maps polymer directly to `categoryFilter`, filters out `"hf"` on non-PETG/TPU & `"basic"`/`"tough"`
     * boilerplate, and selects at most one clean color token (canonical EN matches `nameEn` flagships
     * like `Scarlet Red` / `Ash Gray` / `Jade White`; 2-char CJK colors strip trailing `'色'`).
     */
    fun buildCatalogSearchSeed(): SnapCatalogSeed {
        val pills = _uiState.value.live.ocrSignals.pills
        if (pills.isEmpty()) return SnapCatalogSeed()

        val exactCode = pills.firstOrNull { it.kind == TokenKind.EXACT_CODE }?.canonical?.trim()
        if (!exactCode.isNullOrBlank()) {
            return SnapCatalogSeed(exactCode = exactCode)
        }

        val knownCategories = allVariants.mapTo(HashSet()) { it.category }
        val categoryFilter = pills
            .firstOrNull { it.kind == TokenKind.BASE_POLYMER }
            ?.canonical
            ?.let { rawCat ->
                knownCategories.firstOrNull { it.equals(rawCat, ignoreCase = true) }
            }

        val finishToken = pills
            .filter { it.kind == TokenKind.FINISH }
            .map { it.canonical.trim().lowercase() }
            .firstNotNullOfOrNull { fin ->
                when {
                    fin == "hf" -> if (categoryFilter.equals("PETG", ignoreCase = true) ||
                        categoryFilter.equals("TPU", ignoreCase = true)
                    ) {
                        "hf"
                    } else {
                        null
                    }
                    fin == "silk+" -> "silk"
                    fin in CATALOG_SEED_FINISH_WHITELIST -> fin
                    else -> null
                }
            }

        val colorPills = pills.filter { it.kind == TokenKind.COLOR_NAME }
        val chosenColorRaw = colorPills
            .sortedByDescending { pill ->
                val c = pill.canonical.trim()
                when {
                    ' ' in c -> 2 // Prefer specific multi-word color (e.g. "scarlet red", "hot pink")
                    c.length >= 2 -> 1
                    else -> 0
                }
            }
            .firstOrNull()
            ?.canonical
            ?.trim()

        val colorToken = chosenColorRaw?.let { raw ->
            if (raw.length == 2 && raw[1] == '色' && raw[0].code > 0x7F) {
                raw.substring(0, 1)
            } else {
                raw
            }
        }?.takeIf { it.isNotBlank() }

        return SnapCatalogSeed(
            categoryFilter = categoryFilter,
            finishToken = finishToken,
            colorToken = colorToken,
        )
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

    companion object {
        private val CATALOG_SEED_FINISH_WHITELIST = setOf(
            "matte",
            "silk",
            "cf",
            "gf",
            "translucent",
            "wood",
            "metal",
            "glow",
            "sparkle",
            "galaxy",
            "marble",
            "aero",
        )

        /**
         * Computes fallback sample weight (`< 1000g`) combining BOTH bundled dumps and locally imported
         * genuine dumps (`APP-P2` fix).
         */
        internal fun computeSampleWeightFallbackMap(
            variants: List<FilamentVariant>,
            capacities: Map<String, VariantCapacity>,
            importedDumps: List<UserImportedDumpEntity>,
        ): Map<String, Int> {
            val importedByVariant = importedDumps.groupBy { it.variantId }
            val result = HashMap<String, Int>()
            for (v in variants) {
                val cap = capacities[v.id] ?: continue
                if (!cap.preferredWeightAvailable && cap.freeDumps > 0) {
                    val bundledMax = v.dumps.maxOfOrNull { it.weightG } ?: 0
                    val importedMax = importedByVariant[v.id]?.maxOfOrNull { it.weightG } ?: 0
                    val bestWeight = maxOf(bundledMax, importedMax)
                    if (bestWeight in 1 until 1000) {
                        result[v.id] = bestWeight
                    }
                }
            }
            return result
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = SnapViewModel(container) as T
    }
}
