package com.cleanlr.engine.stage

import com.cleanlr.engine.SplineInterpolator
import com.cleanlr.model.EditRecipe
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Beat-Lightroom Feature: True Adobe / DaVinci Resolve 3D .cube LUT Exporter.
 *
 * Bakes any non-destructive [EditRecipe] (White Balance, Exposure, Contrast, Highlights/Shadows,
 * Whites/Blacks, Vibrance/Saturation, RGB+Master Tone Curves, Color Grading, B&W) into an
 * industry-standard 3D .cube LUT file usable in DaVinci Resolve, Premiere Pro, Final Cut Pro,
 * and CleanLightroom's own video pipeline.
 */
object CubeLutExporter {

    /**
     * Generates a complete .cube LUT string at the requested lattice [size] (17 or 33 recommended).
     */
    fun generateCubeString(
        recipe: EditRecipe,
        title: String = "StudioRAW Look",
        size: Int = 33
    ): String {
        val lutSize = size.coerceIn(9, 65)
        val synced = recipe.syncLegacyFields()
        val pointCurveLut = SplineInterpolator.generateLut256(synced.curves)
        val rgbaCurveLut = SplineInterpolator.generateRgbaLut256(synced.curves)

        val sb = StringBuilder(lutSize * lutSize * lutSize * 28 + 256)
        val safeTitle = title.replace("\"", "'").replace("\n", " ").trim().ifEmpty { "StudioRAW Look" }
        sb.append("# Created by CleanLightroom (StudioRAW)\n")
        sb.append("TITLE \"$safeTitle\"\n")
        sb.append("DOMAIN_MIN 0.000000 0.000000 0.000000\n")
        sb.append("DOMAIN_MAX 1.000000 1.000000 1.000000\n")
        sb.append("LUT_3D_SIZE $lutSize\n\n")

        val denom = (lutSize - 1).toFloat()
        // Standard .cube order: Red varies fastest, then Green, then Blue
        for (bi in 0 until lutSize) {
            val bIn = bi / denom
            for (gi in 0 until lutSize) {
                val gIn = gi / denom
                for (ri in 0 until lutSize) {
                    val rIn = ri / denom
                    val (rOut, gOut, bOut) = evaluateColor(rIn, gIn, bIn, synced, pointCurveLut, rgbaCurveLut)
                    sb.append(String.format(Locale.US, "%.6f %.6f %.6f\n", rOut, gOut, bOut))
                }
            }
        }
        return sb.toString()
    }

    /**
     * Writes the baked 3D LUT directly to [outputFile].
     */
    fun exportToCubeFile(
        recipe: EditRecipe,
        outputFile: File,
        title: String = "StudioRAW Look",
        size: Int = 33
    ): File {
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(generateCubeString(recipe, title, size), Charsets.UTF_8)
        return outputFile
    }

    private fun evaluateColor(
        rSrgb: Float,
        gSrgb: Float,
        bSrgb: Float,
        recipe: EditRecipe,
        pointCurveLut: ByteArray,
        rgbaCurveLut: ByteArray
    ): Triple<Float, Float, Float> {
        // 1. sRGB -> Linear
        var r = srgbToLinear(rSrgb)
        var g = srgbToLinear(gSrgb)
        var b = srgbToLinear(bSrgb)

        val basic = recipe.basic

        // 2. White Balance (Temperature & Tint relative to 5500K neutral)
        val tempDelta = ((basic.temperature - 5500f) / 4500f).coerceIn(-1f, 1f)
        val tintDelta = (basic.tint / 150f).coerceIn(-1f, 1f)
        r *= (1f + tempDelta * 0.22f + tintDelta * 0.08f).coerceIn(0.4f, 2.2f)
        g *= (1f - tintDelta * 0.14f).coerceIn(0.4f, 2.2f)
        b *= (1f - tempDelta * 0.24f + tintDelta * 0.08f).coerceIn(0.4f, 2.2f)

        // 3. Exposure (EV)
        if (basic.exposure != 0f) {
            val expGain = 2f.pow(basic.exposure.coerceIn(-5f, 5f))
            r *= expGain
            g *= expGain
            b *= expGain
        }

        // 4. Highlights / Shadows / Whites / Blacks in luminance domain
        val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceAtLeast(0f)
        val hiMask = smoothstep(0.42f, 0.96f, luma)
        val shMask = 1f - smoothstep(0.02f, 0.45f, luma)
        val toneGain = 2f.pow(
            (basic.highlights / 100f) * 0.85f * hiMask +
                (basic.shadows / 100f) * 0.85f * shMask +
                (basic.whites / 100f) * 0.45f * smoothstep(0.65f, 1.0f, luma) +
                (basic.blacks / 100f) * 0.40f * (1f - smoothstep(0.0f, 0.25f, luma))
        )
        r = (r * toneGain).coerceAtLeast(0f)
        g = (g * toneGain).coerceAtLeast(0f)
        b = (b * toneGain).coerceAtLeast(0f)

        // 5. Contrast around 18% middle gray
        if (basic.contrast != 0f) {
            val c = 1f + (basic.contrast / 100f) * 0.65f
            r = ((r - 0.18f) * c + 0.18f).coerceAtLeast(0f)
            g = ((g - 0.18f) * c + 0.18f).coerceAtLeast(0f)
            b = ((b - 0.18f) * c + 0.18f).coerceAtLeast(0f)
        }

        // 6. Vibrance (shadow-guarded) & Saturation
        val l = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceAtLeast(0f)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val sat = if (maxC > 1e-5f) (maxC - minC) / maxC else 0f
        val shadowGuard = smoothstep(0.02f, 0.12f, l)
        val vibScale = if (basic.vibrance >= 0f) {
            (basic.vibrance / 100f) * (1f - sat) * shadowGuard * 0.85f
        } else {
            (basic.vibrance / 100f) * 0.85f
        }
        val totalSat = (1f + (basic.saturation / 100f) + vibScale).coerceIn(0f, 2.5f)
        r = (l + (r - l) * totalSat).coerceAtLeast(0f)
        g = (l + (g - l) * totalSat).coerceAtLeast(0f)
        b = (l + (b - l) * totalSat).coerceAtLeast(0f)

        // 7. Color Grading (Shadows / Midtones / Highlights wheels)
        val cg = recipe.colorGrading
        val cgL = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        val wSh = 1f - smoothstep(0.05f, 0.50f, cgL)
        val wHi = smoothstep(0.50f, 0.95f, cgL)
        val wMid = (1f - wSh - wHi).coerceAtLeast(0f)
        val (sr, sg, sb) = wheelTint(cg.shadows.hue, cg.shadows.saturation, wSh * 0.18f)
        val (mr, mg, mb) = wheelTint(cg.midtones.hue, cg.midtones.saturation, wMid * 0.15f)
        val (hr, hg, hb) = wheelTint(cg.highlights.hue, cg.highlights.saturation, wHi * 0.18f)
        r = (r + sr + mr + hr).coerceAtLeast(0f)
        g = (g + sg + mg + hg).coerceAtLeast(0f)
        b = (b + sb + mb + hb).coerceAtLeast(0f)

        // 8. Black & White conversion if enabled
        if (recipe.isBlackAndWhite) {
            val mono = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceAtLeast(0f)
            r = mono; g = mono; b = mono
        }

        // 9. AgX-inspired highlight chroma roll-off + Linear -> sRGB
        val peak = max(r, max(g, b))
        if (peak > 0.92f) {
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val desat = smoothstep(0.92f, 1.85f, peak) * 0.55f
            val compPeak = 0.92f + (peak - 0.92f) / (1f + (peak - 0.92f) * 1.45f)
            val ratio = compPeak / peak
            r = (r + (lum - r) * desat) * ratio
            g = (g + (lum - g) * desat) * ratio
            b = (b + (lum - b) * desat) * ratio
        }

        var ro = linearToSrgb(r)
        var go = linearToSrgb(g)
        var bo = linearToSrgb(b)

        // 10. Apply 256-entry Parametric/Point curve + Composite/RGB 4-channel ByteArray LUTs
        if (pointCurveLut.size >= 256) {
            ro = sampleByteLut1D(pointCurveLut, ro)
            go = sampleByteLut1D(pointCurveLut, go)
            bo = sampleByteLut1D(pointCurveLut, bo)
        }
        if (rgbaCurveLut.size >= 256 * 4) {
            ro = sampleByteLutRgba(rgbaCurveLut, ro, 0)
            go = sampleByteLutRgba(rgbaCurveLut, go, 1)
            bo = sampleByteLutRgba(rgbaCurveLut, bo, 2)
        }

        return Triple(ro.coerceIn(0f, 1f), go.coerceIn(0f, 1f), bo.coerceIn(0f, 1f))
    }

    private fun sampleByteLut1D(lut: ByteArray, x: Float): Float {
        val pos = x.coerceIn(0f, 1f) * 255f
        val idx0 = pos.toInt().coerceIn(0, 255)
        val idx1 = (idx0 + 1).coerceIn(0, 255)
        val frac = pos - idx0
        val v0 = (lut[idx0].toInt() and 0xFF) / 255f
        val v1 = (lut[idx1].toInt() and 0xFF) / 255f
        return (v0 + (v1 - v0) * frac).coerceIn(0f, 1f)
    }

    private fun sampleByteLutRgba(lut: ByteArray, x: Float, channelOffset: Int): Float {
        val pos = x.coerceIn(0f, 1f) * 255f
        val idx0 = pos.toInt().coerceIn(0, 255)
        val idx1 = (idx0 + 1).coerceIn(0, 255)
        val frac = pos - idx0
        val v0 = (lut[idx0 * 4 + channelOffset].toInt() and 0xFF) / 255f
        val v1 = (lut[idx1 * 4 + channelOffset].toInt() and 0xFF) / 255f
        return (v0 + (v1 - v0) * frac).coerceIn(0f, 1f)
    }

    private fun wheelTint(hueDeg: Float, sat: Float, strength: Float): Triple<Float, Float, Float> {
        if (sat <= 0.001f || strength <= 0.0001f) return Triple(0f, 0f, 0f)
        val rad = Math.toRadians(hueDeg.toDouble())
        val amount = (sat / 100f).coerceIn(0f, 1f) * strength
        val r = (cos(rad) * amount).toFloat()
        val g = (cos(rad - 2.0943951) * amount).toFloat()
        val b = (cos(rad + 2.0943951) * amount).toFloat()
        return Triple(r, g, b)
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun srgbToLinear(c: Float): Float {
        val v = c.coerceIn(0f, 1f)
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun linearToSrgb(c: Float): Float {
        val v = c.coerceIn(0f, 1f)
        return if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
    }
}
