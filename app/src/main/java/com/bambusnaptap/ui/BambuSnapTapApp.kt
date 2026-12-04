package com.bambusnaptap.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bambusnaptap.AppContainer
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.nfc.NfcHardwareSupport
import com.bambusnaptap.ui.catalog.CatalogScreen
import com.bambusnaptap.ui.catalog.CatalogViewModel
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.inspector.InspectorScreen
import com.bambusnaptap.ui.inspector.InspectorViewModel
import com.bambusnaptap.ui.ledger.LedgerScreen
import com.bambusnaptap.ui.ledger.LedgerViewModel
import com.bambusnaptap.ui.settings.SettingsScreen
import com.bambusnaptap.ui.settings.SettingsViewModel
import com.bambusnaptap.ui.snap.SnapScreen
import com.bambusnaptap.ui.snap.SnapViewModel
import com.bambusnaptap.ui.theme.DangerRed
import com.bambusnaptap.ui.theme.DangerRedBg
import com.bambusnaptap.ui.theme.WarnAmber
import com.bambusnaptap.ui.theme.WarnAmberBg
import com.bambusnaptap.ui.write.TapWriteSheet
import com.bambusnaptap.ui.write.TapWriteViewModel

enum class MainTab(
    val label: String,
    val title: String,
    val icon: ImageVector,
) {
    SNAP("一拍", "一拍匹配", SnapTapIcons.CameraSnap),
    CATALOG("色卡", "离线色卡库", SnapTapIcons.PaletteCatalog),
    INSPECTOR("读卡", "标签查验与擦除", SnapTapIcons.NfcWave),
    LEDGER("台账", "料卷与 UID 台账", SnapTapIcons.SpoolLedger),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BambuSnapTapApp(
    container: AppContainer,
    activity: Activity,
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
) {
    val snapViewModel: SnapViewModel = viewModel(factory = SnapViewModel.Factory(container))
    val catalogViewModel: CatalogViewModel = viewModel(factory = CatalogViewModel.Factory(container))
    val tapWriteViewModel: TapWriteViewModel = viewModel(factory = TapWriteViewModel.Factory(container))
    val inspectorViewModel: InspectorViewModel = viewModel(factory = InspectorViewModel.Factory(container))
    val ledgerViewModel: LedgerViewModel = viewModel(factory = LedgerViewModel.Factory(container))
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(container))

    val settings by container.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
    val tapWriteState by tapWriteViewModel.uiState.collectAsStateWithLifecycle()

    // Camera-first cold start (falls back gracefully inside SnapScreen if permission denied)
    var currentTab by rememberSaveable { mutableStateOf(MainTab.SNAP) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var nfcSupport by remember {
        mutableStateOf(
            container.nfcController.checkHardwareSupport(
                context = context,
                cachedUnsupportedHardware = settings.unsupportedMifareHardware,
            ),
        )
    }

    LaunchedEffect(settings.unsupportedMifareHardware) {
        nfcSupport = container.nfcController.checkHardwareSupport(
            context = context,
            cachedUnsupportedHardware = settings.unsupportedMifareHardware,
        )
    }

    // Lifecycle-scoped foreground-only NFC ReaderMode:
    // Active ONLY when TapWriteSheet is open OR InspectorScreen is foregrounded!
    val nfcReaderNeeded = tapWriteState.isOpen || (currentTab == MainTab.INSPECTOR && !showSettings)

    DisposableEffect(activity, lifecycleOwner, nfcReaderNeeded, settings.unsupportedMifareHardware) {
        fun syncReaderMode(resumed: Boolean) {
            nfcSupport = container.nfcController.checkHardwareSupport(
                context = context,
                cachedUnsupportedHardware = settings.unsupportedMifareHardware,
            )
            if (resumed && nfcReaderNeeded && nfcSupport != NfcHardwareSupport.NO_NFC_HARDWARE &&
                nfcSupport != NfcHardwareSupport.NFC_DISABLED
            ) {
                container.nfcController.enableReaderMode(activity) { event ->
                    if (tapWriteViewModel.uiState.value.isOpen) {
                        tapWriteViewModel.onTagEvent(event)
                    } else {
                        inspectorViewModel.onTagEvent(event)
                    }
                }
            } else {
                container.nfcController.disableReaderMode(activity)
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
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            container.nfcController.disableReaderMode(activity)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (showSettings) "设置" else currentTab.title,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    if (showSettings) {
                        IconButton(onClick = { showSettings = false }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                actions = {
                    if (!showSettings) {
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "设置")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!showSettings) {
                NavigationBar {
                    MainTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(22.dp),
                                )
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // Non-blocking NFC capability banner (never warns falsely on UNCONFIRMED_UNTIL_TAP!)
            NfcHardwareGuardBanner(
                support = nfcSupport,
                onOpenNfcSettings = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                    }
                },
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                            SnapScreen(
                                viewModel = snapViewModel,
                                hasCameraPermission = hasCameraPermission,
                                isScreenActive = !tapWriteState.isOpen,
                                onRequestCameraPermission = onRequestCameraPermission,
                                onNavigateToCatalog = { seed ->
                                    if (seed.isNotBlank()) catalogViewModel.setQuery(seed)
                                    currentTab = MainTab.CATALOG
                                },
                                onStartWriteVariant = { variant ->
                                    tapWriteViewModel.openForVariant(variant)
                                },
                            )
                        }

                        MainTab.CATALOG -> {
                            CatalogScreen(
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
                                onWriteAnotherSpool = { variant ->
                                    tapWriteViewModel.openForVariant(variant)
                                },
                                onTopUpSecondTag = { spoolId, variant ->
                                    tapWriteViewModel.openForSecondTagTopUp(spoolId, variant)
                                },
                            )
                        }
                    }
                }
            }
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
        )
    }
}

@Composable
private fun NfcHardwareGuardBanner(
    support: NfcHardwareSupport,
    onOpenNfcSettings: () -> Unit,
) {
    when (support) {
        NfcHardwareSupport.NFC_DISABLED -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(WarnAmberBg)
                    .clickable(onClick = onOpenNfcSettings)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "NFC 未开启 · 点此前往系统设置打开",
                    color = WarnAmber,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "去打开 →",
                    color = WarnAmber,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DangerRedBg)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "当前手机硬件不支持 MIFARE Classic 1K 写卡（仅可浏览目录与拍照识别）",
                    color = DangerRed,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        NfcHardwareSupport.NO_NFC_HARDWARE -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "当前设备无 NFC 模块（仅可浏览色卡与拍照识别）",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        NfcHardwareSupport.CONFIRMED_MIFARE,
        NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP,
        -> Unit
    }
}
