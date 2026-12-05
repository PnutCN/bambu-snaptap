package com.bambusnaptap.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.domain.VariantCapacity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CatalogFilterMode {
    ALL_OFFICIAL,
    WRITABLE_ONLY,
}

data class CatalogUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val query: String = "",
    val filterMode: CatalogFilterMode = CatalogFilterMode.ALL_OFFICIAL,
    val selectedCategory: String? = null,
    val selectedMaterial: String? = null,
    val categories: List<String> = emptyList(),
    val materials: List<String> = emptyList(),
    val filteredVariants: List<FilamentVariant> = emptyList(),
    val variantsById: Map<String, FilamentVariant> = emptyMap(),
    val totalVariantCount: Int = 0,
    val writableVariantCount: Int = 0,
    val capacities: Map<String, VariantCapacity> = emptyMap(),
)

class CatalogViewModel(
    private val container: AppContainer,
) : ViewModel() {

    @Volatile
    private var allVariants: List<FilamentVariant> = emptyList()

    @Volatile
    private var importedVariantIds: Set<String> = emptySet()

    private var loadJob: Job? = null
    private var filterJob: Job? = null

    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    init {
        loadCatalog()

        viewModelScope.launch(Dispatchers.IO) {
            container.database.spoolLedgerDao().observeActiveSpools().collectLatest {
                refreshCapacitiesAndImports(reapplyFilters = false)
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            container.uidAllocator.observeImportedDumpCount().collectLatest {
                refreshCapacitiesAndImports(reapplyFilters = true)
            }
        }
    }

    fun retryLoadCatalog() {
        loadCatalog()
    }

    private fun loadCatalog() {
        loadJob?.cancel()
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val variants = container.catalogRepository.getVariants()
                val categories = container.catalogRepository.getCategories()
                val cur = _uiState.value
                val materials = container.catalogRepository.getMaterials(cur.selectedCategory)
                val importedIds = container.uidAllocator.getImportedVariantIds()
                val caps = container.uidAllocator.computeCapacityMap(variants)
                val writableCount = caps.values.count { it.isWritable }

                allVariants = variants
                importedVariantIds = importedIds

                // Bug #16 Fix: Compute initial filtered list BEFORE flipping isLoading = false atomically
                val initialResults = container.catalogRepository.search(
                    query = cur.query,
                    materialFilter = cur.selectedMaterial,
                    categoryFilter = cur.selectedCategory,
                    writableOnly = cur.filterMode == CatalogFilterMode.WRITABLE_ONLY,
                    importedVariantIds = importedIds,
                )

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        loadError = null,
                        categories = categories,
                        materials = materials,
                        filteredVariants = initialResults,
                        variantsById = variants.associateBy { v -> v.id },
                        totalVariantCount = variants.size,
                        writableVariantCount = writableCount,
                        capacities = caps,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        loadError = "离线色卡库加载失败：${e.message ?: "请点击重试"}",
                    )
                }
            }
        }
    }

    private suspend fun refreshCapacitiesAndImports(reapplyFilters: Boolean) {
        val variants = allVariants
        if (variants.isEmpty()) return
        val importedIds = runCatching { container.uidAllocator.getImportedVariantIds() }.getOrDefault(emptySet())
        importedVariantIds = importedIds
        val caps = runCatching { container.uidAllocator.computeCapacityMap(variants) }.getOrNull() ?: return
        val writableCount = caps.values.count { it.isWritable }
        _uiState.update {
            it.copy(
                capacities = caps,
                writableVariantCount = writableCount,
            )
        }
        if (reapplyFilters) {
            applyFilters()
        }
    }

    fun setQuery(query: String) {
        _uiState.update { it.copy(query = query) }
        applyFilters()
    }

    /**
     * Bug #16 Fix: Navigating from Snap -> Catalog resets stale category/material/writable filters
     * so the seeded OCR query is never silently hidden behind a previous filter selection.
     */
    fun applySnapSeedQuery(seed: String) {
        val clean = seed.trim()
        filterJob?.cancel()
        _uiState.update {
            it.copy(
                query = clean,
                filterMode = CatalogFilterMode.ALL_OFFICIAL,
                selectedCategory = null,
                selectedMaterial = null,
            )
        }
        filterJob = viewModelScope.launch(Dispatchers.IO) {
            if (allVariants.isEmpty()) return@launch
            val allMaterials = container.catalogRepository.getMaterials(null)
            val results = container.catalogRepository.search(
                query = clean,
                materialFilter = null,
                categoryFilter = null,
                writableOnly = false,
                importedVariantIds = importedVariantIds,
            )
            _uiState.update {
                it.copy(
                    materials = allMaterials,
                    filteredVariants = results,
                )
            }
        }
    }

    fun setFilterMode(mode: CatalogFilterMode) {
        if (_uiState.value.filterMode == mode) return
        _uiState.update { it.copy(filterMode = mode) }
        applyFilters()
    }

    fun selectCategory(category: String?) {
        filterJob?.cancel()
        _uiState.update {
            it.copy(
                selectedCategory = category,
                selectedMaterial = null,
            )
        }
        filterJob = viewModelScope.launch(Dispatchers.IO) {
            if (allVariants.isEmpty()) return@launch
            val mats = container.catalogRepository.getMaterials(category)
            val state = _uiState.value
            val results = container.catalogRepository.search(
                query = state.query,
                materialFilter = null,
                categoryFilter = category,
                writableOnly = state.filterMode == CatalogFilterMode.WRITABLE_ONLY,
                importedVariantIds = importedVariantIds,
            )
            _uiState.update {
                it.copy(
                    materials = mats,
                    filteredVariants = results,
                )
            }
        }
    }

    fun selectMaterial(material: String?) {
        _uiState.update { it.copy(selectedMaterial = material) }
        applyFilters()
    }

    fun clearAllFilters() {
        applySnapSeedQuery("")
    }

    private fun applyFilters() {
        filterJob?.cancel()
        val state = _uiState.value
        filterJob = viewModelScope.launch(Dispatchers.IO) {
            if (allVariants.isEmpty()) return@launch
            val results = container.catalogRepository.search(
                query = state.query,
                materialFilter = state.selectedMaterial,
                categoryFilter = state.selectedCategory,
                writableOnly = state.filterMode == CatalogFilterMode.WRITABLE_ONLY,
                importedVariantIds = importedVariantIds,
            )
            _uiState.update { it.copy(filteredVariants = results) }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = CatalogViewModel(container) as T
    }
}
