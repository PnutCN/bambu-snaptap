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
    val ocrOnlyMode: Boolean = false,
    val torchOn: Boolean = false,
    val pillLatchEventSeq: Int = 0,
)

/**
 * Coordinates CameraX [ImageAnalysis] frames through [ColorRoiSampler] (fast synchronous ROI)
 * and throttled [OcrAnalyzer] (bundled ML Kit CN+EN) + [StickyOcrAccumulator] + [FilamentMatcher],
 * emitting debounced (~400ms hysteresis) live Top-3 swatch previews.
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
    private var paused: Boolean = false

    private val closed = AtomicBoolean(false)
    private var lastLiveRankMs: Long = 0L
    private var lastPillCount: Int = 0

    private val _state = MutableStateFlow(SnapLiveState())
    val state: StateFlow<SnapLiveState> = _state.asStateFlow()

    fun setCatalog(variants: List<FilamentVariant>) {
        catalogVariants = variants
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
            stickyOcr.dismissPill(tokenId)
        }
        _state.update { it.copy(ocrSignals = updated) }
        recomputeLiveRanking(force = true)
    }

    fun resetSignals() {
        val cleared = synchronized(lock) {
            colorSampler.reset()
            lastPillCount = 0
            stickyOcr.reset()
        }
        _state.update { cur ->
            cur.copy(
                liveSample = null,
                secondarySample = null,
                ocrSignals = cleared,
                liveCandidates = emptyList(),
                suggestOcrOnlyForCardboard = false,
                ocrOnlyMode = false,
            )
        }
    }

    /**
     * Freezes the current live signals into a [SnapQuery] snapshot for the Candidate Sheet.
     */
    fun snapshotQuery(materialOverride: String? = null, topK: Int = 5): SnapQuery {
        val cur = _state.value
        val primary = cur.liveSample?.let { LabColor(it.l, it.a, it.b) }
        val secondary = cur.secondarySample?.let { LabColor(it.l, it.a, it.b) }
        return SnapQuery(
            primaryLab = primary,
            secondaryLab = secondary,
            highGlareRatio = cur.liveSample?.isHighGlare == true,
            ocrSignals = cur.ocrSignals,
            ignoreColor = cur.ocrOnlyMode,
            materialOverride = materialOverride,
            topK = topK,
        )
    }

    override fun analyze(imageProxy: ImageProxy) {
        if (closed.get() || paused) {
            imageProxy.close()
            return
        }

        val nowMs = System.currentTimeMillis()
        val torchOn = _state.value.torchOn

        // 1. Synchronous zero-copy circular ROI color sampling (<0.3 ms)
        val roiResult = runCatching {
            synchronized(lock) {
                colorSampler.sample(imageProxy, torchOn = torchOn)
            }
        }.getOrNull()

        if (roiResult != null) {
            _state.update { it.copy(liveSample = roiResult) }
            recomputeLiveRanking(force = false, nowMs = nowMs)
        }

        // 2. Throttled bundled ML Kit Chinese+Latin OCR (~3-4 fps); closes imageProxy on completion
        val claimedByOcr = ocrAnalyzer.tryAnalyzeFrame(
            imageProxy = imageProxy,
            nowMs = nowMs,
            onTextRecognized = { rawText ->
                if (!closed.get() && !paused) {
                    handleOcrText(rawText)
                }
            },
        )
        if (!claimedByOcr) {
            imageProxy.close()
        }
    }

    private fun handleOcrText(rawText: String) {
        val variants = catalogVariants
        if (variants.isEmpty()) return
        var newlyLatched = false
        val updatedSignals = synchronized(lock) {
            val signals = stickyOcr.observeFrame(rawText, variants)
            if (signals.pills.size > lastPillCount) {
                newlyLatched = true
                lastPillCount = signals.pills.size
            }
            signals
        }
        _state.update { cur ->
            cur.copy(
                ocrSignals = updatedSignals,
                pillLatchEventSeq = if (newlyLatched) cur.pillLatchEventSeq + 1 else cur.pillLatchEventSeq,
            )
        }
        recomputeLiveRanking(force = true)
    }

    private fun recomputeLiveRanking(force: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val variants = catalogVariants
        if (variants.isEmpty()) return
        synchronized(lock) {
            if (!force && (nowMs - lastLiveRankMs) < hysteresisMs) return
            lastLiveRankMs = nowMs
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
        )
        val result = matcher.match(variants, query)
        _state.update {
            it.copy(
                liveCandidates = result.candidates,
                liveMatchMode = result.mode,
                suggestOcrOnlyForCardboard = result.suggestOcrOnlyForCardboard,
            )
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            ocrAnalyzer.close()
        }
    }
}
