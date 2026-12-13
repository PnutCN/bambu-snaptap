/*
 * Copyright 2026 Bambu SnapTap Contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */
package com.bambusnaptap.data

import android.content.Context
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.snapTapDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bambu_snaptap_settings"
)

enum class TargetTagType {
    /** Hardware write-once Block 0 FUID tag (default, recommended; always writes 87 87 87). */
    FUID,

    /** Gen 2 CUID tag (experimental; switchable access-bit mode, default 8F 07 87). */
    CUID,
}

enum class CuidAccessMode(val bytesHex: String) {
    /** Experimental reusable mode (Tag-Guide#21): Data R A|B W never; Trailer Key A W all, Key B auth disabled. */
    REUSABLE_8F0787("8F0787"),

    /** Software full-lock mode (OTP-like on spec-compliant CUID): Data R A|B W never; Trailer W never. */
    FULL_LOCK_07878F("07878F"),

    /** Bambu original ACL control mode: Data R A|B W never; Trailer ACL W B, Key B auth enabled. */
    ORIGINAL_878787("878787"),
}

data class AppSettings(
    val tagType: TargetTagType = TargetTagType.FUID,
    val cuidAccessMode: CuidAccessMode = CuidAccessMode.REUSABLE_8F0787,
    val confirmFullLockCuid: Boolean = true,
    val defaultTagCount: Int = 2,
    val allowSameSpoolMirror: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val torchDefaultOn: Boolean = false,
    val unsupportedMifareHardware: Boolean = false,
    val selectedEcosystem: PrinterEcosystem = PrinterEcosystem.AMS_COMPATIBLE,
) {
    /** Effective 3-byte MIFARE access-bit hex written to Sector Trailers (GPB is always 0x69). */
    val effectiveAccessModeHex: String
        get() = when (tagType) {
            TargetTagType.FUID -> "878787"
            TargetTagType.CUID -> cuidAccessMode.bytesHex
        }
}

class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.snapTapDataStore)

    val settingsFlow: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            selectedEcosystem = PrinterEcosystem.fromId(prefs[KEY_ECOSYSTEM]),
            tagType = prefs[KEY_TAG_TYPE]
                ?.let { runCatching { TargetTagType.valueOf(it) }.getOrNull() }
                ?: TargetTagType.FUID,
            cuidAccessMode = prefs[KEY_CUID_ACCESS_MODE]
                ?.let { runCatching { CuidAccessMode.valueOf(it) }.getOrNull() }
                ?: CuidAccessMode.REUSABLE_8F0787,
            confirmFullLockCuid = prefs[KEY_CONFIRM_FULL_LOCK_CUID] ?: true,
            defaultTagCount = (prefs[KEY_DEFAULT_TAG_COUNT] ?: 2).coerceIn(1, 2),
            allowSameSpoolMirror = prefs[KEY_ALLOW_SAME_SPOOL_MIRROR] ?: false,
            hapticsEnabled = prefs[KEY_HAPTICS_ENABLED] ?: true,
            soundEnabled = prefs[KEY_SOUND_ENABLED] ?: true,
            torchDefaultOn = prefs[KEY_TORCH_DEFAULT_ON] ?: false,
            unsupportedMifareHardware = prefs[KEY_UNSUPPORTED_MIFARE_HW] ?: false,
        )
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun setSelectedEcosystem(ecosystem: PrinterEcosystem) {
        dataStore.edit { it[KEY_ECOSYSTEM] = ecosystem.id }
    }

    suspend fun setTagType(tagType: TargetTagType) {
        dataStore.edit { it[KEY_TAG_TYPE] = tagType.name }
    }

    suspend fun setCuidAccessMode(mode: CuidAccessMode) {
        dataStore.edit { it[KEY_CUID_ACCESS_MODE] = mode.name }
    }

    suspend fun setConfirmFullLockCuid(enabled: Boolean) {
        dataStore.edit { it[KEY_CONFIRM_FULL_LOCK_CUID] = enabled }
    }

    suspend fun setDefaultTagCount(count: Int) {
        dataStore.edit { it[KEY_DEFAULT_TAG_COUNT] = count.coerceIn(1, 2) }
    }

    suspend fun setAllowSameSpoolMirror(enabled: Boolean) {
        dataStore.edit { it[KEY_ALLOW_SAME_SPOOL_MIRROR] = enabled }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_HAPTICS_ENABLED] = enabled }
    }

    suspend fun setSoundEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SOUND_ENABLED] = enabled }
    }

    suspend fun setTorchDefaultOn(enabled: Boolean) {
        dataStore.edit { it[KEY_TORCH_DEFAULT_ON] = enabled }
    }

    suspend fun setUnsupportedMifareHardware(unsupported: Boolean) {
        dataStore.edit { it[KEY_UNSUPPORTED_MIFARE_HW] = unsupported }
    }

    private companion object {
        val KEY_ECOSYSTEM = stringPreferencesKey("selected_ecosystem")
        val KEY_TAG_TYPE = stringPreferencesKey("tag_type")
        val KEY_CUID_ACCESS_MODE = stringPreferencesKey("cuid_access_mode")
        val KEY_CONFIRM_FULL_LOCK_CUID = booleanPreferencesKey("confirm_full_lock_cuid")
        val KEY_DEFAULT_TAG_COUNT = intPreferencesKey("default_tag_count")
        val KEY_ALLOW_SAME_SPOOL_MIRROR = booleanPreferencesKey("allow_same_spool_mirror")
        val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val KEY_SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val KEY_TORCH_DEFAULT_ON = booleanPreferencesKey("torch_default_on")
        val KEY_UNSUPPORTED_MIFARE_HW = booleanPreferencesKey("unsupported_mifare_hardware")
    }
}
