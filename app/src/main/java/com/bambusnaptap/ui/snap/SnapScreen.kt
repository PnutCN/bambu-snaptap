package com.bambusnaptap.ui.snap

import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.components.parseBambuRgba
import com.bambusnaptap.ui.theme.JadePrimaryDark
import com.bambusnaptap.ui.theme.WarnAmberDark
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Camera-first "一拍匹配" viewfinder solving the opposite-face spool challenge:
 * - Passive sticky OCR pills latch from flange/box sticker and stay locked while tilting to filament rim
 * - Live central crosshair CIELAB sampler with glare/groove rejection + torch/AE/AWB stabilize toggle
 * - Optional 2nd color lock (`+ 取第二色`) for Dual-Color Silk / Gradient spools
 * - Live Top-3 preview strip + Shutter -> Top 3–5 Candidate Sheet
 */
@Composable
fun SnapScreen(
    viewModel: SnapViewModel,
    hasCameraPermission: Boolean,
    isScreenActive: Boolean,
    onRequestCameraPermission: () -> Unit,
    onNavigateToCatalog: (seedQuery: String) -> Unit,
    onStartWriteVariant: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val live = uiState.live

    LaunchedEffect(isScreenActive) {
        viewModel.setAnalysisPaused(!isScreenActive)
    }

    if (!hasCameraPermission) {
        CameraPermissionFallback(
            onRequestPermission = onRequestCameraPermission,
            onGoToCatalog = { onNavigateToCatalog("") },
            modifier = modifier,
        )
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var boundCameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            runCatching { boundCameraProvider?.unbindAll() }
            boundCamera = null
            boundCameraProvider = null
            analysisExecutor.shutdown()
        }
    }

    LaunchedEffect(boundCamera, live.torchOn, isScreenActive) {
        runCatching {
            boundCamera?.cameraControl?.enableTorch(live.torchOn && isScreenActive)
        }
    }

    fun lockCenterAeAwb() {
        val cam = boundCamera ?: return
        runCatching {
            val point = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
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
        // 1. Full-bleed CameraX Preview + ImageAnalysis
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener(
                    {
                        runCatching {
                            val cameraProvider = cameraProviderFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.surfaceProvider = previewView.surfaceProvider
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .also {
                                    it.setAnalyzer(analysisExecutor, viewModel.pipeline)
                                }
                            cameraProvider.unbindAll()
                            val camera = cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis,
                            )
                            boundCameraProvider = cameraProvider
                            boundCamera = camera
                            camera.cameraControl.enableTorch(uiState.live.torchOn)
                        }.onFailure { err ->
                            Log.e("SnapScreen", "CameraX bind failed", err)
                        }
                    },
                    ContextCompat.getMainExecutor(ctx),
                )
                previewView
            },
        )

        // Subtle top & bottom gradient scrims for crisp HUD legibility
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.68f), Color.Transparent),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                    ),
                ),
        )

        // 2. Top HUD: Sticky OCR Pills + Reset + Cardboard OCR-only suggestion
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(top = 10.dp, start = 12.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val pills = live.ocrSignals.pills
            if (pills.isEmpty()) {
                Box(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "对准贴纸即识别 · 无色名时再对准料丝",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pills.forEach { pill ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(JadePrimaryDark.copy(alpha = 0.92f))
                                    .clickable { viewModel.dismissOcrPill(pill.id) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = pill.displayLabel,
                                    color = Color(0xFF00240C),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "清除词条",
                                    tint = Color(0xFF00240C),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .clickable { viewModel.resetSignals() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "重扫",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                        Text("重扫", color = Color.White, fontSize = 12.sp)
                    }
                }
            }

            if (live.stickerSurfaceAutoDeprioritized && !live.ocrOnlyMode) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF143521).copy(alpha = 0.88f))
                        .border(1.dp, JadePrimaryDark.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "已按标签文字优先匹配",
                        color = JadePrimaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else if (live.suggestOcrOnlyForCardboard && !live.ocrOnlyMode) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(WarnAmberDark.copy(alpha = 0.92f))
                        .clickable { viewModel.toggleOcrOnlyMode(true) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "检测到纸盒背景，点击切换「仅用文字匹配」",
                        color = Color(0xFF3D1D00),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // 3. Center Crosshair Reticle (tap to lock AE/AWB focus on filament)
        CrosshairOverlay(
            sample = live.liveSample,
            ocrOnlyMode = live.ocrOnlyMode,
            stickerSurfaceAutoDeprioritized = live.stickerSurfaceAutoDeprioritized,
            modifier = Modifier
                .align(Alignment.Center)
                .clickable { lockCenterAeAwb() },
        )

        // 4. Bottom HUD: Quick Tools + Live Top-3 Strip + Big Shutter
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Tool chips row: Torch/WB | +Second Color | OCR-only toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudPillButton(
                    icon = if (live.torchOn) SnapTapIcons.TorchOn else SnapTapIcons.TorchOff,
                    label = if (live.torchOn) "补光已开" else "补光稳色",
                    active = live.torchOn,
                    onClick = {
                        viewModel.toggleTorch()
                        lockCenterAeAwb()
                    },
                )

                val secondHex = live.secondarySample?.hexRgb
                HudPillButton(
                    icon = SnapTapIcons.DualColorDrop,
                    label = if (secondHex != null) "已取第二色 ×" else "+ 取第二色",
                    active = secondHex != null,
                    swatchDotHex = secondHex,
                    onClick = {
                        if (secondHex != null) viewModel.clearSecondColor()
                        else viewModel.captureSecondColor()
                    },
                )

                HudPillButton(
                    icon = SnapTapIcons.TextOnly,
                    label = if (live.ocrOnlyMode) "仅用文字 ✓" else "仅用文字",
                    active = live.ocrOnlyMode,
                    onClick = { viewModel.toggleOcrOnlyMode() },
                )
            }

            // Live Top-3 Preview Strip (tap #1 to jump straight to Tap-to-Write, or inspect Top 5)
            val topCandidates = live.liveCandidates
            if (topCandidates.isNotEmpty()) {
                val top1 = topCandidates.first()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF14181F).copy(alpha = 0.88f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
                        .clickable { viewModel.freezeAndOpenCandidates() }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SwatchPreview(
                        colorsRgba = top1.variant.colorsRgba,
                        colorType = top1.variant.colorType.name,
                        finish = top1.variant.finish.name,
                        alpha = top1.variant.alpha,
                        size = 38.dp,
                        cornerRadius = 8.dp,
                        showFinishTag = false,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${top1.variant.material} · ${top1.variant.nameZh.ifBlank { top1.variant.nameEn }}",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${top1.scorePercent}%",
                                color = JadePrimaryDark,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            text = top1.reasonBadge,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }

                    // Runner-up dots (#2 and #3)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        topCandidates.drop(1).take(2).forEach { runner ->
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(parseBambuRgba(runner.variant.primaryRgbaHex))
                                    .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                            )
                        }
                    }

                    // Direct 1-tap write shortcut on #1!
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(JadePrimaryDark)
                            .clickable { onStartWriteVariant(top1.variant) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "直写",
                            color = Color(0xFF00240C),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            // Shutter Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Left reset spacer / quick clear
                Box(modifier = Modifier.width(76.dp), contentAlignment = Alignment.CenterStart) {
                    if (live.ocrSignals.hasAnySignal || live.secondarySample != null) {
                        Text(
                            text = "清空",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.resetSignals() }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }

                // Big Shutter Button ("锁定匹配")
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.5.dp, Color.White, CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(JadePrimaryDark)
                        .clickable(enabled = !uiState.isLoadingCatalog) {
                            viewModel.freezeAndOpenCandidates()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "一拍",
                        color = Color(0xFF00240C),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }

                // Right shortcut: manual catalog search
                Box(modifier = Modifier.width(76.dp), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        text = "手选色卡",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { onNavigateToCatalog(viewModel.buildCatalogSearchSeed()) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    // 5. Frozen Candidate Confirmation Sheet (Top 3–5 Swatches)
    if (uiState.showCandidateSheet) {
        CandidateSheet(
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
private fun HudPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    swatchDotHex: String? = null,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (active) JadePrimaryDark.copy(alpha = 0.92f)
                else Color.Black.copy(alpha = 0.58f),
            )
            .border(
                1.dp,
                if (active) JadePrimaryDark else Color.White.copy(alpha = 0.25f),
                RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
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
                tint = if (active) Color(0xFF00240C) else Color.White,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = label,
            color = if (active) Color(0xFF00240C) else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CameraPermissionFallback(
    onRequestPermission: () -> Unit,
    onGoToCatalog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = SnapTapIcons.CameraSnap,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "开启相机，体验「一拍一碰」",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "本应用使用纯离线 OCR + 准星取色匹配官方耗材，所有识别均在本地完成，不上传任何图片。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                Text("授予相机权限")
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onGoToCatalog, modifier = Modifier.fillMaxWidth()) {
                Text("暂不开相机，直接浏览离线色卡库")
            }
        }
    }
}
