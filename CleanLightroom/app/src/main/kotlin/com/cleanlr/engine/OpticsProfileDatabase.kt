package com.cleanlr.engine

import kotlin.math.abs

/**
 * Brown-Conrady polynomial lens distortion + vignette + chromatic aberration profile.
 * r' = r * (1 + k1*r^2 + k2*r^4 + k3*r^6)
 */
data class LensProfile(
    val id: String,
    val make: String,
    val modelPattern: String,
    val displayName: String,
    val focalRangeMm: ClosedFloatingPointRange<Float>,
    val k1: Float,
    val k2: Float,
    val k3: Float,
    val vignetteCorrection: Float,
    val caDefringeBoost: Float
)

/**
 * Offline EXIF Lens Profile Database matching Adobe Lightroom's embedded LCP catalog
 * for smartphones and interchangeable mirrorless/DSLR lenses.
 */
object OpticsProfileDatabase {

    val BUILTIN_PROFILES: List<LensProfile> = listOf(
        // Apple iPhone Pro systems
        LensProfile("apple_uw_13", "Apple", "iphone", "Apple iPhone Ultra Wide 13mm f/2.2", 11f..17f, -0.145f, 0.048f, -0.012f, 22f, 18f),
        LensProfile("apple_main_24", "Apple", "iphone", "Apple iPhone Main Camera 24mm f/1.78", 21f..30f, -0.042f, 0.012f, 0.0f, 14f, 10f),
        LensProfile("apple_tele_77", "Apple", "iphone", "Apple iPhone Telephoto 77mm f/2.8", 65f..130f, 0.032f, -0.008f, 0.0f, 10f, 8f),

        // Samsung Galaxy S / Ultra systems
        LensProfile("samsung_uw_13", "Samsung", "galaxy", "Samsung Galaxy Ultra Wide 13mm f/2.2", 11f..17f, -0.138f, 0.044f, -0.010f, 24f, 18f),
        LensProfile("samsung_main_23", "Samsung", "galaxy", "Samsung Galaxy Wide 23mm f/1.7", 20f..29f, -0.048f, 0.014f, 0.0f, 16f, 12f),
        LensProfile("samsung_tele_69", "Samsung", "galaxy", "Samsung Galaxy Periscope Tele 69-115mm", 60f..240f, 0.036f, -0.010f, 0.0f, 12f, 10f),

        // Google Pixel Pro systems
        LensProfile("pixel_uw_14", "Google", "pixel", "Google Pixel Ultra Wide 14mm f/2.0", 11f..18f, -0.132f, 0.040f, -0.008f, 20f, 16f),
        LensProfile("pixel_main_25", "Google", "pixel", "Google Pixel Wide 25mm f/1.68", 21f..32f, -0.038f, 0.010f, 0.0f, 14f, 10f),
        LensProfile("pixel_tele_113", "Google", "pixel", "Google Pixel Telephoto 113mm f/2.8", 70f..140f, 0.028f, -0.006f, 0.0f, 10f, 8f),

        // Sony FE Lenses
        LensProfile("sony_16_35_gm", "Sony", "16-35", "Sony FE 16-35mm f/2.8 GM", 16f..35f, -0.115f, 0.035f, -0.008f, 28f, 16f),
        LensProfile("sony_24_70_gm2", "Sony", "24-70", "Sony FE 24-70mm f/2.8 GM II", 24f..70f, -0.055f, 0.016f, -0.004f, 20f, 12f),
        LensProfile("sony_35_gm", "Sony", "35mm", "Sony FE 35mm f/1.4 GM", 34f..36f, -0.030f, 0.008f, 0.0f, 18f, 10f),
        LensProfile("sony_50_gm", "Sony", "50mm", "Sony FE 50mm f/1.2 GM", 48f..52f, -0.014f, 0.004f, 0.0f, 22f, 10f),
        LensProfile("sony_85_gm", "Sony", "85mm", "Sony FE 85mm f/1.4 GM", 80f..90f, 0.028f, -0.006f, 0.0f, 16f, 8f),

        // Canon RF Lenses
        LensProfile("canon_rf_15_35", "Canon", "15-35", "Canon RF 15-35mm f/2.8L IS USM", 15f..35f, -0.125f, 0.038f, -0.009f, 30f, 16f),
        LensProfile("canon_rf_24_70", "Canon", "24-70", "Canon RF 24-70mm f/2.8L IS USM", 24f..70f, -0.062f, 0.018f, -0.004f, 22f, 12f),
        LensProfile("canon_rf_50", "Canon", "50mm", "Canon RF 50mm f/1.2L USM", 48f..52f, -0.018f, 0.005f, 0.0f, 24f, 10f),
        LensProfile("canon_rf_70_200", "Canon", "70-200", "Canon RF 70-200mm f/2.8L IS USM", 70f..200f, 0.034f, -0.008f, 0.0f, 18f, 8f),

        // Nikon Z & Fujifilm & Leica & Sigma & Tamron & Hasselblad & Flagship Mobile
        LensProfile("nikon_z_14_24", "Nikon", "14-24", "Nikon NIKKOR Z 14-24mm f/2.8 S", 14f..24f, -0.120f, 0.034f, -0.008f, 26f, 14f),
        LensProfile("nikon_z_24_70", "Nikon", "24-70", "Nikon NIKKOR Z 24-70mm f/2.8 S", 24f..70f, -0.050f, 0.014f, -0.003f, 20f, 10f),
        LensProfile("nikon_z_35_s", "Nikon", "35mm", "Nikon NIKKOR Z 35mm f/1.8 S", 34f..36f, -0.028f, 0.007f, 0.0f, 16f, 8f),
        LensProfile("nikon_z_50_s", "Nikon", "50mm", "Nikon NIKKOR Z 50mm f/1.2 S", 48f..52f, -0.012f, 0.003f, 0.0f, 20f, 8f),
        LensProfile("nikon_z_85_s", "Nikon", "85mm", "Nikon NIKKOR Z 85mm f/1.2 S", 80f..90f, 0.024f, -0.005f, 0.0f, 16f, 7f),
        LensProfile("nikon_z_70_200", "Nikon", "70-200", "Nikon NIKKOR Z 70-200mm f/2.8 VR S", 70f..200f, 0.030f, -0.007f, 0.0f, 18f, 8f),
        LensProfile("sony_20_g", "Sony", "20mm", "Sony FE 20mm f/1.8 G", 19f..21f, -0.092f, 0.025f, -0.005f, 24f, 14f),
        LensProfile("sony_70_200_gm2", "Sony", "70-200", "Sony FE 70-200mm f/2.8 GM OSS II", 70f..200f, 0.031f, -0.007f, 0.0f, 18f, 8f),
        LensProfile("sony_135_gm", "Sony", "135mm", "Sony FE 135mm f/1.8 GM", 130f..140f, 0.036f, -0.008f, 0.0f, 14f, 6f),
        LensProfile("canon_rf_35", "Canon", "35mm", "Canon RF 35mm f/1.8 Macro IS STM", 34f..36f, -0.038f, 0.010f, 0.0f, 20f, 10f),
        LensProfile("canon_rf_85", "Canon", "85mm", "Canon RF 85mm f/1.2L USM", 80f..90f, 0.026f, -0.006f, 0.0f, 18f, 7f),
        LensProfile("canon_rf_100_500", "Canon", "100-500", "Canon RF 100-500mm f/4.5-7.1L IS", 100f..500f, 0.040f, -0.010f, 0.0f, 16f, 8f),
        LensProfile("fuji_xf_16_55", "Fujifilm", "16-55", "Fujifilm XF 16-55mm f/2.8 R LM WR", 16f..55f, -0.072f, 0.020f, -0.004f, 20f, 12f),
        LensProfile("fuji_xf_23", "Fujifilm", "23mm", "Fujifilm XF 23mm f/1.4 R LM WR", 22f..24f, -0.046f, 0.012f, 0.0f, 18f, 10f),
        LensProfile("fuji_xf_35", "Fujifilm", "35mm", "Fujifilm XF 35mm f/1.4 R", 34f..36f, -0.024f, 0.006f, 0.0f, 16f, 9f),
        LensProfile("fuji_xf_56", "Fujifilm", "56mm", "Fujifilm XF 56mm f/1.2 R WR", 54f..58f, 0.020f, -0.005f, 0.0f, 16f, 8f),
        LensProfile("sigma_art_24_70", "Sigma", "24-70", "Sigma 24-70mm f/2.8 DG DN Art", 24f..70f, -0.068f, 0.019f, -0.004f, 24f, 14f),
        LensProfile("sigma_art_35", "Sigma", "35mm", "Sigma 35mm f/1.4 DG DN Art", 34f..36f, -0.032f, 0.008f, 0.0f, 20f, 10f),
        LensProfile("sigma_art_85", "Sigma", "85mm", "Sigma 85mm f/1.4 DG DN Art", 80f..90f, 0.030f, -0.007f, 0.0f, 18f, 8f),
        LensProfile("tamron_28_75", "Tamron", "28-75", "Tamron 28-75mm f/2.8 Di III VXD G2", 28f..75f, -0.060f, 0.017f, -0.004f, 22f, 12f),
        LensProfile("tamron_35_150", "Tamron", "35-150", "Tamron 35-150mm f/2-2.8 Di III VXD", 35f..150f, -0.028f, 0.008f, 0.0f, 24f, 11f),
        LensProfile("leica_q_28", "Leica", "summilux", "Leica Summilux 28mm f/1.7 ASPH", 27f..29f, -0.058f, 0.016f, -0.003f, 20f, 10f),
        LensProfile("leica_m_35", "Leica", "35mm", "Leica Summilux-M 35mm f/1.4 ASPH", 34f..36f, -0.026f, 0.006f, 0.0f, 18f, 8f),
        LensProfile("leica_m_50", "Leica", "50mm", "Leica APO-Summicron-M 50mm f/2 ASPH", 48f..52f, -0.008f, 0.002f, 0.0f, 14f, 6f),
        LensProfile("hasselblad_xcd_38", "Hasselblad", "38mm", "Hasselblad XCD 38mm f/2.5 V", 36f..40f, -0.022f, 0.005f, 0.0f, 16f, 7f),
        LensProfile("xiaomi_leica_23", "Xiaomi", "23mm", "Xiaomi 14 Ultra Leica Summilux 23mm", 21f..26f, -0.044f, 0.012f, 0.0f, 16f, 10f),
        LensProfile("oneplus_hbl_23", "OnePlus", "oneplus", "OnePlus Flagship Hasselblad 23mm", 21f..27f, -0.046f, 0.012f, 0.0f, 16f, 10f),
        LensProfile("vivo_zeiss_23", "Vivo", "vivo", "Vivo X-Series ZEISS T* 23mm", 21f..27f, -0.042f, 0.011f, 0.0f, 15f, 9f)
    )

    /**
     * Resolves an EXIF-matched [LensProfile] with focal-length Brown-Conrady fallback.
     */
    fun matchProfile(
        cameraModel: String? = null,
        lensMake: String? = null,
        lensModel: String? = null,
        focalLengthStr: String? = null
    ): LensProfile {
        if (!lensModel.isNullOrBlank()) {
            BUILTIN_PROFILES.firstOrNull { it.displayName.equals(lensModel.trim(), ignoreCase = true) }?.let {
                return it
            }
        }
        val focalMm = parseFocalLengthMm(focalLengthStr)
        val combined = listOfNotNull(cameraModel, lensMake, lensModel)
            .joinToString(" ")
            .lowercase()

        // 1. Prioritize exact (make + modelPattern) matches with digit-boundary protection (avoid "35mm" matching "135mm")
        val scored = BUILTIN_PROFILES.mapNotNull { profile ->
            val makeHit = profile.make.lowercase() in combined ||
                (profile.make == "Apple" && "iphone" in combined) ||
                (profile.make == "Samsung" && ("sm-" in combined || "samsung" in combined)) ||
                (profile.make == "Google" && ("pixel" in combined || "sdk" in combined || "emulator" in combined))
            val pat = profile.modelPattern.lowercase()
            val modelHit = if (pat.firstOrNull()?.isDigit() == true) {
                Regex("(?<!\\d)${Regex.escape(pat)}").containsMatchIn(combined)
            } else {
                pat in combined
            }
            when {
                makeHit && modelHit -> Triple(profile, 3, true)
                modelHit -> Triple(profile, 2, true)
                makeHit -> Triple(profile, 1, false)
                else -> null
            }
        }
        val bestTier = scored.maxOfOrNull { it.second } ?: 0
        val brandCandidates = scored.filter { it.second == bestTier }.map { it.first }

        if (brandCandidates.isNotEmpty()) {
            if (focalMm != null) {
                val exactFocal = brandCandidates.firstOrNull { focalMm in it.focalRangeMm }
                if (exactFocal != null) return exactFocal
                // If only brand matched without model or focal overlap (e.g. unlisted telephoto), only accept close focal
                val closest = brandCandidates.minBy { prof ->
                    val mid = (prof.focalRangeMm.start + prof.focalRangeMm.endInclusive) * 0.5f
                    abs(mid - focalMm)
                }
                val mid = (closest.focalRangeMm.start + closest.focalRangeMm.endInclusive) * 0.5f
                if (bestTier >= 2 || abs(mid - focalMm) <= 20f) return closest
            } else {
                return brandCandidates.firstOrNull { 24f in it.focalRangeMm } ?: brandCandidates.first()
            }
        }

        // 2. Focal-length Brown-Conrady generic optical synthesis fallback
        val f = focalMm ?: 24f
        return when {
            f < 18f -> LensProfile(
                "generic_uw",
                lensMake?.ifBlank { "Generic" } ?: "Generic",
                lensModel?.ifBlank { "Ultra-Wide ${f.toInt()}mm" } ?: "Ultra-Wide ${f.toInt()}mm",
                "Auto Ultra-Wide (${f.toInt()}mm)",
                10f..17.9f, -0.130f, 0.038f, -0.008f, 22f, 16f
            )
            f <= 35f -> LensProfile(
                "generic_wide",
                lensMake?.ifBlank { "Generic" } ?: "Generic",
                lensModel?.ifBlank { "Wide ${f.toInt()}mm" } ?: "Wide ${f.toInt()}mm",
                "Auto Wide-Angle (${f.toInt()}mm)",
                18f..35f, -0.048f, 0.013f, 0.0f, 16f, 12f
            )
            f <= 65f -> LensProfile(
                "generic_std",
                lensMake?.ifBlank { "Generic" } ?: "Generic",
                lensModel?.ifBlank { "Standard ${f.toInt()}mm" } ?: "Standard ${f.toInt()}mm",
                "Auto Standard (${f.toInt()}mm)",
                35.1f..65f, -0.016f, 0.004f, 0.0f, 12f, 8f
            )
            else -> LensProfile(
                "generic_tele",
                lensMake?.ifBlank { "Generic" } ?: "Generic",
                lensModel?.ifBlank { "Telephoto ${f.toInt()}mm" } ?: "Telephoto ${f.toInt()}mm",
                "Auto Telephoto (${f.toInt()}mm)",
                65.1f..400f, 0.028f, -0.006f, 0.0f, 10f, 8f
            )
        }
    }

    internal fun parseFocalLengthMm(focalLengthStr: String?): Float? {
        if (focalLengthStr.isNullOrBlank()) return null
        val match = Regex("""(\d+(?:\.\d+)?)""").find(focalLengthStr) ?: return null
        return match.groupValues[1].toFloatOrNull()?.takeIf { it in 4f..800f }
    }
}
