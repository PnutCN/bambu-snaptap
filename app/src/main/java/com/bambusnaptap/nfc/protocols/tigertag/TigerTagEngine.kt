// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.tigertag

import com.bambusnaptap.data.ColorType
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.nfc.protocols.opentag3d.PageTagIo
import com.bambusnaptap.nfc.protocols.opentag3d.baseMaterial
import com.bambusnaptap.nfc.protocols.opentag3d.defaultWeightG
import com.bambusnaptap.nfc.protocols.opentag3d.fitUtf8
import com.bambusnaptap.nfc.protocols.opentag3d.readUser
import com.bambusnaptap.nfc.protocols.opentag3d.writeVerified

object TigerTagEngine {
    fun probeAndRead(io: PageTagIo) = TigerTagCodec.decode(io.readUser(TigerTagCodec.SIZE))

    fun writeTag(io: PageTagIo, data: TigerTagData) = io.writeVerified(TigerTagCodec.encode(data))

    fun fromFilamentVariant(
        variant: FilamentVariant,
        weightG: Int = variant.defaultWeightG,
        brandId: Int = 35123, // Bambu Lab
    ) = with(variant) {
        val names = TigerTagCodec.materials
        fun lookup(label: String) = names.entries.firstOrNull { it.value.equals(label, true) }?.key
        val materialId = lookup(material) ?: lookup(material.replace(' ', '-')) ?: lookup(baseMaterial) ?: 65535
        val aspect = when (finish) {
            FinishType.MATTE -> 247
            FinishType.SILK -> 92
            FinishType.METAL -> 226
            FinishType.SPARKLE, FinishType.GALAXY -> 64
            FinishType.MARBLE -> 232
            FinishType.WOOD -> 123
            FinishType.GLOW -> 91
            FinishType.TRANSLUCENT -> 67
            FinishType.CF -> 238
            FinishType.GF -> 132
            else -> if (colorType == ColorType.CLEAR) 21 else 104
        }
        TigerTagData(
            materialId = materialId, brandId = brandId, primaryRgbaHex = primaryRgbaHex,
            measure = weightG, aspect1 = aspect,
            aspect2 = when {
                colorType == ColorType.GRADIENT -> 145
                colorsRgba.size >= 3 -> 24
                colorsRgba.size == 2 -> 252
                else -> 0
            },
            diameterMm = diameterMm.toFloat(), minHotendC = minHotendC, maxHotendC = maxHotendC,
            minBedC = bedTempC, maxBedC = bedTempC, message = nameEn.fitUtf8(28),
            secondRgbHex = colorsRgba.getOrNull(1)?.take(6) ?: "000000",
            thirdRgbHex = colorsRgba.getOrNull(2)?.take(6) ?: "000000",
        )
    }
}
