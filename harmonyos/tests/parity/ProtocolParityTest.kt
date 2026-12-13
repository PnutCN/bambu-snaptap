// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap

import com.bambusnaptap.data.CatalogData
import com.bambusnaptap.nfc.protocols.anycubic.*
import com.bambusnaptap.nfc.protocols.creality.*
import com.bambusnaptap.nfc.protocols.elegoo.*
import com.bambusnaptap.nfc.protocols.openprinttag.*
import com.bambusnaptap.nfc.protocols.opentag3d.*
import com.bambusnaptap.nfc.protocols.openspool.*
import com.bambusnaptap.nfc.protocols.qidi.*
import com.bambusnaptap.nfc.protocols.tigertag.*
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.File
import java.util.Base64

// Run in a disposable Android checkout. The Node test consumes the resulting raw bytes.
class ProtocolParityTest {
    @Test fun exportVectors() {
        val catalog = Json { ignoreUnknownKeys = true }.decodeFromString<CatalogData>(
            File(requireNotNull(System.getenv("PARITY_CATALOG"))).readText()
        )
        File(requireNotNull(System.getenv("PARITY_VECTORS"))).bufferedWriter().use { out ->
            for (v in catalog.variants) {
                fun emit(protocol: String, bytes: () -> ByteArray) {
                    val encoded = try {
                        Base64.getEncoder().encodeToString(bytes())
                    } catch (e: IllegalArgumentException) {
                        require(protocol == "qidi" && e.message == "No matching QIDI material")
                        "REJECT"
                    }
                    out.appendLine(listOf(v.id, protocol, encoded).joinToString("\t"))
                }
                emit("creality") { CrealityCfsCodec.encode(CrealityMaterialCatalog.fromVariant(v, weightG = 1000, spoolmanId = 1)) }
                emit("qidi") { QidiBoxCodec.encode(QidiMaterialCatalog.fromVariant(v)) }
                emit("anycubic") { AnycubicAceCodec.encode(AnycubicSkuCatalog.fromVariant(v, 1000)) }
                emit("elegoo") { ElegooCodec.encode(ElegooMaterialCatalog.fromVariant(v, 1000)) }
                emit("openprinttag") { OpenPrintTagCodec.encodeNdef(OpenPrintTagEngine.fromFilamentVariant(v, 1000)) }
                emit("opentag3d") { OpenTag3DCodec.encodeTlv(OpenTag3DTagEngine.fromFilamentVariant(v, 1000)) }
                emit("openspool") { OpenSpoolCodec.encodeNdef(OpenSpoolTagEngine.fromFilamentVariant(v)) }
                emit("tigertag") { TigerTagCodec.encode(TigerTagEngine.fromFilamentVariant(v, 1000)) }
            }
        }
    }
}
