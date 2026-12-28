package com.cleanlr.raw

/**
 * Task T3: RAW Image Metadata and Camera Color Matrix (Adobe DNG Specification)
 */
data class RawMetadata(
    val make: String = "Generic",
    val model: String = "Digital Camera",
    val width: Int,
    val height: Int,
    val blackLevel: Int = 512,
    val whiteLevel: Int = 16383, // 14-bit ADC default
    val asShotNeutral: FloatArray = floatArrayOf(0.48f, 1.0f, 0.62f), // R, G, B gains
    val colorMatrix1: FloatArray = ColorMatrices.D65_SRGB, // 3x3 XYZ to Camera Native
    val iso: Int = 100,
    val exposureTimeSeconds: Float = 0.01f,
    val fNumber: Float = 2.8f,
    val isDng: Boolean = true,
    val orientation: Int = 1,
    val dngVersion: String? = null
) {
    val bitDepth: Int = 14
    val megapixelCount: Double get() = (width.toDouble() * height.toDouble()) / 1_000_000.0

    /**
     * Calculates the uncompressed 16-bit RGBA memory requirement in Megabytes (MB).
     */
    val uncompressed16BitMb: Double get() = (width.toLong() * height.toLong() * 8L) / (1024.0 * 1024.0)
}

object ColorMatrices {
    // Standard D65 sRGB to XYZ reference matrix
    val D65_SRGB = floatArrayOf(
        0.4124564f, 0.3575761f, 0.1804375f,
        0.2126729f, 0.7151522f, 0.0721750f,
        0.0193339f, 0.1191920f, 0.9503041f
    )

    // Standard Melissa / ProPhoto RGB reference matrix
    val PROPHOTO_RGB = floatArrayOf(
        0.7976749f, 0.1351917f, 0.0313534f,
        0.2880402f, 0.7118741f, 0.0000857f,
        0.0000000f, 0.0000000f, 0.8252100f
    )

    // Display P3 D65 reference matrix
    val DISPLAY_P3 = floatArrayOf(
        0.4865709f, 0.2656677f, 0.1982173f,
        0.2289746f, 0.6917385f, 0.0792869f,
        0.0000000f, 0.0451134f, 1.0439444f
    )

    // Camera-family baseline D65 calibration matrices (XYZ -> Camera Native approximations)
    private val SONY_ALPHA = floatArrayOf(
        0.5271f, -0.0712f, -0.0347f,
        -0.6153f, 1.3653f, 0.2763f,
        -0.1601f, 0.2366f, 0.7242f
    )
    private val CANON_EOS = floatArrayOf(
        0.6420f, -0.0790f, -0.0680f,
        -0.4950f, 1.2980f, 0.2190f,
        -0.1050f, 0.1980f, 0.6910f
    )
    private val NIKON_Z = floatArrayOf(
        0.6010f, -0.1020f, -0.0490f,
        -0.5120f, 1.3210f, 0.2130f,
        -0.1180f, 0.2140f, 0.7080f
    )
    private val FUJIFILM_X = floatArrayOf(
        0.5840f, -0.0880f, -0.0420f,
        -0.4680f, 1.2640f, 0.2280f,
        -0.0920f, 0.1840f, 0.6750f
    )

    fun forCameraMake(make: String?): FloatArray {
        val m = make?.lowercase() ?: return D65_SRGB
        return when {
            "sony" in m -> SONY_ALPHA
            "canon" in m -> CANON_EOS
            "nikon" in m -> NIKON_Z
            "fuji" in m -> FUJIFILM_X
            "apple" in m || "google" in m || "samsung" in m -> DISPLAY_P3
            else -> D65_SRGB
        }
    }
}
