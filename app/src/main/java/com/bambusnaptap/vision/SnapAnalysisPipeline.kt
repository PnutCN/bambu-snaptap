package com.bambusnaptap.vision

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.LabColor
import com.bambusnaptap.domain.FilamentMatcher
import com.bambusnaptap.domain.MatchCandidate
import com.bambusnaptap.domain.MatchMode
import com.bambusnaptap.domain.OcrSignals
import com.bambusnaptap.domain.SnapQuery
import com.bambusnaptap.domain.StickerSurfaceReasonKind
import com.bambusnaptap.domain.StickyOcrAccumulator
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SnapLiveState(
    val liveSample: RoiSampleResult? = null,
    val secondarySample: RoiSampleResult? = null,
    val ocrSignals: OcrSignals = OcrSignals(),
    val liveCandidates: List<MatchCandidate> = emptyList(),
    val liveMatchMode: MatchMode = MatchMode.COLOR_ONLY,
    val suggestOcrOnlyForCardboard: Boolean = false,
    val stickerSurfaceAutoDeprioritized: Boolean = false,
    val stickerSurfaceReasonKind: StickerSurfaceReasonKind? = null,
    val crosshairOverlapsText: Boolean = false,
    val ocrOnlyMode: Boolean = false,
    val torchOn: Boolean = false,
    val pillLatchEventSeq: Int = 0,
)

/**
 * Coordinates CameraX [ImageAnalysis] frames through [ColorRoiSampler] (fast synchronous ROI)
 * and throttled background-thread [OcrAnalyzer] + [StickyOcrAccumulator] + [FilamentMatcher].
 *
 * Bug #11 & #24 Fixes:
 * - Strict `try/finally` around `analyze(imageProxy)` ensures unclaimed frames are ALWAYS closed.
 * - `dismissOcrPill` updates `lastPillCount = updated.pills.size` so subsequent latches still fire haptics.
 */
class SnapAnalysisPipeline(
    private val matcher: FilamentMatcher,
    private val colorSampler: ColorRoiSampler = ColorRoiSampler(),
    private val ocrAnalyzer: OcrAnalyzer = OcrAnalyzer(),
    private val stickyOcr: StickyOcrAccumulator = StickyOcrAccumulator(latchThreshold = 2),
    private val hysteresisMs: Long = 400L,
) : ImageAnalysis.Analyzer, Closeable {

    private val lock = Any()

    @Volatile
    private var catalogVariants: List<FilamentVariant> = emptyList()

    @Volatile
    private var importedVariantIds: Set<String> = emptySet()

    @Volatile
    private var paused: Boolean = false

    private val closed = AtomicBoolean(false)
    private var lastLiveRankMs: Long = 0L
    private var lastLockedPillIds: Set<String> = emptySet()
    private var lastTextOverlapAtMs: Long = 0L

    private val _state = MutableStateFlow(SnapLiveState())
    val state: StateFlow<SnapLiveState> = _state.asStateFlow()

    fun setCatalog(variants: List<FilamentVariant>) {
        catalogVariants = variants
        recomputeLiveRanking(force = true)
    }

    fun setImportedVariantIds(ids: Set<String>) {
        importedVariantIds = ids
        recomputeLiveRanking(force = true)
    }

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
    }

    fun setTorchOn(enabled: Boolean) {
        _state.update { it.copy(torchOn = enabled) }
    }

    fun toggleOcrOnlyMode(enabled: Boolean? = null) {
        _state.update { cur ->
            val next = enabled ?: !cur.ocrOnlyMode
            cur.copy(ocrOnlyMode = next)
        }
        recomputeLiveRanking(force = true)
    }

    fun captureSecondColor() {
        val current = _state.value.liveSample ?: return
        _state.update { it.copy(secondarySample = current, ocrOnlyMode = false) }
        recomputeLiveRanking(force = true)
    }

    fun clearSecondColor() {
        _state.update { it.copy(secondarySample = null) }
        recomputeLiveRanking(force = true)
    }

    fun dismissOcrPill(tokenId: String) {
        val updated = synchronized(lock) {
            val next = stickyOcr.dismissPill(tokenId)
            lastLockedPillIds = next.pills.mapTo(HashSet()) { it.id }
            next
        }
        _state.update { it.copy(ocrSignals = updated) }
        recomputeLiveRanking(force = true)
    }

    fun resetSignals() {
        val cleared = synchronized(lock) {
            colorSampler.reset()
            lastLockedPillIds = emptySet()
            lastTextOverlapAtMs = 0L
            stickyOcr.reset()
        }
        _state.update { cur ->
            cur.copy(
                liveSample = null,
                secondarySample = null,
                ocrSignals = cleared,
                liveCandidates = emptyList(),
                suggestOcrOnlyForCardboard = false,
                stickerSurfaceAutoDeprioritized = false,
                stickerSurfaceReasonKind = null,
                crosshairOverlapsText = false,
                ocrOnlyMode = false,
            )
        }
    }

    fun snapshotQuery(materialOverride: String? = null, topK: Int = 5): SnapQuery {
        val cur = _state.value
        val nowMs = System.currentTimeMillis()
        // APP-P1-4 Fix: Use includePending = false identically to live ranking (zero shutter surprise flips!)
        val (mergedOcr, overlapsText) = synchronized(lock) {
            val signals = stickyOcr.currentSignals(includePending = false)
            val overlap = isTextOverlapActiveLocked(nowMs)
            signals to overlap
        }
        val primary = cur.liveSample?.let { LabColor(it.l, it.a, it.b) }
        val secondary = cur.secondarySample?.let { LabColor(it.l, it.a, it.b) }
        return SnapQuery(
            primaryLab = primary,
            secondaryLab = secondary,
            highGlareRatio = cur.liveSample?.isHighGlare == true,
            ocrSignals = mergedOcr,
            ignoreColor = cur.ocrOnlyMode,
            materialOverride = materialOverride,
            topK = topK,
            crosshairOverlapsText = overlapsText,
            importedVariantIds = importedVariantIds,
        )
    }

    override fun analyze(imageProxy: ImageProxy) {
        var claimedByOcr = false
        try {
            if (closed.get() || paused) return

            val nowMs = System.currentTimeMillis()
            val torchOn = _state.value.torchOn

            val roiResult = runCatching {
                synchronized(lock) {
                    colorSampler.sample(imageProxy, torchOn = torchOn)
                }
            }.getOrNull()

            if (roiResult != null && !paused && !closed.get()) {
                val overlapNow = synchronized(lock) { isTextOverlapActiveLocked(nowMs) }
                _state.update { it.copy(liveSample = roiResult, crosshairOverlapsText = overlapNow) }
                recomputeLiveRanking(force = false, nowMs = nowMs)
            }

            claimedByOcr = ocrAnalyzer.tryAnalyzeFrame(
                imageProxy = imageProxy,
                nowMs = nowMs,
                onResult = { frameResult ->
                    if (!closed.get() && !paused) {
                        handleOcrFrame(frameResult, System.currentTimeMillis())
                    }
                },
            )
        } finally {
            if (!claimedByOcr) {
                runCatching { imageProxy.close() }
            }
        }
    }

    private fun handleOcrFrame(frameResult: OcrFrameResult, nowMs: Long) {
        val variants = catalogVariants
        if (variants.isEmpty()) return
        var newlyLatched = false
        val (updatedSignals, overlapActive) = synchronized(lock) {
            if (frameResult.crosshairOverlapsText) {
                lastTextOverlapAtMs = nowMs
            } else if (frameResult.rawText.isBlank()) {
                lastTextOverlapAtMs = 0L
            }
            // APP-P0-1 Fix: Always advance accumulator with nowMs (even on blank frames so pending
            // tokens expire & dismissed TTL ticks, while locked pills survive 90° filament rotation!).
            val signals = stickyOcr.observeFrame(frameResult.rawText, variants, nowMs = nowMs)
            val currentIds = signals.pills.mapTo(HashSet()) { it.id }
            if ((currentIds - lastLockedPillIds).isNotEmpty()) {
                newlyLatched = true
            }
            lastLockedPillIds = currentIds
            signals to isTextOverlapActiveLocked(nowMs)
        }
        if (closed.get() || paused) return
        _state.update { cur ->
            cur.copy(
                ocrSignals = updatedSignals,
                crosshairOverlapsText = overlapActive,
                pillLatchEventSeq = if (newlyLatched) cur.pillLatchEventSeq + 1 else cur.pillLatchEventSeq,
            )
        }
        recomputeLiveRanking(force = true, nowMs = nowMs)
    }

    private fun isTextOverlapActiveLocked(nowMs: Long): Boolean =
        lastTextOverlapAtMs > 0L && (nowMs - lastTextOverlapAtMs) <= TEXT_OVERLAP_HOLD_MS

    private fun recomputeLiveRanking(force: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val variants = catalogVariants
        if (variants.isEmpty()) return
        val overlapActive = synchronized(lock) {
            if (!force && (nowMs - lastLiveRankMs) < hysteresisMs) return
            lastLiveRankMs = nowMs
            isTextOverlapActiveLocked(nowMs)
        }

        val cur = _state.value
        val hasUsableColor = !cur.ocrOnlyMode && cur.liveSample != null
        val hasOcr = cur.ocrSignals.hasAnySignal
        if (!hasUsableColor && !hasOcr) return

        val query = SnapQuery(
            primaryLab = cur.liveSample?.let { LabColor(it.l, it.a, it.b) },
            secondaryLab = cur.secondarySample?.let { LabColor(it.l, it.a, it.b) },
            highGlareRatio = cur.liveSample?.isHighGlare == true,
            ocrSignals = cur.ocrSignals,
            ignoreColor = cur.ocrOnlyMode,
            materialOverride = null,
            topK = 3,
            crosshairOverlapsText = overlapActive,
            importedVariantIds = importedVariantIds,
        )
        val result = matcher.match(variants, query)
        _state.update {
            it.copy(
                liveCandidates = result.candidates,
                liveMatchMode = result.mode,
                suggestOcrOnlyForCardboard = result.suggestOcrOnlyForCardboard,
                stickerSurfaceAutoDeprioritized = result.stickerSurfaceAutoDeprioritized,
                stickerSurfaceReasonKind = result.stickerSurfaceReasonKind,
                crosshairOverlapsText = overlapActive,
            )
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            ocrAnalyzer.close()
        }
    }

    companion object {
        private const val TEXT_OVERLAP_HOLD_MS = 850L
    }
}
