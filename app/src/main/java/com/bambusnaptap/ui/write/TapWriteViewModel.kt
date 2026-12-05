package com.bambusnaptap.ui.write

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.FilamentVariant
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
import com.bambusnaptap.nfc.WriteOutcome
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.nfc.WriteProgress
import com.bambusnaptap.nfc.WriteSession
import com.bambusnaptap.toNfcTagType
import com.bambusnaptap.toWritePayload
import com.bambusnaptap.ui.i18n.NfcStrings
import com.bambusnaptap.ui.i18n.UiText
import com.bambusnaptap.ui.i18n.toBilingualUiText
import kotlinx.coroutines.CancellationException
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
)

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
    SPOOL_COMPLETE,
}

data class TapWriteUiState(
    val stage: TapWriteStage = TapWriteStage.CLOSED,
    val variant: FilamentVariant? = null,
    val settings: AppSettings = AppSettings(),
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
) {
    val isOpen: Boolean get() = stage != TapWriteStage.CLOSED
    val isWriteLocked: Boolean get() = stage == TapWriteStage.WRITING
    val needsAbandonConfirmationToDismiss: Boolean
        get() = stage == TapWriteStage.PENDING_RE_TAP_FINISH || stage == TapWriteStage.TEAR_RECOVERY
    val currentPlannedTag: PlannedTag? get() = plannedTags.getOrNull(currentTagIndex)
    val effectiveTagType: TagTargetType get() = settings.tagType.toNfcTagType()
    val effectiveAccessMode: AccessBitMode get() = settings.effectiveNfcAccessMode()
    val needsFullLockGuard: Boolean
        get() = effectiveTagType == TagTargetType.CUID &&
            effectiveAccessMode == AccessBitMode.CUID_FULL_LOCK_07878F &&
            settings.confirmFullLockCuid &&
            !fullLockConfirmedForSpool
    val canSwitchConfigBeforeFirstWrite: Boolean
        get() = writtenTags.isEmpty() && !isSecondTagTopUpMode &&
            stage in setOf(
                TapWriteStage.READY_TO_TAP,
                TapWriteStage.SCARCE_SINGLE_DUMP,
                TapWriteStage.EXHAUSTED,
            )
}

class TapWriteViewModel(
    private val container: AppContainer,
) : ViewModel() {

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
            container.settingsDataStore.settingsFlow.collectLatest { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
    }

    fun openForVariant(variant: FilamentVariant) {
        // Bug #4 Fix: Synchronously enter PLANNING on Main before IO work starts
        _uiState.update { cur ->
            TapWriteUiState(
                stage = TapWriteStage.PLANNING,
                variant = variant,
                settings = cur.settings,
                requestedTagCount = cur.settings.defaultTagCount,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val settings = container.settingsDataStore.getSettings()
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
        _uiState.update { cur ->
            TapWriteUiState(
                stage = TapWriteStage.PLANNING,
                variant = variant,
                settings = cur.settings,
                requestedTagCount = 1,
                isSecondTagTopUpMode = true,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val settings = container.settingsDataStore.getSettings()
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
        if (snapshot.variant == null || !snapshot.canSwitchConfigBeforeFirstWrite || count == snapshot.requestedTagCount) {
            return
        }
        _uiState.update { it.copy(requestedTagCount = count, stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                val cur = _uiState.value
                val activeVariant = cur.variant ?: return@withLock
                if (!cur.writtenTags.isEmpty() || cur.isSecondTagTopUpMode) return@withLock
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val settings = container.settingsDataStore.getSettings()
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
        if (snapshot.variant == null || !snapshot.canSwitchConfigBeforeFirstWrite) return
        _uiState.update {
            it.copy(
                fullLockConfirmedForSpool = false,
                stage = TapWriteStage.PLANNING,
                notice = null,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                val cur = _uiState.value
                val variant = cur.variant ?: return@withLock
                if (!cur.writtenTags.isEmpty() || cur.isSecondTagTopUpMode) return@withLock
                container.settingsDataStore.setTagType(tagType)
                if (cuidMode != null) {
                    container.settingsDataStore.setCuidAccessMode(cuidMode)
                }
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                val updatedSettings = container.settingsDataStore.getSettings()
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
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                val variant = _uiState.value.variant ?: return@withLock
                val settings = container.settingsDataStore.getSettings()
                allocateAndEnterStage(variant, tagCount = 1, settings = settings, forceMirror = false, forceReuse = false)
            }
        }
    }

    fun proceedSameSpoolMirrorFromScarce() {
        if (_uiState.value.variant == null) return
        _uiState.update { it.copy(requestedTagCount = 2, stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                val variant = _uiState.value.variant ?: return@withLock
                val settings = container.settingsDataStore.getSettings()
                allocateAndEnterStage(variant, tagCount = 2, settings = settings, forceMirror = true, forceReuse = false)
            }
        }
    }

    fun proceedForceReuseFromExhausted() {
        if (_uiState.value.variant == null) return
        _uiState.update { it.copy(stage = TapWriteStage.PLANNING, notice = null) }
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                val cur = _uiState.value
                val variant = cur.variant ?: return@withLock
                val settings = container.settingsDataStore.getSettings()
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
        viewModelScope.launch(Dispatchers.IO) {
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
                        notice = TapNotice(
                            title = UiText.Res(R.string.write_notice_finished_early_title),
                            body = UiText.Res(R.string.write_notice_finished_early_body),
                            tone = TapNoticeTone.SAFE,
                        ),
                    )
                }
            }
        }
    }

    fun writeAnotherSameColorSpool() {
        val variant = _uiState.value.variant ?: return
        openForVariant(variant)
    }

    fun dismiss() {
        // Bug #4 Fix: Never close sheet mid-RF write
        if (_uiState.value.isWriteLocked) return
        viewModelScope.launch(Dispatchers.IO) {
            stateMutex.withLock {
                if (_uiState.value.isWriteLocked) return@withLock
                cleanupPreviousUnwrittenSpool()
                resetTransientState()
                _uiState.value = TapWriteUiState(
                    stage = TapWriteStage.CLOSED,
                    settings = container.settingsDataStore.getSettings(),
                )
            }
        }
    }

    /**
     * Called directly on `nfcController.nfcDispatcher` (single-thread I/O) when a tag touches the phone.
     */
    suspend fun onTagEvent(event: NfcTagEvent) {
        stateMutex.withLock {
            val state = _uiState.value
            if (!state.isOpen) return

            val haptics = state.settings.hapticsEnabled
            val sound = state.settings.soundEnabled

            when (event) {
                is NfcTagEvent.UnsupportedMifareHardwareDetected -> {
                    runCatching { container.settingsDataStore.setUnsupportedMifareHardware(true) }
                    container.feedbackController.onWarningOrError(haptics, sound)
                    _uiState.update {
                        it.copy(
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_unsupported_hw_title),
                                body = UiText.Res(R.string.write_notice_unsupported_hw_body, event.atqaHex, event.sakHex),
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

            // Only process write taps in active waiting/recovery stages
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
                val hasNextTag = cur.currentTagIndex + 1 < cur.plannedTags.size

                if (hasNextTag) {
                    justWrittenTag1Uid = outcome.uidHex.uppercase()
                    tag1WrittenAtMs = System.currentTimeMillis()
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
                            progress = null,
                            tearBannerMessage = null,
                            notice = TapNotice(
                                title = UiText.Res(R.string.write_notice_tag1_ok_title, outcome.uidHex),
                                body = tag1Body,
                                tone = if (outcome.selfTest == CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING) {
                                    TapNoticeTone.DANGER
                                } else {
                                    TapNoticeTone.SAFE
                                },
                            ),
                        )
                    }
                } else {
                    activeSpoolCompleted = true
                    container.feedbackController.onSpoolComplete(haptics, sound)
                    val updatedCap = container.uidAllocator.computeCapacity(variant)
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.SPOOL_COMPLETE,
                            writtenTags = newWritten,
                            capacity = updatedCap,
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
