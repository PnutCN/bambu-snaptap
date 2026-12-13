// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.elegoo

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import java.time.YearMonth

/** CANVAS family and variant IDs from OpenCentauri/Elegoo-Tag-Library and
 * Savion/elegoo-rfid-editor. Some IDs are only supported on certain firmware. */
object ElegooMaterialCatalog {
    // The high byte selects the family. The index within each row is the low byte.
    private val families = listOf(
        listOf("PLA", "PLA+", "PLA Pro", "PLA Silk", "PLA-CF", "PLA Carbon", "PLA Matte",
            "PLA Fluo", "PLA Wood", "PLA Basic", "RAPID PLA+", "PLA Marble", "PLA Galaxy",
            "PLA Red Copper", "PLA Sparkle"),
        listOf("PETG", "PETG-CF", "PETG-GF", "PETG Pro", "PETG Translucent", "RAPID PETG"),
        listOf("ABS", "ABS-GF"),
        listOf("TPU", "TPU 95A", "RAPID TPU 95A"),
        listOf("PA", "PA-CF", null, "PAHT-CF", "PA6", "PA6-CF", "PA12", "PA12-CF"),
        listOf("CPE"),
        listOf("PC", "PCTG", "PC-FR"),
        listOf("PVA"),
        listOf("ASA"),
        listOf("BVOH"),
        listOf("EVA"),
        listOf("HIPS"),
        listOf("PP", "PP-CF", "PP-GF"),
        listOf("PPA", "PPA-CF", "PPA-GF"),
        listOf("PPS", null, "PPS-CF"),
    )

    val subtypes: Map<Int, String> = buildMap {
        families.forEachIndexed { family, row ->
            row.forEachIndexed { index, name ->
                if (name != null) put(family * 256 + index, name)
            }
        }
    }

    fun subtypeCode(material: String, subtype: String): Int? {
        val family = families.indexOfFirst { it.first() == material }
        if (family < 0) return null
        val index = families[family].indexOfFirst { it.equals(subtype, ignoreCase = true) }
        return if (index >= 0) family * 256 + index else null
    }

    /**
     * Unknown families use EPC_256, which cannot carry temperatures or alpha.
     * Check the format before presenting a result as compatible with CANVAS.
     */
    fun fromVariant(
        variant: FilamentVariant,
        weightG: Int = variant.dumps.firstOrNull { it.weightG > 0 }?.weightG ?: 1000,
        rgbaHex: String = variant.primaryRgbaHex,
        productionDate: YearMonth? = null,
    ): ElegooTagData {
        val name = variant.material.uppercase().replace('-', ' ')
        val material = when {
            name.startsWith("PPA") -> "PPA"
            name.startsWith("PVA") -> "PVA"
            name.startsWith("PCTG") -> "PC"
            name.startsWith("RAPID ") -> name.removePrefix("RAPID ").substringBefore(' ').removeSuffix("+")
            else -> variant.category.uppercase().substringBefore(' ').substringBefore('-').removeSuffix("+")
        }
        val family = families.indexOfFirst { it.first() == material }
        val subtype = if (family < 0) material else {
            val row = families[family]
            val finish = variant.finish
            val rapid = "RAPID" in name || "HIGH SPEED" in name || name.endsWith(" HF")
            val candidate = when {
                finish == FinishType.CF || name.endsWith(" CF") -> when {
                    name.startsWith("PAHT") -> "PAHT-CF"
                    name.startsWith("PA6") -> "PA6-CF"
                    name.startsWith("PA12") -> "PA12-CF"
                    else -> "$material-CF"
                }
                finish == FinishType.GF || name.endsWith(" GF") -> "$material-GF"
                rapid && material == "PLA" -> "RAPID PLA+"
                rapid && material == "PETG" -> "RAPID PETG"
                rapid && material == "TPU" && "95A" in name -> "RAPID TPU 95A"
                finish == FinishType.SILK || "SILK" in name -> "$material Silk"
                finish == FinishType.GLOW || "GLOW" in name -> "$material Fluo"
                finish == FinishType.TOUGH || "PLUS" in name || variant.category == "PLA+" -> "$material+"
                finish == FinishType.TRANSLUCENT || variant.isTranslucent -> "$material Translucent"
                finish in setOf(FinishType.MATTE, FinishType.MARBLE, FinishType.WOOD,
                    FinishType.GALAXY, FinishType.SPARKLE) -> "$material ${finish.displayEn}"
                else -> name
            }
            row.filterNotNull().firstOrNull { it.replace('-', ' ').equals(candidate.replace('-', ' '), true) }
                ?: material
        }
        // Only EPC can represent a polymer for which no CANVAS family ID exists.
        if (family < 0) return ElegooTagData(
            material = material.filter { it in 'A'..'Z' || it in '0'..'9' }.take(4).ifEmpty { "UNKN" },
            subtype = if (variant.finish == FinishType.CF) "CF" else "",
            rgbaHex = rgbaHex.removePrefix("#").take(6).uppercase() + "FF",
            diameterMm = variant.diameterMm,
            weightG = weightG,
            productionDate = productionDate,
            format = ElegooFormat.EPC_256,
        )
        return ElegooTagData(
            material = material,
            subtype = subtype,
            rgbaHex = rgbaHex.removePrefix("#").uppercase(),
            nozzleMinC = variant.minHotendC,
            nozzleMaxC = variant.maxHotendC,
            bedMinC = variant.bedTempC,
            bedMaxC = variant.bedTempC,
            weightG = weightG,
            diameterMm = variant.diameterMm,
            productionDate = productionDate,
        )
    }
}
