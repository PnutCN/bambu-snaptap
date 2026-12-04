package com.bambusnaptap.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.domain.VariantCapacity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CatalogUiState(
    val isLoading: Boolean = true,
    val query: String = "",
    val selectedCategory: String? = null,
    val selectedMaterial: String? = null,
    val categories: List<String> = emptyList(),
    val materials: List<String> = emptyList(),
    val filteredVariants: List<FilamentVariant> = emptyList(),
    val totalVariantCount: Int = 0,
    val capacities: Map<String, VariantCapacity> = emptyMap(),
)

class CatalogViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private var allVariants: List<FilamentVariant> = emptyList()

    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val variants = container.catalogRepository.getVariants()
            val categories = container.catalogRepository.getCategories()
            val materials = container.catalogRepository.getMaterials()
            val caps = container.uidAllocator.computeCapacityMap(variants)
            allVariants = variants
            _uiState.update {
                it.copy(
                    isLoading = false,
                    categories = categories,
                    materials = materials,
                    totalVariantCount = variants.size,
                    capacities = caps,
                )
            }
            applyFilters()
        }

        viewModelScope.launch(Dispatchers.IO) {
            container.database.spoolLedgerDao().observeActiveSpools().collectLatest {
                if (allVariants.isNotEmpty()) {
                    val caps = container.uidAllocator.computeCapacityMap(allVariants)
                    _uiState.update { it.copy(capacities = caps) }
                }
            }
        }
    }

    fun setQuery(query: String) {
        _uiState.update { it.copy(query = query) }
        applyFilters()
    }

    fun selectCategory(category: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            val mats = container.catalogRepository.getMaterials(category)
            _uiState.update {
                it.copy(
                    selectedCategory = category,
                    selectedMaterial = null,
                    materials = mats,
                )
            }
            applyFilters()
        }
    }

    fun selectMaterial(material: String?) {
        _uiState.update { it.copy(selectedMaterial = material) }
        applyFilters()
    }

    private fun applyFilters() {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            val results = container.catalogRepository.search(
                query = state.query,
                materialFilter = state.selectedMaterial,
                categoryFilter = state.selectedCategory,
            )
            _uiState.update { it.copy(filteredVariants = results) }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = CatalogViewModel(container) as T
    }
}
