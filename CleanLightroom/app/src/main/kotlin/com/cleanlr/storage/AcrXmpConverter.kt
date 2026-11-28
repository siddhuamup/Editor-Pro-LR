package com.cleanlr.storage

import com.cleanlr.model.*
import java.util.Locale
import java.util.regex.Pattern

/**
 * Task T7 & T9: Bidirectional Adobe Camera Raw (ACR) XMP Converter
 *
 * Implements genuine Adobe Camera Raw Process Version 2012 (PV2012) XMP specification.
 * Converts [EditRecipe] <-> ACR `crs:` XML with defensive fallback for third-party presets.
 */
object AcrXmpConverter {

    /**
     * Serializes an [EditRecipe] to standard Adobe Camera Raw XMP packet.
     */
    fun toXmp(recipe: EditRecipe): String {
        val b = recipe.basic
        val e = recipe.effects
        val d = recipe.detail
        val h = recipe.hsl
        val cg = recipe.colorGrading
        val p = recipe.presence

        val texture = if (e.texture != 0f) e.texture else p.texture
        val clarity = if (e.clarity != 0f) e.clarity else p.clarity
        val dehaze = if (e.dehaze != 0f) e.dehaze else p.dehaze
        val vibrance = if (b.vibrance != 0f) b.vibrance else p.vibrance
        val saturation = if (b.saturation != 0f) b.saturation else p.saturation

        val vignetteStyleCode = when (e.vignetteStyle.trim().lowercase()) {
            "color priority", "color_priority", "color", "2" -> 2
            "paint overlay", "paint_overlay", "paint", "3" -> 3
            else -> 1
        }

        return """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 7.0-c000 1.000000, 0000/00/00-00:00:00">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:crs="http://ns.adobe.com/camera-raw-settings/1.0/"
                  crs:Version="15.4"
                  crs:ProcessVersion="11.0"
                  crs:WhiteBalance="Custom"
                  crs:Temperature="${b.temperature.toInt()}"
                  crs:Tint="${b.tint.toInt()}"
                  crs:Exposure2012="${String.format(Locale.US, "%.2f", b.exposure)}"
                  crs:Contrast2012="${b.contrast.toInt()}"
                  crs:Highlights2012="${b.highlights.toInt()}"
                  crs:Shadows2012="${b.shadows.toInt()}"
                  crs:Whites2012="${b.whites.toInt()}"
                  crs:Blacks2012="${b.blacks.toInt()}"
                  crs:Texture="${texture.toInt()}"
                  crs:Clarity2012="${clarity.toInt()}"
                  crs:Dehaze="${dehaze.toInt()}"
                  crs:Vibrance="${vibrance.toInt()}"
                  crs:Saturation="${saturation.toInt()}"
                  crs:PostCropVignetteAmount="${e.vignetteAmount.toInt()}"
                  crs:PostCropVignetteMidpoint="${e.vignetteMidpoint.toInt()}"
                  crs:PostCropVignetteFeather="${e.vignetteFeather.toInt()}"
                  crs:PostCropVignetteStyle="$vignetteStyleCode"
                  crs:GrainAmount="${e.grainAmount.toInt()}"
                  crs:GrainSize="${e.grainSize.toInt()}"
                  crs:GrainRoughness="${e.grainRoughness.toInt()}"
                  crs:Sharpness="${d.sharpening.toInt()}"
                  crs:SharpenRadius="${String.format(Locale.US, "%.1f", d.sharpenRadius)}"
                  crs:SharpenDetail="${d.sharpenDetail.toInt()}"
                  crs:SharpenEdgeMasking="${d.sharpenMasking.toInt()}"
                  crs:LuminanceSmoothing="${d.luminanceNoise.toInt()}"
                  crs:ColorNoiseReduction="${d.colorNoise.toInt()}"
                  crs:Defringe="${d.defringe.toInt()}"
                  crs:HueAdjustmentRed="${h.red.hue.toInt()}"
                  crs:HueAdjustmentOrange="${h.orange.hue.toInt()}"
                  crs:HueAdjustmentYellow="${h.yellow.hue.toInt()}"
                  crs:HueAdjustmentGreen="${h.green.hue.toInt()}"
                  crs:HueAdjustmentAqua="${h.aqua.hue.toInt()}"
                  crs:HueAdjustmentBlue="${h.blue.hue.toInt()}"
                  crs:HueAdjustmentPurple="${h.purple.hue.toInt()}"
                  crs:HueAdjustmentMagenta="${h.magenta.hue.toInt()}"
                  crs:SaturationAdjustmentRed="${h.red.saturation.toInt()}"
                  crs:SaturationAdjustmentOrange="${h.orange.saturation.toInt()}"
                  crs:SaturationAdjustmentYellow="${h.yellow.saturation.toInt()}"
                  crs:SaturationAdjustmentGreen="${h.green.saturation.toInt()}"
                  crs:SaturationAdjustmentAqua="${h.aqua.saturation.toInt()}"
                  crs:SaturationAdjustmentBlue="${h.blue.saturation.toInt()}"
                  crs:SaturationAdjustmentPurple="${h.purple.saturation.toInt()}"
                  crs:SaturationAdjustmentMagenta="${h.magenta.saturation.toInt()}"
                  crs:LuminanceAdjustmentRed="${h.red.luminance.toInt()}"
                  crs:LuminanceAdjustmentOrange="${h.orange.luminance.toInt()}"
                  crs:LuminanceAdjustmentYellow="${h.yellow.luminance.toInt()}"
                  crs:LuminanceAdjustmentGreen="${h.green.luminance.toInt()}"
                  crs:LuminanceAdjustmentAqua="${h.aqua.luminance.toInt()}"
                  crs:LuminanceAdjustmentBlue="${h.blue.luminance.toInt()}"
                  crs:LuminanceAdjustmentPurple="${h.purple.luminance.toInt()}"
                  crs:LuminanceAdjustmentMagenta="${h.magenta.luminance.toInt()}"
                  crs:ColorGradeShadowHue="${cg.shadows.hue.toInt()}"
                  crs:ColorGradeShadowSat="${cg.shadows.saturation.toInt()}"
                  crs:ColorGradeShadowLum="${cg.shadows.luminance.toInt()}"
                  crs:ColorGradeMidtoneHue="${cg.midtones.hue.toInt()}"
                  crs:ColorGradeMidtoneSat="${cg.midtones.saturation.toInt()}"
                  crs:ColorGradeMidtoneLum="${cg.midtones.luminance.toInt()}"
                  crs:ColorGradeHighlightHue="${cg.highlights.hue.toInt()}"
                  crs:ColorGradeHighlightSat="${cg.highlights.saturation.toInt()}"
                  crs:ColorGradeHighlightLum="${cg.highlights.luminance.toInt()}"
                  crs:ColorGradeBlending="${cg.blending.toInt()}"
                  crs:ColorGradeBalance="${cg.balance.toInt()}">
                  <crs:ToneCurvePV2012>
                    <rdf:Seq>
                      ${recipe.curves.composite.joinToString("\n                      ") { "<rdf:li>${it.x.toInt()}, ${it.y.toInt()}</rdf:li>" }}
                    </rdf:Seq>
                  </crs:ToneCurvePV2012>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
    }

    /**
     * Parses an Adobe Camera Raw XMP packet into an [EditRecipe].
     * Supports both attribute syntax (`crs:Exposure2012="0.5"`) and element tag syntax.
     */
    fun fromXmp(xmpString: String, base: EditRecipe = EditRecipe()): EditRecipe {
        fun extractString(attr: String): String? {
            val attrPattern = Pattern.compile("crs:$attr\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE)
            val matcher = attrPattern.matcher(xmpString)
            if (matcher.find()) {
                return matcher.group(1)?.trim()
            }
            val tagPattern = Pattern.compile("<crs:$attr>([^<]+)</crs:$attr>", Pattern.CASE_INSENSITIVE)
            val tagMatcher = tagPattern.matcher(xmpString)
            if (tagMatcher.find()) {
                return tagMatcher.group(1)?.trim()
            }
            return null
        }

        fun extractFloat(attr: String, default: Float): Float {
            return extractString(attr)?.toFloatOrNull() ?: default
        }

        val parsedVignetteStyle = when (extractString("PostCropVignetteStyle")?.lowercase()) {
            "2", "color priority", "color_priority", "color" -> "Color Priority"
            "3", "paint overlay", "paint_overlay", "paint" -> "Paint Overlay"
            "1", "highlight priority", "highlight_priority", "highlight" -> "Highlight Priority"
            else -> base.effects.vignetteStyle
        }

        val parsedBasic = BasicAdjustments(
            exposure = extractFloat("Exposure2012", base.basic.exposure),
            contrast = extractFloat("Contrast2012", base.basic.contrast),
            highlights = extractFloat("Highlights2012", base.basic.highlights),
            shadows = extractFloat("Shadows2012", base.basic.shadows),
            whites = extractFloat("Whites2012", base.basic.whites),
            blacks = extractFloat("Blacks2012", base.basic.blacks),
            temperature = extractFloat("Temperature", base.basic.temperature),
            tint = extractFloat("Tint", base.basic.tint),
            vibrance = extractFloat("Vibrance", base.basic.vibrance),
            saturation = extractFloat("Saturation", base.basic.saturation)
        )

        val parsedEffects = EffectsAdjustments(
            texture = extractFloat("Texture", base.effects.texture),
            clarity = extractFloat("Clarity2012", base.effects.clarity),
            dehaze = extractFloat("Dehaze", base.effects.dehaze),
            vignetteAmount = extractFloat("PostCropVignetteAmount", base.effects.vignetteAmount),
            vignetteMidpoint = extractFloat("PostCropVignetteMidpoint", base.effects.vignetteMidpoint),
            vignetteFeather = extractFloat("PostCropVignetteFeather", base.effects.vignetteFeather),
            grainAmount = extractFloat("GrainAmount", base.effects.grainAmount),
            grainSize = extractFloat("GrainSize", base.effects.grainSize),
            grainRoughness = extractFloat("GrainRoughness", base.effects.grainRoughness),
            vignetteStyle = parsedVignetteStyle
        )

        val parsedDetail = DetailAdjustments(
            sharpening = extractFloat("Sharpness", base.detail.sharpening),
            sharpenRadius = extractFloat("SharpenRadius", base.detail.sharpenRadius),
            sharpenDetail = extractFloat("SharpenDetail", base.detail.sharpenDetail),
            sharpenMasking = extractFloat("SharpenEdgeMasking", base.detail.sharpenMasking),
            luminanceNoise = extractFloat("LuminanceSmoothing", base.detail.luminanceNoise),
            colorNoise = extractFloat("ColorNoiseReduction", base.detail.colorNoise),
            defringe = extractFloat("Defringe", base.detail.defringe),
            vignetteStyle = parsedVignetteStyle
        )

        val parsedHsl = HslAdjustments(
            red = HslValues(
                hue = extractFloat("HueAdjustmentRed", base.hsl.red.hue),
                saturation = extractFloat("SaturationAdjustmentRed", base.hsl.red.saturation),
                luminance = extractFloat("LuminanceAdjustmentRed", base.hsl.red.luminance)
            ),
            orange = HslValues(
                hue = extractFloat("HueAdjustmentOrange", base.hsl.orange.hue),
                saturation = extractFloat("SaturationAdjustmentOrange", base.hsl.orange.saturation),
                luminance = extractFloat("LuminanceAdjustmentOrange", base.hsl.orange.luminance)
            ),
            yellow = HslValues(
                hue = extractFloat("HueAdjustmentYellow", base.hsl.yellow.hue),
                saturation = extractFloat("SaturationAdjustmentYellow", base.hsl.yellow.saturation),
                luminance = extractFloat("LuminanceAdjustmentYellow", base.hsl.yellow.luminance)
            ),
            green = HslValues(
                hue = extractFloat("HueAdjustmentGreen", base.hsl.green.hue),
                saturation = extractFloat("SaturationAdjustmentGreen", base.hsl.green.saturation),
                luminance = extractFloat("LuminanceAdjustmentGreen", base.hsl.green.luminance)
            ),
            aqua = HslValues(
                hue = extractFloat("HueAdjustmentAqua", base.hsl.aqua.hue),
                saturation = extractFloat("SaturationAdjustmentAqua", base.hsl.aqua.saturation),
                luminance = extractFloat("LuminanceAdjustmentAqua", base.hsl.aqua.luminance)
            ),
            blue = HslValues(
                hue = extractFloat("HueAdjustmentBlue", base.hsl.blue.hue),
                saturation = extractFloat("SaturationAdjustmentBlue", base.hsl.blue.saturation),
                luminance = extractFloat("LuminanceAdjustmentBlue", base.hsl.blue.luminance)
            ),
            purple = HslValues(
                hue = extractFloat("HueAdjustmentPurple", base.hsl.purple.hue),
                saturation = extractFloat("SaturationAdjustmentPurple", base.hsl.purple.saturation),
                luminance = extractFloat("LuminanceAdjustmentPurple", base.hsl.purple.luminance)
            ),
            magenta = HslValues(
                hue = extractFloat("HueAdjustmentMagenta", base.hsl.magenta.hue),
                saturation = extractFloat("SaturationAdjustmentMagenta", base.hsl.magenta.saturation),
                luminance = extractFloat("LuminanceAdjustmentMagenta", base.hsl.magenta.luminance)
            )
        )

        val parsedColorGrading = ColorGrading(
            shadows = ColorGradingWheel(
                hue = extractFloat("ColorGradeShadowHue", base.colorGrading.shadows.hue),
                saturation = extractFloat("ColorGradeShadowSat", base.colorGrading.shadows.saturation),
                luminance = extractFloat("ColorGradeShadowLum", base.colorGrading.shadows.luminance)
            ),
            midtones = ColorGradingWheel(
                hue = extractFloat("ColorGradeMidtoneHue", base.colorGrading.midtones.hue),
                saturation = extractFloat("ColorGradeMidtoneSat", base.colorGrading.midtones.saturation),
                luminance = extractFloat("ColorGradeMidtoneLum", base.colorGrading.midtones.luminance)
            ),
            highlights = ColorGradingWheel(
                hue = extractFloat("ColorGradeHighlightHue", base.colorGrading.highlights.hue),
                saturation = extractFloat("ColorGradeHighlightSat", base.colorGrading.highlights.saturation),
                luminance = extractFloat("ColorGradeHighlightLum", base.colorGrading.highlights.luminance)
            ),
            blending = extractFloat("ColorGradeBlending", base.colorGrading.blending),
            balance = extractFloat("ColorGradeBalance", base.colorGrading.balance)
        )

        fun parseCurvePoints(tag: String): List<CurvePoint>? {
            val pattern = Pattern.compile("<crs:$tag>\\s*<rdf:Seq>(.*?)</rdf:Seq>\\s*</crs:$tag>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
            val matcher = pattern.matcher(xmpString)
            if (!matcher.find()) return null
            val seqContent = matcher.group(1) ?: return null
            val liPattern = Pattern.compile("<rdf:li>([^<]+)</rdf:li>", Pattern.CASE_INSENSITIVE)
            val liMatcher = liPattern.matcher(seqContent)
            val points = mutableListOf<CurvePoint>()
            while (liMatcher.find()) {
                val raw = liMatcher.group(1)?.trim() ?: continue
                val parts = raw.split(",").map { it.trim().toFloatOrNull() }
                if (parts.size == 2 && parts[0] != null && parts[1] != null) {
                    points.add(CurvePoint(parts[0]!!, parts[1]!!))
                }
            }
            if (points.isEmpty()) return null
            val maxCoord = points.maxOfOrNull { maxOf(it.x, it.y) } ?: 0f
            return if (maxCoord <= 1.0f && points.any { it.x > 0f || it.y > 0f }) {
                points.map { CurvePoint((it.x * 255f).coerceIn(0f, 255f), (it.y * 255f).coerceIn(0f, 255f)) }
            } else {
                points.map { CurvePoint(it.x.coerceIn(0f, 255f), it.y.coerceIn(0f, 255f)) }
            }
        }

        val parsedCurves = ToneCurves(
            composite = parseCurvePoints("ToneCurvePV2012") ?: parseCurvePoints("ToneCurve") ?: base.curves.composite,
            red = parseCurvePoints("ToneCurvePV2012Red") ?: base.curves.red,
            green = parseCurvePoints("ToneCurvePV2012Green") ?: base.curves.green,
            blue = parseCurvePoints("ToneCurvePV2012Blue") ?: base.curves.blue
        )

        return base.copy(
            basic = parsedBasic,
            effects = parsedEffects,
            detail = parsedDetail,
            hsl = parsedHsl,
            colorGrading = parsedColorGrading,
            curves = parsedCurves,
            presence = PresenceAdjustments(
                texture = parsedEffects.texture,
                clarity = parsedEffects.clarity,
                dehaze = parsedEffects.dehaze,
                vibrance = parsedBasic.vibrance,
                saturation = parsedBasic.saturation
            )
        )
    }
}
