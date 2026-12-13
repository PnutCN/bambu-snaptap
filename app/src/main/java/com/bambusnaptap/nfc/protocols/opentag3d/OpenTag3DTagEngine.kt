// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.opentag3d

import com.bambusnaptap.data.FilamentVariant

object OpenTag3DTagEngine {
    fun probeAndRead(io: PageTagIo) = OpenTag3DCodec.decodeTlv(io.readUser())

    fun writeTag(io: PageTagIo, data: OpenTag3DData) {
        require(io.maxUserBytes() >= 504) { "OpenTag3D 2.x requires NTAG215 or larger" }
        io.writeVerified(OpenTag3DCodec.encodeTlv(data))
    }

    /** Catalog has no measured density. Callers may override the base polymer estimate. */
    fun fromFilamentVariant(
        variant: FilamentVariant,
        weightG: Int = variant.defaultWeightG,
        brand: String = "Bambu Lab",
        density: Float = when (variant.baseMaterial) {
            "ABS" -> 1.04f
            "ASA" -> 1.05f
            "PETG" -> 1.27f
            "PET" -> 1.38f
            "PC" -> 1.2f
            "PA", "PA6", "PPA" -> 1.14f
            "PPS" -> 1.35f
            "TPU" -> 1.21f
            else -> 1.24f
        },
    ) = with(variant) {
        val modifier = material.removePrefix(baseMaterial).trimStart(' ', '-').substringBefore(' ')
        OpenTag3DData(
            material = baseMaterial.fitUtf8(5), modifiers = modifier.fitUtf8(5),
            manufacturer = brand.fitUtf8(16), colorName = nameEn.fitUtf8(32),
            primaryRgbaHex = primaryRgbaHex, secondaryRgbaHex = colorsRgba.drop(1).take(3),
            density = density, weightG = weightG, diameterMm = diameterMm.toFloat(),
            printTempC = (minHotendC + maxHotendC) / 2, bedTempC = bedTempC,
            minHotendC = minHotendC, maxHotendC = maxHotendC,
        )
    }
}
