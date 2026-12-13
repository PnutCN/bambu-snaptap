// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import com.bambusnaptap.data.CatalogData
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicAceCodec
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicSkuCatalog
import com.bambusnaptap.nfc.protocols.elegoo.ElegooCodec
import com.bambusnaptap.nfc.protocols.elegoo.ElegooMaterialCatalog
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class FilamentMappingTest {
    @Test fun allBundledVariantsRoundTripThroughBothProtocols() {
        val file = File("src/main/assets/rfid/catalog.json")
        assumeTrue("Optional catalog cache unavailable", file.isFile)
        val json = Json { ignoreUnknownKeys = true }
        val catalog = json.decodeFromString(CatalogData.serializer(), file.readText())
        assertTrue(catalog.variants.isNotEmpty())
        for (variant in catalog.variants) {
            val ace = AnycubicSkuCatalog.fromVariant(variant)
            assertEquals(variant.id, ace, AnycubicAceCodec.decode(AnycubicAceCodec.encode(ace)))
            val elegoo = ElegooMaterialCatalog.fromVariant(variant)
            assertEquals(variant.id, elegoo, ElegooCodec.decode(ElegooCodec.encode(elegoo)))
        }
    }
}
