package com.bambusnaptap.ui.ledger

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.SpoolWithAllocations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LedgerFilter { ACTIVE, EMPTY }

data class LedgerSpoolItem(
    val record: SpoolWithAllocations,
    val variant: FilamentVariant?,
    val canAddSecondTag: Boolean,
    val hasFactorySiblingForSecondTag: Boolean,
)

data class LedgerUiState(
    val filter: LedgerFilter = LedgerFilter.ACTIVE,
    val searchQuery: String = "",
    val activeSpoolCount: Int = 0,
    val activeUidCount: Int = 0,
    val emptySpoolCount: Int = 0,
    val items: List<LedgerSpoolItem> = emptyList(),
)

class LedgerViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private var variantsById: Map<String, FilamentVariant> = emptyMap()
    private var rawSpools: List<SpoolWithAllocations> = emptyList()

    private val _uiState = MutableStateFlow(LedgerUiState())
    val uiState: StateFlow<LedgerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            variantsById = container.catalogRepository.getVariants().associateBy { it.id }
            rebuildItems()
        }

        viewModelScope.launch(Dispatchers.IO) {
            container.database.spoolLedgerDao().observeAllSpools().collectLatest { list ->
                rawSpools = list
                rebuildItems()
            }
        }
    }

    fun setFilter(filter: LedgerFilter) {
        _uiState.update { it.copy(filter = filter) }
        viewModelScope.launch(Dispatchers.IO) { rebuildItems() }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        viewModelScope.launch(Dispatchers.IO) { rebuildItems() }
    }

    fun markSpoolEmptyAndReclaim(spoolId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.uidAllocator.markSpoolEmptyAndReclaim(spoolId)
        }
    }

    fun updateNote(spoolId: String, note: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.spoolLedgerDao().updateSpoolNote(spoolId, note.trim().ifEmpty { null })
        }
    }

    private suspend fun rebuildItems() {
        val state = _uiState.value
        val activeList = rawSpools.filter { it.spool.status == SpoolStatus.ACTIVE }
        val emptyList = rawSpools.filter { it.spool.status == SpoolStatus.EMPTY }
        val activeUidCount = activeList.sumOf { swa ->
            swa.allocations.count { it.state == AllocationState.WRITTEN || it.state == AllocationState.RESERVED }
        }

        val targetList = if (state.filter == LedgerFilter.ACTIVE) activeList else emptyList
        val q = state.searchQuery.trim().lowercase()

        val filtered = targetList.mapNotNull { swa ->
            val variant = variantsById[swa.spool.variantId]
            if (q.isNotEmpty()) {
                val haystack = buildString {
                    append(variant?.nameZh.orEmpty()).append(' ')
                    append(variant?.nameEn.orEmpty()).append(' ')
                    append(variant?.material.orEmpty()).append(' ')
                    append(swa.spool.note.orEmpty()).append(' ')
                    swa.allocations.forEach { append(it.uidHex).append(' ') }
                }.lowercase()
                if (q !in haystack) return@mapNotNull null
            }

            val writtenSides = swa.allocations.filter { it.state == AllocationState.WRITTEN }
            val isSingleActive = swa.spool.status == SpoolStatus.ACTIVE &&
                writtenSides.size == 1 &&
                swa.allocations.none { it.side == 2 && it.state == AllocationState.WRITTEN }

            val hasSibling = if (isSingleActive) {
                container.uidAllocator.hasFactorySiblingForSpool(swa)
            } else {
                false
            }
            val canAddSecond = isSingleActive && variant != null && (
                hasSibling || container.uidAllocator.computeCapacity(variant).maxNewSingleTagSpools >= 1
            )

            LedgerSpoolItem(
                record = swa,
                variant = variant,
                canAddSecondTag = canAddSecond,
                hasFactorySiblingForSecondTag = hasSibling,
            )
        }

        _uiState.update {
            it.copy(
                activeSpoolCount = activeList.size,
                activeUidCount = activeUidCount,
                emptySpoolCount = emptyList.size,
                items = filtered,
            )
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = LedgerViewModel(container) as T
    }
}
