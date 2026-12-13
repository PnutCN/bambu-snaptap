// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.bambusnaptap.ui.theme.HarmonyDarkColors
import com.bambusnaptap.ui.theme.HarmonyLightColors
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HarmonyProtocolTest {
    @Test
    fun badgeAndButtonContrastOnAllSurfaces() {
        fun checkContrast(text: Color, bg: Color) {
            val foreground = text.compositeOver(bg).luminance()
            val background = bg.luminance()
            val contrast = (maxOf(foreground, background) + 0.05f) / (minOf(foreground, background) + 0.05f)
            assertTrue("$text on $bg = $contrast", contrast >= 4.8f)
        }
        for (palette in listOf(HarmonyLightColors, HarmonyDarkColors)) {
            with(palette) {
                for (surface in listOf(canvas, card, sheet)) {
                    checkContrast(infoText, infoTint.compositeOver(surface))
                    checkContrast(alertText, alertTint.compositeOver(surface))
                    checkContrast(confirmText, confirmTint.compositeOver(surface))
                    checkContrast(warningText, warningTint.compositeOver(surface))
                    checkContrast(brand, brandTint.compositeOver(surface))
                    checkContrast(textSecondary, controlFill.compositeOver(surface))
                    checkContrast(textSecondary, surface)
                }
                checkContrast(brandOnColor, brand)
            }
        }
        checkContrast(Color.White, HarmonyLightColors.warningText)
        checkContrast(Color.White, HarmonyLightColors.alertText)
    }

    @Test
    fun bilingualStringsHaveIdenticalKeysAndFormatArguments() {
        fun strings(directory: String): Map<String, String> {
            val file = File("src/main/res/$directory/strings.xml")
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            return (0 until nodes.length).associate {
                val element = nodes.item(it)
                element.attributes.getNamedItem("name").nodeValue to element.textContent
            }
        }
        val en = strings("values")
        val zh = strings("values-zh")
        val format = Regex("""%(?:[0-9]+\$)?[-+0-9.]*[a-zA-Z]""")
        fun placeholders(value: String) = format.findAll(value.replace("%%", "")).map { it.value }.sorted().toList()
        assertEquals("Spool SnapTap", en["app_name"])
        assertEquals(en["app_name"], zh["app_name"])
        assertEquals(en.keys, zh.keys)
        for ((key, value) in en) {
            assertEquals(key, placeholders(value), placeholders(zh.getValue(key)))
        }
    }
}
