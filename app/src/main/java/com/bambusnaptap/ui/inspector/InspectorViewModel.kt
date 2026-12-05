package com.bambusnaptap.ui.inspector

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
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
    val title: String,
    val body: String,
    val isError: Boolean = false,
    val isSafe: Boolean = false,
)

data class InspectorUiState(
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
                settings = s
            }
        }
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
                    title = "已就绪：擦除 CUID ($uid) 还原为空白卡",
                    body = "请将标签重新贴近手机。将先在扇区 0 执行无损 Block 0 探测，若为原厂/FUID 将自动回滚且零损保留。",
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
                    title = "已就绪：恢复扇区 0 权限位至 87 87 87",
                    body = "请将 UID $uid 重新贴近手机完成一键恢复。",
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
                        title = if (ok) "已回收台账 UID ($uid)" else "台账中无此在用记录",
                        body = if (ok) "该 UID 已归还可用池，可供新料卷安全分配。" else "无需重复回收。",
                        isSafe = ok,
                    ),
                )
            }
        }
    }

    /**
     * 1-tap Local Genuine Dump Import (Contracts #69 & #71):
     * Persists the scanned 768-byte lossless Data48 payload into Room (`user_imported_dumps`)
     * so official variants missing from the bundled community pool immediately become writable!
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
                        val variantLabel = "${variant.material} · ${variant.nameZh.ifBlank { variant.nameEn }}"
                        _uiState.update {
                            it.copy(
                                isImportingDump = false,
                                canImportGenuineDump = false,
                                isAlreadyInDumpPool = true,
                                matchedVariantWritable = true,
                                banner = InspectorBanner(
                                    title = "已导入本机固件库 (UID: ${res.uidHex})",
                                    body = "「$variantLabel」已解锁本地写卡，现在可直接点击下方按钮复刻到空白标签。",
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
                                    title = "该原厂固件已在库中 (${res.uidHex})",
                                    body = if (res.source == "BUNDLED") {
                                        "应用内置离线库已收录此 UID，无需重复导入。"
                                    } else {
                                        "您此前已导入过该原厂 UID，无需重复导入。"
                                    },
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
                                    title = "无法导入此固件",
                                    body = res.reason,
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
                            title = "导入失败",
                            body = e.message ?: "保存本机固件时发生未知错误。",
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
        val haptics = settings.hapticsEnabled
        val sound = settings.soundEnabled

        when (event) {
            is NfcTagEvent.UnsupportedMifareHardwareDetected -> {
                runCatching { container.settingsDataStore.setUnsupportedMifareHardware(true) }
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        banner = InspectorBanner(
                            title = "当前手机不支持 MIFARE Classic 1K",
                            body = "检测到标准 1K 标签 (ATQA ${event.atqaHex} / SAK ${event.sakHex})，但手机 NFC 芯片未授权 Crypto-1。",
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
                            title = "非 MIFARE Classic 1K 标签",
                            body = "检测到: ${event.techList.joinToString(", ")} (UID ${event.uidHex})。",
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
                            title = "UID 不一致 · 已中止操作",
                            body = "待操作卡片为 $expectedUid，当前贴卡为 $tappedUid。为防误擦其他卡片已拦截；请贴回原卡片或取消操作。",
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
        } catch (e: IOException) {
            container.feedbackController.onWarningOrError(haptics, sound)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    banner = InspectorBanner(
                        title = "读卡通信中断",
                        body = "标签移开过早或接触不稳（${e.message ?: "请保持贴合 0.5–1 秒"}），请重新贴近手机 NFC 感应区。",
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
                        title = "读卡异常",
                        body = e.message ?: "与标签通信时发生未知错误，请重试。",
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
                            title = "CUID 已擦除并还原为空白卡！",
                            body = "旧 UID ${outcome.oldUidHex} (${outcome.previousMode.hexCode}) → 新空白 UID ${outcome.newUidHex} (FF 07 80)。可直接重新写入其他耗材。",
                            isSafe = true,
                        ),
                    )
                }
            }
            is WipeOutcome.ReadOnlyBlock0AbortedSafely -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        pendingAction = PendingInspectorAction.INSPECT_ONLY,
                        armedUidHex = null,
                        banner = InspectorBanner(
                            title = "检测到只读 Block 0 · 已无损自动回滚",
                            body = "该标签为拓竹原厂标签或已锁 FUID，已自动恢复原权限位 ${outcome.restoredAcl.hexCode}，未修改任何数据。",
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
                            title = "已恢复扇区 0 权限位 (${outcome.restoredAcl.hexCode})",
                            body = "标签 ${outcome.uidHex} 已恢复原厂保护状态，可重新贴卡查验。",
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
                            title = "操作失败 (${outcome.code.name})",
                            body = outcome.message,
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
