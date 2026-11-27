package com.cleanlr.engine

import com.cleanlr.export.ExportConfig
import com.cleanlr.export.ExportColorSpace
import com.cleanlr.model.BlurAdjustments
import com.cleanlr.model.ColorGrading
import com.cleanlr.model.DepthRefinementStroke
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.HslAdjustments
import com.cleanlr.model.MaskLayer
import com.cleanlr.model.PointColorAdjustments
import com.cleanlr.model.SubMask
import com.cleanlr.model.ToneCurves
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FinalGapFeaturesTest {

    @Test
    fun `OpticsProfileDatabase matches named smartphone and mirrorless lenses and focal fallback`() {
        val iphoneUw = OpticsProfileDatabase.matchProfile(
            cameraModel = "Apple iPhone 15 Pro",
            lensModel = "Main Camera",
            focalLengthStr = "13mm"
        )
        assertTrue(iphoneUw.k1 < -0.10f)
        assertTrue(iphoneUw.displayName.contains("iPhone"))

        val sonyZoom = OpticsProfileDatabase.matchProfile(
            cameraModel = "ILCE-7M4",
            lensMake = "Sony",
            lensModel = "FE 24-70mm f/2.8 GM II",
            focalLengthStr = "35mm"
        )
        assertEquals("sony_24_70_gm2", sonyZoom.id)

        val fallbackTele = OpticsProfileDatabase.matchProfile(
            cameraModel = "UnknownCamera",
            lensModel = "Custom 135mm Prime",
            focalLengthStr = "135mm"
        )
        assertTrue(fallbackTele.k1 > 0f)
    }

    @Test
    fun `Hough-line Upright solver detects converging verticals`() {
        val w = 96
        val h = 96
        val luma = FloatArray(w * h) { 0.2f }
        // Draw inward-converging pillars on left (leans right toward top) and right (leans left toward top)
        for (y in 8 until h - 8) {
            val leftX = (18 + (h - y) * 0.14f).toInt().coerceIn(2, w - 3)
            val rightX = (78 - (h - y) * 0.14f).toInt().coerceIn(2, w - 3)
            for (dx in -1..1) {
                luma[y * w + (leftX + dx)] = 0.9f
                luma[y * w + (rightX + dx)] = 0.9f
            }
        }
        val result = CropGeometryEngine.analyzeUprightFromLuma(luma, w, h, "Vertical")
        assertTrue(
            "Expected nonzero vertical perspective for converging pillars, got ${result.verticalPerspective}",
            kotlin.math.abs(result.verticalPerspective) >= 3f
        )
    }

    @Test
    fun `MaskLayer local adjustments and BlurAdjustments refinements serialize cleanly`() {
        val layer = MaskLayer(
            name = "Subject Grade",
            hslAdjustments = HslAdjustments.default(),
            pointColorAdjustments = PointColorAdjustments.default(),
            colorGrading = ColorGrading.default(),
            curves = ToneCurves.default(),
            subMasks = listOf(
                SubMask.ColorRange(
                    id = "cr-1",
                    targetHue = 210f,
                    sampledHues = listOf(210f, 195f, 225f),
                    hueTolerance = 35f,
                    refine = 72f,
                    feather = 20f,
                    sampleRect = listOf(0.2f, 0.2f, 0.4f, 0.4f)
                ),
                SubMask.LuminanceRange(
                    id = "lr-1",
                    minLuminance = 20f,
                    maxLuminance = 80f,
                    feather = 25f,
                    refine = 65f
                )
            )
        )
        val recipe = EditRecipe(
            masks = listOf(layer),
            blur = BlurAdjustments(
                amount = 45f,
                depthRefinements = listOf(
                    DepthRefinementStroke(0.5f, 0.5f, 24f, 50f, 80f, 0.2f, autoMask = true)
                )
            )
        )
        val encoded = Json.encodeToString(recipe)
        val decoded = Json.decodeFromString<EditRecipe>(encoded)
        assertEquals(1, decoded.masks.size)
        val decCr = decoded.masks[0].subMasks[0] as SubMask.ColorRange
        assertEquals(3, decCr.sampledHues.size)
        assertEquals(72f, decCr.refine, 1e-3f)
        assertEquals(4, decCr.sampleRect?.size)
        assertEquals(1, decoded.blur.depthRefinements.size)
        assertTrue(decoded.blur.depthRefinements[0].autoMask)
    }

    @Test
    fun `ExportConfig supports Strip GPS and extended Watermark properties backward-compatibly`() {
        val cfg = ExportConfig(
            colorSpace = ExportColorSpace.DISPLAY_P3,
            stripLocationInfo = true,
            watermarkPosition = 4,
            watermarkOpacity = 0.6f,
            watermarkFont = "Serif",
            watermarkStyle = "Badge"
        )
        val json = Json.encodeToString(cfg)
        val decoded = Json.decodeFromString<ExportConfig>(json)
        assertTrue(decoded.stripLocationInfo)
        assertEquals(ExportColorSpace.DISPLAY_P3, decoded.colorSpace)
        assertEquals(4, decoded.watermarkPosition)
        assertEquals("Badge", decoded.watermarkStyle)
    }
}
