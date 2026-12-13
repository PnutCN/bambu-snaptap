package com.bambusnaptap.ui.write

import android.nfc.Tag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.SettingsDataStore
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.domain.AllocationPlan
import com.bambusnaptap.domain.PlannedTag
import com.bambusnaptap.domain.VariantCapacity
import com.bambusnaptap.effectiveNfcAccessMode
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.NfcTagEvent
import com.bambusnaptap.nfc.TagProbeResult
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WipeOutcome
import com.bambusnaptap.nfc.WriteOutcome
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.nfc.WriteProgress
import com.bambusnaptap.nfc.WriteSession
import com.bambusnaptap.nfc.toHexUpper
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.opentag3d.defaultWeightG
import com.bambusnaptap.toNfcTagType
import com.bambusnaptap.toWritePayload
import com.bambusnaptap.ui.i18n.NfcStrings
import com.bambusnaptap.ui.i18n.UiText
import com.bambusnaptap.ui.i18n.toBilingualUiText
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class WrittenTagRecord(
    val side: Int,
    val uidHex: String,
    val accessMode: AccessBitMode,
    val tagType: TagTargetType,
    val selfTest: CuidBlock0SelfTestResult,
    val recoveredFromTear: Boolean,
) {
    val selfTestStatus: CuidBlock0SelfTestResult get() = selfTest
    val isLeakyCuid: Boolean get() = selfTest == CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
    val isWipableLeakyCuid: Boolean
        get() = isLeakyCuid && accessMode != AccessBitMode.CUID_FULL_LOCK_07878F
}

enum class TapNoticeTone { INFO, WARN, DANGER, SAFE }

data class TapNotice(
    val title: UiText,
    val body: UiText,
    val tone: TapNoticeTone,
)

data class OverwritePromptInfo(
    val probe: TagProbeResult,
    val matchedVariantName: UiText?,
)

enum class TapWriteStage {
    CLOSED,
    PLANNING,
    SCARCE_SINGLE_DUMP,
    EXHAUSTED,
    READY_TO_TAP,
    WRITING,
    PENDING_RE_TAP_FINISH,
    TEAR_RECOVERY,
    OVERWRITE_PROMPT,
    LEAKY_CUID_STOPPED,
    LEAKY_CUID_WIPE_READY,
    LEAKY_CUID_WIPED,
    SPOOL_COMPLETE,
}

data class TapWriteUiState(
    val stage: TapWriteStage = TapWriteStage.CLOSED,
    val variant: FilamentVariant? = null,
    val settings: AppSettings = AppSettings(),
    val protocolWrite: ProtocolWrite? = null,
    val choosingEcosystem: Boolean = false,
    val requestedTagCount: Int = 2,
    val isSecondTagTopUpMode: Boolean = false,
    val spoolId: String? = null,
    val plannedTags: List<PlannedTag> = emptyList(),
    val currentTagIndex: Int = 0,
    val isNaturalFactoryPair: Boolean = false,
    val weightTierG: Int = 1000,
    val isSampleWeightFallback: Boolean = false,
    val writtenTags: List<WrittenTagRecord> = emptyList(),
    val capacity: VariantCapacity? = null,
    val scarcePlan: AllocationPlan.ScarceSingleDump? = null,
    val exhaustedPlan: AllocationPlan.Exhausted? = null,
    val fullLockConfirmedForSpool: Boolean = false,
    val progress: WriteProgress? = null,
    val notice: TapNotice? = null,
    val overwritePrompt: OverwritePromptInfo? = null,
    val armedOverwriteUid: String? = null,
    val armedOverwriteSecondsLeft: Int = 0,
    val tearBannerMessage: UiText? = null,
    val hasAnyLeakyCuid: Boolean = false,
    val lastLeakyTagUidHex: String? = null,
    val lastLeakyTagAccessMode: AccessBitMode? = null,
    val leakyWipeTargetUidHex: String? = null,
    val leakyWipeCompletedNewUidHex: String? = null,
    val leakyWipeUidReclaimed: Boolean = false,
) {
    val isOpen: Boolean get() = stage != TapWriteStage.CLOSED
    val isWriteLocked: Boolean get() = stage == TapWriteStage.WRITING
    val needsAbandonConfirmationToDismiss: Boolean
        get() = stage == TapWriteStage.PENDING_RE_TAP_FINISH || stage == TapWriteStage.TEAR_RECOVERY
    val currentPlannedTag: PlannedTag? get() = plannedTags.getOrNull(currentTagIndex)
    val effectiveTagType: TagTargetType get() = settings.tagType.toNfcTagType()
    val effectiveAccessMode: AccessBitMode get() = settings.effectiveNfcAccessMode()
    val canWipeLastLeakyTag: Boolean
        get() = !lastLeakyTagUidHex.isNullOrBlank() &&
            lastLeakyTagAccessMode != null &&
            lastLeakyTagAccessMode != AccessBitMode.CUID_FULL_LOCK_07878F
    val needsFullLockGuard: Boolean
        get() = effectiveTagType == TagTargetType.CUID &&
            effectiveAccessMode == AccessBitMode.CUID_FULL_LOCK_07878F &&
            settings.confirmFullLockCuid &&
            !fullLockConfirmedForSpool
    val canSwitchConfigBeforeFirstWrite: Boolean
        get() = writtenTags.isEmpty() && protocolWrite?.uids.isNullOrEmpty() && !isSecondTagTopUpMode &&
            stage in setOf(
                TapWriteStage.READY_TO_TAP,
                TapWriteStage.SCARCE_SINGLE_DUMP,
                TapWriteStage.EXHAUSTED,
            )
}

class TapWriteViewModel internal constructor(
    private val settingsStore: SettingsDataStore,
    private val ioDispatcher: CoroutineDispatcher,
    private val app: () -> AppContainer,
) : ViewModel() {
    constructor(container: AppContainer) : this(container.settingsDataStore, Dispatchers.IO, { container })

    private val container get() = app()
    private val protocolSessionGeneration = AtomicLong()

    private val _uiState = MutableStateFlow(TapWriteUiState())
    val uiState: StateFlow<TapWriteUiState> = _uiState.asStateFlow()

    // Bug #4 Fix: Serialize all sheet allocation, config switch, dismiss, and write commits.
    private val stateMutex = Mutex()
    private var activeReservedSpoolId: String? = null
    private var activeSpoolCompleted: Boolean = false

    @Volatile
    private var activeRecoverySession: WriteSession? = null

    @Volatile
    private var armedOverwriteUid: String? = null

    @Volatile
    private var armedOverwriteExpiresAtMs: Long = 0L

    private var overwriteCountdownJob: Job? = null

    @Volatile
    private var justWrittenTag1Uid: String? = null

    @Volatile
    private var tag1WrittenAtMs: Long = 0L

    init {
        viewModelScope.launch {
            settingsStore.settingsFlow.collectLatest { settings ->
                // An open session stays on its original protocol, including ledger reprints.
                _uiState.update { if (it.isOpen) it else it.copy(settings = settings) }
            }
        }
    }

    private suspend fun amsSettings(): AppSettings =
        settingsStore.getSettings().copy(selectedEcosystem = PrinterEcosystem.AMS_COMPATIBLE)

    fun showEcosystemPicker(show: Boolean) {
        if (!stateMutex.tryLock()) return
        try {
            _uiState.update {
                if (it.canSwitchConfigBeforeFirstWrite) it.copy(
                    choosingEcosystem = show,
                    protocolWrite = it.protocolWrite?.clearOverwrite(),
                ) else it
            }
        } finally {
            stateMutex.unlock()
        }
    }

    fun selectEcosystem(ecosystem: PrinterEcosystem) {
        val state = _uiState.value
        if (!state.choosingEcosystem || !state.canSwitchConfigBeforeFirstWrite) return
        if (state.settings.selectedEcosystem == ecosystem) return showEcosystemPicker(false)
        openForVariant(state.variant ?: return, ecosystem, saveSelection = true)
    }

    fun editProtocolWrite(session: ProtocolWrite) {
        _uiState.update {
            if (it.canSwitchConfigBeforeFirstWrite && it.protocolWrite?.spoolId == session.spoolId) {
                it.copy(protocolWrite = session.clearOverwrite().copy(error = null))
            } else it
        }
    }

    fun decideProtocolOverwrite(expected: ProtocolWrite, confirm: Boolean) {
        val state = _uiState.value
        if (state.stage != TapWriteStage.READY_TO_TAP || state.protocolWrite != expected ||
            expected.overwrite == null || state.choosingEcosystem
        ) return
        val updated = if (confirm) expected.copy(armedAtNanos = System.nanoTime()) else expected.clearOverwrite()
        if (!_uiState.compareAndSet(state, state.copy(protocolWrite = updated)) || !confirm) return
        viewModelScope.launch {
            delay(OVERWRITE_ARM_WINDOW_MS)
            _uiState.update {
                if (it.protocolWrite != updated) it else it.copy(
                    protocolWrite = updated.clearOverwrite().copy(error = UiText.Res(R.string.write_notice_overwrite_expired_title)),
                )
            }
        }
    }

    suspend fun onProtocolTag(ecosystem: PrinterEcosystem, tag: Tag, spoolId: String?) {
        onProtocolTag(ecosystem, tag.id.toHexUpper(), spoolId) { state, allowOverwrite, beforeFirstWrite ->
            writeProtocolTag(container, tag, state, allowOverwrite, beforeFirstWrite)
        }
    }

    internal suspend fun onProtocolTag(
        ecosystem: PrinterEcosystem,
        uidHex: String,
        spoolId: String?,
        write: suspend (TapWriteUiState, Boolean, () -> Unit) -> ProtocolWrite,
    ) {
        stateMutex.withLock {
            val state = _uiState.value
            val session = state.protocolWrite ?: return
            val generation = session.generation
            if (generation != protocolSessionGeneration.get() || session.spoolId != spoolId ||
                state.stage != TapWriteStage.READY_TO_TAP || state.choosingEcosystem ||
                state.settings.selectedEcosystem != ecosystem || ecosystem.isReadOnlyOnStockFirmware ||
                !session.validWeight || uidHex.isBlank()
            ) return
            val prompt = session.overwrite
            val armedAt = session.armedAtNanos
            val consumed = session.clearOverwrite()
            if (prompt != null) {
                val wrongTag = !prompt.uidHex.equals(uidHex, ignoreCase = true)
                val expired = armedAt != null && System.nanoTime() - armedAt >= OVERWRITE_ARM_WINDOW_MS * 1_000_000L
                if (wrongTag || expired) {
                    val message = if (wrongTag) R.string.protocol_overwrite_mismatch else R.string.write_notice_overwrite_expired_title
                    _uiState.compareAndSet(state, state.copy(protocolWrite = consumed.copy(error = UiText.Res(message))))
                    return
                }
                if (armedAt == null) return // A hardware bounce cannot accept the dialog.
            }
            val writing = state.copy(stage = TapWriteStage.WRITING, protocolWrite = consumed)
            if (!_uiState.compareAndSet(state, writing)) return
            val updated = try {
                write(writing, prompt != null) {
                    check(generation == protocolSessionGeneration.get() && _uiState.value == writing)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                consumed.copy(error = UiText.Res(R.string.protocol_write_failed))
            }
            if (generation != protocolSessionGeneration.get()) return
            _uiState.compareAndSet(writing, writing.copy(
                stage = if (updated.uids.size == updated.count) TapWriteStage.SPOOL_COMPLETE else TapWriteStage.READY_TO_TAP,
                protocolWrite = updated,
            ))
        }
    }

    fun openForVariant(
        variant: FilamentVariant,
        ecosystem: PrinterEcosystem? = null,
        saveSelection: Boolean = false,
    ) {
        val generation = protocolSessionGeneration.incrementAndGet()
        // Bug #4 Fix: Synchronously enter PLANNING on Main before IO work starts
        _uiState.update { cur ->
            TapWriteUiState(
                stage = TapWriteStage.PLANNING,
                variant = variant,
                settings = cur.settings.copy(selectedEcosystem = ecosystem ?: cur.settings.selectedEcosystem),
                requestedTagCount = cur.settings.defaultTagCount,
            )
        }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (generation != protocolSessionGeneration.get()) return@withLock
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                if (saveSelection && ecosystem != null) settingsStore.setSelectedEcosystem(ecosystem)
                val saved = settingsStore.getSettings()
                if (generation != protocolSessionGeneration.get()) return@withLock
                val settings = saved.copy(selectedEcosystem = ecosystem ?: saved.selectedEcosystem)
                if (settings.selectedEcosystem != PrinterEcosystem.AMS_COMPATIBLE) {
                    _uiState.update { current ->
                        if (generation != protocolSessionGeneration.get()) current else TapWriteUiState(
                            stage = TapWriteStage.READY_TO_TAP,
                            variant = variant,
                            settings = settings,
                            protocolWrite = ProtocolWrite(
                                generation = generation,
                                weight = variant.defaultWeightG.toString(),
                                count = if (settings.selectedEcosystem.supportsDualTag) settings.defaultTagCount else 1,
                            ),
                        )
                    }
                    return@withLock
                }
                val capacity = container.uidAllocator.computeCapacity(variant)
                val autoDowngradedToSingle = settings.defaultTagCount == 2 &&
                    capacity.maxNewDualTagSpools == 0 &&
                    capacity.maxNewSingleTagSpools >= 1 &&
                    !settings.allowSameSpoolMirror
                val initialCount = if (autoDowngradedToSingle) 1 else settings.defaultTagCount

                _uiState.update {
                    TapWriteUiState(
                        stage = TapWriteStage.PLANNING,
                        variant = variant,
                        settings = settings,
                        requestedTagCount = initialCount,
                        capacity = capacity,
                    )
                }
                allocateAndEnterStage(
                    variant = variant,
                    tagCount = initialCount,
                    settings = settings,
                    forceMirror = false,
                    forceReuse = false,
                    initialNotice = if (autoDowngradedToSingle) {
                        TapNotice(
                            title = UiText.Res(R.string.write_notice_auto_single_title),
                            body = UiText.Res(R.string.write_notice_auto_single_body),
                            tone = TapNoticeTone.INFO,
                        )
                    } else {
                        null
                    },
                )
            }
        }
    }

    /**
     * Opens the Tap Sheet specifically to write Side 2/2 for an existing active 1-tag spool.
     */
    fun openForSecondTagTopUp(spoolId: String, variant: FilamentVariant) {
        val generation = protocolSessionGeneration.incrementAndGet()
        _uiState.update { cur ->
            TapWriteUiState(
                stage = TapWriteStage.PLANNING,
                variant = variant,
                settings = cur.settings.copy(selectedEcosystem = PrinterEcosystem.AMS_COMPATIBLE),
                requestedTagCount = 1,
                isSecondTagTopUpMode = true,
            )
        }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (generation != protocolSessionGeneration.get()) return@withLock
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val settings = amsSettings()
                val capacity = container.uidAllocator.computeCapacity(variant)
                val planned = container.uidAllocator.planAndReserveSecondTagForSpool(spoolId)
                if (planned == null) {
                    _uiState.update {
                        TapWriteUiState(
                            stage = TapWriteStage.EXHAUSTED,
                            variant = variant,
                            settings = settings,
                            requestedTagCount = 1,
                            isSecondTagTopUpMode = true,
                            capacity = capacity,
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_topup_exhausted_title),
                                body = UiText.Res(R.string.write_notice_topup_exhausted_body),
                                tone = TapNoticeTone.WARN,
                            ),
                        )
                    }
                    return@withLock
                }

                activeReservedSpoolId = spoolId
                activeSpoolCompleted = false
                _uiState.update {
                    TapWriteUiState(
                        stage = TapWriteStage.READY_TO_TAP,
                        variant = variant,
                        settings = settings,
                        requestedTagCount = 1,
                        isSecondTagTopUpMode = true,
                        spoolId = spoolId,
                        plannedTags = listOf(planned),
                        currentTagIndex = 0,
                        capacity = capacity,
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_topup_ready_title),
                            body = UiText.Res(R.string.write_notice_topup_ready_body),
                            tone = TapNoticeTone.INFO,
                        ),
                    )
                }
            }
        }
    }

    fun selectTagCount(count: Int) {
        val snapshot = _uiState.value
        if (snapshot.variant == null || snapshot.protocolWrite != null ||
            !snapshot.canSwitchConfigBeforeFirstWrite || count == snapshot.requestedTagCount
        ) {
            return
        }
        _uiState.update { it.copy(requestedTagCount = count, stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val cur = _uiState.value
                val activeVariant = cur.variant ?: return@withLock
                if (!cur.writtenTags.isEmpty() || cur.isSecondTagTopUpMode) return@withLock
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val settings = amsSettings()
                allocateAndEnterStage(
                    variant = activeVariant,
                    tagCount = count,
                    settings = settings,
                    forceMirror = false,
                    forceReuse = false,
                )
            }
        }
    }

    fun selectTagTypeAndMode(tagType: TargetTagType, cuidMode: CuidAccessMode? = null) {
        val snapshot = _uiState.value
        if (snapshot.variant == null || snapshot.protocolWrite != null || !snapshot.canSwitchConfigBeforeFirstWrite) return
        _uiState.update {
            it.copy(
                fullLockConfirmedForSpool = false,
                stage = TapWriteStage.PLANNING,
                notice = null,
            )
        }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val cur = _uiState.value
                val variant = cur.variant ?: return@withLock
                if (!cur.writtenTags.isEmpty() || cur.isSecondTagTopUpMode) return@withLock
                settingsStore.setTagType(tagType)
                if (cuidMode != null) {
                    settingsStore.setCuidAccessMode(cuidMode)
                }
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val updatedSettings = amsSettings()
                _uiState.update {
                    it.copy(
                        settings = updatedSettings,
                        fullLockConfirmedForSpool = false,
                        stage = TapWriteStage.PLANNING,
                        notice = null,
                    )
                }
                allocateAndEnterStage(
                    variant = variant,
                    tagCount = cur.requestedTagCount,
                    settings = updatedSettings,
                    forceMirror = false,
                    forceReuse = false,
                )
            }
        }
    }

    fun confirmFullLockGuard() {
        _uiState.update { it.copy(fullLockConfirmedForSpool = true) }
    }

    fun proceedSingleTagFromScarce() {
        if (_uiState.value.variant == null) return
        _uiState.update { it.copy(requestedTagCount = 1, stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val variant = _uiState.value.variant ?: return@withLock
                val settings = amsSettings()
                allocateAndEnterStage(variant, tagCount = 1, settings = settings, forceMirror = false, forceReuse = false)
            }
        }
    }

    fun proceedSameSpoolMirrorFromScarce() {
        if (_uiState.value.variant == null) return
        _uiState.update { it.copy(requestedTagCount = 2, stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val variant = _uiState.value.variant ?: return@withLock
                val settings = amsSettings()
                allocateAndEnterStage(variant, tagCount = 2, settings = settings, forceMirror = true, forceReuse = false)
            }
        }
    }

    fun proceedForceReuseFromExhausted() {
        if (_uiState.value.variant == null) return
        _uiState.update { it.copy(stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val cur = _uiState.value
                val variant = cur.variant ?: return@withLock
                val settings = amsSettings()
                allocateAndEnterStage(
                    variant = variant,
                    tagCount = cur.requestedTagCount,
                    settings = settings,
                    forceMirror = false,
                    forceReuse = true,
                )
            }
        }
    }

    /**
     * Arms a 10-second one-handed overwrite token for the exact probed CUID UID,
     * backed by a live countdown coroutine that auto-expires UI state cleanly (Bug #14 fix).
     */
    fun armOverwriteForCurrentPrompt() {
        val prompt = _uiState.value.overwritePrompt ?: return
        val uid = prompt.probe.uidHex.uppercase()
        val expiresAt = System.currentTimeMillis() + OVERWRITE_ARM_WINDOW_MS
        armedOverwriteUid = uid
        armedOverwriteExpiresAtMs = expiresAt

        overwriteCountdownJob?.cancel()
        val totalSeconds = (OVERWRITE_ARM_WINDOW_MS / 1000L).toInt()
        _uiState.update {
            it.copy(
                stage = TapWriteStage.READY_TO_TAP,
                overwritePrompt = null,
                armedOverwriteUid = uid,
                armedOverwriteSecondsLeft = totalSeconds,
                notice = TapNotice(
                    title = UiText.Res(R.string.write_notice_overwrite_armed_title, uid, totalSeconds),
                    body = UiText.Res(R.string.write_notice_overwrite_armed_body),
                    tone = TapNoticeTone.WARN,
                ),
            )
        }

        overwriteCountdownJob = viewModelScope.launch {
            for (sec in (totalSeconds - 1) downTo 1) {
                delay(1000L)
                if (armedOverwriteUid != uid) return@launch
                _uiState.update { cur ->
                    if (cur.armedOverwriteUid != uid) cur
                    else cur.copy(
                        armedOverwriteSecondsLeft = sec,
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_overwrite_armed_title, uid, sec),
                            body = UiText.Res(R.string.write_notice_overwrite_armed_body),
                            tone = TapNoticeTone.WARN,
                        ),
                    )
                }
            }
            delay(1000L)
            if (armedOverwriteUid == uid) {
                armedOverwriteUid = null
                armedOverwriteExpiresAtMs = 0L
                _uiState.update { cur ->
                    if (cur.armedOverwriteUid != uid) cur
                    else cur.copy(
                        armedOverwriteUid = null,
                        armedOverwriteSecondsLeft = 0,
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_overwrite_expired_title),
                            body = UiText.Res(R.string.write_notice_overwrite_expired_body),
                            tone = TapNoticeTone.INFO,
                        ),
                    )
                }
            }
        }
    }

    fun cancelOverwritePrompt() {
        clearArmedOverwriteToken()
        _uiState.update {
            it.copy(
                stage = TapWriteStage.READY_TO_TAP,
                overwritePrompt = null,
                armedOverwriteUid = null,
                armedOverwriteSecondsLeft = 0,
                notice = TapNotice(
                    title = UiText.Res(R.string.write_notice_overwrite_canceled_title),
                    body = UiText.Res(R.string.write_notice_overwrite_canceled_body),
                    tone = TapNoticeTone.INFO,
                ),
            )
        }
    }

    fun abandonTearRecoveryForNewTag() {
        activeRecoverySession = null
        _uiState.update {
            it.copy(
                stage = TapWriteStage.READY_TO_TAP,
                tearBannerMessage = null,
                progress = null,
                notice = TapNotice(
                    title = UiText.Res(R.string.write_notice_switch_new_tag_title),
                    body = UiText.Res(R.string.write_notice_switch_new_tag_body),
                    tone = TapNoticeTone.INFO,
                ),
            )
        }
    }

    fun finishEarlyAfterTag1() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val state = _uiState.value
                val spoolId = state.spoolId ?: return@withLock
                val variant = state.variant ?: return@withLock
                container.uidAllocator.finishEarlyAfterFirstTag(spoolId)
                activeSpoolCompleted = true
                val updatedCap = container.uidAllocator.computeCapacity(variant)
                activeRecoverySession = null
                clearArmedOverwriteToken()
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.SPOOL_COMPLETE,
                        capacity = updatedCap,
                        armedOverwriteUid = null,
                        armedOverwriteSecondsLeft = 0,
                        notice = if (state.hasAnyLeakyCuid) {
                            null
                        } else {
                            TapNotice(
                                title = UiText.Res(R.string.write_notice_finished_early_title),
                                body = UiText.Res(R.string.write_notice_finished_early_body),
                                tone = TapNoticeTone.SAFE,
                            )
                        },
                    )
                }
            }
        }
    }

    /**
     * Primary safe interception action for a wipable leaky CUID (`8F 07 87` / `87 87 87`):
     * immediately releases any unwritten Tag 2 reservation and arms a one-tap erase for that exact UID.
     */
    fun startWipeLeakyTagAndStop() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val state = _uiState.value
                if (state.stage != TapWriteStage.LEAKY_CUID_STOPPED &&
                    state.stage != TapWriteStage.SPOOL_COMPLETE
                ) {
                    return@withLock
                }
                if (!state.canWipeLastLeakyTag) return@withLock
                val targetUid = state.lastLeakyTagUidHex ?: return@withLock
                val spoolId = state.spoolId
                if (spoolId != null && state.plannedTags.size == 2 && state.writtenTags.size == 1) {
                    container.uidAllocator.finishEarlyAfterFirstTag(spoolId)
                    activeSpoolCompleted = true
                }
                activeRecoverySession = null
                clearArmedOverwriteToken()
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.LEAKY_CUID_WIPE_READY,
                        leakyWipeTargetUidHex = targetUid,
                        armedOverwriteUid = null,
                        armedOverwriteSecondsLeft = 0,
                        progress = null,
                        notice = null,
                    )
                }
            }
        }
    }

    /**
     * Safe stop action when the user does not want to wipe Tag 1 (or Tag 1 used irreversible `07 87 8F`):
     * releases Tag 2 reservation and shows the unmistakable red danger completion card.
     */
    fun stopAfterLeakyTag1() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val state = _uiState.value
                val spoolId = state.spoolId ?: return@withLock
                val variant = state.variant ?: return@withLock
                if (state.plannedTags.size == 2 && state.writtenTags.size == 1) {
                    container.uidAllocator.finishEarlyAfterFirstTag(spoolId)
                }
                activeSpoolCompleted = true
                val updatedCap = container.uidAllocator.computeCapacity(variant)
                activeRecoverySession = null
                clearArmedOverwriteToken()
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.SPOOL_COMPLETE,
                        capacity = updatedCap,
                        leakyWipeTargetUidHex = null,
                        armedOverwriteUid = null,
                        armedOverwriteSecondsLeft = 0,
                        progress = null,
                        notice = null,
                    )
                }
            }
        }
    }

    /**
     * Exits the armed leaky-tag wipe prompt without erasing and shows the red danger completion card
     * so the user still receives the clear "DO NOT Insert in AMS" notice before closing.
     */
    fun skipLeakyWipeAndStop() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val state = _uiState.value
                val updatedCap = state.variant?.let { container.uidAllocator.computeCapacity(it) }
                activeSpoolCompleted = true
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.SPOOL_COMPLETE,
                        capacity = updatedCap ?: it.capacity,
                        leakyWipeTargetUidHex = null,
                        progress = null,
                        notice = null,
                    )
                }
            }
        }
    }

    /**
     * Explicit muted override from [TapWriteStage.LEAKY_CUID_STOPPED] allowing the user to write Tag 2
     * despite Tag 1 failing the Block-0 lock self-test. Preserves `hasAnyLeakyCuid = true` and a danger notice.
     */
    fun overrideLeakyCuidAndContinueToTag2() {
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                val state = _uiState.value
                if (state.stage != TapWriteStage.LEAKY_CUID_STOPPED) return@withLock
                if (state.currentTagIndex + 1 >= state.plannedTags.size) return@withLock
                val leakyUid = state.lastLeakyTagUidHex ?: state.writtenTags.lastOrNull()?.uidHex.orEmpty()
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.READY_TO_TAP,
                        currentTagIndex = state.currentTagIndex + 1,
                        progress = null,
                        tearBannerMessage = null,
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_leaky_override_title),
                            body = UiText.Res(R.string.write_notice_leaky_override_body, leakyUid),
                            tone = TapNoticeTone.DANGER,
                        ),
                    )
                }
            }
        }
    }

    fun writeAnotherSameColorSpool() {
        val variant = _uiState.value.variant ?: return
        openForVariant(variant, _uiState.value.settings.selectedEcosystem)
    }

    fun dismiss() {
        val state = _uiState.value
        // AMS maintains its own tear recovery. A protocol preflight can still be revoked.
        if (state.isWriteLocked && state.protocolWrite == null) return
        val generation = protocolSessionGeneration.incrementAndGet()
        viewModelScope.launch(ioDispatcher) {
            stateMutex.withLock {
                if (generation != protocolSessionGeneration.get()) return@withLock
                if (_uiState.value.isWriteLocked && _uiState.value.protocolWrite == null) return@withLock
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val settings = settingsStore.getSettings()
                _uiState.update {
                    if (generation == protocolSessionGeneration.get()) TapWriteUiState(settings = settings) else it
                }
            }
        }
    }

    /**
     * Called directly on `nfcController.nfcDispatcher` (single-thread I/O) when a tag touches the phone.
     */
    suspend fun onTagEvent(event: NfcTagEvent) {
        stateMutex.withLock {
            val state = _uiState.value
            val protocol = state.settings.selectedEcosystem
            val classicFailure = protocol.requiresMifareClassic && event is NfcTagEvent.UnsupportedMifareHardwareDetected
            if (!state.isOpen || state.choosingEcosystem ||
                (protocol != PrinterEcosystem.AMS_COMPATIBLE && !classicFailure)
            ) {
                if (event is NfcTagEvent.MifareTagDiscovered) runCatching { event.io.close() }
                return
            }

            val haptics = state.settings.hapticsEnabled
            val sound = state.settings.soundEnabled

            when (event) {
                is NfcTagEvent.UnsupportedMifareHardwareDetected -> {
                    runCatching { settingsStore.setUnsupportedMifareHardware(true) }
                    container.feedbackController.onWarningOrError(haptics, sound)
                    val message = UiText.Res(R.string.write_notice_unsupported_hw_body, event.atqaHex, event.sakHex)
                    _uiState.update {
                        it.copy(
                            protocolWrite = it.protocolWrite?.clearOverwrite()?.copy(error = message),
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_unsupported_hw_title),
                                body = message,
                                tone = TapNoticeTone.DANGER,
                            ),
                        )
                    }
                    return
                }
                is NfcTagEvent.UnsupportedTagDetected -> {
                    container.feedbackController.onWarningOrError(haptics, sound)
                    _uiState.update {
                        it.copy(
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_unsupported_tag_title),
                                body = UiText.Res(
                                    R.string.write_notice_unsupported_tag_body,
                                    event.techList.joinToString(", "),
                                ),
                                tone = TapNoticeTone.WARN,
                            ),
                        )
                    }
                    return
                }
                is NfcTagEvent.MifareTagDiscovered -> Unit
            }

            // One-tap safe wipe of a freshly detected leaky CUID back to blank + Ledger UID reclaim
            if (state.stage == TapWriteStage.LEAKY_CUID_WIPE_READY) {
                handleLeakyWipeTap(
                    event = event,
                    state = state,
                    haptics = haptics,
                    sound = sound,
                )
                return
            }

            // Only process write taps in active waiting/recovery stages (LEAKY_CUID_STOPPED blocks Tag 2!)
            if (state.stage !in setOf(
                    TapWriteStage.READY_TO_TAP,
                    TapWriteStage.PENDING_RE_TAP_FINISH,
                    TapWriteStage.TEAR_RECOVERY,
                )
            ) {
                return
            }

            if (state.needsFullLockGuard) {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_fulllock_required_title),
                            body = UiText.Res(R.string.write_notice_fulllock_required_body),
                            tone = TapNoticeTone.WARN,
                        ),
                    )
                }
                return
            }

            val plannedTag = state.currentPlannedTag ?: return
            val spoolId = state.spoolId ?: return
            val variant = state.variant ?: return
            val nowMs = System.currentTimeMillis()
            val scannedUid = event.uidHex.uppercase()

            // Check 10-second armed overwrite token
            val allowOverwrite = armedOverwriteUid != null &&
                nowMs <= armedOverwriteExpiresAtMs &&
                scannedUid == armedOverwriteUid
            if (armedOverwriteUid != null && nowMs > armedOverwriteExpiresAtMs) {
                clearArmedOverwriteToken()
            }

            // Bug #14 Fix: Accurate Accidental Double-Tap Debounce (1/2 -> 2/2)
            val prevUid1 = justWrittenTag1Uid
            if (state.currentTagIndex == 1 && prevUid1 != null && activeRecoverySession == null) {
                val isSamePhysicalTag1 = scannedUid == prevUid1 && !allowOverwrite
                if (isSamePhysicalTag1) {
                    _uiState.update {
                        it.copy(
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_same_tag1_title, prevUid1),
                                body = UiText.Res(R.string.write_notice_same_tag1_body),
                                tone = TapNoticeTone.INFO,
                            ),
                        )
                    }
                    return
                }
                val elapsed = nowMs - tag1WrittenAtMs
                if (elapsed < GENERIC_INTER_TAG_COOLDOWN_MS) {
                    _uiState.update {
                        it.copy(
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_too_fast_title),
                                body = UiText.Res(R.string.write_notice_too_fast_body),
                                tone = TapNoticeTone.INFO,
                            ),
                        )
                    }
                    return
                }
            }

            container.feedbackController.onTagContact(haptics)

            // Build or resume WriteSession (supports both bundled & user-imported dumps!)
            val session = activeRecoverySession?.copy(allowOverwriteUsedCuid = allowOverwrite)
                ?: run {
                    val dump = try {
                        container.dumpStore.readDumpByAllocation(
                            dumpIndex = plannedTag.dump.dumpIndex,
                            uidHex = plannedTag.dump.uidHex,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (err: Exception) {
                        container.feedbackController.onWarningOrError(haptics, sound)
                        _uiState.update {
                            it.copy(
                                notice = TapNotice(
                                    title = UiText.Res(R.string.write_notice_dump_read_error_title),
                                    body = UiText.Res(
                                        R.string.write_notice_dump_read_error_body,
                                        err.javaClass.simpleName,
                                    ),
                                    tone = TapNoticeTone.DANGER,
                                ),
                            )
                        }
                        return
                    }
                    WriteSession(
                        payload = dump.toWritePayload(),
                        tagType = state.effectiveTagType,
                        accessMode = state.effectiveAccessMode,
                        allowOverwriteUsedCuid = allowOverwrite,
                    )
                }

            // Consume one-shot overwrite token once RF write begins
            if (allowOverwrite) {
                clearArmedOverwriteToken()
            }

            _uiState.update {
                it.copy(
                    stage = TapWriteStage.WRITING,
                    armedOverwriteUid = null,
                    armedOverwriteSecondsLeft = 0,
                    notice = null,
                    progress = WriteProgress(WritePhase.PRECHECK, 0, 16, ""),
                )
            }

            try {
                val outcome = container.mifareWriteEngine.executeWrite(
                    io = event.io,
                    session = session,
                    onProgress = { progress ->
                        _uiState.update { it.copy(progress = progress) }
                    },
                )

                handleWriteOutcome(
                    outcome = outcome,
                    spoolId = spoolId,
                    variant = variant,
                    plannedTag = plannedTag,
                    haptics = haptics,
                    sound = sound,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        stage = if (activeRecoverySession != null) TapWriteStage.TEAR_RECOVERY else TapWriteStage.READY_TO_TAP,
                        progress = null,
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_io_error_title),
                            body = UiText.Res(R.string.write_notice_io_error_body, e.javaClass.simpleName),
                            tone = TapNoticeTone.DANGER,
                        ),
                    )
                }
            }
        }
    }

    private suspend fun handleWriteOutcome(
        outcome: WriteOutcome,
        spoolId: String,
        variant: FilamentVariant,
        plannedTag: PlannedTag,
        haptics: Boolean,
        sound: Boolean,
    ) {
        when (outcome) {
            is WriteOutcome.Success -> {
                container.uidAllocator.markTagWritten(spoolId, plannedTag.side)
                activeRecoverySession = null
                val record = WrittenTagRecord(
                    side = plannedTag.side,
                    uidHex = outcome.uidHex,
                    accessMode = outcome.accessMode,
                    tagType = outcome.tagType,
                    selfTest = outcome.selfTest,
                    recoveredFromTear = outcome.recoveredFromTear,
                )

                val cur = _uiState.value
                val newWritten = cur.writtenTags + record
                val isLeakyCuid = outcome.selfTest == CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
                val anyLeaky = cur.hasAnyLeakyCuid || isLeakyCuid
                val leakyUidHex = if (isLeakyCuid) outcome.uidHex.uppercase() else cur.lastLeakyTagUidHex
                val leakyAccessMode = if (isLeakyCuid) outcome.accessMode else cur.lastLeakyTagAccessMode
                val hasNextTag = cur.currentTagIndex + 1 < cur.plannedTags.size

                if (hasNextTag) {
                    justWrittenTag1Uid = outcome.uidHex.uppercase()
                    tag1WrittenAtMs = System.currentTimeMillis()
                    if (isLeakyCuid) {
                        // NEVER play success chime or auto-advance to Tag 2 when Tag 1 is a leaky CUID!
                        container.feedbackController.onWarningOrError(haptics, sound)
                        _uiState.update {
                            it.copy(
                                stage = TapWriteStage.LEAKY_CUID_STOPPED,
                                writtenTags = newWritten,
                                hasAnyLeakyCuid = true,
                                lastLeakyTagUidHex = leakyUidHex,
                                lastLeakyTagAccessMode = leakyAccessMode,
                                progress = null,
                                tearBannerMessage = null,
                                notice = null,
                            )
                        }
                    } else {
                        container.feedbackController.onTag1Success(haptics, sound)
                        val selfTestPrefix = formatSelfTestInline(outcome.selfTest)
                        val tag1Body = if (selfTestPrefix != null) {
                            UiText.Joined(
                                parts = listOf(selfTestPrefix, UiText.Res(R.string.write_notice_tag1_ok_body)),
                                separator = " ",
                            )
                        } else {
                            UiText.Res(R.string.write_notice_tag1_ok_body)
                        }
                        _uiState.update {
                            it.copy(
                                stage = TapWriteStage.READY_TO_TAP,
                                writtenTags = newWritten,
                                currentTagIndex = cur.currentTagIndex + 1,
                                hasAnyLeakyCuid = anyLeaky,
                                lastLeakyTagUidHex = leakyUidHex,
                                lastLeakyTagAccessMode = leakyAccessMode,
                                progress = null,
                                tearBannerMessage = null,
                                notice = TapNotice(
                                    title = UiText.Res(R.string.write_notice_tag1_ok_title, outcome.uidHex),
                                    body = tag1Body,
                                    tone = TapNoticeTone.SAFE,
                                ),
                            )
                        }
                    }
                } else {
                    activeSpoolCompleted = true
                    if (anyLeaky) {
                        // NEVER celebrate a spool containing a leaky CUID!
                        container.feedbackController.onWarningOrError(haptics, sound)
                    } else {
                        container.feedbackController.onSpoolComplete(haptics, sound)
                    }
                    val updatedCap = container.uidAllocator.computeCapacity(variant)
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.SPOOL_COMPLETE,
                            writtenTags = newWritten,
                            capacity = updatedCap,
                            hasAnyLeakyCuid = anyLeaky,
                            lastLeakyTagUidHex = leakyUidHex,
                            lastLeakyTagAccessMode = leakyAccessMode,
                            progress = null,
                            tearBannerMessage = null,
                            notice = null,
                        )
                    }
                }
            }

            is WriteOutcome.PendingReTapFinish -> {
                activeRecoverySession = outcome.updatedSession
                container.feedbackController.onOcrPillLatch(haptics)
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.PENDING_RE_TAP_FINISH,
                        progress = null,
                        tearBannerMessage = UiText.Res(R.string.write_retap_body_fmt, outcome.uidHex),
                        notice = null,
                    )
                }
            }

            is WriteOutcome.TearInterrupted -> {
                activeRecoverySession = outcome.updatedSession
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.TEAR_RECOVERY,
                        progress = null,
                        tearBannerMessage = NfcStrings.tearMessage(outcome),
                        notice = null,
                    )
                }
            }

            is WriteOutcome.RequiresOverwriteConfirmation -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                val matched = container.catalogRepository.findByUid(outcome.probe.uidHex)?.first
                val label: UiText? = matched?.toBilingualUiText()
                    ?: outcome.probe.decodedInfo?.let { UiText.Plain("${it.detailedType} (${it.variantId})") }
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.OVERWRITE_PROMPT,
                        progress = null,
                        overwritePrompt = OverwritePromptInfo(outcome.probe, label),
                    )
                }
            }

            is WriteOutcome.ReadOnlyBlock0AbortedSafely -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                val bodyRes = if (outcome.rollbackSucceeded) {
                    R.string.write_notice_readonly_rollback_body
                } else {
                    R.string.write_notice_readonly_rollback_incomplete_body
                }
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.READY_TO_TAP,
                        progress = null,
                        overwritePrompt = null,
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_readonly_rollback_title),
                            body = UiText.Res(bodyRes, outcome.restoredAcl.hexCode),
                            tone = if (outcome.rollbackSucceeded) TapNoticeTone.INFO else TapNoticeTone.WARN,
                        ),
                    )
                }
            }

            is WriteOutcome.Error -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                _uiState.update {
                    it.copy(
                        stage = if (activeRecoverySession != null) TapWriteStage.TEAR_RECOVERY else TapWriteStage.READY_TO_TAP,
                        progress = null,
                        notice = TapNotice(
                            title = NfcStrings.errorTitle(outcome.code),
                            body = NfcStrings.errorBody(
                                code = outcome.code,
                                detail = outcome.detail,
                                sector = outcome.sector,
                                blockInSector = outcome.blockInSector,
                                expectedMode = outcome.expectedMode,
                            ),
                            tone = TapNoticeTone.DANGER,
                        ),
                    )
                }
            }
        }
    }

    private suspend fun handleLeakyWipeTap(
        event: NfcTagEvent.MifareTagDiscovered,
        state: TapWriteUiState,
        haptics: Boolean,
        sound: Boolean,
    ) {
        val expectedUid = state.leakyWipeTargetUidHex
        val tappedUid = event.uidHex.uppercase()
        if (!expectedUid.isNullOrBlank() && !tappedUid.equals(expectedUid, ignoreCase = true)) {
            container.feedbackController.onWarningOrError(haptics, sound)
            _uiState.update {
                it.copy(
                    notice = TapNotice(
                        title = UiText.Res(R.string.write_leaky_wipe_uid_mismatch_title),
                        body = UiText.Res(R.string.write_leaky_wipe_uid_mismatch_body, expectedUid, tappedUid),
                        tone = TapNoticeTone.DANGER,
                    ),
                )
            }
            return
        }

        container.feedbackController.onTagContact(haptics)
        _uiState.update {
            it.copy(
                stage = TapWriteStage.WRITING,
                notice = null,
                progress = WriteProgress(WritePhase.WIPING_CUID, 0, 20, ""),
            )
        }

        try {
            val outcome = container.cuidWipeEngine.wipeToBlank(
                io = event.io,
                onProgress = { progress ->
                    _uiState.update { it.copy(progress = progress) }
                },
            )
            when (outcome) {
                is WipeOutcome.Success -> {
                    val reclaimed = container.uidAllocator.reclaimWipedCuidUid(outcome.oldUidHex)
                    activeSpoolCompleted = true
                    val updatedCap = state.variant?.let { container.uidAllocator.computeCapacity(it) }
                    container.feedbackController.onSpoolComplete(haptics, sound)
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.LEAKY_CUID_WIPED,
                            capacity = updatedCap ?: it.capacity,
                            leakyWipeCompletedNewUidHex = outcome.newUidHex,
                            leakyWipeUidReclaimed = reclaimed,
                            progress = null,
                            notice = null,
                        )
                    }
                }
                is WipeOutcome.ReadOnlyBlock0AbortedSafely -> {
                    container.feedbackController.onWarningOrError(haptics, sound)
                    val bodyRes = if (outcome.rollbackSucceeded) {
                        R.string.write_notice_readonly_rollback_body
                    } else {
                        R.string.write_notice_readonly_rollback_incomplete_body
                    }
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.LEAKY_CUID_WIPE_READY,
                            progress = null,
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_readonly_rollback_title),
                                body = UiText.Res(bodyRes, outcome.restoredAcl.hexCode),
                                tone = if (outcome.rollbackSucceeded) TapNoticeTone.INFO else TapNoticeTone.WARN,
                            ),
                        )
                    }
                }
                is WipeOutcome.RestoredUnlockedTag -> {
                    container.feedbackController.onWarningOrError(haptics, sound)
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.LEAKY_CUID_WIPE_READY,
                            progress = null,
                        )
                    }
                }
                is WipeOutcome.Error -> {
                    container.feedbackController.onWarningOrError(haptics, sound)
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.LEAKY_CUID_WIPE_READY,
                            progress = null,
                            notice = TapNotice(
                                title = NfcStrings.errorTitle(outcome.code),
                                body = NfcStrings.errorBody(
                                    code = outcome.code,
                                    detail = outcome.detail,
                                    sector = outcome.sector,
                                    blockInSector = outcome.blockInSector,
                                    expectedMode = outcome.expectedMode,
                                ),
                                tone = TapNoticeTone.DANGER,
                            ),
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            container.feedbackController.onWarningOrError(haptics, sound)
            _uiState.update {
                it.copy(
                    stage = TapWriteStage.LEAKY_CUID_WIPE_READY,
                    progress = null,
                    notice = TapNotice(
                        title = UiText.Res(R.string.write_notice_io_error_title),
                        body = UiText.Res(R.string.write_notice_io_error_body, e.javaClass.simpleName),
                        tone = TapNoticeTone.DANGER,
                    ),
                )
            }
        }
    }

    private suspend fun allocateAndEnterStage(
        variant: FilamentVariant,
        tagCount: Int,
        settings: AppSettings,
        forceMirror: Boolean,
        forceReuse: Boolean,
        initialNotice: TapNotice? = null,
    ) {
        val plan = container.uidAllocator.planAndReserveSpool(
            variant = variant,
            tagCount = tagCount,
            accessMode = settings.effectiveAccessModeHex,
            allowSameSpoolMirror = settings.allowSameSpoolMirror,
            forceMirrorOnSingleDump = forceMirror,
            forceReuseOldestActive = forceReuse,
        )
        val cap = container.uidAllocator.computeCapacity(variant)
        when (plan) {
            is AllocationPlan.Ready -> {
                activeReservedSpoolId = plan.spoolId
                activeSpoolCompleted = false
                val resolvedNotice = when {
                    forceReuse -> TapNotice(
                        title = UiText.Res(R.string.write_notice_force_reuse_title),
                        body = UiText.Res(R.string.write_notice_force_reuse_body),
                        tone = TapNoticeTone.WARN,
                    )
                    else -> initialNotice
                }
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.READY_TO_TAP,
                        spoolId = plan.spoolId,
                        plannedTags = plan.tags,
                        currentTagIndex = 0,
                        isNaturalFactoryPair = plan.isNaturalFactoryPair,
                        weightTierG = plan.weightTierG,
                        isSampleWeightFallback = plan.isSampleWeightFallback,
                        capacity = cap,
                        scarcePlan = null,
                        exhaustedPlan = null,
                        notice = resolvedNotice,
                    )
                }
            }
            is AllocationPlan.ScarceSingleDump -> {
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.SCARCE_SINGLE_DUMP,
                        spoolId = null,
                        plannedTags = emptyList(),
                        capacity = cap,
                        scarcePlan = plan,
                        exhaustedPlan = null,
                    )
                }
            }
            is AllocationPlan.Exhausted -> {
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.EXHAUSTED,
                        spoolId = null,
                        plannedTags = emptyList(),
                        capacity = cap,
                        scarcePlan = null,
                        exhaustedPlan = plan,
                    )
                }
            }
        }
    }

    private suspend fun cleanupPreviousUnwrittenSpool() {
        val prevSpoolId = activeReservedSpoolId ?: return
        val wasCompleted = activeSpoolCompleted
        activeReservedSpoolId = null
        activeSpoolCompleted = false
        if (!wasCompleted) {
            container.uidAllocator.cancelUnwrittenSpool(prevSpoolId)
        }
    }

    private fun clearArmedOverwriteToken() {
        overwriteCountdownJob?.cancel()
        overwriteCountdownJob = null
        armedOverwriteUid = null
        armedOverwriteExpiresAtMs = 0L
    }

    private fun resetTransientState() {
        activeRecoverySession = null
        clearArmedOverwriteToken()
        justWrittenTag1Uid = null
        tag1WrittenAtMs = 0L
    }

    override fun onCleared() {
        protocolSessionGeneration.incrementAndGet()
        clearArmedOverwriteToken()
        super.onCleared()
    }

    private fun formatSelfTestInline(result: CuidBlock0SelfTestResult): UiText? = when (result) {
        CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> UiText.Res(R.string.write_selftest_inline_passed)
        CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> UiText.Res(R.string.write_selftest_inline_leaky)
        CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> UiText.Res(R.string.write_selftest_inline_inconclusive)
        CuidBlock0SelfTestResult.NOT_APPLICABLE -> null
    }

    companion object {
        private const val GENERIC_INTER_TAG_COOLDOWN_MS = 450L
        private const val OVERWRITE_ARM_WINDOW_MS = 10_000L
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = TapWriteViewModel(container) as T
    }
}
