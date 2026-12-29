package com.cleanlr.preset

import com.cleanlr.model.*
import kotlinx.serialization.Serializable

/**
 * Task T6 & Section 10: Preset System (Lightroom Mobile Amount 0–200% Architecture) (Tips 381–400)
 *
 * Defines a curated photographic aesthetic preset with group categorization,
 * full recipe delta, and linear scaling from 0% (subtle/null) to 200% (intense).
 */
@Serializable
data class Preset(
    val id: String,
    val name: String,
    val group: String,
    val recipe: EditRecipe,
    val description: String = "",
    val isCustom: Boolean = false
)

/**
 * Manages preset library, 20+ starter pack, and Amount (0–200%) interpolation engine.
 */
object PresetManager {

    /**
     * Built-in Starter Pack matching Lightroom Mobile curated styles (20+ presets, Tip 391).
     */
    val STARTER_PACK: List<Preset> = listOf(
        // Group: Creative
        Preset(
            id = "preset_teal_orange",
            name = "Teal & Orange",
            group = "Creative",
            description = "Cinematic Hollywood contrast with warm skin tones and teal shadows",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.15f,
                    contrast = 20.0f,
                    highlights = -15.0f,
                    shadows = 10.0f,
                    vibrance = 15.0f,
                    saturation = -5.0f
                ),
                effects = EffectsAdjustments(texture = 10f, clarity = 15f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 195f, saturation = 35f, luminance = -5f),
                    highlights = ColorGradingWheel(hue = 38f, saturation = 40f, luminance = 5f),
                    blending = 55f,
                    balance = -10f
                )
            )
        ),
        Preset(
            id = "preset_cinematic_mood",
            name = "Cinematic Drama",
            group = "Creative",
            description = "High dynamic punch with moody deep shadows and faded blacks",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 30.0f,
                    highlights = -25.0f,
                    shadows = -15.0f,
                    whites = 10.0f,
                    blacks = 15.0f
                ),
                effects = EffectsAdjustments(dehaze = 15f, clarity = 20f, vignetteAmount = -25f)
            )
        ),
        Preset(
            id = "preset_cyberpunk_neon",
            name = "Cyberpunk Neon",
            group = "Creative",
            description = "Vibrant electric blues, hot magentas, and deep black backgrounds",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 25.0f,
                    highlights = 15.0f,
                    shadows = -20.0f,
                    whites = 20.0f,
                    blacks = -15.0f,
                    vibrance = 40.0f
                ),
                effects = EffectsAdjustments(clarity = 25f, dehaze = 20f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 220f, saturation = 45f, luminance = -10f),
                    highlights = ColorGradingWheel(hue = 320f, saturation = 50f, luminance = 10f)
                )
            )
        ),
        Preset(
            id = "preset_matte_cinema",
            name = "Matte Cinema",
            group = "Creative",
            description = "Lifted faded blacks, soft contrast, and muted analog roll-off",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = -15.0f,
                    highlights = -20.0f,
                    shadows = 25.0f,
                    blacks = 35.0f,
                    saturation = -10.0f
                ),
                effects = EffectsAdjustments(grainAmount = 20f, vignetteAmount = -15f)
            )
        ),
        Preset(
            id = "preset_golden_hour",
            name = "Golden Hour",
            group = "Creative",
            description = "Warm sunlight glow with honey highlights and soft amber tones",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.20f,
                    temperature = 6400f,
                    tint = 8f,
                    highlights = -15.0f,
                    shadows = 15.0f,
                    vibrance = 25.0f
                ),
                effects = EffectsAdjustments(clarity = -5f, vignetteAmount = -20f),
                colorGrading = ColorGrading(
                    highlights = ColorGradingWheel(hue = 45f, saturation = 35f, luminance = 8f)
                )
            )
        ),

        // Group: B&W
        Preset(
            id = "preset_bw_high_contrast",
            name = "B&W High Contrast",
            group = "B&W",
            description = "Punchy monochrome with crisp whites and velvety blacks",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 40.0f,
                    highlights = -20.0f,
                    shadows = 15.0f,
                    whites = 25.0f,
                    blacks = -20.0f,
                    saturation = -100.0f,
                    vibrance = -100.0f
                ),
                effects = EffectsAdjustments(texture = 15f, clarity = 25f, grainAmount = 15f)
            )
        ),
        Preset(
            id = "preset_bw_soft_film",
            name = "B&W Soft Film",
            group = "B&W",
            description = "Gentle tonal curve with vintage silver gelatin print look",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = -10.0f,
                    highlights = -10.0f,
                    shadows = 20.0f,
                    blacks = 25.0f,
                    saturation = -100.0f,
                    vibrance = -100.0f
                ),
                effects = EffectsAdjustments(texture = -5f, grainAmount = 30f, grainSize = 35f)
            )
        ),
        Preset(
            id = "preset_bw_dramatic",
            name = "Dramatic Monochrome",
            group = "B&W",
            description = "Deep shadows, intense sky darkening, and architectural clarity",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 50.0f,
                    highlights = -30.0f,
                    shadows = -25.0f,
                    whites = 30.0f,
                    blacks = -30.0f,
                    saturation = -100.0f,
                    vibrance = -100.0f
                ),
                effects = EffectsAdjustments(clarity = 35f, dehaze = 25f, vignetteAmount = -30f)
            )
        ),
        Preset(
            id = "preset_sepia_classic",
            name = "Sepia Classic",
            group = "B&W",
            description = "Timeless sepia tone with rich chocolate shadows and cream highlights",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 15.0f,
                    highlights = -10.0f,
                    shadows = 10.0f,
                    saturation = -100.0f,
                    vibrance = -100.0f
                ),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 35f, saturation = 30f, luminance = -5f),
                    highlights = ColorGradingWheel(hue = 42f, saturation = 25f, luminance = 5f)
                ),
                effects = EffectsAdjustments(grainAmount = 25f, vignetteAmount = -20f)
            )
        ),

        // Group: Portrait
        Preset(
            id = "preset_portrait_soft",
            name = "Soft Portrait",
            group = "Portrait",
            description = "Flattering skin tones with smooth textures and gentle highlights",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.20f,
                    contrast = -5.0f,
                    highlights = -20.0f,
                    shadows = 15.0f,
                    temperature = 5700f,
                    tint = 5f,
                    vibrance = 10.0f
                ),
                effects = EffectsAdjustments(texture = -15f, clarity = -10f, vignetteAmount = -15f)
            )
        ),
        Preset(
            id = "preset_portra_400",
            name = "Kodak Portra 400",
            group = "Portrait",
            description = "Iconic analog warmth, gentle pastel saturation, and natural skin glow",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.15f,
                    contrast = 10.0f,
                    highlights = -15.0f,
                    shadows = 18.0f,
                    temperature = 5850f,
                    tint = 4f,
                    vibrance = 12.0f,
                    saturation = -5.0f
                ),
                effects = EffectsAdjustments(texture = -5f, grainAmount = 22f, grainSize = 28f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 210f, saturation = 15f),
                    highlights = ColorGradingWheel(hue = 40f, saturation = 20f)
                )
            )
        ),
        Preset(
            id = "preset_fuji_astia",
            name = "Fuji Astia Soft",
            group = "Portrait",
            description = "Delicate skin gradation, soft highlights, and neutral organic tones",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.10f,
                    contrast = -8.0f,
                    highlights = -25.0f,
                    shadows = 20.0f,
                    vibrance = 15.0f
                ),
                effects = EffectsAdjustments(texture = -10f, clarity = -5f)
            )
        ),
        Preset(
            id = "preset_clean_bright",
            name = "Clean Bright Airy",
            group = "Portrait",
            description = "Luminous high-key tones, radiant whites, and soft airy contrast",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.40f,
                    contrast = -10.0f,
                    highlights = -30.0f,
                    shadows = 30.0f,
                    whites = 20.0f,
                    blacks = 15.0f,
                    vibrance = 18.0f
                ),
                effects = EffectsAdjustments(texture = -8f, clarity = -8f)
            )
        ),

        // Group: Landscape
        Preset(
            id = "preset_landscape_punch",
            name = "Punchy Landscape",
            group = "Landscape",
            description = "Rich foliage, dynamic sky contrast, and enhanced micro-texture",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 20.0f,
                    highlights = -35.0f,
                    shadows = 25.0f,
                    whites = 15.0f,
                    blacks = -10.0f,
                    vibrance = 35.0f,
                    saturation = 10.0f
                ),
                effects = EffectsAdjustments(texture = 25f, clarity = 20f, dehaze = 20f),
                detail = DetailAdjustments(sharpening = 60f, sharpenRadius = 1.0f, sharpenMasking = 50f)
            )
        ),
        Preset(
            id = "preset_moody_forest",
            name = "Moody Forest",
            group = "Landscape",
            description = "Deep evergreen tones, cool misty highlights, and muted warm foliage",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 15.0f,
                    highlights = -20.0f,
                    shadows = -15.0f,
                    temperature = 5100f,
                    tint = -8f,
                    vibrance = 15.0f,
                    saturation = -15.0f
                ),
                effects = EffectsAdjustments(clarity = 18f, dehaze = 10f, vignetteAmount = -25f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 160f, saturation = 25f, luminance = -8f),
                    highlights = ColorGradingWheel(hue = 80f, saturation = 20f)
                )
            )
        ),
        Preset(
            id = "preset_velvia_vivid",
            name = "Velvia Vivid",
            group = "Landscape",
            description = "High saturation landscape slide film with intense blues and greens",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 30.0f,
                    highlights = -25.0f,
                    shadows = 15.0f,
                    vibrance = 45.0f,
                    saturation = 20.0f
                ),
                effects = EffectsAdjustments(clarity = 22f, dehaze = 25f),
                detail = DetailAdjustments(sharpening = 70f, sharpenMasking = 40f)
            )
        ),
        Preset(
            id = "preset_sunset_glow",
            name = "Sunset Glow",
            group = "Landscape",
            description = "Crimson clouds, radiant orange horizon, and deepened twilight blues",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 20.0f,
                    highlights = -30.0f,
                    shadows = 20.0f,
                    temperature = 6800f,
                    tint = 15f,
                    vibrance = 30.0f
                ),
                effects = EffectsAdjustments(dehaze = 15f, clarity = 12f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 240f, saturation = 30f),
                    highlights = ColorGradingWheel(hue = 25f, saturation = 45f)
                )
            )
        ),

        // Group: Vintage
        Preset(
            id = "preset_vintage_warmth",
            name = "Vintage 1970",
            group = "Vintage",
            description = "Warm amber glow with nostalgic matte shadows and film grain",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.10f,
                    contrast = -15.0f,
                    shadows = 20.0f,
                    blacks = 25.0f,
                    temperature = 6200f,
                    tint = 12f,
                    saturation = -15.0f
                ),
                effects = EffectsAdjustments(
                    vignetteAmount = -30f,
                    vignetteFeather = 60f,
                    grainAmount = 40f,
                    grainRoughness = 60f
                )
            )
        ),
        Preset(
            id = "preset_urban_street",
            name = "Urban Street",
            group = "Vintage",
            description = "Gritty pavement tones, desaturated colors, and high edge definition",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 35.0f,
                    highlights = -20.0f,
                    shadows = -10.0f,
                    whites = 20.0f,
                    blacks = -15.0f,
                    saturation = -25.0f
                ),
                effects = EffectsAdjustments(texture = 30f, clarity = 35f, grainAmount = 25f)
            )
        ),
        Preset(
            id = "preset_bleach_bypass",
            name = "Bleach Bypass",
            group = "Vintage",
            description = "Silver retention bleach bypass with low saturation and piercing contrast",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    contrast = 45.0f,
                    highlights = -15.0f,
                    shadows = -20.0f,
                    whites = 25.0f,
                    blacks = -25.0f,
                    saturation = -60.0f
                ),
                effects = EffectsAdjustments(clarity = 40f, grainAmount = 35f)
            )
        ),
        Preset(
            id = "preset_nostalgia_90s",
            name = "Nostalgia 90s",
            group = "Vintage",
            description = "Disposable camera snapshot look with bright flash and green-tinted shadows",
            recipe = EditRecipe(
                basic = BasicAdjustments(
                    exposure = 0.25f,
                    contrast = 20.0f,
                    highlights = 15.0f,
                    shadows = 10.0f,
                    temperature = 5300f,
                    tint = -5f
                ),
                effects = EffectsAdjustments(grainAmount = 45f, grainSize = 40f, vignetteAmount = -20f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 135f, saturation = 20f)
                )
            )
        ),
        // World-Class Pro Film & Editorial Presets
        Preset(
            id = "preset_kodak_portra_400_pro",
            name = "Kodak Portra 400 Pro",
            group = "Film",
            description = "Warm pastel skin tones, lifted matte shadows, and subtle analog grain",
            recipe = EditRecipe(
                profile = "Kodak Portra 400",
                basic = BasicAdjustments(exposure = 0.15f, contrast = -6f, highlights = -28f, shadows = 24f, whites = 8f, blacks = 14f, temperature = 5950f, tint = 4f, vibrance = 12f, saturation = -6f),
                effects = EffectsAdjustments(clarity = -6f, grainAmount = 22f, grainSize = 28f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 42f, saturation = 10f, luminance = 4f),
                    highlights = ColorGradingWheel(hue = 36f, saturation = 14f, luminance = 4f)
                )
            ).syncLegacyFields()
        ),
        Preset(
            id = "preset_fuji_classic_chrome",
            name = "Fuji Classic Chrome",
            group = "Film",
            description = "Documentary desaturated greens, rich shadow contrast, and cool cyan skies",
            recipe = EditRecipe(
                profile = "Fujifilm Classic Chrome",
                basic = BasicAdjustments(exposure = 0.05f, contrast = 18f, highlights = -22f, shadows = -8f, whites = 10f, blacks = -6f, temperature = 5400f, vibrance = -10f, saturation = -12f),
                effects = EffectsAdjustments(texture = 12f, clarity = 14f, grainAmount = 16f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 205f, saturation = 16f, luminance = -4f),
                    midtones = ColorGradingWheel(hue = 45f, saturation = 8f)
                )
            ).syncLegacyFields()
        ),
        Preset(
            id = "preset_cinestill_800t_night",
            name = "CineStill 800T Night",
            group = "Film",
            description = "Tungsten balanced night street photography with neon teal shadows",
            recipe = EditRecipe(
                profile = "CineStill 800T",
                basic = BasicAdjustments(exposure = 0.10f, contrast = 22f, highlights = -18f, shadows = 18f, blacks = -10f, temperature = 4450f, tint = -6f, vibrance = 24f),
                effects = EffectsAdjustments(dehaze = 12f, clarity = 12f, grainAmount = 28f, vignetteAmount = -18f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 192f, saturation = 28f, luminance = -4f),
                    highlights = ColorGradingWheel(hue = 24f, saturation = 22f, luminance = 4f)
                )
            ).syncLegacyFields()
        ),
        Preset(
            id = "preset_leica_mono_street",
            name = "Leica Mono Street",
            group = "B&W",
            description = "High-microcontrast documentary monochrome with deep velvety blacks",
            recipe = EditRecipe(
                profile = "Fujifilm Acros 100",
                isBlackAndWhite = true,
                basic = BasicAdjustments(exposure = 0.05f, contrast = 34f, highlights = -16f, shadows = -14f, whites = 22f, blacks = -18f),
                effects = EffectsAdjustments(texture = 18f, clarity = 24f, grainAmount = 26f, vignetteAmount = -22f)
            ).syncLegacyFields()
        ),
        Preset(
            id = "preset_editorial_moody_dark",
            name = "Editorial Moody Dark",
            group = "Creative",
            description = "Rich dark editorial tones with muted greens and warm amber skin",
            recipe = EditRecipe(
                basic = BasicAdjustments(exposure = -0.25f, contrast = 24f, highlights = -32f, shadows = -12f, whites = -6f, blacks = 10f, temperature = 5850f, vibrance = -8f, saturation = -14f),
                effects = EffectsAdjustments(clarity = 16f, dehaze = 10f, vignetteAmount = -24f),
                colorGrading = ColorGrading(
                    shadows = ColorGradingWheel(hue = 210f, saturation = 18f, luminance = -8f),
                    highlights = ColorGradingWheel(hue = 38f, saturation = 16f)
                )
            ).syncLegacyFields()
        ),
        Preset(
            id = "preset_wedding_clean_airy",
            name = "Wedding Clean Airy",
            group = "Portrait",
            description = "Luminous soft highlights, creamy whites, and flattering natural skin tones",
            recipe = EditRecipe(
                profile = "Adobe Portrait",
                basic = BasicAdjustments(exposure = 0.35f, contrast = -10f, highlights = -26f, shadows = 36f, whites = 14f, blacks = 10f, temperature = 5750f, tint = 5f, vibrance = 8f, saturation = -6f),
                effects = EffectsAdjustments(clarity = -8f, texture = -4f)
            ).syncLegacyFields()
        ),
        Preset(
            id = "preset_japan_minimal_pastel",
            name = "Japan Minimal Pastel",
            group = "Creative",
            description = "Airy cyan-blue highlights, soft contrast, and delicate pastel palette",
            recipe = EditRecipe(
                basic = BasicAdjustments(exposure = 0.30f, contrast = -12f, highlights = -20f, shadows = 30f, whites = 12f, blacks = 12f, temperature = 5150f, tint = -4f, vibrance = 10f, saturation = -10f),
                effects = EffectsAdjustments(clarity = -10f, dehaze = -6f),
                colorGrading = ColorGrading(
                    highlights = ColorGradingWheel(hue = 198f, saturation = 16f, luminance = 6f),
                    shadows = ColorGradingWheel(hue = 215f, saturation = 10f, luminance = 6f)
                )
            ).syncLegacyFields()
        )
    )

    /**
     * All available presets: Curated starter styles merged with 531 authentic
     * color-science presets mined directly from Adobe Lightroom Mobile APK.
     */
    val ALL_PRESETS: List<Preset>
        get() {
            val mined = MinedPresetLibrary.PRESETS
            val starterIds = STARTER_PACK.map { it.id }.toSet()
            return STARTER_PACK + mined.filter { it.id !in starterIds }
        }

    fun getGroups(): List<String> = ALL_PRESETS.map { it.group }.distinct()

    fun getPresetsByGroup(group: String): List<Preset> =
        ALL_PRESETS.filter { it.group.equals(group, ignoreCase = true) }

    fun findPresetById(id: String): Preset? =
        ALL_PRESETS.find { it.id == id }

    fun isAdaptiveMaskPreset(preset: Preset): Boolean =
        preset.group.startsWith("Adaptive:", ignoreCase = true) &&
            !preset.group.equals("Adaptive: Blur Background", ignoreCase = true)

    fun isAdaptiveBlurPreset(preset: Preset): Boolean =
        preset.group.equals("Adaptive: Blur Background", ignoreCase = true)

    private fun buildAdaptiveSubMasks(preset: Preset): List<SubMask> {
        val subId = "adaptive_sub_${preset.id}"
        return when {
            preset.group.equals("Adaptive: Portrait", ignoreCase = true) -> {
                val n = preset.name.lowercase()
                val part = when {
                    "beard" in n -> "Facial Hair"
                    "eyebrow" in n -> "Eyebrows"
                    "clothes" in n -> "Clothes"
                    "eye" in n -> "Iris & Pupil"
                    "skin" in n -> "Face Skin"
                    "hair" in n -> "Hair"
                    "teeth" in n -> "Teeth"
                    "lip" in n -> "Lips"
                    else -> "Entire Person"
                }
                listOf(SubMask.SelectPeople(id = subId, personPart = part))
            }
            preset.group.equals("Adaptive: Sky", ignoreCase = true) -> {
                listOf(SubMask.AISky(id = subId))
            }
            preset.group.equals("Adaptive: Subject", ignoreCase = true) -> {
                listOf(SubMask.AISubject(id = subId))
            }
            preset.group.equals("Adaptive: Landscape", ignoreCase = true) -> {
                listOf(SubMask.AIBackground(id = subId))
            }
            else -> listOf(SubMask.AISubject(id = subId))
        }
    }

    /**
     * Scale a preset against a base recipe using the modern Amount slider (0% to 200%).
     *
     * Full Color Science Interpolation across ALL 9 pipeline domains:
     * - Basic (Exposure, Contrast, Highlights, Shadows, Whites, Blacks, Temp, Tint, Vibrance, Saturation)
     * - Effects (Texture, Clarity, Dehaze, Vignette 5-param, Grain 3-param)
     * - Detail (Sharpening, Radius, Detail, Masking, Luminance NR, Color NR)
     * - 8-Channel HSL (Red..Magenta x Hue, Saturation, Luminance = 24 channels)
     * - Tone Curves (Composite + R/G/B Point Curves + Parametric 4-zone splits)
     * - 3-Way + Global Color Grading Wheels (Shadows, Midtones, Highlights, Global, Blending, Balance)
     * - Lens Blur (Adaptive: Blur Background amount, bokeh shape, boost)
     * - Adaptive AI Mask Layers (Adaptive: Portrait, Subject, Sky, Landscape)
     * - Optics & Profile
     */
    fun applyPresetWithAmount(
        base: EditRecipe,
        preset: Preset,
        amount: Float = 100.0f
    ): EditRecipe {
        val scale = (amount.coerceIn(0f, 200f)) / 100.0f
        val p = preset.recipe

        fun scaleFloat(baseVal: Float, targetVal: Float, min: Float, max: Float): Float {
            val delta = targetVal - baseVal
            return (baseVal + delta * scale).coerceIn(min, max)
        }

        fun scaleHsl(baseCh: HslValues, targetCh: HslValues): HslValues = HslValues(
            hue = scaleFloat(baseCh.hue, targetCh.hue, -100f, 100f),
            saturation = scaleFloat(baseCh.saturation, targetCh.saturation, -100f, 100f),
            luminance = scaleFloat(baseCh.luminance, targetCh.luminance, -100f, 100f)
        )

        fun isIdentityCurve(pts: List<CurvePoint>): Boolean =
            pts.size <= 2 && pts.all { kotlin.math.abs(it.x - it.y) < 0.5f }

        fun scaleCurve(basePts: List<CurvePoint>, targetPts: List<CurvePoint>): List<CurvePoint> {
            if (scale <= 0.001f) return basePts
            if (isIdentityCurve(targetPts)) return basePts
            // Interpolate each preset knot's vertical deviation (y - x) scaled by Amount
            return targetPts.map { pt ->
                val scaledY = (pt.x + (pt.y - pt.x) * scale).coerceIn(0f, 255f)
                CurvePoint(pt.x, scaledY)
            }
        }

        if (isAdaptiveBlurPreset(preset)) {
            val scaledBlur = if (preset.name.contains("Reset", ignoreCase = true) || scale <= 0.001f) {
                if (preset.name.contains("Reset", ignoreCase = true)) BlurAdjustments() else base.blur
            } else {
                BlurAdjustments(
                    amount = scaleFloat(base.blur.amount, p.blur.amount, 0f, 100f),
                    bokehShape = p.blur.bokehShape,
                    boost = scaleFloat(base.blur.boost, p.blur.boost, 0f, 100f),
                    focalRangeStart = p.blur.focalRangeStart,
                    focalRangeEnd = p.blur.focalRangeEnd,
                    focusMode = base.blur.focusMode,
                    pointFocusX = base.blur.pointFocusX,
                    pointFocusY = base.blur.pointFocusY,
                    depthRefinements = base.blur.depthRefinements
                )
            }
            return base.copy(blur = scaledBlur).syncLegacyFields()
        }

        if (isAdaptiveMaskPreset(preset)) {
            val layerId = "adaptive_preset_${preset.id}"
            val preservedMasks = base.masks.filterNot { it.id == layerId }
            if (scale <= 0.001f) {
                return base.copy(masks = preservedMasks).syncLegacyFields()
            }
            val neutral = EditRecipe()
            val hasExplicitLocalDelta = p.basic != neutral.basic ||
                p.effects != neutral.effects ||
                p.detail != neutral.detail ||
                p.hsl != neutral.hsl ||
                p.colorGrading != neutral.colorGrading ||
                !isIdentityCurve(p.curves.composite)
            val effectiveVibrance = if (!hasExplicitLocalDelta && preset.group.equals("Adaptive: Sky", ignoreCase = true)) 22f else p.basic.vibrance
            val effectiveClarity = if (!hasExplicitLocalDelta && preset.group.equals("Adaptive: Sky", ignoreCase = true)) 14f else p.effects.clarity
            val effectiveDehaze = if (!hasExplicitLocalDelta && preset.group.equals("Adaptive: Sky", ignoreCase = true)) 12f else p.effects.dehaze

            val localBasic = BasicAdjustments(
                exposure = (p.basic.exposure * scale).coerceIn(-5.0f, 5.0f),
                contrast = (p.basic.contrast * scale).coerceIn(-100f, 100f),
                highlights = (p.basic.highlights * scale).coerceIn(-100f, 100f),
                shadows = (p.basic.shadows * scale).coerceIn(-100f, 100f),
                whites = (p.basic.whites * scale).coerceIn(-100f, 100f),
                blacks = (p.basic.blacks * scale).coerceIn(-100f, 100f),
                temperature = (5500f + (p.basic.temperature - 5500f) * scale).coerceIn(2000f, 50000f),
                tint = (p.basic.tint * scale).coerceIn(-150f, 150f),
                vibrance = (effectiveVibrance * scale).coerceIn(-100f, 100f),
                saturation = (p.basic.saturation * scale).coerceIn(-100f, 100f)
            )
            val localEffects = EffectsAdjustments(
                texture = (p.effects.texture * scale).coerceIn(-100f, 100f),
                clarity = (effectiveClarity * scale).coerceIn(-100f, 100f),
                dehaze = (effectiveDehaze * scale).coerceIn(-100f, 100f)
            )
            val localDetail = DetailAdjustments(
                sharpening = (p.detail.sharpening * scale).coerceIn(0f, 150f),
                luminanceNoise = (p.detail.luminanceNoise * scale).coerceIn(0f, 100f)
            )
            val localHsl = HslAdjustments(
                red = scaleHsl(HslValues(), p.hsl.red),
                orange = scaleHsl(HslValues(), p.hsl.orange),
                yellow = scaleHsl(HslValues(), p.hsl.yellow),
                green = scaleHsl(HslValues(), p.hsl.green),
                aqua = scaleHsl(HslValues(), p.hsl.aqua),
                blue = scaleHsl(HslValues(), p.hsl.blue),
                purple = scaleHsl(HslValues(), p.hsl.purple),
                magenta = scaleHsl(HslValues(), p.hsl.magenta)
            )
            val localCurves = ToneCurves(
                composite = scaleCurve(ToneCurves.default().composite, p.curves.composite),
                pointCurve = scaleCurve(ToneCurves.default().composite, p.curves.composite),
                red = scaleCurve(ToneCurves.default().red, p.curves.red),
                green = scaleCurve(ToneCurves.default().green, p.curves.green),
                blue = scaleCurve(ToneCurves.default().blue, p.curves.blue),
                parametricShadows = (p.curves.parametricShadows * scale).coerceIn(-100f, 100f),
                parametricDarks = (p.curves.parametricDarks * scale).coerceIn(-100f, 100f),
                parametricLights = (p.curves.parametricLights * scale).coerceIn(-100f, 100f),
                parametricHighlights = (p.curves.parametricHighlights * scale).coerceIn(-100f, 100f)
            )
            val localGrading = ColorGrading(
                shadows = ColorGradingWheel(
                    hue = p.colorGrading.shadows.hue,
                    saturation = (p.colorGrading.shadows.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = (p.colorGrading.shadows.luminance * scale).coerceIn(-100f, 100f)
                ),
                highlights = ColorGradingWheel(
                    hue = p.colorGrading.highlights.hue,
                    saturation = (p.colorGrading.highlights.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = (p.colorGrading.highlights.luminance * scale).coerceIn(-100f, 100f)
                ),
                midtones = ColorGradingWheel(
                    hue = p.colorGrading.midtones.hue,
                    saturation = (p.colorGrading.midtones.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = (p.colorGrading.midtones.luminance * scale).coerceIn(-100f, 100f)
                ),
                global = ColorGradingWheel(
                    hue = p.colorGrading.global.hue,
                    saturation = (p.colorGrading.global.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = (p.colorGrading.global.luminance * scale).coerceIn(-100f, 100f)
                ),
                blending = p.colorGrading.blending,
                balance = (p.colorGrading.balance * scale).coerceIn(-100f, 100f)
            )

            val adaptiveLayer = MaskLayer(
                id = layerId,
                name = preset.name,
                enabled = true,
                opacity = 1.0f,
                subMasks = buildAdaptiveSubMasks(preset),
                localAdjustments = localBasic,
                effectsAdjustments = localEffects,
                detailAdjustments = localDetail,
                hslAdjustments = localHsl,
                colorGrading = localGrading,
                curves = localCurves
            )
            return base.copy(masks = preservedMasks + adaptiveLayer).syncLegacyFields()
        }

        val scaledBasic = BasicAdjustments(
            exposure = scaleFloat(base.basic.exposure, p.basic.exposure, -5.0f, 5.0f),
            contrast = scaleFloat(base.basic.contrast, p.basic.contrast, -100f, 100f),
            highlights = scaleFloat(base.basic.highlights, p.basic.highlights, -100f, 100f),
            shadows = scaleFloat(base.basic.shadows, p.basic.shadows, -100f, 100f),
            whites = scaleFloat(base.basic.whites, p.basic.whites, -100f, 100f),
            blacks = scaleFloat(base.basic.blacks, p.basic.blacks, -100f, 100f),
            temperature = scaleFloat(base.basic.temperature, p.basic.temperature, 2000f, 50000f),
            tint = scaleFloat(base.basic.tint, p.basic.tint, -150f, 150f),
            vibrance = scaleFloat(base.basic.vibrance, p.basic.vibrance, -100f, 100f),
            saturation = scaleFloat(base.basic.saturation, p.basic.saturation, -100f, 100f)
        )

        val scaledEffects = EffectsAdjustments(
            texture = scaleFloat(base.effects.texture, p.effects.texture, -100f, 100f),
            clarity = scaleFloat(base.effects.clarity, p.effects.clarity, -100f, 100f),
            dehaze = scaleFloat(base.effects.dehaze, p.effects.dehaze, -100f, 100f),
            vignetteAmount = scaleFloat(base.effects.vignetteAmount, p.effects.vignetteAmount, -100f, 100f),
            vignetteMidpoint = scaleFloat(base.effects.vignetteMidpoint, p.effects.vignetteMidpoint, 0f, 100f),
            vignetteFeather = scaleFloat(base.effects.vignetteFeather, p.effects.vignetteFeather, 0f, 100f),
            vignetteRoundness = scaleFloat(base.effects.vignetteRoundness, p.effects.vignetteRoundness, -100f, 100f),
            vignetteHighlights = scaleFloat(base.effects.vignetteHighlights, p.effects.vignetteHighlights, 0f, 100f),
            grainAmount = scaleFloat(base.effects.grainAmount, p.effects.grainAmount, 0f, 100f),
            grainSize = scaleFloat(base.effects.grainSize, p.effects.grainSize, 0f, 100f),
            grainRoughness = scaleFloat(base.effects.grainRoughness, p.effects.grainRoughness, 0f, 100f)
        )

        val scaledDetail = DetailAdjustments(
            sharpening = scaleFloat(base.detail.sharpening, p.detail.sharpening, 0f, 150f),
            sharpenRadius = scaleFloat(base.detail.sharpenRadius, p.detail.sharpenRadius, 0.5f, 3.0f),
            sharpenDetail = scaleFloat(base.detail.sharpenDetail, p.detail.sharpenDetail, 0f, 100f),
            sharpenMasking = scaleFloat(base.detail.sharpenMasking, p.detail.sharpenMasking, 0f, 100f),
            luminanceNoise = scaleFloat(base.detail.luminanceNoise, p.detail.luminanceNoise, 0f, 100f),
            colorNoise = scaleFloat(base.detail.colorNoise, p.detail.colorNoise, 0f, 100f),
            vignetteAmount = scaledEffects.vignetteAmount,
            vignetteMidpoint = scaledEffects.vignetteMidpoint,
            vignetteFeather = scaledEffects.vignetteFeather,
            grainAmount = scaledEffects.grainAmount,
            grainSize = scaledEffects.grainSize,
            grainRoughness = scaledEffects.grainRoughness
        )

        val scaledHsl = HslAdjustments(
            red = scaleHsl(base.hsl.red, p.hsl.red),
            orange = scaleHsl(base.hsl.orange, p.hsl.orange),
            yellow = scaleHsl(base.hsl.yellow, p.hsl.yellow),
            green = scaleHsl(base.hsl.green, p.hsl.green),
            aqua = scaleHsl(base.hsl.aqua, p.hsl.aqua),
            blue = scaleHsl(base.hsl.blue, p.hsl.blue),
            purple = scaleHsl(base.hsl.purple, p.hsl.purple),
            magenta = scaleHsl(base.hsl.magenta, p.hsl.magenta)
        )

        val scaledCompositeCurve = scaleCurve(base.curves.composite, p.curves.composite)
        val scaledCurves = ToneCurves(
            composite = scaledCompositeCurve,
            pointCurve = scaledCompositeCurve,
            red = scaleCurve(base.curves.red, p.curves.red),
            green = scaleCurve(base.curves.green, p.curves.green),
            blue = scaleCurve(base.curves.blue, p.curves.blue),
            parametricShadows = scaleFloat(base.curves.parametricShadows, p.curves.parametricShadows, -100f, 100f),
            parametricDarks = scaleFloat(base.curves.parametricDarks, p.curves.parametricDarks, -100f, 100f),
            parametricLights = scaleFloat(base.curves.parametricLights, p.curves.parametricLights, -100f, 100f),
            parametricHighlights = scaleFloat(base.curves.parametricHighlights, p.curves.parametricHighlights, -100f, 100f)
        )

        val scaledColorGrading = if (scale == 0f) {
            base.colorGrading
        } else {
            ColorGrading(
                shadows = ColorGradingWheel(
                    hue = p.colorGrading.shadows.hue,
                    saturation = (p.colorGrading.shadows.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = scaleFloat(base.colorGrading.shadows.luminance, p.colorGrading.shadows.luminance, -100f, 100f)
                ),
                highlights = ColorGradingWheel(
                    hue = p.colorGrading.highlights.hue,
                    saturation = (p.colorGrading.highlights.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = scaleFloat(base.colorGrading.highlights.luminance, p.colorGrading.highlights.luminance, -100f, 100f)
                ),
                midtones = ColorGradingWheel(
                    hue = p.colorGrading.midtones.hue,
                    saturation = (p.colorGrading.midtones.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = scaleFloat(base.colorGrading.midtones.luminance, p.colorGrading.midtones.luminance, -100f, 100f)
                ),
                global = ColorGradingWheel(
                    hue = p.colorGrading.global.hue,
                    saturation = (p.colorGrading.global.saturation * scale.coerceAtMost(1.5f)).coerceIn(0f, 100f),
                    luminance = scaleFloat(base.colorGrading.global.luminance, p.colorGrading.global.luminance, -100f, 100f)
                ),
                blending = p.colorGrading.blending,
                balance = scaleFloat(base.colorGrading.balance, p.colorGrading.balance, -100f, 100f)
            )
        }

        val scaledBlur = if (p.blur.amount > 0.01f) {
            BlurAdjustments(
                amount = scaleFloat(base.blur.amount, p.blur.amount, 0f, 100f),
                bokehShape = p.blur.bokehShape,
                boost = scaleFloat(base.blur.boost, p.blur.boost, 0f, 100f),
                focalRangeStart = p.blur.focalRangeStart,
                focalRangeEnd = p.blur.focalRangeEnd
            )
        } else base.blur

        val scaledOptics = if (scale > 0.01f && (p.optics.removeChromaticAberration || p.optics.enableLensCorrections)) {
            base.optics.copy(
                removeChromaticAberration = p.optics.removeChromaticAberration || base.optics.removeChromaticAberration,
                enableLensCorrections = p.optics.enableLensCorrections || base.optics.enableLensCorrections
            )
        } else base.optics

        return base.copy(
            basic = scaledBasic,
            effects = scaledEffects,
            detail = scaledDetail,
            hsl = scaledHsl,
            curves = scaledCurves,
            colorGrading = scaledColorGrading,
            blur = scaledBlur,
            optics = scaledOptics,
            profile = if (scale > 0.01f && p.profile != "Adobe Color") p.profile else base.profile
        ).syncLegacyFields()
    }
}
