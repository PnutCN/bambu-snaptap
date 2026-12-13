// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.creality

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType

data class CrealityMaterial(
    val id: String,
    val brand: String,
    val nameEn: String,
    val nameZh: String,
    val minHotendC: Int,
    val maxHotendC: Int,
)

object CrealityMaterialCatalog {
    // https://github.com/DnG-Crafts/K2-RFID/blob/main/db/k2.json
    // The wire ID is '1' followed by base.id. Availability varies by printer database.
    val materials = listOf(
        CrealityMaterial("101001", "Creality", "Hyper PLA", "Hyper 高速 PLA", 190, 240),
        CrealityMaterial("102001", "Creality", "Hyper PLA-CF", "Hyper 高速碳纤 PLA", 190, 240),
        CrealityMaterial("106002", "Creality", "Hyper PETG", "Hyper 高速 PETG", 220, 270),
        CrealityMaterial("103001", "Creality", "Hyper ABS", "Hyper 高速 ABS", 240, 280),
        CrealityMaterial("109002", "Creality", "ENDER FAST PLA", "Ender 快速 PLA", 190, 240),
        CrealityMaterial("104001", "Creality", "CR-PLA", "CR 基础 PLA", 190, 240),
        CrealityMaterial("105001", "Creality", "CR-Silk", "CR 丝绸 PLA", 190, 240),
        CrealityMaterial("106001", "Creality", "CR-PETG", "CR PETG", 220, 270),
        CrealityMaterial("107001", "Creality", "CR-ABS", "CR ABS", 240, 280),
        CrealityMaterial("100001", "Generic", "Generic PLA", "通用 PLA", 190, 240),
        CrealityMaterial("100002", "Generic", "Generic PLA-Silk", "通用丝绸 PLA", 190, 240),
        CrealityMaterial("100003", "Generic", "Generic PETG", "通用 PETG", 220, 270),
        CrealityMaterial("100004", "Generic", "Generic ABS", "通用 ABS", 240, 280),
        CrealityMaterial("100005", "Generic", "Generic TPU", "通用 TPU", 210, 240),
        CrealityMaterial("100006", "Generic", "Generic PLA-CF", "通用碳纤 PLA", 190, 240),
        CrealityMaterial("100007", "Generic", "Generic ASA", "通用 ASA", 240, 280),
        CrealityMaterial("108001", "Creality", "Ender-PLA", "Ender 基础 PLA", 190, 240),
        CrealityMaterial("109001", "Creality", "EN-PLA+", "Ender 增强 PLA+", 190, 240),
        CrealityMaterial("110001", "Creality", "HP-TPU", "HP TPU", 190, 240),
        CrealityMaterial("111001", "Creality", "CR-Nylon", "CR 尼龙", 250, 270),
        CrealityMaterial("113001", "Creality", "CR-PLA Carbon", "CR 碳纤 PLA", 190, 240),
        CrealityMaterial("114001", "Creality", "CR-PLA Matte", "CR 哑光 PLA", 190, 240),
        CrealityMaterial("115001", "Creality", "CR-PLA Fluo", "CR 荧光 PLA", 190, 240),
        CrealityMaterial("116001", "Creality", "CR-TPU", "CR TPU", 210, 240),
        CrealityMaterial("117001", "Creality", "CR-Wood", "CR 木质 PLA", 190, 240),
        CrealityMaterial("118001", "Creality", "HP Ultra PLA", "HP 超高速 PLA", 190, 240),
        CrealityMaterial("119001", "Creality", "HP-ASA", "HP ASA", 240, 280),
        CrealityMaterial("100008", "Generic", "Generic PA", "通用尼龙 PA", 240, 260),
        CrealityMaterial("100009", "Generic", "Generic PA-CF", "通用碳纤 PA", 260, 300),
        CrealityMaterial("100010", "Generic", "Generic BVOH", "通用水溶支撑 BVOH", 200, 220),
        CrealityMaterial("100011", "Generic", "Generic PVA", "通用水溶支撑 PVA", 215, 225),
        CrealityMaterial("100012", "Generic", "Generic HIPS", "通用 HIPS", 220, 250),
        CrealityMaterial("100013", "Generic", "Generic PET-CF", "通用碳纤 PET", 280, 320),
        CrealityMaterial("100014", "Generic", "Generic PETG-CF", "通用碳纤 PETG", 240, 260),
        CrealityMaterial("100015", "Generic", "Generic PA6-CF", "通用碳纤 PA6", 280, 300),
        CrealityMaterial("100016", "Generic", "Generic PAHT-CF", "通用耐高温碳纤 PA", 300, 320),
        CrealityMaterial("100017", "Generic", "Generic PPS", "通用 PPS", 320, 350),
        CrealityMaterial("100018", "Generic", "Generic PPS-CF", "通用碳纤 PPS", 300, 350),
        CrealityMaterial("100019", "Generic", "Generic PP", "通用 PP", 220, 250),
        CrealityMaterial("100020", "Generic", "Generic PET", "通用 PET", 250, 270),
        CrealityMaterial("100021", "Generic", "Generic PC", "通用 PC", 250, 270),
        CrealityMaterial("100025", "Generic", "Generic PA12-CF", "通用碳纤 PA12", 270, 310),
        CrealityMaterial("100022", "Generic", "Generic PA612-CF", "通用碳纤 PA612", 270, 310),
        CrealityMaterial("112003", "Creality", "Hyper PAHT-CF", "Hyper 耐高温碳纤 PA", 280, 320),
        CrealityMaterial("112002", "Creality", "Hyper PPA-CF", "Hyper 碳纤 PPA", 280, 320),
        CrealityMaterial("100023", "Generic", "Generic Support for PA", "通用 PA 支撑", 260, 300),
        CrealityMaterial("100024", "Generic", "Generic Support for PLA", "通用 PLA 支撑", 190, 240),
        CrealityMaterial("100026", "Generic", "Generic TPU 64D", "通用 TPU 64D", 210, 240),
        CrealityMaterial("107002", "Creality", "Hyper PC", "Hyper 高速 PC", 250, 270),
        CrealityMaterial("101601", "Creality", "Soleyin Ultra PLA", "Soleyin 超高速 PLA", 190, 240),
        CrealityMaterial("100033", "Generic", "Generic ASA-CF", "通用碳纤 ASA", 250, 280),
        CrealityMaterial("100034", "Generic", "Generic PA6-GF", "通用玻纤 PA6", 250, 290),
        CrealityMaterial("100035", "eSUN", "PLA-LW", "易生轻质 PLA", 190, 270),
        CrealityMaterial("100027", "Generic", "Generic PETG-GF", "通用玻纤 PETG", 240, 280),
        CrealityMaterial("100031", "Generic", "Generic PP-CF", "通用碳纤 PP", 220, 270),
        CrealityMaterial("100032", "Generic", "Generic PCTG", "通用 PCTG", 250, 270),
        CrealityMaterial("106003", "Creality", "Hyper PETG-CF", "Hyper 高速碳纤 PETG", 240, 260),
        CrealityMaterial("101002", "Creality", "Hyper L-W PLA", "Hyper 轻质 PLA", 200, 270),
        CrealityMaterial("101004", "Creality", "Hyper Stardust", "Hyper 星尘 PLA", 190, 240),
        CrealityMaterial("129001", "Creality", "Hyper Marble", "Hyper 大理石 PLA", 190, 240),
        CrealityMaterial("112004", "Creality", "Hyper PA612-CF", "Hyper 碳纤 PA612", 290, 320),
        CrealityMaterial("112005", "Creality", "Hyper PA6-CF", "Hyper 碳纤 PA6", 290, 320),
        CrealityMaterial("1E1001", "eSUN", "PLA+", "易生 PLA+", 210, 230),
        CrealityMaterial("1P1001", "Polymaker", "Panchroma PLA Satin", "Panchroma 缎面 PLA", 190, 230),
        CrealityMaterial("1P1002", "Polymaker", "PolySonic PLA Pro", "PolySonic 高速增强 PLA", 190, 230),
        CrealityMaterial("1P1003", "Polymaker", "Panchroma PLA Matte", "Panchroma 哑光 PLA", 190, 230),
    )
    private val byId = materials.associateBy { it.id }

    fun byId(id: String): CrealityMaterial? = byId[id]

    fun closestMaterial(variant: FilamentVariant): CrealityMaterial {
        val name = variant.material.uppercase()
        materials.firstOrNull { it.brand == "Creality" && it.nameEn.equals(name, ignoreCase = true) }?.let { return it }
        val finish = variant.finish
        val cf = finish == FinishType.CF || "CF" in name
        val gf = finish == FinishType.GF || "GF" in name
        // Prefer a matching family over selecting PLA for an unknown high-temperature material.
        val id = when {
            "BVOH" in name -> "100010"
            "PVA" in name -> "100011"
            "HIPS" in name -> "100012"
            finish == FinishType.SUPPORT || "SUPPORT" in name -> when {
                "PA" in name -> "100023"
                "ABS" in name -> "100012"
                else -> "100024"
            }
            else -> when (variant.category.uppercase()) {
                "PLA" -> when {
                    cf -> "102001"
                    finish == FinishType.MATTE || "MATTE" in name -> "114001"
                    finish == FinishType.SILK || "SILK" in name -> "105001"
                    finish == FinishType.TOUGH || "PLA+" in name || "TOUGH" in name -> "109001"
                    finish == FinishType.WOOD -> "117001"
                    finish == FinishType.GLOW -> "115001"
                    finish == FinishType.MARBLE -> "129001"
                    finish == FinishType.AERO -> "101002"
                    finish == FinishType.GALAXY || finish == FinishType.SPARKLE -> "101004"
                    else -> "101001"
                }
                "PETG" -> when {
                    cf -> "106003"
                    gf -> "100027"
                    "HF" in name || "HYPER" in name -> "106002"
                    else -> "106001"
                }
                "ABS" -> if ("HYPER" in name) "103001" else "107001"
                "ASA" -> if (cf) "100033" else "119001"
                "TPU" -> if ("64D" in name) "100026" else "116001"
                "PA", "PA6", "PA12", "PAHT", "PPA", "NYLON" -> when {
                    gf -> "100034"
                    !cf -> "111001"
                    "PAHT" in name -> "112003"
                    "PPA" in name -> "112002"
                    "PA612" in name -> "112004"
                    "PA12" in name -> "100025"
                    "PA6" in name -> "112005"
                    else -> "100009"
                }
                "PET" -> if (cf) "100013" else "100020"
                "PPS" -> if (cf) "100018" else "100017"
                "PP" -> if (cf) "100031" else "100019"
                "PC" -> "100021"
                "PCTG" -> "100032"
                else -> throw IllegalArgumentException("Unsupported CFS polymer: ${variant.category}")
            }
        }
        return byId.getValue(id)
    }

    /** CFS size presets truncate fractional meters (250 g -> 82, 750 g -> 247). */
    fun fromVariant(
        variant: FilamentVariant,
        rgbaHex: String = variant.primaryRgbaHex,
        weightG: Int = 1000,
        spoolmanId: Int? = null,
    ): CrealityTagData {
        val color = rgbaHex.removePrefix("#")
        require(color.matches(Regex("[a-fA-F0-9]{6}([a-fA-F0-9]{2})?")))
        val length = weightG.toLong() * 330 / 1000
        require(length in 1..9999) { "Weight outside the CFS length range" }
        require(spoolmanId == null || spoolmanId in 1..999999)
        return CrealityTagData(
            materialId = closestMaterial(variant).id,
            colorCode = "0" + color.take(6).uppercase(),
            lengthMeters = length.toInt(),
            serial = (spoolmanId ?: 1).toString().padStart(6, '0'),
        )
    }
}
