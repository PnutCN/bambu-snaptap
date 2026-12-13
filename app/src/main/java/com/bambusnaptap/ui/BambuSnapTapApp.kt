package com.bambusnaptap.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.nfc.NfcController
import com.bambusnaptap.nfc.NfcHardwareSupport
import com.bambusnaptap.nfc.protocols.ProtocolAdapter
import com.bambusnaptap.nfc.protocols.ProtocolAdapterRegistry
import com.bambusnaptap.nfc.protocols.ProtocolHandler
import com.bambusnaptap.nfc.protocols.TagChipFamily
import com.bambusnaptap.ui.catalog.CatalogScreen
import com.bambusnaptap.ui.catalog.CatalogViewModel
import com.bambusnaptap.ui.components.HarmonyCircularIconButton
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.inspector.InspectorScreen
import com.bambusnaptap.ui.inspector.InspectorViewModel
import com.bambusnaptap.ui.ledger.LedgerScreen
import com.bambusnaptap.ui.ledger.LedgerViewModel
import com.bambusnaptap.ui.settings.SettingsScreen
import com.bambusnaptap.ui.settings.SettingsViewModel
import com.bambusnaptap.ui.snap.SnapScreen
import com.bambusnaptap.ui.snap.SnapViewModel
import com.bambusnaptap.ui.theme.HarmonyDarkColors
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.write.TapWriteSheet
import com.bambusnaptap.ui.write.TapWriteViewModel

enum class MainTab(
    @StringRes val labelRes: Int,
    @StringRes val titleRes: Int,
    val icon: ImageVector,
) {
    SNAP(R.string.tab_snap, R.string.title_snap, SnapTapIcons.CameraSnap),
    CATALOG(R.string.tab_catalog, R.string.title_catalog, SnapTapIcons.PaletteCatalog),
    INSPECTOR(R.string.tab_inspector, R.string.title_inspector, SnapTapIcons.NfcWave),
    LEDGER(R.string.tab_ledger, R.string.title_ledger, SnapTapIcons.SpoolLedger),
}

@Composable
fun BambuSnapTapApp(
    container: AppContainer,
    activity: Activity,
    hasCameraPermission: Boolean,
    isCameraPermissionPermanentlyDenied: Boolean,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onImmersiveDarkChromeChanged: (Boolean) -> Unit,
) {
    val snapViewModel: SnapViewModel = viewModel(factory = SnapViewModel.Factory(container))
    val catalogViewModel: CatalogViewModel = viewModel(factory = CatalogViewModel.Factory(container))
    val tapWriteViewModel: TapWriteViewModel = viewModel(factory = TapWriteViewModel.Factory(container))
    val inspectorViewModel: InspectorViewModel = viewModel(factory = InspectorViewModel.Factory(container))
    val ledgerViewModel: LedgerViewModel = viewModel(factory = LedgerViewModel.Factory(container))
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(container))

    val savedSettings by container.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val settings = savedSettings ?: AppSettings()
    val tapWriteState by tapWriteViewModel.uiState.collectAsStateWithLifecycle()

    // Camera-first cold start (falls back gracefully inside SnapScreen if permission denied)
    var currentTab by rememberSaveable { mutableStateOf(MainTab.SNAP) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = HarmonyTheme.colors

    val isFullBleedCamera = !showSettings && currentTab == MainTab.SNAP && hasCameraPermission

    // Sync system status/navigation bar icon polarity with MainActivity (Bug #6)
    LaunchedEffect(isFullBleedCamera) {
        onImmersiveDarkChromeChanged(isFullBleedCamera)
    }

    // Bug #7 Fix & HarmonyOS 2.1.1.1: System Back from Settings returns to the active tab
    BackHandler(enabled = showSettings) {
        showSettings = false
    }

    // Bug #15 Fix: Auto-cancel armed wipe/restore whenever leaving the Inspector tab or opening Settings
    LaunchedEffect(currentTab, showSettings) {
        if (showSettings || currentTab != MainTab.INSPECTOR) {
            inspectorViewModel.onLeaveInspectorTab()
        }
    }

    val writing = tapWriteState.isOpen
    val ecosystem = if (writing) tapWriteState.settings.selectedEcosystem else settings.selectedEcosystem
    val handler = ProtocolAdapterRegistry.default[ecosystem]
    val cachedClassicFailure = ecosystem.requiresMifareClassic && settings.unsupportedMifareHardware
    fun hardwareSupport(): NfcHardwareSupport {
        val support = container.nfcController.checkHardwareSupport(context)
        return if (cachedClassicFailure && support != NfcHardwareSupport.NO_NFC_HARDWARE &&
            support != NfcHardwareSupport.NFC_DISABLED
        ) NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE else support
    }
    var nfcSupport by remember { mutableStateOf(hardwareSupport()) }

    // Do not arm a reader until the saved protocol is known. Never fall back to AMS for a missing adapter.
    val nfcReaderNeeded = savedSettings != null && handler != null && !tapWriteState.choosingEcosystem &&
        (if (writing) !ecosystem.isReadOnlyOnStockFirmware else currentTab == MainTab.INSPECTOR && !showSettings)

    DisposableEffect(activity, lifecycleOwner, nfcReaderNeeded, cachedClassicFailure, ecosystem, writing) {
        fun syncReaderMode(resumed: Boolean) {
            nfcSupport = hardwareSupport()
            if (!resumed || !nfcReaderNeeded || nfcSupport == NfcHardwareSupport.NO_NFC_HARDWARE ||
                nfcSupport == NfcHardwareSupport.NFC_DISABLED
            ) {
                container.nfcController.disableReaderMode(activity)
                return
            }
            when (handler) {
                ProtocolHandler.Ams -> container.nfcController.enableReaderMode(activity) { event ->
                    if (writing) tapWriteViewModel.onTagEvent(event) else inspectorViewModel.onTagEvent(event)
                }
                is ProtocolAdapter -> {
                    // Pass the original Android Tag to the adapter. NDEF adapters need platform discovery.
                    val technology = if (ecosystem.chipFamily == TagChipFamily.ISO_15693_NFCV) {
                        NfcAdapter.FLAG_READER_NFC_V
                    } else {
                        NfcAdapter.FLAG_READER_NFC_A
                    }
                    val options = Bundle().apply {
                        putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, NfcController.PRESENCE_CHECK_DELAY_MS)
                    }
                    NfcAdapter.getDefaultAdapter(activity)?.enableReaderMode(
                        activity,
                        { tag ->
                            if (writing) tapWriteViewModel.onProtocolTag(ecosystem, tag)
                            else inspectorViewModel.onProtocolTag(ecosystem, tag)
                        },
                        technology or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                        options,
                    )
                }
            }
        }

        val isCurrentlyResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        syncReaderMode(isCurrentlyResumed)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> syncReaderMode(true)
                Lifecycle.Event.ON_PAUSE -> container.nfcController.disableReaderMode(activity)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        // Bug #13 Fix: React immediately when user toggles NFC in HyperOS Control Center
        val nfcStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) {
                    val state = intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, NfcAdapter.STATE_OFF)
                    if (state == NfcAdapter.STATE_ON || state == NfcAdapter.STATE_OFF) {
                        val resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        syncReaderMode(resumed)
                    }
                }
            }
        }
        val filter = IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
        runCatching {
            ContextCompat.registerReceiver(
                context,
                nfcStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { context.unregisterReceiver(nfcStateReceiver) }
            container.nfcController.disableReaderMode(activity)
        }
    }

    val openNfcSettings: () -> Unit = {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullBleedCamera) Color.Black else colors.canvas),
    ) {
        // HarmonyOS NEXT Flat Title Bar (hidden ONLY on full-bleed camera Snap tab where ⚙️ floats in-viewfinder!)
        if (!isFullBleedCamera) {
            HarmonyTitleBar(
                title = stringResource(if (showSettings) R.string.title_settings else currentTab.titleRes),
                isSubPage = showSettings,
                onBack = { showSettings = false },
                onOpenSettings = { showSettings = true },
            )
            NfcHardwareGuardBanner(
                support = nfcSupport,
                onOpenNfcSettings = openNfcSettings,
            )
        }

        // Main Content Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (showSettings) {
                SettingsScreen(
                    viewModel = settingsViewModel,
                    nfcHardwareSupport = nfcSupport,
                    onRefreshNfcSupport = {
                        nfcSupport = container.nfcController.checkHardwareSupport(
                            context = context,
                            cachedUnsupportedHardware = false,
                        )
                    },
                )
            } else {
                when (currentTab) {
                    MainTab.SNAP -> {
                        val cameraNfcBanner: (@Composable () -> Unit)? = if (
                            isFullBleedCamera &&
                            nfcSupport != NfcHardwareSupport.CONFIRMED_MIFARE &&
                            nfcSupport != NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP
                        ) {
                            {
                                NfcHardwareGuardBanner(
                                    support = nfcSupport,
                                    onOpenNfcSettings = openNfcSettings,
                                    floatingOnCamera = true,
                                )
                            }
                        } else {
                            null
                        }
                        SnapScreen(
                            ecosystem = settings.selectedEcosystem,
                            viewModel = snapViewModel,
                            hasCameraPermission = hasCameraPermission,
                            isCameraPermissionPermanentlyDenied = isCameraPermissionPermanentlyDenied,
                            isScreenActive = !tapWriteState.isOpen,
                            onRequestCameraPermission = onRequestCameraPermission,
                            onOpenAppSettings = onOpenAppSettings,
                            onOpenSettings = { showSettings = true },
                            onNavigateToCatalog = { seed ->
                                if (!seed.isEmpty) {
                                    catalogViewModel.applySnapSeed(seed)
                                }
                                currentTab = MainTab.CATALOG
                            },
                            onStartWriteVariant = { variant ->
                                tapWriteViewModel.openForVariant(variant)
                            },
                            nfcBanner = cameraNfcBanner,
                        )
                    }

                    MainTab.CATALOG -> {
                        CatalogScreen(
                            ecosystem = settings.selectedEcosystem,
                            viewModel = catalogViewModel,
                            onSelectVariant = { variant ->
                                tapWriteViewModel.openForVariant(variant)
                            },
                        )
                    }

                    MainTab.INSPECTOR -> {
                        InspectorScreen(
                            viewModel = inspectorViewModel,
                            onCloneVariantToNewTag = { variant ->
                                tapWriteViewModel.openForVariant(variant)
                            },
                        )
                    }

                    MainTab.LEDGER -> {
                        LedgerScreen(
                            viewModel = ledgerViewModel,
                            onWriteAnotherSpool = { variant, protocol ->
                                tapWriteViewModel.openForVariant(variant, protocol)
                            },
                            onTopUpSecondTag = { spoolId, variant ->
                                tapWriteViewModel.openForSecondTagTopUp(spoolId, variant)
                            },
                        )
                    }
                }
            }
        }

        // HarmonyOS NEXT Flat 56dp BottomTab (hidden on sub-page Settings; dark OLED bar on full-bleed camera)
        if (!showSettings) {
            HarmonyBottomTabBar(
                currentTab = currentTab,
                darkCameraSurface = isFullBleedCamera,
                onSelectTab = { currentTab = it },
            )
        }
    }

    // Modal Tap-to-Write Sheet (accessible from Snap, Catalog, Inspector, and Ledger)
    if (tapWriteState.isOpen) {
        TapWriteSheet(
            viewModel = tapWriteViewModel,
            onGoToLedger = {
                showSettings = false
                currentTab = MainTab.LEDGER
            },
            onSnapNextSpool = {
                showSettings = false
                snapViewModel.resetForNextSpool()
                currentTab = MainTab.SNAP
            },
            onCompletedSpoolClosed = {
                // APP-P0-1 Fix: Clear previous spool's sticky OCR pills after completing a spool write
                snapViewModel.resetForNextSpool()
            },
        )
    }
}

/**
 * HarmonyOS NEXT Flat `56dp` Title Bar (`titlebar-0000001929842344.md`):
 * - Seamless canvas background (`0dp` elevation), `16dp` outer horizontal padding
 * - Root tabs: `Title_M 24sp Bold` + circular `40dp` Settings icon button (`48dp` touch target)
 * - Sub-page (Settings): circular `40dp` Back icon button + `Title_S 20sp Bold`
 */
@Composable
private fun HarmonyTitleBar(
    title: String,
    isSubPage: Boolean,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .statusBarsPadding()
            .height(56.dp)
            .padding(start = if (isSubPage) 8.dp else 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSubPage) {
            HarmonyCircularIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.cd_back),
                onClick = onBack,
            )
            Spacer(Modifier.width(4.dp))
        }

        Text(
            text = title,
            style = if (isSubPage) {
                MaterialTheme.typography.headlineSmall
            } else {
                MaterialTheme.typography.headlineMedium
            },
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (!isSubPage) {
            HarmonyCircularIconButton(
                icon = Icons.Default.Settings,
                contentDescription = stringResource(R.string.cd_settings),
                onClick = onOpenSettings,
            )
        }
    }
}

/**
 * HarmonyOS NEXT Flat `56dp` BottomTab (`bottomtab-0000001929842352.md`):
 * - `24dp` icons + `10sp` labels, clean `0.5dp` hairline top divider, zero Material pill bubbles
 * - Adapts seamlessly to dark OLED surface on the full-bleed camera tab
 */
@Composable
private fun HarmonyBottomTabBar(
    currentTab: MainTab,
    darkCameraSurface: Boolean,
    onSelectTab: (MainTab) -> Unit,
) {
    val colors = HarmonyTheme.colors
    val barBg = if (darkCameraSurface) Color(0xFF0E1012) else colors.canvas
    val dividerColor = if (darkCameraSurface) HarmonyDarkColors.cameraGlassBorder else colors.divider
    val activeTint = if (darkCameraSurface) HarmonyDarkColors.brand else colors.brand
    val inactiveTint = if (darkCameraSurface) Color.White.copy(alpha = 0.62f) else colors.textSecondary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(barBg)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainTab.entries.forEach { tab ->
                val selected = currentTab == tab
                val tint = if (selected) activeTint else inactiveTint
                val label = stringResource(tab.labelRes)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = label,
                        tint = tint,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun NfcHardwareGuardBanner(
    support: NfcHardwareSupport,
    onOpenNfcSettings: () -> Unit,
    floatingOnCamera: Boolean = false,
) {
    val colors = HarmonyTheme.colors
    val shapeMod = if (floatingOnCamera) Modifier.clip(RoundedCornerShape(14.dp)) else Modifier
    when (support) {
        NfcHardwareSupport.NFC_DISABLED -> {
            val bg = if (floatingOnCamera) HarmonyDarkColors.cameraCardBg else colors.alertTint
            val fg = if (floatingOnCamera) HarmonyDarkColors.alertText else colors.alertText
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(shapeMod)
                    .background(bg)
                    .clickable(onClick = onOpenNfcSettings)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.nfc_banner_disabled),
                    color = fg,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.nfc_banner_open_action),
                    color = fg,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE -> {
            val bg = if (floatingOnCamera) HarmonyDarkColors.cameraCardBg else colors.warningTint
            val fg = if (floatingOnCamera) HarmonyDarkColors.warningText else colors.warningText
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(shapeMod)
                    .background(bg)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    text = stringResource(R.string.nfc_banner_unsupported_mifare),
                    color = fg,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        NfcHardwareSupport.NO_NFC_HARDWARE -> {
            val bg = if (floatingOnCamera) HarmonyDarkColors.cameraCardBg else colors.controlFill
            val fg = if (floatingOnCamera) Color.White.copy(alpha = 0.85f) else colors.textSecondary
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(shapeMod)
                    .background(bg)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.nfc_banner_no_hardware),
                    color = fg,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        NfcHardwareSupport.CONFIRMED_MIFARE,
        NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP,
        -> Unit
    }
}
