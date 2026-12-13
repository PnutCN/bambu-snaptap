// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EcosystemSettingsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun defaultsAndRoundTripsAcrossSettingsWrappers() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            temporary.root.resolve("settings.preferences_pb")
        }
        val first = SettingsDataStore(store)
        assertEquals(PrinterEcosystem.AMS_COMPATIBLE, AppSettings().selectedEcosystem)
        assertEquals(PrinterEcosystem.AMS_COMPATIBLE, first.getSettings().selectedEcosystem)
        first.setTagType(TargetTagType.CUID)
        PrinterEcosystem.entries.forEach { protocol ->
            first.setSelectedEcosystem(protocol)
            val saved = SettingsDataStore(store).getSettings()
            assertEquals(protocol, saved.selectedEcosystem)
            assertEquals(TargetTagType.CUID, saved.tagType)
        }
        store.edit { it[stringPreferencesKey("selected_ecosystem")] = "unknown" }
        assertEquals(PrinterEcosystem.AMS_COMPATIBLE, first.getSettings().selectedEcosystem)
    }
}
