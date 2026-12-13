package com.bambusnaptap.ui.snap

import android.util.Log
import android.view.View
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.R
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.ui.components.HarmonyCircularIconButton
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.components.parseBambuRgba
import com.bambusnaptap.ui.i18n.MatchStrings
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.i18n.bilingualTitle
import com.bambusnaptap.ui.i18n.isChineseLocale
import com.bambusnaptap.ui.theme.HarmonyDarkColors
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Full-bleed HarmonyOS NEXT immersive "一拍匹配" camera viewfinder:
 * - Bleeds edge-to-edge under transparent status bar (light status icons) with floating `40dp` dark-glass `⚙️` button
 * - Bug #5 Fix: `isDisposed` callback guard + `clearAnalyzer()` + `setAnalysisPaused(true)` on disposal
 * - Bug #9 Fix: Binds `UseCaseGroup` with `previewView.viewPort` so `cropRect` matches center reticle 1:1
 * - Bug #12 Fix: Permanent permission denial opens App Settings; torch checks `hasFlashUnit()` & re-syncs on `ON_RESUME`
 * - Bug #17 Fix: Loading spinner inside Shutter while catalog loads + retryable error banner
 */
@Composable
fun SnapScreen(
    ecosystem: PrinterEcosystem,
    viewModel: SnapViewModel,
    hasCameraPermission: Boolean,
    isCameraPermissionPermanentlyDenied: Boolean,
    isScreenActive: Boolean,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onNavigateToCatalog: (seed: SnapCatalogSeed) -> Unit,
    onStartWriteVariant: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
    nfcBanner: (@Composable () -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val live = uiState.live
    val isZh = isChineseLocale()

    LaunchedEffect(isScreenActive) {
        viewModel.setAnalysisPaused(!isScreenActive)
    }

    if (!hasCameraPermission) {
        CameraPermissionFallback(
            permanentlyDenied = isCameraPermissionPermanentlyDenied,
            onRequestPermission = onRequestCameraPermission,
            onOpenAppSettings = onOpenAppSettings,
            onGoToCatalog = { onNavigateToCatalog(SnapCatalogSeed()) },
            modifier = modifier,
        )
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var hasFlashUnit by remember { mutableStateOf(true) }
    var resumeTick by remember { mutableIntStateOf(0) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    // Track lifecycle, viewport readiness & disposal cleanly (Bug #5, #12, APP-P1-5)
    val bindState = remember {
        object {
            @Volatile
            var disposed: Boolean = false
            var bound: Boolean = false
            var cameraProvider: ProcessCameraProvider? = null
            var imageAnalysis: ImageAnalysis? = null
            var pendingLayoutListener: View.OnLayoutChangeListener? = null
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            bindState.disposed = true
            bindState.pendingLayoutListener?.let { listener ->
                runCatching { previewViewRef?.removeOnLayoutChangeListener(listener) }
            }
            bindState.pendingLayoutListener = null
            viewModel.setAnalysisPaused(true)
            runCatching { bindState.imageAnalysis?.clearAnalyzer() }
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            runCatching { bindState.cameraProvider?.unbindAll() }
            boundCamera = null
            previewViewRef = null
            bindState.cameraProvider = null
            bindState.imageAnalysis = null
            analysisExecutor.shutdown()
        }
    }

    // Single source of truth for torch state (re-syncs on ON_RESUME after lockscreen/background — Bug #12)
    LaunchedEffect(boundCamera, hasFlashUnit, live.torchOn, isScreenActive, resumeTick) {
        val cam = boundCamera ?: return@LaunchedEffect
        if (!hasFlashUnit) return@LaunchedEffect
        runCatching {
            cam.cameraControl.enableTorch(live.torchOn && isScreenActive)
        }
    }

    fun lockCenterAeAwb() {
        val cam = boundCamera ?: return
        val pv = previewViewRef ?: return
        if (pv.width <= 0 || pv.height <= 0) return
        runCatching {
            // APP-P1-5 Fix: Use PreviewView's transform-aware MeteringPointFactory for exact center focus/AE/AWB
            val point = pv.meteringPointFactory.createPoint(pv.width / 2f, pv.height / 2f)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB,
            )
                .setAutoCancelDuration(4, TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        // 1. Full-bleed CameraX Preview + ViewPort-matched ImageAnalysis (Bug #5, #9 & APP-P1-5)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                previewViewRef = previewView
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

                fun bindCameraWithViewPort(cameraProvider: ProcessCameraProvider): Boolean {
                    if (bindState.disposed || bindState.bound || analysisExecutor.isShutdown) {
                        if (bindState.disposed) cameraProvider.unbindAll()
                        return true
                    }
                    val viewPort = previewView.viewPort
                    if (viewPort == null || previewView.width <= 0 || previewView.height <= 0) {
                        return false
                    }
                    bindState.bound = true
                    runCatching {
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(analysisExecutor, viewModel.pipeline)
                            }
                        val group = UseCaseGroup.Builder()
                            .addUseCase(preview)
                            .addUseCase(analysis)
                            .setViewPort(viewPort)
                            .build()

                        cameraProvider.unbindAll()
                        val camera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            group,
                        )
                        bindState.cameraProvider = cameraProvider
                        bindState.imageAnalysis = analysis
                        hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                        boundCamera = camera
                    }.onFailure { err ->
                        bindState.bound = false
                        Log.e("SnapScreen", "CameraX bind failed", err)
                    }
                    return true
                }

                cameraProviderFuture.addListener(
                    {
                        previewView.post {
                            runCatching {
                                val cameraProvider = cameraProviderFuture.get()
                                if (!bindCameraWithViewPort(cameraProvider) && !bindState.disposed) {
                                    // APP-P1-5 Fix: Wait for first layout pass when viewPort is null on cold start
                                    val listener = object : View.OnLayoutChangeListener {
                                        override fun onLayoutChange(
                                            v: View?,
                                            left: Int,
                                            top: Int,
                                            right: Int,
                                            bottom: Int,
                                            oldLeft: Int,
                                            oldTop: Int,
                                            oldRight: Int,
                                            oldBottom: Int,
                                        ) {
                                            if (bindCameraWithViewPort(cameraProvider)) {
                                                previewView.removeOnLayoutChangeListener(this)
                                                bindState.pendingLayoutListener = null
                                            }
                                        }
                                    }
                                    bindState.pendingLayoutListener = listener
                                    previewView.addOnLayoutChangeListener(listener)
                                }
                            }.onFailure { err ->
                                Log.e("SnapScreen", "CameraX provider init failed", err)
                            }
                        }
                    },
                    ContextCompat.getMainExecutor(ctx),
                )
                previewView
            },
        )

        // Subtle immersive top & bottom scrims (HarmonyOS `bottomtab` / `titlebar` gradient continuity)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(164.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f)),
                    ),
                ),
        )

        // 2. Top HUD inside statusBarsPadding (punch-hole safe per HarmonyOS 2.1.2.2) + Floating Settings Icon
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 6.dp, start = 16.dp, end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val pills = live.ocrSignals.pills
                if (pills.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(HarmonyDarkColors.cameraGlass)
                            .border(0.5.dp, HarmonyDarkColors.cameraGlassBorder, RoundedCornerShape(20.dp))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.snap_hud_aim_hint),
                            color = Color.White.copy(alpha = 0.92f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        pills.forEach { pill ->
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable { viewModel.dismissOcrPill(pill.id) }
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(17.dp))
                                        .background(HarmonyDarkColors.brand)
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = MatchStrings.pillLabel(pill, isZh),
                                        color = HarmonyDarkColors.brandOnColor,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.cd_dismiss_pill),
                                        tint = HarmonyDarkColors.brandOnColor,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Floating HarmonyOS 40dp dark-glass Settings button (48dp hit target)
                HarmonyCircularIconButton(
                    icon = Icons.Default.Settings,
                    contentDescription = stringResource(R.string.cd_settings),
                    onClick = onOpenSettings,
                    containerColor = HarmonyDarkColors.cameraGlass,
                    iconTint = Color.White,
                )
            }

            // Optional NFC hardware/disabled banner stacked cleanly inside Top HUD (zero overlap!)
            if (nfcBanner != null) {
                Box(modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
                    nfcBanner()
                }
            }

            // Catalog error retry pill (Bug #17)
            uiState.catalogLoadError?.let { err ->
                Row(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(HarmonyDarkColors.warning.copy(alpha = 0.92f))
                        .clickable { viewModel.retryLoadCatalog() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.snap_catalog_load_error_pill, err.asString()),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                    )
                }
            }

            if (live.suggestOcrOnlyForCardboard && !live.ocrOnlyMode && !live.stickerSurfaceAutoDeprioritized) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(HarmonyDarkColors.alert.copy(alpha = 0.94f))
                        .clickable { viewModel.toggleOcrOnlyMode(true) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.snap_cardboard_suggest),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // 3. Center Crosshair Reticle strictly centered at (0.5, 0.5) (Bug #9)
        CrosshairOverlay(
            sample = live.liveSample,
            ocrOnlyMode = live.ocrOnlyMode,
            stickerSurfaceAutoDeprioritized = live.stickerSurfaceAutoDeprioritized,
            onTapFocus = ::lockCenterAeAwb,
            modifier = Modifier.align(Alignment.Center),
        )

        // 4. Bottom HUD: Scrollable Tool Pills + Live Top-3 Card + 72dp Shutter Row
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Horizontally scrollable tool pills (>= 40dp hit targets — Bug #8 & #9)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasFlashUnit) {
                    HudPillButton(
                        icon = if (live.torchOn) SnapTapIcons.TorchOn else SnapTapIcons.TorchOff,
                        label = stringResource(if (live.torchOn) R.string.snap_torch_on else R.string.snap_torch_off),
                        active = live.torchOn,
                        onClick = {
                            viewModel.toggleTorch()
                            lockCenterAeAwb()
                        },
                    )
                }

                val secondHex = live.secondarySample?.hexRgb
                HudPillButton(
                    icon = SnapTapIcons.DualColorDrop,
                    label = stringResource(if (secondHex != null) R.string.snap_second_color_captured else R.string.snap_second_color_add),
                    active = secondHex != null,
                    swatchDotHex = secondHex,
                    onClick = {
                        if (secondHex != null) viewModel.clearSecondColor()
                        else viewModel.captureSecondColor()
                    },
                )

                HudPillButton(
                    icon = SnapTapIcons.TextOnly,
                    label = stringResource(if (live.ocrOnlyMode) R.string.snap_text_only_on else R.string.snap_text_only_off),
                    active = live.ocrOnlyMode,
                    onClick = { viewModel.toggleOcrOnlyMode() },
                )
            }

            // Live Top-3 Preview Card (16dp radius, overflow-safe — Bug #8)
            val topCandidates = live.liveCandidates
            if (topCandidates.isNotEmpty()) {
                val top1 = topCandidates.first()
                val top1Cap = uiState.capacities[top1.variant.id]
                val top1IsWritable = ecosystem != PrinterEcosystem.AMS_COMPATIBLE || (top1Cap?.totalDumps ?: top1.variant.dumps.size) > 0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(HarmonyDarkColors.cameraCardBg)
                        .border(0.5.dp, HarmonyDarkColors.cameraGlassBorder, RoundedCornerShape(16.dp))
                        .clickable { viewModel.freezeAndOpenCandidates() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SwatchPreview(
                        colorsRgba = top1.variant.colorsRgba,
                        colorType = top1.variant.colorType.name,
                        finish = top1.variant.finish.name,
                        alpha = top1.variant.alpha,
                        size = 40.dp,
                        cornerRadius = 8.dp,
                        showFinishTag = false,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = top1.variant.bilingualTitle(isZh),
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = "${top1.scorePercent}%",
                                color = HarmonyDarkColors.brand,
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = if (!top1IsWritable) {
                                stringResource(R.string.snap_top1_official_no_dump)
                            } else {
                                MatchStrings.matchReason(top1).asString()
                            },
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        topCandidates.drop(1).take(2).forEach { runner ->
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(parseBambuRgba(runner.variant.primaryRgbaHex))
                                    .border(1.dp, Color.White.copy(alpha = 0.65f), CircleShape),
                            )
                        }
                    }

                    // 40dp touch target quick-write pill (honors both bundled & user-imported dumps!)
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 52.dp, minHeight = 40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(HarmonyDarkColors.brand)
                            .clickable {
                                if (top1IsWritable) {
                                    onStartWriteVariant(top1.variant)
                                } else {
                                    viewModel.freezeAndOpenCandidates()
                                }
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(if (top1IsWritable && !ecosystem.isReadOnlyOnStockFirmware) R.string.snap_quick_write else R.string.snap_quick_view),
                            color = HarmonyDarkColors.brandOnColor,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Shutter Row (balanced circular left/right actions + 72dp shutter w/ loading indicator — Bug #8 & #17)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Left action: Reset signals (visible when any signal latched, keeps symmetry via empty spacer)
                if (live.ocrSignals.hasAnySignal || live.secondarySample != null) {
                    CameraSideAction(
                        icon = Icons.Default.Refresh,
                        label = stringResource(R.string.snap_reset),
                        onClick = { viewModel.resetSignals() },
                    )
                } else {
                    Spacer(Modifier.size(56.dp))
                }

                // Big 72dp Shutter Button ("Snap" / "一拍") with loading state (Bug #17)
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White.copy(alpha = if (uiState.isLoadingCatalog) 0.45f else 1f), CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.isLoadingCatalog) HarmonyDarkColors.cameraGlass
                            else HarmonyDarkColors.brand,
                        )
                        .clickable(enabled = !uiState.isLoadingCatalog && uiState.catalogLoadError == null) {
                            viewModel.freezeAndOpenCandidates()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (uiState.isLoadingCatalog) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(24.dp),
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.snap_shutter),
                            color = HarmonyDarkColors.brandOnColor,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // Right action: Manual Catalog search
                CameraSideAction(
                    icon = SnapTapIcons.PaletteCatalog,
                    label = stringResource(R.string.snap_browse_catalog),
                    onClick = { onNavigateToCatalog(viewModel.buildCatalogSearchSeed()) },
                )
            }
        }
    }

    // 5. Frozen Candidate Confirmation Sheet (Top 3–5 Swatches)
    if (uiState.showCandidateSheet) {
        CandidateSheet(
            ecosystem = ecosystem,
            uiState = uiState,
            onSelectMaterialOverride = viewModel::selectMaterialOverride,
            onSelectVariant = { variant ->
                viewModel.closeCandidateSheet()
                onStartWriteVariant(variant)
            },
            onOpenCatalogFallback = {
                val seed = viewModel.buildCatalogSearchSeed()
                viewModel.closeCandidateSheet()
                onNavigateToCatalog(seed)
            },
            onDismiss = viewModel::closeCandidateSheet,
        )
    }
}

@Composable
private fun CameraSideAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(HarmonyDarkColors.cameraGlass)
                .border(0.5.dp, HarmonyDarkColors.cameraGlassBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun HudPillButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    swatchDotHex: String? = null,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(
                    if (active) HarmonyDarkColors.brand
                    else HarmonyDarkColors.cameraGlass,
                )
                .border(
                    0.5.dp,
                    if (active) HarmonyDarkColors.brand else HarmonyDarkColors.cameraGlassBorder,
                    RoundedCornerShape(18.dp),
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (swatchDotHex != null) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(parseBambuRgba(swatchDotHex))
                        .border(1.dp, Color.Black.copy(alpha = 0.5f), CircleShape),
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (active) HarmonyDarkColors.brandOnColor else Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                color = if (active) HarmonyDarkColors.brandOnColor else Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CameraPermissionFallback(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onGoToCatalog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = HarmonyTheme.colors
    Surface(
        modifier = modifier.fillMaxSize(),
        color = colors.canvas,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(colors.brandTint),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SnapTapIcons.CameraSnap,
                        contentDescription = null,
                        tint = colors.brand,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    text = stringResource(R.string.snap_perm_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        if (permanentlyDenied) R.string.snap_perm_body_permanent
                        else R.string.snap_perm_body_normal,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(24.dp))
                if (permanentlyDenied) {
                    HarmonyPrimaryButton(
                        text = stringResource(R.string.snap_perm_open_settings),
                        onClick = onOpenAppSettings,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    HarmonyPrimaryButton(
                        text = stringResource(R.string.snap_perm_grant),
                        onClick = onRequestPermission,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                HarmonySecondaryButton(
                    text = stringResource(R.string.snap_perm_skip_catalog),
                    onClick = onGoToCatalog,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
