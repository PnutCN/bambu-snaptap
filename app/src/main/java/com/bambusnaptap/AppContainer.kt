package com.bambusnaptap

import android.content.Context
import com.bambusnaptap.data.AppSettings
import com.bambusnaptap.data.CatalogRepository
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.Data48Dump
import com.bambusnaptap.data.DumpStore
import com.bambusnaptap.data.SettingsDataStore
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.data.db.AppDatabase
import com.bambusnaptap.domain.FilamentMatcher
import com.bambusnaptap.domain.UidAllocator
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidWipeEngine
import com.bambusnaptap.nfc.MifareWriteEngine
import com.bambusnaptap.nfc.NfcController
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WritePayload
import com.bambusnaptap.ui.components.FeedbackController

/**
 * Lightweight manual dependency injection container (zero Dagger/Hilt runtime overhead).
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val catalogRepository: CatalogRepository by lazy { CatalogRepository(appContext) }
    val dumpStore: DumpStore by lazy { DumpStore(appContext) }
    val database: AppDatabase by lazy { AppDatabase.create(appContext) }
    val settingsDataStore: SettingsDataStore by lazy { SettingsDataStore(appContext) }

    val filamentMatcher: FilamentMatcher by lazy { FilamentMatcher() }
    val uidAllocator: UidAllocator by lazy {
        UidAllocator(catalogRepository = catalogRepository, dao = database.spoolLedgerDao())
    }

    val nfcController: NfcController by lazy { NfcController() }
    val cuidWipeEngine: CuidWipeEngine by lazy { CuidWipeEngine() }
    val mifareWriteEngine: MifareWriteEngine by lazy { MifareWriteEngine(cuidWipeEngine) }
    val feedbackController: FeedbackController by lazy { FeedbackController(appContext) }
}

// Explicit mapping bridges between data.SettingsDataStore enums and nfc.NfcModels enums

fun TargetTagType.toNfcTagType(): TagTargetType = when (this) {
    TargetTagType.FUID -> TagTargetType.FUID
    TargetTagType.CUID -> TagTargetType.CUID
}

fun CuidAccessMode.toNfcAccessMode(): AccessBitMode = when (this) {
    CuidAccessMode.REUSABLE_8F0787 -> AccessBitMode.CUID_REUSABLE_8F0787
    CuidAccessMode.FULL_LOCK_07878F -> AccessBitMode.CUID_FULL_LOCK_07878F
    CuidAccessMode.ORIGINAL_878787 -> AccessBitMode.BAMBU_ORIGINAL_878787
}

fun AppSettings.effectiveNfcAccessMode(): AccessBitMode =
    AccessBitMode.effectiveMode(tagType.toNfcTagType(), cuidAccessMode.toNfcAccessMode())

fun Data48Dump.toWritePayload(): WritePayload =
    WritePayload(dumpIndex = dumpIndex, data48Blocks = rawBytes768)

fun accessModeShortLabel(tagType: TagTargetType, mode: AccessBitMode): String = when {
    tagType == TagTargetType.FUID -> "FUID · 87 87 87 (推荐)"
    mode == AccessBitMode.CUID_REUSABLE_8F0787 -> "CUID · 8F 07 87 (实验可复写)"
    mode == AccessBitMode.CUID_FULL_LOCK_07878F -> "CUID · 07 87 8F (逻辑全锁)"
    else -> "CUID · 87 87 87 (原厂对照)"
}
