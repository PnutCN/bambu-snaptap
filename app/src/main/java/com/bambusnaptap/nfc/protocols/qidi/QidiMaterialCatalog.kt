// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.qidi

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType

data class QidiMaterial(val code: Int, val nameEn: String, val nameZh: String)
data class QidiColor(val code: Int, val nameEn: String, val nameZh: String, val rgbHex: String)
data class QidiManufacturer(val code: Int, val nameEn: String, val nameZh: String)

/** Codes and RGB888 palette from https://wiki.qidi3d.com/en/QIDIBOX/RFID */
object QidiMaterialCatalog {
    val materials = listOf(
        QidiMaterial(1, "PLA", "PLA"),
        QidiMaterial(2, "PLA Matte", "哑光 PLA"),
        QidiMaterial(3, "PLA Metal", "金属 PLA"),
        QidiMaterial(4, "PLA Silk", "丝绸 PLA"),
        QidiMaterial(5, "PLA-CF", "碳纤 PLA"),
        QidiMaterial(6, "PLA-Wood", "木质 PLA"),
        QidiMaterial(7, "PLA Basic", "基础 PLA"),
        QidiMaterial(8, "PLA Matte Basic", "基础哑光 PLA"),
        QidiMaterial(11, "ABS", "ABS"),
        QidiMaterial(12, "ABS-GF", "玻纤 ABS"),
        QidiMaterial(13, "ABS-Metal", "金属 ABS"),
        QidiMaterial(14, "ABS-Odorless", "低气味 ABS"),
        QidiMaterial(18, "ASA", "ASA"),
        QidiMaterial(19, "ASA-AERO", "轻质 ASA"),
        QidiMaterial(24, "UltraPA", "UltraPA 尼龙"),
        QidiMaterial(25, "PA-CF", "碳纤 PA"),
        QidiMaterial(26, "UltraPA-CF25", "UltraPA 碳纤 25"),
        QidiMaterial(27, "PA12-CF", "碳纤 PA12"),
        QidiMaterial(30, "PAHT-CF", "耐高温碳纤 PA"),
        QidiMaterial(31, "PAHT-GF", "耐高温玻纤 PA"),
        QidiMaterial(32, "Support For PAHT", "PAHT 支撑"),
        QidiMaterial(33, "Support For PET/PA", "PET/PA 支撑"),
        QidiMaterial(34, "PC/ABS-FR", "阻燃 PC/ABS"),
        QidiMaterial(37, "PET-CF", "碳纤 PET"),
        QidiMaterial(38, "PET-GF", "玻纤 PET"),
        QidiMaterial(39, "PETG Basic", "基础 PETG"),
        QidiMaterial(40, "PETG Tough", "增韧 PETG"),
        QidiMaterial(41, "PETG Rapido", "高速 PETG"),
        QidiMaterial(42, "PETG-CF", "碳纤 PETG"),
        QidiMaterial(43, "PETG-GF", "玻纤 PETG"),
        QidiMaterial(44, "PPS-CF", "碳纤 PPS"),
        QidiMaterial(45, "PETG Translucent", "半透明 PETG"),
        QidiMaterial(47, "PVA", "水溶支撑 PVA"),
        QidiMaterial(49, "TPU-Aero", "轻质 TPU"),
        QidiMaterial(50, "TPU", "TPU"),
    )
    val colors = listOf(
        QidiColor(1, "White", "白色", "FAFAFA"),
        QidiColor(2, "Black", "黑色", "060606"),
        QidiColor(3, "Light Gray", "浅灰色", "D9E3ED"),
        QidiColor(4, "Lime Green", "青柠绿", "5CF30F"),
        QidiColor(5, "Mint", "薄荷绿", "63E492"),
        QidiColor(6, "Blue", "蓝色", "2850FF"),
        QidiColor(7, "Pink", "粉色", "FE98FE"),
        QidiColor(8, "Yellow", "黄色", "DFD628"),
        QidiColor(9, "Forest Green", "森林绿", "228332"),
        QidiColor(10, "Light Blue", "浅蓝色", "99DEFF"),
        QidiColor(11, "Dark Blue", "深蓝色", "1714B0"),
        QidiColor(12, "Lavender", "薰衣草紫", "CEC0FE"),
        QidiColor(13, "Yellow Green", "黄绿色", "CADE4B"),
        QidiColor(14, "Navy Blue", "海军蓝", "1353AB"),
        QidiColor(15, "Sky Blue", "天蓝色", "5EA9FD"),
        QidiColor(16, "Purple", "紫色", "A878FF"),
        QidiColor(17, "Light Red", "浅红色", "FE717A"),
        QidiColor(18, "Red", "红色", "FF362D"),
        QidiColor(19, "Beige", "米色", "E2DFCD"),
        QidiColor(20, "Gray", "灰色", "898F9B"),
        QidiColor(21, "Brown", "棕色", "6E3812"),
        QidiColor(22, "Tan", "黄褐色", "CAC59F"),
        QidiColor(23, "Orange", "橙色", "F28636"),
        QidiColor(24, "Gold", "金色", "B87F2B"),
    )
    private val materialByCode = materials.associateBy { it.code }
    private val colorByCode = colors.associateBy { it.code }

    fun material(code: Int): QidiMaterial? = materialByCode[code]
    fun color(code: Int): QidiColor? = colorByCode[code]

    // Only the default manufacturer is documented. Keep other one-byte values intact.
    fun manufacturer(code: Int): QidiManufacturer {
        require(code in 0..255)
        return if (code == 1) QidiManufacturer(1, "QIDI (default)", "QIDI（默认）")
        else QidiManufacturer(code, "Unknown ($code)", "未知厂商（$code）")
    }

    fun closestMaterial(variant: FilamentVariant): QidiMaterial? {
        val name = variant.material.uppercase()
        val finish = variant.finish
        val cf = finish == FinishType.CF || "CF" in name
        val gf = finish == FinishType.GF || "GF" in name
        val code = when {
            "PVA" in name -> 47
            "SUPPORT" in name || finish == FinishType.SUPPORT -> when {
                "PAHT" in name -> 32
                "PA" in name && "PLA" !in name -> 33
                else -> return null
            }
            else -> when (variant.category.uppercase()) {
                "PLA" -> when {
                    cf -> 5
                    "MATTE BASIC" in name -> 8
                    finish == FinishType.MATTE || "MATTE" in name -> 2
                    finish == FinishType.METAL || "METAL" in name -> 3
                    finish == FinishType.SILK || "SILK" in name -> 4
                    finish == FinishType.WOOD || "WOOD" in name -> 6
                    "BASIC" in name -> 7
                    else -> 1
                }
                "ABS" -> when {
                    gf -> 12
                    finish == FinishType.METAL || "METAL" in name -> 13
                    "ODORLESS" in name -> 14
                    else -> 11
                }
                "ASA" -> if (finish == FinishType.AERO || "AERO" in name) 19 else 18
                "PA", "PAHT", "PA12", "PA6", "PPA", "NYLON" -> when {
                    gf -> 31
                    "CF25" in name -> 26
                    cf && "PA12" in name -> 27
                    cf && "PAHT" in name -> 30
                    cf -> 25
                    else -> 24
                }
                "PC/ABS", "PC" -> if ("PC/ABS" in name) 34 else return null
                "PET" -> if (gf) 38 else if (cf) 37 else return null
                "PETG" -> when {
                    cf -> 42
                    gf -> 43
                    finish == FinishType.TOUGH || "TOUGH" in name -> 40
                    finish == FinishType.TRANSLUCENT || variant.isTranslucent || "TRANSLUCENT" in name -> 45
                    "HF" in name || "RAPIDO" in name -> 41
                    else -> 39
                }
                "PPS" -> if (cf) 44 else return null
                "TPU" -> if (finish == FinishType.AERO || "AERO" in name) 49 else 50
                else -> return null
            }
        }
        return materialByCode.getValue(code)
    }

    fun closestColor(rgbaHex: String): QidiColor {
        val rgb = rgb(rgbaHex)
        return colors.minBy { distance(rgb, it.rgbHex.toInt(16)) }
    }

    fun fromVariant(
        variant: FilamentVariant,
        rgbaHex: String = variant.primaryRgbaHex,
        manufacturerCode: Int = 1,
    ): QidiTagData {
        val material = requireNotNull(closestMaterial(variant)) { "No matching QIDI material" }
        return QidiTagData(material.code, closestColor(rgbaHex).code, manufacturer(manufacturerCode).code)
    }

    /** Resolve against available catalog entries without inventing temperature profiles. */
    fun closestVariant(data: QidiTagData, variants: Iterable<FilamentVariant>): FilamentVariant? {
        val target = requireNotNull(color(data.colorCode)).rgbHex.toInt(16)
        return variants.filter { closestMaterial(it)?.code == data.materialCode }
            .minByOrNull { distance(target, rgb(it.primaryRgbaHex)) }
    }

    private fun rgb(value: String): Int {
        val clean = value.removePrefix("#")
        require(clean.matches(Regex("[a-fA-F0-9]{6}([a-fA-F0-9]{2})?")))
        return clean.take(6).toInt(16)
    }

    private fun distance(a: Int, b: Int): Int {
        fun channel(shift: Int): Int {
            val delta = ((a shr shift) and 255) - ((b shr shift) and 255)
            return delta * delta
        }
        return channel(16) + channel(8) + channel(0)
    }
}
