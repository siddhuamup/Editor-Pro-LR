package com.cleanlr.engine

import com.cleanlr.export.BatchExportItem
import com.cleanlr.export.BatchExportManager
import com.cleanlr.export.BatchItemProcessor
import com.cleanlr.export.ExportBitmapHelper
import com.cleanlr.export.ExportConfig
import com.cleanlr.model.CropAdjustments
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.MaskLayer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReplicaFixesVerificationTest {

    @Test
    fun `ExportBitmapHelper computes exact aspect-cropped output dimensions across ratios and 90deg rotations`() {
        // 4000x3000 photo (4:3) cropped to 1:1 -> 3000x3000 (aspect = 1.0)
        val rect1x1 = CropGeometryEngine.computeAspectCropRect(1f, 4000f / 3000f, isExpandEnabled = false)
        val crop1x1 = CropAdjustments(
            aspectRatio = "1:1",
            aspectLocked = true,
            left = rect1x1.left,
            top = rect1x1.top,
            right = rect1x1.right,
            bottom = rect1x1.bottom
        )
        val (w1, h1) = ExportBitmapHelper.computeCroppedOutputDimensions(4000, 3000, crop1x1)
        assertEquals(1.0f, w1.toFloat() / h1.toFloat(), 0.01f)
        assertEquals(3000, w1)
        assertEquals(3000, h1)

        // 4000x3000 photo cropped to 9:16 portrait -> 1688x3000 (aspect = 9/16)
        val rect9x16 = CropGeometryEngine.computeAspectCropRect(9f / 16f, 4000f / 3000f, isExpandEnabled = false)
        val crop9x16 = CropAdjustments(
            aspectRatio = "9:16",
            aspectLocked = true,
            left = rect9x16.left,
            top = rect9x16.top,
            right = rect9x16.right,
            bottom = rect9x16.bottom
        )
        val (w2, h2) = ExportBitmapHelper.computeCroppedOutputDimensions(4000, 3000, crop9x16)
        assertEquals(9f / 16f, w2.toFloat() / h2.toFloat(), 0.01f)
        assertTrue(w2 < h2)

        // 90-degree rotated 4000x3000 -> effective 3000x4000 (3:4 portrait)
        val cropRot90 = CropAdjustments(rotationDegrees = 90f)
        val (w3, h3) = ExportBitmapHelper.computeCroppedOutputDimensions(4000, 3000, cropRot90)
        assertEquals(3000, w3)
        assertEquals(4000, h3)
        assertTrue(ExportBitmapHelper.hasActiveCropOrGeometry(cropRot90))
        assertFalse(ExportBitmapHelper.hasActiveCropOrGeometry(CropAdjustments()))
    }

    @Test
    fun `EditRecipe HDR preview fields serialize cleanly with backward compatibility`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val hdrRecipe = EditRecipe(
            isHdrEnabled = true,
            hdrLimitEv = 2.3f,
            visualizeHdr = true,
            previewSdrDisplay = true,
            sdrHighlights = -35f,
            sdrContrast = 18f
        )
        val encoded = json.encodeToString(hdrRecipe)
        val decoded = json.decodeFromString<EditRecipe>(encoded)
        assertTrue(decoded.isHdrEnabled)
        assertEquals(2.3f, decoded.hdrLimitEv, 0.001f)
        assertTrue(decoded.visualizeHdr)
        assertTrue(decoded.previewSdrDisplay)
        assertEquals(-35f, decoded.sdrHighlights, 0.01f)
        assertEquals(18f, decoded.sdrContrast, 0.01f)

        // Old serialized JSON without new HDR preview fields still deserializes cleanly
        val legacyJson = """{"version":1,"assetId":"legacy","isHdrEnabled":true,"hdrLimitEv":2.0}"""
        val decodedLegacy = json.decodeFromString<EditRecipe>(legacyJson)
        assertFalse(decodedLegacy.visualizeHdr)
        assertFalse(decodedLegacy.previewSdrDisplay)
        assertEquals(0f, decodedLegacy.sdrHighlights, 0.001f)
    }

    @Test
    fun `MaskLayer amount opacity and Fine Adjustment hue serialize faithfully`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val layer = MaskLayer(
            id = "m1",
            name = "Subject",
            opacity = 1.45f,
            localHue = 183.4f,
            localHueFine = true
        )
        val decoded = json.decodeFromString<MaskLayer>(json.encodeToString(layer))
        assertEquals(1.45f, decoded.opacity, 0.001f)
        assertEquals(183.4f, decoded.localHue, 0.01f)
        assertTrue(decoded.localHueFine)
    }

    @Test
    fun `BatchExportManager exports multiple distinct photos cleanly with per-item recipes`() = runTest {
        val manager = BatchExportManager()
        val items = listOf(
            BatchExportItem(
                id = "b1",
                sourceUriString = "content://media/external/images/media/101",
                recipe = EditRecipe(crop = CropAdjustments(aspectRatio = "1:1")),
                config = ExportConfig()
            ),
            BatchExportItem(
                id = "b2",
                sourceUriString = "content://media/external/images/media/102",
                recipe = EditRecipe(isHdrEnabled = true, hdrLimitEv = 2.5f),
                config = ExportConfig()
            ),
            BatchExportItem(
                id = "b3",
                sourceUriString = "content://media/external/images/media/103",
                recipe = EditRecipe(),
                config = ExportConfig()
            )
        )
        val recordedRecipes = mutableListOf<EditRecipe>()
        val processor = BatchItemProcessor { item, onProgress, _ ->
            recordedRecipes.add(item.recipe)
            onProgress(100)
            "content://media/external/images/media/out_${item.id}"
        }
        val progress = manager.executeBatch(
            batchId = "test_batch_multi",
            items = items,
            processor = processor
        )
        assertTrue(progress.isFinished)
        assertEquals(3, progress.completedCount)
        assertEquals(0, progress.failedCount)
        assertEquals(3, recordedRecipes.size)
        assertEquals("1:1", recordedRecipes[0].crop.aspectRatio)
        assertTrue(recordedRecipes[1].isHdrEnabled)
        assertEquals(3, progress.itemStates.mapNotNull { it.outputUriString }.size)
    }
}
