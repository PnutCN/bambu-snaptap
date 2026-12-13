// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openprinttag

import com.bambusnaptap.nfc.protocols.nfcv.Ndef
import com.bambusnaptap.nfc.protocols.opentag3d.rgbaBytes
import com.bambusnaptap.nfc.toHexUpper

/** Weights in grams, temperatures in °C. Unspecified properties are omitted on the wire. */
data class OpenPrintTagData(
    val materialAbbreviation: String? = null,
    val materialClass: Int = 0,
    val materialType: Int? = OpenPrintTagCodec.materialId(materialAbbreviation),
    val brandName: String? = null,
    val materialName: String? = null,
    val primaryRgbaHex: String? = null,
    val secondaryRgbaHex: List<String> = emptyList(),
    val diameterMm: Float? = null,
    val nominalWeightG: Float? = null,
    val actualWeightG: Float? = null,
    val emptyContainerWeightG: Float? = null,
    val consumedGrams: Float = 0f,
    val minHotendC: Int? = null,
    val maxHotendC: Int? = null,
    val minBedC: Int? = null,
    val maxBedC: Int? = null,
    val density: Float? = null,
    val transmissionDistance: Float? = null,
    val gtin: Long? = null,
    val tags: List<Int> = emptyList(),
) {
    val remainingWeightG get() = (actualWeightG ?: nominalWeightG)?.let { (it - consumedGrams).coerceAtLeast(0f) }

    init {
        require(materialClass in 0..65535 && (materialType == null || materialType in 0..65535))
        require(gtin == null || gtin in 0..99999999999999L)
        require(tags.size <= 16 && tags.all { it in 0..65535 })
        require(secondaryRgbaHex.size <= 5)
        require(listOfNotNull(diameterMm, nominalWeightG, actualWeightG, emptyContainerWeightG,
            consumedGrams, density, transmissionDistance).all { it.isFinite() && it >= 0 })
        require(minHotendC == null || maxHotendC == null || minHotendC <= maxHotendC)
        require(minBedC == null || maxBedC == null || minBedC <= maxBedC)
    }
}

/** https://github.com/OpenPrintTag/openprinttag-specification/tree/main/data */
object OpenPrintTagCodec {
    const val MIME = "application/vnd.openprinttag"
    private val types = ("PLA PETG TPU ABS ASA PC PCTG PP PA6 PA11 PA12 PA66 CPE TPE HIPS PHA PET PEI " +
        "PBT PVB PVA PEKK PEEK BVOH TPC PPS PPSU PVC PEBA PVDF PPA PCL PES PMMA POM PPE PS PSU TPI " +
        "SBS OBC EVA PA612").split(' ')

    internal fun materialId(abbreviation: String?) = types.indexOf(abbreviation).takeIf { it >= 0 }

    private fun String.limited(max: Int) = also { require(encodeToByteArray().size <= max) }

    private fun compact(value: Float): Number =
        if (value.toInt().toFloat() == value) value.toInt() else value

    private fun main(data: OpenPrintTagData) = with(data) {
        val fields = linkedMapOf<Int, Any?>(
            4 to gtin, 8 to materialClass, 9 to materialType, 10 to materialName?.limited(63),
            11 to brandName?.limited(31), 16 to nominalWeightG, 17 to actualWeightG,
            18 to emptyContainerWeightG, 19 to primaryRgbaHex?.rgbaBytes(),
            27 to transmissionDistance, 28 to tags.ifEmpty { null }, 29 to density, 30 to diameterMm,
            34 to minHotendC, 35 to maxHotendC, 37 to minBedC, 38 to maxBedC,
            52 to materialAbbreviation?.limited(7),
        )
        secondaryRgbaHex.forEachIndexed { i, color -> fields[20 + i] = color.rgbaBytes() }
        MinimalCbor.encode(fields.filterValues { it != null }.mapValues {
            val value = it.value
            if (value is Float) compact(value) else value
        })
    }

    fun encodePayload(data: OpenPrintTagData): ByteArray {
        val main = main(data)
        val mainOffset = 8
        // Align aux to a four-byte block in a short NDEF + TLV. Recalculate for long records.
        val minimum = mainOffset + main.size
        val start = (minimum..minimum + 8).first {
            val size = it + 32
            val recordSize = size + MIME.length + if (size < 256) 3 else 6
            val tlvHeader = if (recordSize < 255) 2 else 4
            (tlvHeader + recordSize) % 4 == 0
        }
        val payload = ByteArray(start + 32)
        MinimalCbor.encode(mapOf(0 to mainOffset, 2 to start)).copyInto(payload)
        main.copyInto(payload, mainOffset)
        // Indefinite map, consumed_weight (key 0), then break.
        val aux = byteArrayOf(0xbf.toByte(), 0) + MinimalCbor.encode(compact(data.consumedGrams)) + (-1).toByte()
        aux.copyInto(payload, start)
        return payload
    }

    fun encodeNdef(data: OpenPrintTagData) = Ndef.mime(MIME, encodePayload(data))

    fun decodeNdef(message: ByteArray) = decodePayload(message.sliceArray(Ndef.find(message, MIME).range))

    private fun Any?.integer(): Int {
        require(this is Int)
        return this
    }

    private fun Map<*, *>.number(key: Int) = get(key)?.let {
        require(it is Number)
        it.toFloat()
    }

    private fun Map<*, *>.color(key: Int) = get(key)?.let {
        require(it is ByteArray && it.size in 3..4)
        it.toHexUpper() + if (it.size == 3) "FF" else ""
    }

    private fun Map<*, *>.text(key: Int, max: Int) = get(key)?.let {
        require(it is String)
        it.limited(max)
    }

    private data class Regions(val main: Map<*, *>, val aux: Map<*, *>, val auxRange: IntRange?)

    private fun parse(payload: ByteArray): Regions {
        val metaReader = MinimalCbor.Reader(payload)
        val meta = metaReader.read()
        require(meta is Map<*, *> && metaReader.pos <= 512)
        val mainStart = meta[0]?.integer() ?: metaReader.pos
        val auxStart = meta[2]?.integer()
        require(auxStart != null || 3 !in meta)
        fun region(start: Int, sizeKey: Int, other: Int?): IntRange {
            val limit = if (other != null && other >= start) other else payload.size
            require(start in metaReader.pos until payload.size && limit <= payload.size)
            val size = meta[sizeKey]?.integer() ?: (limit - start)
            require(size in 1..(limit - start)) { "Invalid region size" }
            return start until start + size
        }
        fun section(range: IntRange): Map<*, *> {
            val map = MinimalCbor.Reader(payload, range.first, minOf(range.last + 1, range.first + 512)).read()
            require(map is Map<*, *>)
            return map
        }
        val main = section(region(mainStart, 1, auxStart))
        val auxRange = auxStart?.let { region(it, 3, mainStart) }
        if (auxRange != null) require(auxRange.last - auxRange.first >= 15)
        return Regions(main, auxRange?.let(::section) ?: emptyMap<Int, Any>(), auxRange)
    }

    fun decodePayload(payload: ByteArray): OpenPrintTagData {
        val regions = parse(payload)
        val m = regions.main
        val type = m[9]?.integer()
        val gtin = m[4]?.let {
            require(it is Long || it is Int)
            (it as Number).toLong()
        }
        return OpenPrintTagData(
            materialClass = m[8].integer(), materialType = type,
            materialAbbreviation = m.text(52, 7) ?: type?.let(types::getOrNull),
            brandName = m.text(11, 31), materialName = m.text(10, 63),
            primaryRgbaHex = m.color(19), secondaryRgbaHex = (20..24).mapNotNull { m.color(it) },
            diameterMm = m.number(30), nominalWeightG = m.number(16), actualWeightG = m.number(17),
            emptyContainerWeightG = m.number(18), consumedGrams = regions.aux.number(0) ?: 0f,
            minHotendC = m[34]?.integer(), maxHotendC = m[35]?.integer(),
            minBedC = m[37]?.integer(), maxBedC = m[38]?.integer(),
            density = m.number(29), transmissionDistance = m.number(27), gtin = gtin,
            tags = m[28]?.let { values ->
                require(values is List<*>)
                values.map { it.integer() }
            }.orEmpty(),
        )
    }

    internal fun withConsumed(payload: ByteArray, consumed: Float): ByteArray {
        require(consumed.isFinite() && consumed >= 0)
        val regions = parse(payload)
        val range = requireNotNull(regions.auxRange) { "No auxiliary region" }
        val bytes = MinimalCbor.Reader(payload, range.first, range.last + 1)
            .replaceMapValue(0, compact(consumed))
        require(bytes.size <= minOf(512, range.last - range.first + 1)) { "Auxiliary region full" }
        return payload.copyOf().also { bytes.copyInto(it, range.first) }
    }
}
