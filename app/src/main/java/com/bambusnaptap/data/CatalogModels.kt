/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

@Serializable
enum class FinishType(val displayZh: String, val displayEn: String) {
    @SerialName("basic") BASIC("基础", "Basic"),
    @SerialName("matte") MATTE("哑光", "Matte"),
    @SerialName("silk") SILK("丝绸", "Silk"),
    @SerialName("metal") METAL("金属", "Metal"),
    @SerialName("sparkle") SPARKLE("闪粉", "Sparkle"),
    @SerialName("galaxy") GALAXY("银河", "Galaxy"),
    @SerialName("marble") MARBLE("大理石", "Marble"),
    @SerialName("wood") WOOD("木质", "Wood"),
    @SerialName("glow") GLOW("夜光", "Glow"),
    @SerialName("translucent") TRANSLUCENT("半透", "Translucent"),
    @SerialName("cf") CF("碳纤", "CF"),
    @SerialName("gf") GF("玻纤", "GF"),
    @SerialName("aero") AERO("发泡轻质", "Aero"),
    @SerialName("tough") TOUGH("增强韧性", "Tough"),
    @SerialName("support") SUPPORT("支撑", "Support"),
    @SerialName("flexible") FLEXIBLE("弹性", "Flexible"),
}

@Serializable
enum class ColorType {
    @SerialName("solid") SOLID,
    @SerialName("dual") DUAL,
    @SerialName("multi") MULTI,
    @SerialName("gradient") GRADIENT,
    @SerialName("translucent") TRANSLUCENT,
    @SerialName("clear") CLEAR,
}

data class LabColor(
    val l: Double,
    val a: Double,
    val b: Double,
)

/**
 * Compact 4-tuple serialized in catalog.json as [dumpIndex, uidHex, trayGroupId, weightG].
 * - Bundled dumps have dumpIndex >= 0 and trayGroupId >= 1.
 * - Locally imported genuine dumps have dumpIndex == [DumpStore.IMPORTED_DUMP_INDEX] (-1)
 *   and trayGroupId <= -1.
 */
@Serializable(with = DumpEntrySerializer::class)
data class DumpEntry(
    val dumpIndex: Int,
    val uidHex: String,
    val trayGroupId: Int,
    val weightG: Int,
) {
    val isUserImported: Boolean
        get() = dumpIndex == DumpStore.IMPORTED_DUMP_INDEX
}

object DumpEntrySerializer : KSerializer<DumpEntry> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("DumpEntry")

    override fun deserialize(decoder: Decoder): DumpEntry {
        val jsonDecoder = decoder as? JsonDecoder
            ?: error("DumpEntrySerializer requires JsonDecoder")
        val arr = jsonDecoder.decodeJsonElement().jsonArray
        require(arr.size >= 4) { "DumpEntry tuple requires 4 elements, got ${arr.size}" }
        return DumpEntry(
            dumpIndex = arr[0].jsonPrimitive.int,
            uidHex = arr[1].jsonPrimitive.content.uppercase(),
            trayGroupId = arr[2].jsonPrimitive.int,
            weightG = arr[3].jsonPrimitive.int,
        )
    }

    override fun serialize(encoder: Encoder, value: DumpEntry) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: error("DumpEntrySerializer requires JsonEncoder")
        jsonEncoder.encodeJsonElement(
            JsonArray(
                listOf(
                    JsonPrimitive(value.dumpIndex),
                    JsonPrimitive(value.uidHex.uppercase()),
                    JsonPrimitive(value.trayGroupId),
                    JsonPrimitive(value.weightG),
                )
            )
        )
    }
}

@Serializable
data class FilamentVariant(
    val id: String,
    val category: String,
    val material: String,
    val materialIds: List<String> = emptyList(),
    val variantIds: List<String> = emptyList(),
    val filamentCode: String? = null,
    val nameEn: String,
    val nameZh: String,
    val aliases: List<String> = emptyList(),
    val finish: FinishType = FinishType.BASIC,
    val colorType: ColorType = ColorType.SOLID,
    val colorsRgba: List<String>,
    val colorsLab: List<List<Double>>,
    val colorsLabComposited: List<List<Double>>? = null,
    val alpha: Int = 255,
    val minHotendC: Int = 190,
    val maxHotendC: Int = 230,
    val bedTempC: Int = 55,
    val diameterMm: Double = 1.75,
    val minNozzleMm: Double = 0.2,
    val prior: Double = 0.0,
    val naturalPairCount: Int = 0,
    val isOfficial: Boolean = true,
    val closestWritableVariantId: String? = null,
    val dumps: List<DumpEntry> = emptyList(),
) {
    val primaryRgbaHex: String
        get() = colorsRgba.firstOrNull() ?: "808080FF"

    val primaryArgbInt: Int
        get() = rgbaHexToArgbInt(primaryRgbaHex)

    val argbColors: List<Int>
        get() = colorsRgba.map(::rgbaHexToArgbInt)

    val labColors: List<LabColor>
        get() = colorsLab.map { LabColor(it[0], it[1], it[2]) }

    val compositedLabColors: List<LabColor>?
        get() = colorsLabComposited?.map { LabColor(it[0], it[1], it[2]) }

    val isTranslucent: Boolean
        get() = alpha < 255 || colorType == ColorType.TRANSLUCENT || colorType == ColorType.CLEAR

    val isMultiColor: Boolean
        get() = colorsRgba.size > 1

    val hasBundledDumps: Boolean
        get() = dumps.isNotEmpty()

    val isSingleDumpOnly: Boolean
        get() = dumps.size == 1

    val displayNameBilingual: String
        get() = if (nameZh.isNotBlank() && !nameZh.equals(nameEn, ignoreCase = true)) {
            "$nameZh · $nameEn"
        } else {
            nameEn
        }
}

@Serializable
data class CatalogData(
    val schemaVersion: Int,
    val upstreamCommit: String,
    val officialCatalogCommit: String = "",
    val builtAt: String,
    val dumpCount: Int,
    val variants: List<FilamentVariant>,
)

data class CatalogStats(
    val variantCount: Int,
    val writableVariantCount: Int,
    val officialOnlyVariantCount: Int,
    val dumpCount: Int,
    val materialCount: Int,
    val categoryCount: Int,
    val upstreamCommit: String,
    val officialCatalogCommit: String,
    val builtAt: String,
    val singleDumpVariantCount: Int,
    val totalNaturalPairs: Int,
)

/**
 * Converts Bambu RRGGBBAA hex (e.g. "FF6A13FF") to Android/Compose 0xAARRGGBB Int.
 */
fun rgbaHexToArgbInt(rgbaHex: String): Int {
    val clean = rgbaHex.removePrefix("#").trim()
    if (clean.length != 8) return 0xFF808080.toInt()
    val r = clean.substring(0, 2).toIntOrNull(16) ?: 0x80
    val g = clean.substring(2, 4).toIntOrNull(16) ?: 0x80
    val b = clean.substring(4, 6).toIntOrNull(16) ?: 0x80
    val a = clean.substring(6, 8).toIntOrNull(16) ?: 0xFF
    return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}
