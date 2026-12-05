/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.LabColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM colorimetric conversions (IEC 61966-2-1 sRGB -> CIE XYZ D65/2deg -> CIELAB)
 * and Sharma-Wu-Dalal (2005) CIEDE2000 color difference.
 */
object ColorMath {
    private const val D65_XN = 0.95047
    private const val D65_YN = 1.00000
    private const val D65_ZN = 1.08883
    private const val LAB_EPSILON = 216.0 / 24389.0
    private const val LAB_KAPPA = 24389.0 / 27.0
    private const val POW25_7 = 6103515625.0 // 25^7

    /** Bright neutral appearance target for completely transparent/clear filaments (alpha == 0). */
    val CLEAR_FILAMENT_LAB = LabColor(l = 86.0, a = 0.0, b = 2.0)

    fun srgbToLab(r: Int, g: Int, b: Int): LabColor {
        val rLin = inverseCompand(r.coerceIn(0, 255) / 255.0)
        val gLin = inverseCompand(g.coerceIn(0, 255) / 255.0)
        val bLin = inverseCompand(b.coerceIn(0, 255) / 255.0)

        val x = 0.4124564 * rLin + 0.3575761 * gLin + 0.1804375 * bLin
        val y = 0.2126729 * rLin + 0.7151522 * gLin + 0.0721750 * bLin
        val z = 0.0193339 * rLin + 0.1191920 * gLin + 0.9503041 * bLin

        val fx = labF(x / D65_XN)
        val fy = labF(y / D65_YN)
        val fz = labF(z / D65_ZN)

        return LabColor(
            l = 116.0 * fy - 16.0,
            a = 500.0 * (fx - fy),
            b = 200.0 * (fy - fz),
        )
    }

    /** Converts RRGGBBAA hex (e.g. "FF6A13FF") to D65/2deg CIELAB. Handles alpha==0 as Clear. */
    fun rgbaHexToLab(rgbaHex: String): LabColor {
        val clean = rgbaHex.removePrefix("#").trim()
        require(clean.length == 8) { "Expected 8-char RRGGBBAA hex, got '$rgbaHex'" }
        val r = clean.substring(0, 2).toInt(16)
        val g = clean.substring(2, 4).toInt(16)
        val b = clean.substring(4, 6).toInt(16)
        val a = clean.substring(6, 8).toInt(16)
        if (a == 0) return CLEAR_FILAMENT_LAB
        return srgbToLab(r, g, b)
    }

    /** Alpha-blends RRGGBBAA over a neutral spool-backing gray (#D8D8D8) and converts to CIELAB. */
    fun rgbaHexToCompositedLab(
        rgbaHex: String,
        bgR: Int = 216,
        bgG: Int = 216,
        bgB: Int = 216,
    ): LabColor {
        val clean = rgbaHex.removePrefix("#").trim()
        require(clean.length == 8) { "Expected 8-char RRGGBBAA hex, got '$rgbaHex'" }
        val r = clean.substring(0, 2).toInt(16)
        val g = clean.substring(2, 4).toInt(16)
        val b = clean.substring(4, 6).toInt(16)
        val alpha = clean.substring(6, 8).toInt(16) / 255.0
        if (alpha <= 0.0) return CLEAR_FILAMENT_LAB
        val outR = (r * alpha + bgR * (1.0 - alpha)).toInt().coerceIn(0, 255)
        val outG = (g * alpha + bgG * (1.0 - alpha)).toInt().coerceIn(0, 255)
        val outB = (b * alpha + bgB * (1.0 - alpha)).toInt().coerceIn(0, 255)
        return srgbToLab(outR, outG, outB)
    }

    fun deltaE76(lab1: LabColor, lab2: LabColor): Double {
        val dl = lab1.l - lab2.l
        val da = lab1.a - lab2.a
        val db = lab1.b - lab2.b
        return sqrt(dl * dl + da * da + db * db)
    }

    /**
     * Exact CIEDE2000 (Sharma, Wu, Dalal 2005) color difference with parametric weights kL, kC, kH.
     */
    fun deltaE2000(
        lab1: LabColor,
        lab2: LabColor,
        kL: Double = 1.0,
        kC: Double = 1.0,
        kH: Double = 1.0,
    ): Double {
        val l1 = lab1.l
        val a1 = lab1.a
        val b1 = lab1.b
        val l2 = lab2.l
        val a2 = lab2.a
        val b2 = lab2.b

        val c1 = hypot(a1, b1)
        val c2 = hypot(a2, b2)
        val cBar = 0.5 * (c1 + c2)
        val cBar7 = cBar.pow(7)
        val g = 0.5 * (1.0 - sqrt(cBar7 / (cBar7 + POW25_7)))

        val a1Prime = (1.0 + g) * a1
        val a2Prime = (1.0 + g) * a2
        val c1Prime = hypot(a1Prime, b1)
        val c2Prime = hypot(a2Prime, b2)

        val h1Prime = hueAngleDeg(a1Prime, b1)
        val h2Prime = hueAngleDeg(a2Prime, b2)

        val dLPrime = l2 - l1
        val dCPrime = c2Prime - c1Prime

        val cProd = c1Prime * c2Prime
        val dhPrime = when {
            cProd == 0.0 -> 0.0
            abs(h2Prime - h1Prime) <= 180.0 -> h2Prime - h1Prime
            h2Prime - h1Prime > 180.0 -> (h2Prime - h1Prime) - 360.0
            else -> (h2Prime - h1Prime) + 360.0
        }
        val dHPrime = 2.0 * sqrt(cProd) * sin(Math.toRadians(dhPrime * 0.5))

        val lBarPrime = 0.5 * (l1 + l2)
        val cBarPrime = 0.5 * (c1Prime + c2Prime)
        val hBarPrime = when {
            cProd == 0.0 -> h1Prime + h2Prime
            abs(h1Prime - h2Prime) <= 180.0 -> 0.5 * (h1Prime + h2Prime)
            h1Prime + h2Prime < 360.0 -> 0.5 * (h1Prime + h2Prime + 360.0)
            else -> 0.5 * (h1Prime + h2Prime - 360.0)
        }

        val t = 1.0 -
            0.17 * cos(Math.toRadians(hBarPrime - 30.0)) +
            0.24 * cos(Math.toRadians(2.0 * hBarPrime)) +
            0.32 * cos(Math.toRadians(3.0 * hBarPrime + 6.0)) -
            0.20 * cos(Math.toRadians(4.0 * hBarPrime - 63.0))

        val dTheta = 30.0 * exp(-((hBarPrime - 275.0) / 25.0).pow(2))
        val cBarPrime7 = cBarPrime.pow(7)
        val rC = 2.0 * sqrt(cBarPrime7 / (cBarPrime7 + POW25_7))

        val lTerm = (lBarPrime - 50.0).pow(2)
        val sL = 1.0 + (0.015 * lTerm) / sqrt(20.0 + lTerm)
        val sC = 1.0 + 0.045 * cBarPrime
        val sH = 1.0 + 0.015 * cBarPrime * t
        val rT = -sin(Math.toRadians(2.0 * dTheta)) * rC

        val termL = dLPrime / (kL * sL)
        val termC = dCPrime / (kC * sC)
        val termH = dHPrime / (kH * sH)

        val sq = termL * termL + termC * termC + termH * termH + rT * termC * termH
        return sqrt(max(0.0, sq))
    }

    /**
     * Smartphone-camera adaptive CIEDE2000:
     * Keeps kL ~ 1.0 on achromatic Black/Gray/White (C' < 15) so shades stay separated,
     * and smoothly relaxes kL to 1.5 on chromatic filaments to absorb exposure/shading drift.
     */
    fun deltaE2000Adaptive(
        sample: LabColor,
        reference: LabColor,
        extraLightnessTolerance: Double = 0.0,
    ): Double {
        val c1 = hypot(sample.a, sample.b)
        val c2 = hypot(reference.a, reference.b)
        val maxC = max(c1, c2)
        val kL = 1.0 + 0.5 * min(1.0, maxC / 15.0) + max(0.0, extraLightnessTolerance)
        return deltaE2000(sample, reference, kL = kL, kC = 1.0, kH = 1.0)
    }

    /** Heuristic detecting kraft cardboard box/flange background in crosshair ROI. */
    fun isCardboardBrown(lab: LabColor): Boolean =
        lab.l in 40.0..72.0 && lab.a in 4.0..18.0 && lab.b in 12.0..32.0

    /** Heuristic detecting neutral white / light-gray paper sticker background in crosshair ROI. */
    fun isNeutralPaperWhite(lab: LabColor): Boolean =
        lab.l >= 72.0 && hypot(lab.a, lab.b) < 10.0

    private fun inverseCompand(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun labF(t: Double): Double =
        if (t > LAB_EPSILON) cbrt(t) else (LAB_KAPPA * t + 16.0) / 116.0

    private fun hueAngleDeg(aPrime: Double, b: Double): Double {
        if (aPrime == 0.0 && b == 0.0) return 0.0
        val deg = atan2(b, aPrime) * (180.0 / PI)
        return if (deg >= 0.0) deg else deg + 360.0
    }
}
