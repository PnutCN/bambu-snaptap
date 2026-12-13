package com.bambusnaptap.ui.inspector

import android.nfc.Tag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.SpoolRecordEntity
import com.bambusnaptap.data.db.TagAllocationEntity
import com.bambusnaptap.domain.ImportDumpResult
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.NfcTagEvent
import com.bambusnaptap.nfc.TagClassification
import com.bambusnaptap.nfc.TagProbe
import com.bambusnaptap.nfc.TagProbeResult
import com.bambusnaptap.nfc.WipeOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.ProtocolAdapterRegistry
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.ui.i18n.MatchStrings
import com.bambusnaptap.ui.i18n.NfcStrings
import com.bambusnaptap.ui.i18n.UiText
import com.bambusnaptap.ui.i18n.toBilingualUiText
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PendingInspectorAction {
    INSPECT_ONLY,
    WIPE_TO_BLANK,
    RESTORE_UNLOCKED_878787,
}

data class InspectorBanner(
    val title: UiText,
    val body: UiText,
    val isError: Boolean = false,
    val isSafe: Boolean = false,
)

data class InspectorUiState(
    val ecosystem: PrinterEcosystem = PrinterEcosystem.AMS_COMPATIBLE,
    val decodedTag: UnifiedDecodedTag? = null,
    val isBusy: Boolean = false,
    val runBlock0SelfTestOnScan: Boolean = true,
    val pendingAction: PendingInspectorAction = PendingInspectorAction.INSPECT_ONLY,
    val armedUidHex: String? = null,
    val probe: TagProbeResult? = null,
    val selfTest: CuidBlock0SelfTestResult = CuidBlock0SelfTestResult.NOT_APPLICABLE,
    val matchedVariant: FilamentVariant? = null,
    val ledgerMatch: Pair<SpoolRecordEntity, TagAllocationEntity>? = null,
    val banner: InspectorBanner? = null,
    val reclaimableWipedUid: String? = null,
    val canImportGenuineDump: Boolean = false,
    val isAlreadyInDumpPool: Boolean = false,
    val isImportingDump: Boolean = false,
    val matchedVariantWritable: Boolean = false,
)

class InspectorViewModel(
    private val container: AppContainer,
) : ViewModel() {

    // Bug #15 Fix: Cross-thread visibility between Main collector and single-thread nfcDispatcher
    @Volatile
    private var settings: AppSettings = AppSettings()

    @Volatile
    private var lastScannedRawData48: ByteArray? = null

    private val _uiState = MutableStateFlow(InspectorUiState())
    val uiState: StateFlow<InspectorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            container.settingsDataStore.settingsFlow.collectLatest { s ->
                if (settings.selectedEcosystem != s.selectedEcosystem) {
                    lastScannedRawData48 = null
                    _uiState.update {
                        InspectorUiState(ecosystem = s.selectedEcosystem, runBlock0SelfTestOnScan = it.runBlock0SelfTestOnScan)
                    }
                }
                settings = s
            }
        }
    }

    suspend fun onProtocolTag(ecosystem: PrinterEcosystem, tag: Tag) {
        val state = _uiState.value
        val reading = state.copy(isBusy = true, decodedTag = null, banner = null)
        if (state.ecosystem != ecosystem || state.isBusy || !_uiState.compareAndSet(state, reading)) return
        container.feedbackController.onTagContact(settings.hapticsEnabled)
        val decoded = try {
            ProtocolAdapterRegistry.default.inspect(ecosystem, tag)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val error = if (decoded == null) {
            InspectorBanner(
                title = UiText.Res(R.string.inspector_banner_err_title),
                body = UiText.Res(R.string.protocol_unrecognized),
                isError = true,
            )
        } else null
        _uiState.compareAndSet(reading, reading.copy(isBusy = false, decodedTag = decoded, banner = error))
    }

    fun setRunBlock0SelfTestOnScan(enabled: Boolean) {
        _uiState.update { it.copy(runBlock0SelfTestOnScan = enabled) }
    }

    /**
     * Bug #15 Fix: Leaving the Inspector tab or opening Settings disarms any armed wipe/restore
     * so returning later cannot accidentally wipe a card the user only intended to read.
     */
    fun onLeaveInspectorTab() {
        if (_uiState.value.pendingAction != PendingInspectorAction.INSPECT_ONLY) {
            cancelPendingAction()
        }
    }

    fun armWipeToBlank() {
        val uid = _uiState.value.probe?.uidHex ?: return
        _uiState.update {
            it.copy(
                pendingAction = PendingInspectorAction.WIPE_TO_BLANK,
                armedUidHex = uid,
                reclaimableWipedUid = null,
                banner = InspectorBanner(
                    title = UiText.Res(R.string.inspector_banner_arm_wipe_title, uid),
                    body = UiText.Res(R.string.inspector_banner_arm_wipe_body),
                ),
            )
        }
    }

    fun armRestoreUnlockedTag() {
        val uid = _uiState.value.probe?.uidHex ?: return
        _uiState.update {
            it.copy(
                pendingAction = PendingInspectorAction.RESTORE_UNLOCKED_878787,
                armedUidHex = uid,
                banner = InspectorBanner(
                    title = UiText.Res(R.string.inspector_banner_arm_restore_title),
                    body = UiText.Res(R.string.inspector_banner_arm_restore_body, uid),
                ),
            )
        }
    }

    fun cancelPendingAction() {
        _uiState.update {
            it.copy(
                pendingAction = PendingInspectorAction.INSPECT_ONLY,
                armedUidHex = null,
                banner = null,
            )
        }
    }

    fun reclaimWipedUidInLedger() {
        val uid = _uiState.value.reclaimableWipedUid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = container.uidAllocator.reclaimWipedCuidUid(uid)
            _uiState.update {
                it.copy(
                    reclaimableWipedUid = null,
                    ledgerMatch = null,
                    banner = InspectorBanner(
                        title = UiText.Res(
                            if (ok) R.string.inspector_banner_reclaim_ok_title
                            else R.string.inspector_banner_reclaim_none_title,
                            uid,
                        ),
                        body = UiText.Res(
                            if (ok) R.string.inspector_banner_reclaim_ok_body
                            else R.string.inspector_banner_reclaim_none_body,
                        ),
                        isSafe = ok,
                    ),
                )
            }
        }
    }

    /**
     * 1-tap Local Genuine Dump Import: persists scanned 768-byte lossless Data48 payload into Room.
     */
    fun importCurrentGenuineTag() {
        val state = _uiState.value
        val raw = lastScannedRawData48 ?: state.probe?.rawData48 ?: return
        val variant = state.matchedVariant ?: return
        if (state.isImportingDump) return

        val weightG = state.probe?.decodedInfo?.spoolWeightG?.takeIf { it > 0 } ?: 1000
        _uiState.update { it.copy(isImportingDump = true) }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = container.uidAllocator.importGenuineDump(
                    rawData48 = raw,
                    variantId = variant.id,
                    weightG = weightG,
                )
                val haptics = settings.hapticsEnabled
                val sound = settings.soundEnabled
                when (res) {
                    is ImportDumpResult.Imported -> {
                        container.feedbackController.onSpoolComplete(haptics, sound)
                        _uiState.update {
                            it.copy(
                                isImportingDump = false,
                                canImportGenuineDump = false,
                                isAlreadyInDumpPool = true,
                                matchedVariantWritable = true,
                                banner = InspectorBanner(
                                    title = UiText.Res(R.string.inspector_banner_import_ok_title, res.uidHex),
                                    body = UiText.Res(
                                        R.string.inspector_banner_import_ok_body,
                                        variant.toBilingualUiText(),
                                    ),
                                    isSafe = true,
                                ),
                            )
                        }
                    }
                    is ImportDumpResult.AlreadyExists -> {
                        _uiState.update {
                            it.copy(
                                isImportingDump = false,
                                canImportGenuineDump = false,
                                isAlreadyInDumpPool = true,
                                matchedVariantWritable = true,
                                banner = InspectorBanner(
                                    title = UiText.Res(R.string.inspector_banner_import_exists_title, res.uidHex),
                                    body = UiText.Res(
                                        if (res.source == "BUNDLED") {
                                            R.string.inspector_banner_import_exists_bundled
                                        } else {
                                            R.string.inspector_banner_import_exists_imported
                                        },
                                    ),
                                ),
                            )
                        }
                    }
                    is ImportDumpResult.Invalid -> {
                        container.feedbackController.onWarningOrError(haptics, sound)
                        _uiState.update {
                            it.copy(
                                isImportingDump = false,
                                banner = InspectorBanner(
                                    title = UiText.Res(R.string.inspector_banner_import_invalid_title),
                                    body = MatchStrings.importErrorBody(res.errorKind),
                                    isError = true,
                                ),
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImportingDump = false,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.inspector_banner_import_err_title),
                            body = UiText.Res(R.string.inspector_banner_import_err_body, e.javaClass.simpleName),
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Executed directly on `nfcController.nfcDispatcher` (single-threaded background I/O).
     */
    suspend fun onTagEvent(event: NfcTagEvent) {
        val protocol = settings.selectedEcosystem
        val classicFailure = protocol.requiresMifareClassic && event is NfcTagEvent.UnsupportedMifareHardwareDetected
        if (protocol != PrinterEcosystem.AMS_COMPATIBLE && !classicFailure) {
            if (event is NfcTagEvent.MifareTagDiscovered) runCatching { event.io.close() }
            return
        }
        val haptics = settings.hapticsEnabled
        val sound = settings.soundEnabled

        when (event) {
            is NfcTagEvent.UnsupportedMifareHardwareDetected -> {
                runCatching { container.settingsDataStore.setUnsupportedMifareHardware(true) }
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        decodedTag = null,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.write_notice_unsupported_hw_title),
                            body = UiText.Res(R.string.write_notice_unsupported_hw_body, event.atqaHex, event.sakHex),
                            isError = true,
                        ),
                    )
                }
                return
            }
            is NfcTagEvent.UnsupportedTagDetected -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.write_notice_unsupported_tag_title),
                            body = UiText.Res(
                                R.string.write_notice_unsupported_tag_body,
                                "${event.techList.joinToString(", ")} (UID ${event.uidHex})",
                            ),
                            isError = true,
                        ),
                    )
                }
                return
            }
            is NfcTagEvent.MifareTagDiscovered -> Unit
        }

        container.feedbackController.onTagContact(haptics)
        val cur = _uiState.value

        // Armed-UID Wipe/Restore Guard: never wipe/restore a different card than the one the user confirmed!
        if (cur.pendingAction != PendingInspectorAction.INSPECT_ONLY) {
            val expectedUid = cur.armedUidHex
            val tappedUid = event.uidHex.uppercase()
            if (!expectedUid.isNullOrBlank() && !tappedUid.equals(expectedUid, ignoreCase = true)) {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.inspector_banner_uid_mismatch_title),
                            body = UiText.Res(R.string.inspector_banner_uid_mismatch_body, expectedUid, tappedUid),
                            isError = true,
                        ),
                    )
                }
                return
            }
        }

        _uiState.update { it.copy(isBusy = true) }

        try {
            when (cur.pendingAction) {
                PendingInspectorAction.WIPE_TO_BLANK -> {
                    val outcome = container.cuidWipeEngine.wipeToBlank(event.io)
                    handleWipeOutcome(outcome, haptics, sound)
                }
                PendingInspectorAction.RESTORE_UNLOCKED_878787 -> {
                    val outcome = container.cuidWipeEngine.restoreUnlockedRecoveryTag(event.io)
                    handleWipeOutcome(outcome, haptics, sound)
                }
                PendingInspectorAction.INSPECT_ONLY -> {
                    val outcome = TagProbe.inspectTag(
                        io = event.io,
                        runBlock0SelfTest = cur.runBlock0SelfTestOnScan,
                    )
                    val matchedVariant = resolveVariant(outcome.probe)
                    val ledgerMatch = container.uidAllocator.lookupUidInLedger(outcome.probe.uidHex)
                    val raw48 = outcome.rawData48 ?: outcome.probe.rawData48
                    lastScannedRawData48 = raw48
                    val uidKnown = if (raw48 != null) {
                        container.uidAllocator.isUidKnown(outcome.probe.uidHex)
                    } else {
                        false
                    }
                    val variantWritable = if (matchedVariant != null) {
                        container.uidAllocator.computeCapacity(matchedVariant).isWritable
                    } else {
                        false
                    }
                    container.feedbackController.onTag1Success(haptics, sound)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            probe = outcome.probe,
                            selfTest = outcome.block0SelfTest,
                            matchedVariant = matchedVariant,
                            ledgerMatch = ledgerMatch,
                            reclaimableWipedUid = null,
                            canImportGenuineDump = raw48 != null && matchedVariant != null && !uidKnown,
                            isAlreadyInDumpPool = raw48 != null && uidKnown,
                            isImportingDump = false,
                            matchedVariantWritable = variantWritable,
                            banner = null,
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            container.feedbackController.onWarningOrError(haptics, sound)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    banner = InspectorBanner(
                        title = UiText.Res(R.string.inspector_banner_io_err_title),
                        body = UiText.Res(R.string.inspector_banner_io_err_body),
                        isError = true,
                    ),
                )
            }
        } catch (e: Exception) {
            container.feedbackController.onWarningOrError(haptics, sound)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    banner = InspectorBanner(
                        title = UiText.Res(R.string.inspector_banner_err_title),
                        body = UiText.Res(R.string.inspector_banner_err_body, e.javaClass.simpleName),
                        isError = true,
                    ),
                )
            }
        }
    }

    private suspend fun handleWipeOutcome(
        outcome: WipeOutcome,
        haptics: Boolean,
        sound: Boolean,
    ) {
        when (outcome) {
            is WipeOutcome.Success -> {
                lastScannedRawData48 = null
                container.feedbackController.onSpoolComplete(haptics, sound)
                val inLedger = container.uidAllocator.lookupUidInLedger(outcome.oldUidHex)
                val isActiveInLedger = inLedger != null && inLedger.second.state in listOf("RESERVED", "WRITTEN")
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        pendingAction = PendingInspectorAction.INSPECT_ONLY,
                        armedUidHex = null,
                        probe = null,
                        selfTest = CuidBlock0SelfTestResult.NOT_APPLICABLE,
                        matchedVariant = null,
                        ledgerMatch = inLedger,
                        reclaimableWipedUid = if (isActiveInLedger) outcome.oldUidHex else null,
                        canImportGenuineDump = false,
                        isAlreadyInDumpPool = false,
                        matchedVariantWritable = false,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.inspector_banner_wipe_ok_title),
                            body = UiText.Res(
                                R.string.inspector_banner_wipe_ok_body,
                                outcome.oldUidHex,
                                outcome.previousMode.hexCode,
                                outcome.newUidHex,
                            ),
                            isSafe = true,
                        ),
                    )
                }
            }
            is WipeOutcome.ReadOnlyBlock0AbortedSafely -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                val bodyRes = if (outcome.rollbackSucceeded) {
                    R.string.inspector_banner_readonly_body
                } else {
                    R.string.write_notice_readonly_rollback_incomplete_body
                }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        pendingAction = PendingInspectorAction.INSPECT_ONLY,
                        armedUidHex = null,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.inspector_banner_readonly_title),
                            body = UiText.Res(bodyRes, outcome.restoredAcl.hexCode),
                            isError = !outcome.rollbackSucceeded,
                        ),
                    )
                }
            }
            is WipeOutcome.RestoredUnlockedTag -> {
                container.feedbackController.onSpoolComplete(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        pendingAction = PendingInspectorAction.INSPECT_ONLY,
                        armedUidHex = null,
                        banner = InspectorBanner(
                            title = UiText.Res(R.string.inspector_banner_restored_title, outcome.restoredAcl.hexCode),
                            body = UiText.Res(R.string.inspector_banner_restored_body, outcome.uidHex),
                            isSafe = true,
                        ),
                    )
                }
            }
            is WipeOutcome.Error -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        pendingAction = PendingInspectorAction.INSPECT_ONLY,
                        armedUidHex = null,
                        banner = InspectorBanner(
                            title = NfcStrings.errorTitle(outcome.code),
                            body = NfcStrings.errorBody(
                                code = outcome.code,
                                detail = outcome.detail,
                                sector = outcome.sector,
                                blockInSector = outcome.blockInSector,
                                expectedMode = outcome.expectedMode,
                            ),
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    private suspend fun resolveVariant(probe: TagProbeResult): FilamentVariant? {
        container.catalogRepository.findByUid(probe.uidHex)?.first?.let { return it }
        val info = probe.decodedInfo ?: return null
        return container.catalogRepository.findByTagMetadata(
            materialId = info.materialId,
            variantId = info.variantId,
            primaryRgbaHex = info.primaryColorHex,
        )
    }

    /** Bug #15 Fix: Include `PARTIAL_TEAR` so torn CUID cards can be wiped cleanly. */
    fun isWipable(classification: TagClassification?): Boolean =
        classification == TagClassification.BAMBU_REUSABLE_8F0787 ||
            classification == TagClassification.BAMBU_ORIGINAL_878787 ||
            classification == TagClassification.PARTIAL_TEAR

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = InspectorViewModel(container) as T
    }
}
