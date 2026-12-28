package com.cleanlr.export

import kotlinx.serialization.Serializable

/**
 * Supported export image formats.
 */
@Serializable
enum class ExportFormat {
    JPEG,
    PNG,
    WEBP,
    TIFF,
    AVIF,
    DNG_ORIGINAL
}

enum class ExportColorSpace(val label: String, val gamutCode: Int) {
    SRGB("sRGB", 0),
    DISPLAY_P3("Display P3", 1),
    ADOBE_RGB("Adobe RGB (1998)", 2)
}

enum class OutputSharpening(val label: String, val amount: Float) {
    NONE("None", 0f),
    SCREEN_STANDARD("Screen (Standard)", 0.35f),
    SCREEN_HIGH("Screen (High)", 0.65f),
    MATTE_PAPER("Matte Paper", 0.55f),
    GLOSSY_PAPER("Glossy Paper", 0.70f)
}

@Serializable
enum class ExportBorderStyle(val label: String) {
    NONE("None"),
    GALLERY_WHITE("White"),
    GALLERY_MATTE_DARK("Dark"),
    POLAROID_EXIF("Polaroid"),
    CINEMA_LETTERBOX("Cinema")
}

/**
 * Export configuration defining output format, compression quality, dimension constraints,
 * gamut conversion, output sharpening, watermark, filename template, and metadata preservation.
 */
@Serializable
data class ExportConfig(
    val format: ExportFormat = ExportFormat.JPEG,
    val quality: Int = 90,
    val maxDimension: Int? = null,
    val includeExif: Boolean = true,
    val autoShare: Boolean = false,
    val colorSpace: ExportColorSpace = ExportColorSpace.SRGB,
    val outputSharpening: OutputSharpening = OutputSharpening.NONE,
    val includeWatermark: Boolean = false,
    val watermarkText: String = "© StudioRAW",
    val filenameTemplate: String = "{name}_{date}",
    val customWidthPx: Int? = null,
    val customHeightPx: Int? = null,
    val stripLocationInfo: Boolean = false,
    val watermarkOpacity: Float = 0.75f,
    val watermarkSizePercent: Float = 2.6f,
    val watermarkPosition: Int = 8,
    val watermarkFont: String = "Sans",
    val watermarkStyle: String = "Text",
    val watermarkImagePath: String? = null,
    val metaAll: Boolean = true,
    val metaCameraRaw: Boolean = true,
    val metaCopyrightOnly: Boolean = false,
    val metaTitleCaption: Boolean = true,
    val metaKeywords: Boolean = true,
    val metaPerson: Boolean = false,
    val metaLocation: Boolean = true,
    val customCopyright: String = "",
    val customTitle: String = "",
    val customCaption: String = "",
    val customKeywords: String = "",
    val customPersonInfo: String = "",
    val includeContentCredentials: Boolean = false,
    val superResolution2x: Boolean = false,
    val borderStyle: ExportBorderStyle = ExportBorderStyle.NONE,
    val borderCaption: String = ""
) {
    val preserveExif: Boolean get() = includeExif
}
