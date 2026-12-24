package com.cleanlr.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

// =============================================================================
// Switchable UI Accent Theme (StudioRAW Teal default | Original Lightroom Blue)
// =============================================================================
enum class AppAccentTheme(
    val key: String,
    val label: String,
    val primary: Color,
    val active: Color
) {
    TEAL(
        key = "teal",
        label = "StudioRAW Teal",
        primary = Color(0xFF0E7C7B),
        active = Color(0xFF1DB5A6)
    ),
    LIGHTROOM_BLUE(
        key = "blue",
        label = "Lightroom Blue",
        primary = Color(0xFF1473E6),
        active = Color(0xFF2680EB)
    );

    companion object {
        fun fromKey(key: String?): AppAccentTheme =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: TEAL
    }
}

object AppThemeState {
    private const val PREFS_NAME = "cleanlr_prefs"
    private const val KEY_THEME = "ui_accent_theme"

    var current by mutableStateOf(AppAccentTheme.TEAL)

    fun load(context: Context) {
        val key = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME, AppAccentTheme.TEAL.key)
        current = AppAccentTheme.fromKey(key)
    }

    fun select(context: Context, theme: AppAccentTheme) {
        current = theme
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, theme.key)
            .apply()
    }
}

// =============================================================================
// Adobe Spectrum Dark Theme Tokens (Normative Spec: PDF Part A Section 1)
// =============================================================================

// Canvas Background (loupe_background): #000000 (Pure Black for OLED)
val loupe_background = Color(0xFF000000)
val SpectrumCanvas = loupe_background

// Surface Panels (spectrum_darkest_gray75): #1A1A1A
val spectrum_surface_dark = Color(0xFF1A1A1A)
val SpectrumSurface = spectrum_surface_dark

// Surface Elevated (spectrum_darkest_gray2): #2C2C2C
val spectrum_surface_elevated = Color(0xFF2C2C2C)
val SpectrumElevated = spectrum_surface_elevated

// Border / Divider (spectrum_darkest_gray3): #393939
val loupe_bottombar_border = Color(0xFF393939)
val SpectrumBorder = loupe_bottombar_border

// Outlined Button Border (spectrum_darkest_gray4): #494949
val SpectrumButtonBorder = Color(0xFF494949)

// Slider Inactive Track (spectrum_darkest_gray5 / gray5): #626262
val SpectrumSliderTrack = Color(0xFF626262)

// Primary Accent (reactively switches between Teal #0E7C7B and Lightroom Blue #1473E6)
val spectrum_400_blue: Color
    get() = AppThemeState.current.primary

// Active Accent (reactively switches between Teal #1DB5A6 and Lightroom Blue #2680EB)
val spectrum_500_blue: Color
    get() = AppThemeState.current.active
val SpectrumBlue: Color
    get() = AppThemeState.current.active
val SpectrumBlueActive: Color
    get() = AppThemeState.current.active
val SpectrumBlueHover: Color
    get() = AppThemeState.current.active

// Text Primary (spectrum_text_primary): #FFFFFF (मुख्य लेबल्स, स्लाइडर व्हॅल्यूज)
val spectrum_text_primary = Color(0xFFFFFFFF)
val SpectrumTextPrimary = spectrum_text_primary

// Text Secondary (spectrum_text_secondary): #A2A2A2 (दुय्यम लेबल्स, युनिट्स, अनसिलेक्टेड आयकॉन्स)
val spectrum_text_secondary = Color(0xFFA2A2A2)
val SpectrumTextSecondary = spectrum_text_secondary

val spectrum_text_tertiary = Color(0xFF757575)
val SpectrumTextTertiary = spectrum_text_tertiary

// Text Disabled (spectrum_text_disabled): #656565 (डिसेबल झालेली बटणे)
val spectrum_text_disabled = Color(0xFF656565)
val SpectrumTextDisabled = spectrum_text_disabled

// Mask Overlay (spectrum_mask_overlay): #80E02B2B (मास्क केलेला भाग दाखवण्यासाठी ५०% पारदर्शक लाल)
val spectrum_mask_overlay = Color(0x80E02B2B)
val SpectrumMaskOverlay = spectrum_mask_overlay

// Clipping Indicators (PDF Page 3)
// Shadow Clipping (spectrum_clipping_shadow): #0055FF (सावली क्लिप / Under-exposed झाल्यावर दिसणारा निळा रंग)
val spectrum_clipping_shadow = Color(0xFF0055FF)
val ClipBlackIndicator = spectrum_clipping_shadow

// Highlight Clipping (spectrum_clipping_high): #FF2222 (हायलाइट बर्न / Over-exposed झाल्यावर दिसणारा लाल रंग)
val spectrum_clipping_high = Color(0xFFFF2222)
val ClipWhiteIndicator = spectrum_clipping_high

// Histogram Colors
val HistogramRed = Color(0xFFE24A4A)
val HistogramGreen = Color(0xFF4AE26B)
val HistogramBlue = Color(0xFF4A90E2)
val HistogramLuma = Color(0x88CCCCCC)

// =============================================================================
// Pro Darkroom Ergonomics & Surface Tokens (Tips 1–35)
// =============================================================================

// Tip 1: Canvas Background Options
val CanvasPureBlack = Color(0xFF000000)
val CanvasDarkGray = Color(0xFF121212)
val CanvasMiddleGray = Color(0xFF808080)
val CanvasWhite = Color(0xFFFFFFFF)

enum class CanvasBackground(val label: String, val color: Color) {
    DARK_GRAY("Dark Gray", CanvasDarkGray),
    PURE_BLACK("Pure Black", CanvasPureBlack),
    MIDDLE_GRAY("Middle Gray", CanvasMiddleGray),
    WHITE("White", CanvasWhite)
}

// Tip 4: 1.dp subtle inner border so night photos don't bleed into canvas
val SpectrumInnerBorder = Color(0xFF262626)

// Tip 7: Pill Drag Handle
val SpectrumPillHandle = Color(0xFF484848)

// Tip 12: OLED anti-burn-in icon color (92% white)
val SpectrumIconNormal = Color(0xFFEBEBEB)

// Tip 14: Solid disabled token (prevents transparency layering artifacts)
val SpectrumIconDisabled = Color(0xFF4A4A4A)

// Tip 15 & 16: Panel Cards & Elevated Dialog rims
val SpectrumCardBorder = Color(0xFF2E2E2E)
val SpectrumTopHighlight = Color(0xFF3E3E3E)

// Tip 17: SDR Nit Lock white (100-200 nits equivalent) during HDR editing
val SdrNitLockedWhite = Color(0xFFB0B0B0)

// Tip 23: Active modification indicator dot (reactively matches Teal or Lightroom Blue theme)
val SpectrumActiveDot: Color
    get() = AppThemeState.current.active

// Reactive tinted surface container for selected pills/banners in both Teal & Lightroom Blue themes
val SpectrumAccentContainer: Color
    get() = AppThemeState.current.primary.copy(alpha = 0.24f)

// Tip 29 & 30: Typography & Value states (Adobe Spectrum Darkest Gray8 #E3E3E3)
val SpectrumSliderLabel = Color(0xFFE3E3E3)
val SpectrumSliderDefault = Color(0xFFE3E3E3)
val SpectrumSliderModified = Color(0xFFFFFFFF)

// Tip 31 & 32: Group Header & Divider
val SpectrumGroupHeader = Color(0xFF7A7A7A)
val SpectrumGroupDivider = Color(0xFF2A2A2A)

// Tip 35: Floating Pill Dark Tooltips & Toasts
val SpectrumToastSurface = Color(0xFF2C2C2C)
val SpectrumToastBorder = Color(0xFF3E3E3E)

// Tip 6: 3-Snap Bottom Sheet State
enum class PanelSnapState(val heightDp: Int) {
    COLLAPSED(0),
    COMPACT(210),
    EXPANDED(380)
}

