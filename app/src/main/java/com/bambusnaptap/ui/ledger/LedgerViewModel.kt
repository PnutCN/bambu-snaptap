package com.bambusnaptap.ui.ledger

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.SpoolWithAllocations
import com.bambusnaptap.ui.i18n.UiText
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val catalogLoadError: UiText? = null,
)

class LedgerViewModel(
    private val container: AppContainer,
) : ViewModel() {

    @Volatile
    private var variantsById: Map<String, FilamentVariant> = emptyMap()

    @Volatile
    private var rawSpools: List<SpoolWithAllocations> = emptyList()

    private var catalogJob: Job? = null
    private var rebuildJob: Job? = null

    private val _uiState = MutableStateFlow(LedgerUiState())
    val uiState: StateFlow<LedgerUiState> = _uiState.asStateFlow()

    init {
        loadCatalogVariants()

        viewModelScope.launch(Dispatchers.IO) {
            container.database.spoolLedgerDao().observeAllSpools().collectLatest { list ->
                rawSpools = list
                scheduleRebuild()
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            container.uidAllocator.observeImportedDumpCount().collectLatest {
                if (rawSpools.isNotEmpty()) {
                    scheduleRebuild()
                }
            }
        }
    }

    fun retryLoadCatalog() {
        loadCatalogVariants()
    }

    private fun loadCatalogVariants() {
        catalogJob?.cancel()
        catalogJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                variantsById = container.catalogRepository.getVariants().associateBy { it.id }
                _uiState.update { it.copy(catalogLoadError = null) }
                scheduleRebuild()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail: Any = e.message?.takeIf { it.isNotBlank() } ?: UiText.Res(R.string.snap_retry_generic)
                _uiState.update {
                    it.copy(catalogLoadError = UiText.Res(R.string.ledger_catalog_err, detail))
                }
            }
        }
    }

    fun setFilter(filter: LedgerFilter) {
        if (_uiState.value.filter == filter) return
        _uiState.update { it.copy(filter = filter) }
        scheduleRebuild()
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        scheduleRebuild()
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

    private fun scheduleRebuild() {
        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch(Dispatchers.IO) {
            rebuildItems()
        }
    }

    private suspend fun rebuildItems() {
        val state = _uiState.value
        val spoolsSnapshot = rawSpools
        val variantsSnapshot = variantsById

        val activeList = spoolsSnapshot.filter { it.spool.status == SpoolStatus.ACTIVE }
        val emptyList = spoolsSnapshot.filter { it.spool.status == SpoolStatus.EMPTY }
        // APP-P1-1 Fix: Count distinct active (WRITTEN/RESERVED) UIDs so mirrored tags are not double-counted
        val activeUidCount = activeList
            .flatMap { swa ->
                swa.allocations.filter {
                    it.state == AllocationState.WRITTEN || it.state == AllocationState.RESERVED
                }
            }
            .map { it.uidHex.uppercase() }
            .distinct()
            .size

        val targetList = if (state.filter == LedgerFilter.ACTIVE) activeList else emptyList
        val q = state.searchQuery.trim().lowercase()

        val matchedSpools = targetList.filter { swa ->
            if (q.isEmpty()) return@filter true
            val variant = variantsSnapshot[swa.spool.variantId]
            val searchableAllocs = if (swa.spool.status == SpoolStatus.ACTIVE) {
                swa.allocations.filter {
                    it.state == AllocationState.WRITTEN || it.state == AllocationState.RESERVED
                }
            } else {
                swa.allocations
            }
            val haystack = buildString {
                append(swa.spool.protocolId).append(' ')
                append(variant?.nameZh.orEmpty()).append(' ')
                append(variant?.nameEn.orEmpty()).append(' ')
                append(variant?.material.orEmpty()).append(' ')
                append(swa.spool.note.orEmpty()).append(' ')
                searchableAllocs.forEach { append(it.uidHex).append(' ') }
            }.lowercase()
            q in haystack
        }

        // Bug #16 Fix: Zero-N+1 batch prefetch (2-3 queries total for the entire ledger!)
        val prefetch = if (state.filter == LedgerFilter.ACTIVE && matchedSpools.isNotEmpty()) {
            container.uidAllocator.prefetchLedgerSnapshot(
                spools = matchedSpools.filter { it.spool.protocolId == PrinterEcosystem.AMS_COMPATIBLE.id },
                variantsById = variantsSnapshot,
            )
        } else {
            null
        }

        val filtered = matchedSpools.map { swa ->
            val variant = variantsSnapshot[swa.spool.variantId]
            val writtenSides = swa.allocations.filter { it.state == AllocationState.WRITTEN }
            val isSingleActive = swa.spool.protocolId == PrinterEcosystem.AMS_COMPATIBLE.id &&
                swa.spool.status == SpoolStatus.ACTIVE &&
                writtenSides.size == 1 &&
                swa.allocations.none { it.side == 2 && it.state == AllocationState.WRITTEN }

            val hasSibling = isSingleActive && (prefetch?.factorySiblingSpoolIds?.contains(swa.spool.spoolId) == true)
            val cap = prefetch?.capacityByVariant?.get(swa.spool.variantId)
            val canAddSecond = isSingleActive && variant != null && (
                hasSibling || (cap?.maxNewSingleTagSpools ?: 0) >= 1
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
