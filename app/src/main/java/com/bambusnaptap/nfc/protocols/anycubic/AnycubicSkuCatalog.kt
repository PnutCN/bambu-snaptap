// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.anycubic

import com.bambusnaptap.data.ColorType
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.domain.ColorMath

/**
 * SKU and approximate RGB references from mrRobot62/Anycubic-NFC-Tagger-QT5
 * (ac_filaments.ini), DnG-Crafts/ACE-RFID and OrochW/Anycubic-ACE-RFID-Tool.
 * A match selects the SKU only. Preserve the spool's own RGBA and print settings.
 */
object AnycubicSkuCatalog {
    data class Entry(val sku: String, val material: String, val rgb: Int?, val colorType: ColorType)

    val entries: List<Entry> = buildList {
        fun addColors(material: String, type: ColorType, vararg colors: Pair<String, Int>) {
            colors.forEach { (sku, rgb) -> add(Entry(sku, material, rgb, type)) }
        }
        addColors("PLA", ColorType.SOLID, "AHPLBK-101" to 0x000000, "AHPLLB-103" to 0x00FF00)
        addColors("ABS", ColorType.SOLID, "SHABBK-102" to 0x000000)
        addColors("ASA", ColorType.SOLID, "HASGF-106" to 0x008000)
        addColors("TPU", ColorType.SOLID, "STPBK-101" to 0x000000)
        addColors("PLA High Speed", ColorType.SOLID, "AHHSBK-103" to 0x000000)
        addColors("PLA Matte", ColorType.SOLID, "HYGBK-102" to 0x000000)
        addColors("PLA High Speed", ColorType.SOLID,
            "AHHSBK-102" to 0x000000, "AHHSBR-102" to 0xFF0000, "AHHSBW-101" to 0xEFF0F1,
            "AHHSCG-101" to 0x008000, "AHHSDB-101" to 0x0000FF, "AHHSGY-102" to 0x696969,
            "AHHSGY-103" to 0x696969, "AHHSPO-102" to 0x800080, "AHHSSP-102" to 0xFF69B4,
            "AHHSVO-102" to 0xFF7F00, "AHHSVY-103" to 0xFFFF00, "HHSBK-101" to 0x000000,
            "HHSBL-101" to 0x0000FF, "HHSGR-102" to 0x008000, "HHSOR-102" to 0xFF7F00,
            "HHSRE-101" to 0xFF0000, "HHSWH-101" to 0xFFFFFF,
        )
        addColors("PLA Marble", ColorType.SOLID,
            "AHLSBR-101" to 0xB22222, "AHLSMW-101" to 0xF5F5F5,
        )
        addColors("PETG", ColorType.SOLID,
            "AHPEAB-101" to 0x1E90FF, "AHPEBK-101" to 0x000000, "AHPEBR-101" to 0xA52A2A,
            "AHPEBW-101" to 0xFFFFFF, "AHPECG-101" to 0x008000, "AHPECR-101" to 0xFFFDD0,
            "AHPEDB-101" to 0x0000FF, "AHPEDG-101" to 0xA9A9A9, "AHPEFG-101" to 0x228B22,
            "AHPEGE-101" to 0x808080, "AHPEGY-101" to 0x696969, "AHPELB-101" to 0xF5F5DC,
            "AHPELG-101" to 0x32CD32, "AHPEPB-101" to 0x8B4513, "AHPEPO-101" to 0x800080,
            "AHPERR-101" to 0xFF0000, "AHPESL-101" to 0xC0C0C0, "AHPESP-101" to 0xFFC0CB,
            "AHPEVO-101" to 0xFFA500, "AHPEVY-101" to 0xFFFF00,
        )
        addColors("PETG", ColorType.CLEAR,
            "AHPECL-101" to 0xFFFFFF,
        )
        addColors("PETG", ColorType.TRANSLUCENT,
            "AHPETB-101" to 0xADD8E6, "AHPETG-101" to 0xD3D3D3, "AHPETK-101" to 0xFFD1DC,
            "AHPETL-101" to 0x9ACD32, "AHPETO-101" to 0xFFCC99, "AHPETP-101" to 0xD8BFD8,
            "AHPETR-101" to 0x98FB98, "AHPETW-101" to 0xC4A484,
        )
        addColors("PLA", ColorType.SOLID,
            "AHPLBK-105" to 0x000000, "AHPLBK-A106" to 0x000000, "AHPLBR-105" to 0xA52A2A,
            "AHPLBW-105" to 0xFFFFFF, "AHPLBW-A106" to 0xEFF0F1, "AHPLBZ-105" to 0xCD7F32,
            "AHPLCG-105" to 0x008000, "AHPLCG-A106" to 0x008000, "AHPLCY-105" to 0x00FFFF,
            "AHPLDB-105" to 0x000080, "AHPLDB-A106" to 0x0000FF, "AHPLGE-106" to 0x808080,
            "AHPLGF-105" to 0x00FF7F, "AHPLGY-105" to 0x696969, "AHPLGY-A106" to 0x696969,
            "AHPLKB-105" to 0x654321, "AHPLLB-105" to 0xF5F5DC, "AHPLMG-105" to 0xFF00FF,
            "AHPLPO-105" to 0x800080, "AHPLPO-A106" to 0x800080, "AHPLRR-105" to 0xFF0000,
            "AHPLRR-A106" to 0xFF0000, "AHPLSL-105" to 0xC0C0C0, "AHPLSP-105" to 0xFFC0CB,
            "AHPLSP-A106" to 0xFFC0CB, "AHPLVO-105" to 0xFFA500, "AHPLVO-A106" to 0xFFA500,
            "AHPLVY-105" to 0xFFFF00, "AHPLVY-A106" to 0xFFFF00, "HPL16-101" to 0xFFDAB9,
            "HPL16-105" to 0xFFDAB9, "HPL17-101" to 0x8A2BE2, "HPL17-105" to 0x8A2BE2,
            "HPL18-101" to 0x40E0D0, "HPL18-105" to 0x40E0D0, "HPL19-101" to 0x32CD32,
            "HPL19-105" to 0x32CD32,
        )
        addColors("PLA", ColorType.CLEAR,
            "AHPLCL-105" to 0xFFFFFF,
        )
        addColors("PLA+", ColorType.SOLID,
            "AHPLP16-107" to 0xFFDAB9, "AHPLP17-107" to 0x8A2BE2, "AHPLP18-107" to 0x40E0D0,
            "AHPLP19-107" to 0x32CD32, "AHPLPBK-102" to 0x000000, "AHPLPBK-A108" to 0x000000,
            "AHPLPBR-106" to 0xFF2400, "AHPLPBR-107" to 0xA52A2A, "AHPLPBW-102" to 0xEFF0F1,
            "AHPLPBW-A108" to 0xFFFFFF, "AHPLPCG-107" to 0x008000, "AHPLPCG-A108" to 0x008000,
            "AHPLPDB-102" to 0x3E55AB, "AHPLPDB-A108" to 0x0000FF, "AHPLPGE-107" to 0x808080,
            "AHPLPGF-102" to 0x00FF00, "AHPLPGY-102" to 0x696969, "AHPLPGY-A108" to 0x696969,
            "AHPLPLB-101" to 0xADD8E6, "AHPLPLB-108" to 0xF5F5DC, "AHPLPPO-102" to 0x695FA1,
            "AHPLPPO-A108" to 0x800080, "AHPLPRR-A108" to 0xFF0000, "AHPLPSL-102" to 0xC0C0C0,
            "AHPLPSP-107" to 0xFFC0CB, "AHPLPSP-A108" to 0xFFC0CB, "AHPLPVO-102" to 0xFF7F00,
            "AHPLPVO-A108" to 0xFFA500, "AHPLPVY-101" to 0xFFFF00, "AHPLPVY-A108" to 0xFFFF00,
        )
        addColors("PLA Silk", ColorType.MULTI,
            "AHSC07-102" to 0xB8860B, "AHSC08-102" to 0x00008B, "AHSC09-102" to 0x006400,
            "AHSC10-102" to 0x4B0082, "AHSC11-102" to 0xB76E79, "AHSC12-102" to 0xFF4500,
            "AHSC13-102" to 0x800080, "AHSC14-102" to 0x6A5ACD, "AHSC15-102" to 0x9ACD32,
            "AHSC16-102" to 0x20B2AA, "AHSC17-102" to 0x8B0000, "AHSC18-102" to 0xBA55D3,
        )
        addColors("PLA Silk", ColorType.SOLID,
            "AHSCBL-102" to 0x0000FF, "AHSCCG-102" to 0x006400, "AHSCCO-102" to 0xB87333,
            "AHSCCR-102" to 0xB22222, "AHSCGD-102" to 0xE6BE8A, "AHSCGR-102" to 0x008000,
            "AHSCPK-102" to 0xFFC0CB, "AHSCPU-102" to 0x800080, "AHSCRB1-102" to 0x9370DB,
            "AHSCSG-102" to 0xFFD700, "AHSCSL-102" to 0xC0C0C0, "AHSCWH-102" to 0xFFFFFF,
            "HSCGY-101" to 0x808080, "HSCML-101" to 0x4682B4,
        )
        addColors("PLA Galaxy", ColorType.SOLID,
            "AHXKGB-101" to 0x5C4033, "AHXKGG-101" to 0x2E8B57, "AHXKGL-101" to 0x1E90FF,
            "AHXKGP-101" to 0x800080,
        )
        addColors("ABS", ColorType.SOLID,
            "HABBK-102" to 0x000000, "HABGY-102" to 0x808080, "HABWH-102" to 0xFFFFFF,
        )
        addColors("ASA", ColorType.SOLID,
            "HASBK-101" to 0x000000, "HASBL-102" to 0x0000FF, "HASGR-102" to 0x00FF00,
            "HASGY-101" to 0x808080, "HASRE-101" to 0xFF0000, "HASWH-101" to 0xFFFFFF,
        )
        addColors("PLA Glow", ColorType.SOLID,
            "HFGBE-103" to 0x0000FF, "HFGBL-101" to 0xAFEEEE, "HFGGN-103" to 0x008000,
            "HFGGR-101" to 0x7CFC00, "HFGYE-103" to 0xFFFFE0,
        )
        addColors("PLA Metal", ColorType.SOLID,
            "HJSMB-101" to 0x0A0A0A, "HJSMC-101" to 0xF7E7CE, "HJSML-101" to 0x4682B4,
            "HJSMO-101" to 0xB87333,
        )
        addColors("TPU", ColorType.SOLID,
            "HTPBK-101" to 0x000000, "HTPCB-101" to 0x0000FF, "HTPCG-101" to 0x008000,
            "HTPCO-101" to 0xFFA500, "HTPCP-101" to 0x800080, "HTPCR-101" to 0xFF0000,
            "HTPGY-101" to 0x808080, "HTPMW-101" to 0xF8F8FF,
        )
        addColors("TPU", ColorType.CLEAR,
            "HTPCL-101" to 0xFFFFFF,
        )
        addColors("PLA Matte", ColorType.SOLID,
            "HYGBK-101" to 0x000000, "HYGBL-102" to 0x0000FF, "HYGGB-102" to 0x6B8E23,
            "HYGGR-102" to 0x008000, "HYGGY-102" to 0x808080, "HYGIB-102" to 0xAFEEEE,
            "HYGOR-102" to 0xFFA500, "HYGPU-102" to 0x800080, "HYGRB-102" to 0x800080,
            "HYGRE-102" to 0xFF0000, "HYGSP-102" to 0xFFB7C5, "HYGWT-101" to 0xFFFFFF,
            "HYGYL-101" to 0xFFFF00,
        )
        for ((sku, material) in mapOf(
            "AHPC-001" to "PC", "AHPA-001" to "PA", "AHPETG-001" to "PETG",
            "AHASA-001" to "ASA", "AHPLSE-001" to "PLA SE", "AHPLM-001" to "PLA Marble",
            "AHPLG-001" to "PLA Glow",
        )) add(Entry(sku, material, null, ColorType.SOLID))
    }

    fun fromVariant(
        variant: FilamentVariant,
        weightG: Int = variant.dumps.firstOrNull { it.weightG > 0 }?.weightG ?: 1000,
        rgbaHex: String = variant.primaryRgbaHex,
    ): AnycubicTagData {
        val material = materialFor(variant)
        val color = rgbaHex.removePrefix("#").uppercase()
        val lab = ColorMath.rgbaHexToLab(color)
        val type = when {
            color.endsWith("00") || variant.colorType == ColorType.CLEAR -> ColorType.CLEAR
            variant.isTranslucent || !color.endsWith("FF") -> ColorType.TRANSLUCENT
            variant.isMultiColor -> ColorType.MULTI
            else -> ColorType.SOLID
        }
        val candidates = entries.filter { it.material == material }
        val matching = candidates.filter { it.colorType == type }
            .ifEmpty { candidates.filter { it.colorType == ColorType.SOLID } }
        val best = matching.minByOrNull { entry ->
            val rgb = entry.rgb ?: return@minByOrNull Double.MAX_VALUE
            val sample = ColorMath.srgbToLab(rgb shr 16, (rgb shr 8) and 255, rgb and 255)
            ColorMath.deltaE2000(lab, sample)
        }
        val bed = if (variant.bedTempC > 0) variant.bedTempC..variant.bedTempC else when (material) {
            "ABS", "ASA" -> 90..100
            "PC" -> 100..110
            "PETG" -> 70..90
            "PETG-CF" -> 65..75
            "TPU" -> 25..60
            "PLA Matte", "PLA Silk", "PLA SE" -> 55..65
            "PLA-CF" -> 45..65
            else -> if (material.startsWith("PLA")) 50..60 else 0..0
        }
        return AnycubicTagData(
            // A blank SKU is used by ACE-RFID for unlisted materials. Never invent a printer profile.
            sku = best?.sku.orEmpty(),
            material = material,
            rgbaHex = color,
            nozzleMinC = variant.minHotendC,
            nozzleMaxC = variant.maxHotendC,
            bedMinC = bed.first,
            bedMaxC = bed.last,
            diameterMm = variant.diameterMm,
            weightG = weightG,
        )
    }

    private fun materialFor(variant: FilamentVariant): String {
        val name = variant.material.uppercase()
        val polymer = variant.category.uppercase().substringBefore(' ').substringBefore('-').removeSuffix("+")
        val finish = variant.finish
        val carbon = finish == FinishType.CF || name.endsWith("CF")
        if (carbon && polymer in setOf("PLA", "PETG")) return "$polymer-CF"
        if (polymer == "SUPPORT") return if (name == "PVA") "PVA" else "Support"
        if (polymer != "PLA") return polymer.filter { it in '!'..'~' }.take(20).ifBlank { "Unknown" }
        return when {
            finish == FinishType.MATTE || "MATTE" in name -> "PLA Matte"
            finish == FinishType.SILK || "SILK" in name -> "PLA Silk"
            finish == FinishType.GLOW || "GLOW" in name -> "PLA Glow"
            finish == FinishType.MARBLE || "MARBLE" in name -> "PLA Marble"
            finish == FinishType.METAL || "METAL" in name -> "PLA Metal"
            finish in setOf(FinishType.GALAXY, FinishType.SPARKLE) || "GALAXY" in name -> "PLA Galaxy"
            "RAPID" in name || "HIGH SPEED" in name || name.endsWith(" HF") -> "PLA High Speed"
            finish == FinishType.TOUGH || "+" in name || "PLUS" in name || variant.category == "PLA+" -> "PLA+"
            name == "PLA SE" -> "PLA SE"
            else -> "PLA"
        }
    }
}
