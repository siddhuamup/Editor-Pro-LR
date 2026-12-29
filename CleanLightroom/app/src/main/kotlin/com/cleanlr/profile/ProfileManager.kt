package com.cleanlr.profile

import kotlinx.serialization.Serializable

/**
 * Represents an authentic photographic creative Profile mined from Adobe Lightroom Mobile APK.
 */
@Serializable
data class ProfileItem(
    val id: String,
    val name: String,
    val group: String,
    val isMonochrome: Boolean = false
)

/**
 * CleanLightroom Profile Manager
 * Manages all 70 authentic Lightroom profiles mined from APK.
 */
object ProfileManager {

    val GROUPS: List<String> = listOf("Basic", "Artistic", "B&W", "Modern", "Vintage", "Film", "Adaptive")

    val ALL_PROFILES: List<ProfileItem> = listOf(
        ProfileItem(
            id = "profile_adaptive_adaptive_b_w",
            name = "Adaptive B&W",
            group = "Adaptive",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_adaptive_adaptive_color",
            name = "Adaptive Color",
            group = "Adaptive",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_basic_adobe_color",
            name = "Adobe Color",
            group = "Basic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_basic_adobe_landscape",
            name = "Adobe Landscape",
            group = "Basic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_basic_adobe_monochrome",
            name = "Adobe Monochrome",
            group = "Basic",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_basic_adobe_neutral",
            name = "Adobe Neutral",
            group = "Basic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_basic_adobe_portrait",
            name = "Adobe Portrait",
            group = "Basic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_basic_adobe_vivid",
            name = "Adobe Vivid",
            group = "Basic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_01",
            name = "Artistic 01",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_02",
            name = "Artistic 02",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_03",
            name = "Artistic 03",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_04",
            name = "Artistic 04",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_05",
            name = "Artistic 05",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_06",
            name = "Artistic 06",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_07",
            name = "Artistic 07",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_artistic_artistic_08",
            name = "Artistic 08",
            group = "Artistic",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_b_w_b_w_01",
            name = "B&W 01",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_02",
            name = "B&W 02",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_03",
            name = "B&W 03",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_04",
            name = "B&W 04",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_05",
            name = "B&W 05",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_06",
            name = "B&W 06",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_07",
            name = "B&W 07",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_08",
            name = "B&W 08",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_09",
            name = "B&W 09",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_10",
            name = "B&W 10",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_11",
            name = "B&W 11",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_12",
            name = "B&W 12",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_blue_filter_v2",
            name = "B&W Blue Filter v2",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_blue_filter",
            name = "B&W Blue Filter",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_green_filter_v2",
            name = "B&W Green Filter v2",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_green_filter",
            name = "B&W Green Filter",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_orange_filter_v2",
            name = "B&W Orange Filter v2",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_orange_filter",
            name = "B&W Orange Filter",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_red_filter_v2",
            name = "B&W Red Filter v2",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_red_filter",
            name = "B&W Red Filter",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_yellow_filter_v2",
            name = "B&W Yellow Filter v2",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_b_w_b_w_yellow_filter",
            name = "B&W Yellow Filter",
            group = "B&W",
            isMonochrome = true
        ),
        ProfileItem(
            id = "profile_modern_modern_01",
            name = "Modern 01",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_02",
            name = "Modern 02",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_03",
            name = "Modern 03",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_04",
            name = "Modern 04",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_05",
            name = "Modern 05",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_06",
            name = "Modern 06",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_07",
            name = "Modern 07",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_08",
            name = "Modern 08",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_09",
            name = "Modern 09",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_modern_modern_10",
            name = "Modern 10",
            group = "Modern",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_01",
            name = "Vintage 01",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_02",
            name = "Vintage 02",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_03",
            name = "Vintage 03",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_04",
            name = "Vintage 04",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_05",
            name = "Vintage 05",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_06",
            name = "Vintage 06",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_07",
            name = "Vintage 07",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_08",
            name = "Vintage 08",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_09",
            name = "Vintage 09",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_vintage_vintage_10",
            name = "Vintage 10",
            group = "Vintage",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_01",
            name = "Film-Inspired 01",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_02",
            name = "Film-Inspired 02",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_03",
            name = "Film-Inspired 03",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_04",
            name = "Film-Inspired 04",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_05",
            name = "Film-Inspired 05",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_06",
            name = "Film-Inspired 06",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_07",
            name = "Film-Inspired 07",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_08",
            name = "Film-Inspired 08",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_09",
            name = "Film-Inspired 09",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_10",
            name = "Film-Inspired 10",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_11",
            name = "Film-Inspired 11",
            group = "Film",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_film_film_inspired_12",
            name = "Film-Inspired 12",
            group = "Film",
            isMonochrome = false
        ),
        // World-Class Iconic Film & Camera Emulation Profiles
        ProfileItem(id = "profile_film_kodak_portra_400", name = "Kodak Portra 400", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_kodak_portra_800", name = "Kodak Portra 800", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_kodak_gold_200", name = "Kodak Gold 200", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_kodak_ektar_100", name = "Kodak Ektar 100", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_fuji_classic_chrome", name = "Fujifilm Classic Chrome", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_fuji_velvia_50", name = "Fujifilm Velvia 50", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_fuji_provia_100f", name = "Fujifilm Provia 100F", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_fuji_acros_100", name = "Fujifilm Acros 100", group = "B&W", isMonochrome = true),
        ProfileItem(id = "profile_film_cinestill_800t", name = "CineStill 800T", group = "Film", isMonochrome = false),
        ProfileItem(id = "profile_film_leica_m11", name = "Leica M11 Natural", group = "Modern", isMonochrome = false)
    )

    /**
     * AI-assisted Adaptive Profiles surfaced in UI profile panels alongside the 70 base profiles.
     */
    val ADAPTIVE_AI_PROFILES: List<ProfileItem> = listOf(
        ProfileItem(
            id = "profile_adaptive_portrait",
            name = "Adaptive: Portrait",
            group = "Adaptive",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_adaptive_subject",
            name = "Adaptive: Subject",
            group = "Adaptive",
            isMonochrome = false
        ),
        ProfileItem(
            id = "profile_adaptive_sky",
            name = "Adaptive: Sky",
            group = "Adaptive",
            isMonochrome = false
        )
    )

    fun getProfilesByGroup(group: String): List<ProfileItem> {
        val target = if (group.equals("Adobe Raw", ignoreCase = true)) "Basic" else group
        return ALL_PROFILES.filter { it.group.equals(target, ignoreCase = true) }
    }

    fun getProfilesByGroup(
        group: String,
        customProfiles: List<ProfileItem>,
        favoriteIds: Set<String>
    ): List<ProfileItem> {
        val combined = ALL_PROFILES + ADAPTIVE_AI_PROFILES + customProfiles
        return when {
            group.equals("Favorites", ignoreCase = true) ->
                combined.filter { it.id in favoriteIds }
            group.equals("Custom", ignoreCase = true) ->
                customProfiles
            group.equals("Adobe Raw", ignoreCase = true) || group.equals("Basic", ignoreCase = true) ->
                ALL_PROFILES.filter { it.group.equals("Basic", ignoreCase = true) }
            else ->
                combined.filter { it.group.equals(group, ignoreCase = true) }
        }
    }

    fun getDisplayGroups(customProfiles: List<ProfileItem>): List<String> =
        listOf("Favorites") + GROUPS + if (customProfiles.isNotEmpty()) listOf("Custom") else emptyList()

    fun findProfileByName(name: String): ProfileItem? =
        (ALL_PROFILES + ADAPTIVE_AI_PROFILES).find { it.name.equals(name, ignoreCase = true) }

    fun findProfileByName(name: String, customProfiles: List<ProfileItem>): ProfileItem? =
        (ALL_PROFILES + ADAPTIVE_AI_PROFILES + customProfiles).find { it.name.equals(name, ignoreCase = true) }

    fun isProfileMonochrome(name: String): Boolean =
        findProfileByName(name)?.isMonochrome ?: name.contains("Monochrome", ignoreCase = true) || name.startsWith("B&W", ignoreCase = true)

    fun isProfileMonochrome(name: String, customProfiles: List<ProfileItem>): Boolean =
        findProfileByName(name, customProfiles)?.isMonochrome
            ?: (name.contains("Monochrome", ignoreCase = true) || name.startsWith("B&W", ignoreCase = true))

    /**
     * Pure-Kotlin 4x5 RGB color matrix (row-major, offset indices 4/9/14 in 0..255 sRGB scale)
     * plus monochrome flag, shared by both ProfilePreviewEngine thumbnails and OpenGL Stage 6.
     */
    data class ProfileMatrixSpec(
        val matrix4x5: FloatArray,
        val isMonochrome: Boolean,
        val isIdentity: Boolean
    )

    private fun buildSatContrast4x5(sat: Float, contrast: Float, lift: Float, rScale: Float = 1f, gScale: Float = 1f, bScale: Float = 1f, rOff: Float = 0f, gOff: Float = 0f, bOff: Float = 0f): FloatArray {
        val invSat = 1f - sat
        val r = 0.213f * invSat
        val g = 0.715f * invSat
        val b = 0.072f * invSat
        val m00 = r + sat; val m01 = g; val m02 = b
        val m10 = r; val m11 = g + sat; val m12 = b
        val m20 = r; val m21 = g; val m22 = b + sat
        return floatArrayOf(
            m00 * contrast * rScale, m01 * contrast * rScale, m02 * contrast * rScale, 0f, lift + rOff,
            m10 * contrast * gScale, m11 * contrast * gScale, m12 * contrast * gScale, 0f, lift + gOff,
            m20 * contrast * bScale, m21 * contrast * bScale, m22 * contrast * bScale, 0f, lift + bOff,
            0f, 0f, 0f, 1f, 0f
        )
    }

    fun computeProfileMatrixSpec(profileName: String, explicitMono: Boolean = false): ProfileMatrixSpec {
        val name = profileName.trim()
        val isMono = explicitMono || name.contains("Monochrome", true) || name.startsWith("B&W", true) || isProfileMonochrome(name)
        if (isMono) {
            val (wr, wg, wb, contrast, lift) = when {
                name.contains("Acros", true) -> floatArrayOf(0.32f, 0.54f, 0.14f, 1.24f, -8f)
                name.contains("Red Filter", true) -> floatArrayOf(0.75f, 0.20f, 0.05f, 1.25f, -14f)
                name.contains("Orange Filter", true) -> floatArrayOf(0.62f, 0.32f, 0.06f, 1.18f, -10f)
                name.contains("Yellow Filter", true) -> floatArrayOf(0.45f, 0.48f, 0.07f, 1.12f, -6f)
                name.contains("Green Filter", true) -> floatArrayOf(0.15f, 0.72f, 0.13f, 1.15f, -8f)
                name.contains("Blue Filter", true) -> floatArrayOf(0.12f, 0.25f, 0.63f, 1.20f, -12f)
                name.endsWith("02") || name.endsWith("06") -> floatArrayOf(0.30f, 0.59f, 0.11f, 1.32f, -20f)
                name.endsWith("03") || name.endsWith("07") -> floatArrayOf(0.34f, 0.56f, 0.10f, 0.90f, 14f)
                else -> floatArrayOf(0.299f, 0.587f, 0.114f, 1.10f, -4f)
            }
            val arr = floatArrayOf(
                wr * contrast, wg * contrast, wb * contrast, 0f, lift,
                wr * contrast, wg * contrast, wb * contrast, 0f, lift,
                wr * contrast, wg * contrast, wb * contrast, 0f, lift,
                0f, 0f, 0f, 1f, 0f
            )
            return ProfileMatrixSpec(arr, isMonochrome = true, isIdentity = false)
        }
        val arr = when {
            name.isBlank() || name.equals("Adobe Color", true) -> floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            name.equals("Adobe Vivid", true) -> buildSatContrast4x5(1.38f, 1.12f, -10f)
            name.equals("Adobe Landscape", true) -> buildSatContrast4x5(1.24f, 1.0f, 0f, rScale = 1.04f, gScale = 1.10f, bScale = 1.14f, rOff = -4f, gOff = -4f, bOff = -2f)
            name.equals("Adobe Portrait", true) -> buildSatContrast4x5(0.95f, 1.0f, 0f, rScale = 1.05f, gScale = 1.01f, bScale = 0.96f, rOff = 6f, gOff = 2f, bOff = -2f)
            name.equals("Adobe Neutral", true) -> buildSatContrast4x5(0.86f, 0.90f, 12f)
            name.startsWith("Artistic", true) -> {
                val idx = name.filter { it.isDigit() }.toIntOrNull() ?: 1
                when (idx % 8) {
                    1 -> floatArrayOf(1.18f,0.06f,0.04f,0f,8f,  0.02f,0.84f,0.08f,0f,-6f, 0.08f,0.02f,1.18f,0f,14f, 0f,0f,0f,1f,0f)
                    2 -> floatArrayOf(1.12f,0.04f,0f,0f,10f,    0f,0.96f,0f,0f,4f,        0f,0.04f,0.84f,0f,8f,    0f,0f,0f,1f,0f)
                    3 -> floatArrayOf(1.18f,0f,0f,0f,-8f,       0f,1.06f,0.06f,0f,-4f,    0f,0.10f,1.14f,0f,10f,   0f,0f,0f,1f,0f)
                    4 -> floatArrayOf(0.88f,0f,0.06f,0f,4f,     0f,1.12f,0.06f,0f,6f,     0.04f,0.06f,1.18f,0f,12f,0f,0f,0f,1f,0f)
                    5 -> floatArrayOf(1.06f,0.08f,0f,0f,14f,    0.02f,1.10f,0f,0f,8f,     0f,0.05f,0.82f,0f,4f,    0f,0f,0f,1f,0f)
                    6 -> floatArrayOf(1.22f,0.02f,0.02f,0f,10f, 0.04f,0.94f,0.04f,0f,4f,  0.06f,0f,1.06f,0f,8f,    0f,0f,0f,1f,0f)
                    7 -> floatArrayOf(0.92f,0f,0.08f,0f,-6f,    0f,0.98f,0.04f,0f,-4f,    0.04f,0.04f,1.26f,0f,16f,0f,0f,0f,1f,0f)
                    else -> floatArrayOf(1.16f,0.05f,0f,0f,6f,  0.04f,1.04f,0f,0f,0f,     0f,0f,0.78f,0f,-4f,      0f,0f,0f,1f,0f)
                }
            }
            name.startsWith("Modern", true) -> {
                val idx = name.filter { it.isDigit() }.toIntOrNull() ?: 1
                val shift = ((idx % 5) - 2) * 8f
                buildSatContrast4x5(if (idx % 2 == 0) 0.85f else 1.18f, 1.0f, 0f, rScale = 1.10f, gScale = 1.06f, bScale = 1.14f, rOff = shift, gOff = 0f, bOff = -shift)
            }
            name.startsWith("Vintage", true) -> {
                val idx = name.filter { it.isDigit() }.toIntOrNull() ?: 1
                val warm = 10f + (idx % 4) * 4f
                buildSatContrast4x5(0.76f, 1.0f, 0f, rScale = 1.00f, gScale = 0.96f, bScale = 0.86f, rOff = warm, gOff = warm * 0.6f, bOff = 12f)
            }
            name.equals("Kodak Portra 400", true) -> buildSatContrast4x5(0.94f, 0.96f, 6f, rScale = 1.05f, gScale = 1.02f, bScale = 0.94f, rOff = 7f, gOff = 4f, bOff = 2f)
            name.equals("Kodak Portra 800", true) -> buildSatContrast4x5(1.06f, 1.04f, 4f, rScale = 1.08f, gScale = 1.02f, bScale = 0.93f, rOff = 9f, gOff = 4f, bOff = -2f)
            name.equals("Kodak Gold 200", true) -> buildSatContrast4x5(1.12f, 1.05f, 4f, rScale = 1.10f, gScale = 1.04f, bScale = 0.86f, rOff = 12f, gOff = 7f, bOff = -6f)
            name.equals("Kodak Ektar 100", true) -> buildSatContrast4x5(1.30f, 1.12f, -6f, rScale = 1.12f, gScale = 1.02f, bScale = 1.04f, rOff = 4f, gOff = -2f, bOff = 2f)
            name.equals("Fujifilm Classic Chrome", true) -> buildSatContrast4x5(0.80f, 1.14f, -4f, rScale = 0.98f, gScale = 1.02f, bScale = 1.06f, rOff = -2f, gOff = 4f, bOff = 8f)
            name.equals("Fujifilm Velvia 50", true) -> buildSatContrast4x5(1.42f, 1.18f, -10f, rScale = 1.06f, gScale = 1.10f, bScale = 1.08f, rOff = -2f, gOff = 2f, bOff = 4f)
            name.equals("Fujifilm Provia 100F", true) -> buildSatContrast4x5(1.08f, 1.06f, -2f, rScale = 1.01f, gScale = 1.03f, bScale = 1.04f, rOff = 0f, gOff = 2f, bOff = 3f)
            name.equals("CineStill 800T", true) -> buildSatContrast4x5(1.10f, 1.10f, 4f, rScale = 1.02f, gScale = 1.04f, bScale = 1.18f, rOff = -6f, gOff = 4f, bOff = 18f)
            name.equals("Leica M11 Natural", true) -> buildSatContrast4x5(0.96f, 1.12f, -6f, rScale = 1.03f, gScale = 1.00f, bScale = 0.98f, rOff = 2f, gOff = 0f, bOff = -2f)
            name.startsWith("Film", true) -> {
                val idx = name.filter { it.isDigit() }.toIntOrNull() ?: 1
                val lift = 10f + (idx % 3) * 4f
                val gShift = if (idx % 2 == 0) 6f else -4f
                buildSatContrast4x5(0.92f, 1.0f, 0f, rScale = 1.06f, gScale = 1.02f, bScale = 0.92f, rOff = lift, gOff = lift + gShift, bOff = lift)
            }
            name.equals("Adaptive Color", true) -> buildSatContrast4x5(1.14f, 1.05f, -4f)
            name.equals("Adaptive: Portrait", true) -> buildSatContrast4x5(1.02f, 1.04f, 2f, rScale = 1.04f, gScale = 1.01f, bScale = 0.96f, rOff = 5f, gOff = 2f, bOff = -2f)
            name.equals("Adaptive: Subject", true) -> buildSatContrast4x5(1.18f, 1.10f, -6f)
            name.equals("Adaptive: Sky", true) -> buildSatContrast4x5(1.22f, 1.08f, -4f, rScale = 0.97f, gScale = 1.02f, bScale = 1.12f, rOff = -2f, gOff = 0f, bOff = 8f)
            else -> buildSatContrast4x5(1.08f, 1.04f, 0f)
        }
        val isId = name.isBlank() || name.equals("Adobe Color", true)
        return ProfileMatrixSpec(arr, isMonochrome = false, isIdentity = isId)
    }
}
