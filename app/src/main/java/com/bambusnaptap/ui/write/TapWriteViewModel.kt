package com.bambusnaptap.ui.write

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bambusnaptap.AppContainer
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
import com.bambusnaptap.nfc.NfcErrorCode
import com.bambusnaptap.nfc.NfcTagEvent
import com.bambusnaptap.nfc.TagProbeResult
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WriteOutcome
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.nfc.WriteProgress
import com.bambusnaptap.nfc.WriteSession
import com.bambusnaptap.toNfcAccessMode
import com.bambusnaptap.toNfcTagType
import com.bambusnaptap.toWritePayload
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
    val title: String,
    val body: String,
    val tone: TapNoticeTone,
)

data class OverwritePromptInfo(
    val probe: TagProbeResult,
    val matchedVariantName: String?,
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
    val tearBannerMessage: String? = null,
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
                            title = "已自动切换为单标 (1片)",
                            body = "该色卡当前仅余 1 个空闲 UID，无法分配双标独立 UID；您仍可在上方手动切换或前往台账回收旧卷。",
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
     * Opens the Tap Sheet specifically to write Side 2/2 for an existing active 1-tag spool
     * (from Ledger "补写第 2 片 (同原厂配对)").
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
                                title = "暂无可用 UID 补写第 2 片",
                                body = "请先在台账回收已用完的同色料卷。",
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
                            title = "补写背面标签 (2/2)",
                            body = "已优先匹配同原厂 tray_uid 配对，贴近空白标签即可写入。",
                            tone = TapNoticeTone.INFO,
                        ),
                    )
                }
            }
        }
    }

    fun selectTagCount(count: Int) {
        val snapshot = _uiState.value
        val variant = snapshot.variant ?: return
        if (!snapshot.canSwitchConfigBeforeFirstWrite || count == snapshot.requestedTagCount) return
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
                    title = "已授权覆盖 UID: $uid（剩余 ${totalSeconds} 秒）",
                    body = "请重新贴回该 CUID 标签；将先在扇区 0 执行无损 Block 0 探测，若为原厂/FUID 将自动回滚并零损中止。",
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
                            title = "已授权覆盖 UID: $uid（剩余 ${sec} 秒）",
                            body = "请重新贴回该 CUID 标签；将先在扇区 0 执行无损 Block 0 探测，若为原厂/FUID 将自动回滚并零损中止。",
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
                            title = "覆盖授权已超时过期",
                            body = "为防止误擦，10 秒授权已自动失效；请换空白卡，或重贴旧 CUID 再次确认。",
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
                    title = "已取消覆盖",
                    body = "请换一片空白标签贴近手机 NFC 感应区。",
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
                    title = "已切换为新标签重试",
                    body = "请贴上一片新的空白标签继续写入当前序号。",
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
                            title = "已按单标完成并释放第 2 片预占 UID",
                            body = "后续可在台账中随时为此卷补写第 2 片标签。",
                            tone = TapNoticeTone.SAFE,
                        ),
                    )
                }
            }
        }
    }

    /**
     * 1-tap "再写一卷同色（续打专用 · 分配 UID #3/#4）"
     */
    fun writeAnotherSameColorSpool() {
        val variant = _uiState.value.variant ?: return
        openForVariant(variant)
    }

    fun dismiss() {
        // Bug #4 Fix: Never close sheet mid-RF write (could corrupt card or orphan write state)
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
     * Bug #2 Fix: All I/O and engine calls wrapped in `try/catch` (rethrowing CancellationException)
     * so the sheet can NEVER freeze permanently in `TapWriteStage.WRITING`.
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
                                title = "当前手机硬件不支持 MIFARE Classic 1K",
                                body = "检测到标准 1K 标签 (ATQA ${event.atqaHex} / SAK ${event.sakHex})，但手机 NFC 芯片缺少 Crypto-1 授权，无法写卡。",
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
                                title = "非 MIFARE Classic 1K 标签",
                                body = "检测到标签技术: ${event.techList.joinToString(", ")}。拓竹 AMS 仅支持 13.56MHz MIFARE Classic 1K FUID/CUID 标签。",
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
                            title = "请先勾选确认 07 87 8F 永久锁定",
                            body = "该模式会永久锁死 CUID 标签，勾选下方确认按钮后再贴卡。",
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

            // Bug #14 Fix: Accurate Accidental Double-Tap Debounce (1/2 -> 2/2):
            // Only display "这是刚写完的第 1 片" when the physical scanned UID matches Tag 1;
            // otherwise apply a brief 450ms RF settle guard with accurate copy.
            val prevUid1 = justWrittenTag1Uid
            if (state.currentTagIndex == 1 && prevUid1 != null && activeRecoverySession == null) {
                val isSamePhysicalTag1 = scannedUid == prevUid1 && !allowOverwrite
                if (isSamePhysicalTag1) {
                    _uiState.update {
                        it.copy(
                            notice = TapNotice(
                                title = "这是刚写完的第 1 片 (UID: $prevUid1)",
                                body = "请先移开第 1 片标签，再贴上第 2 片空白标签。",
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
                                title = "贴卡间隔过短",
                                body = "请稍候片刻再贴上第 2 片空白标签。",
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
                                    title = "读取 RFID 固件数据失败",
                                    body = err.message ?: "请检查内置数据或重新导入原厂固件。",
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
                    progress = WriteProgress(WritePhase.PRECHECK, 0, 16, "1/4 扇区预检中，请保持贴合…"),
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
                            title = "写卡通信异常中断",
                            body = e.message ?: "标签移开过早或发生 NFC I/O 错误，请保持贴稳后重试。",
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
                    val selfTestNote = formatSelfTestInline(outcome.selfTest)
                    _uiState.update {
                        it.copy(
                            stage = TapWriteStage.READY_TO_TAP,
                            writtenTags = newWritten,
                            currentTagIndex = cur.currentTagIndex + 1,
                            progress = null,
                            tearBannerMessage = null,
                            notice = TapNotice(
                                title = "第 1 片写入并校验成功！(UID: ${outcome.uidHex})",
                                body = "${selfTestNote}请移开第 1 片，直接贴上第 2 片空白标签。",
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
                        tearBannerMessage = "UID (${outcome.uidHex}) 已写入，请重新轻贴同一片标签完成 16 扇区锁定（自动跳过 Block 0）。",
                        notice = null,
                    )
                }
            }

            is WriteOutcome.TearInterrupted -> {
                activeRecoverySession = outcome.updatedSession
                container.feedbackController.onWarningOrError(haptics, sound)
                val msg = when (outcome.phase) {
                    WritePhase.WRITING_DATA_BLOCKS ->
                        "数据写入中断 (已完成 ${outcome.completedUnits}/${outcome.totalUnits} 块 · UID 尚未写入)，请重新贴回同一标签自动续写。"
                    WritePhase.LOCKING_TRAILERS ->
                        "扇区锁定中断 (已锁 ${outcome.completedUnits}/${outcome.totalUnits} 扇区)，请勿丢弃！重新贴回同一标签自动补全剩余扇区（已自动跳过 Block 0）。"
                    WritePhase.VERIFYING_AND_SELF_TEST ->
                        "回读校验阶段信号中断（数据与扇区锁均已写入），请勿丢弃！重新贴回同一标签即可完成校验（不会重复写 Block 0）。"
                    else ->
                        "写入中断（${outcome.reason}），请勿丢弃！重新贴回同一标签自动续写。"
                }
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.TEAR_RECOVERY,
                        progress = null,
                        tearBannerMessage = msg,
                        notice = null,
                    )
                }
            }

            is WriteOutcome.RequiresOverwriteConfirmation -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                val matched = container.catalogRepository.findByUid(outcome.probe.uidHex)?.first
                val label = matched?.let { "${it.material} · ${it.nameZh.ifBlank { it.nameEn }}" }
                    ?: outcome.probe.decodedInfo?.let { "${it.detailedType} (${it.variantId})" }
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
                _uiState.update {
                    it.copy(
                        stage = TapWriteStage.READY_TO_TAP,
                        progress = null,
                        overwritePrompt = null,
                        notice = TapNotice(
                            title = "只读 Block 0 · 已无损自动回滚",
                            body = "检测到硬件只读 Block 0（原厂标签或已锁 FUID），已自动恢复权限位 ${outcome.restoredAcl.hexCode} 且未改动任何数据。请更换空白卡或可复写 CUID。",
                            tone = TapNoticeTone.INFO,
                        ),
                    )
                }
            }

            is WriteOutcome.Error -> {
                container.feedbackController.onWarningOrError(haptics, sound)
                val title = when (outcome.code) {
                    NfcErrorCode.PERMANENTLY_LOCKED_07878F -> "标签已逻辑全锁 (07 87 8F)"
                    NfcErrorCode.FOREIGN_OR_LOCKED_TAG -> "非空白/未知密钥标签"
                    NfcErrorCode.GENUINE_READONLY_BLOCK0 -> "无法写入 Block 0（只读卡片）"
                    NfcErrorCode.VERIFY_MISMATCH -> "回读校验不一致"
                    NfcErrorCode.RF_IO_ERROR -> "NFC 通信中断"
                    else -> "写入失败 (${outcome.code.name})"
                }
                _uiState.update {
                    it.copy(
                        stage = if (activeRecoverySession != null) TapWriteStage.TEAR_RECOVERY else TapWriteStage.READY_TO_TAP,
                        progress = null,
                        notice = TapNotice(
                            title = title,
                            body = outcome.message,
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
                        title = "注意：当前为强制复用旧卷 UID",
                        body = "请切勿将此料卷与同 UID 旧卷同时装入 AMS！",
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

    private fun formatSelfTestInline(result: CuidBlock0SelfTestResult): String = when (result) {
        CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> "✅ 通过 AMS 防改写自检 · "
        CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> "⚠️ 警告：漏写 CUID 批次（Block 0 未锁，装入 AMS 极可能被写坏）！ "
        CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> "⚠️ 自检通信波动，建议用读卡器复核 · "
        CuidBlock0SelfTestResult.NOT_APPLICABLE -> ""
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
