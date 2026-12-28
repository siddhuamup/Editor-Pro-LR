package com.cleanlr.storage

import com.cleanlr.model.BasicAdjustments
import com.cleanlr.model.ColorGrading
import com.cleanlr.model.ColorGradingWheel
import com.cleanlr.model.CropAdjustments
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.EffectsAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeDeltaMergerTest {

    @Test
    fun `merge preserves non-overlapping edits from both devices without conflict`() {
        val base = EditRecipe(assetId = "photo_1", updatedAt = 1_000L)
        val localPhone = base.copy(
            updatedAt = 2_000L,
            basic = BasicAdjustments(exposure = 0.75f, contrast = 15f)
        )
        val remoteTablet = base.copy(
            updatedAt = 2_500L,
            colorGrading = ColorGrading(shadows = ColorGradingWheel(hue = 215f, saturation = 30f, luminance = -5f)),
            crop = CropAdjustments(aspectRatio = "4:5", straightenAngle = 1.5f)
        )

        val result = RecipeDeltaMerger.merge(base = base, local = localPhone, remote = remoteTablet)

        assertFalse("Disjoint sections must not flag a conflict", result.hadSectionConflicts)
        assertEquals(0.75f, result.merged.basic.exposure, 1e-4f)
        assertEquals(15f, result.merged.basic.contrast, 1e-4f)
        assertEquals(215f, result.merged.colorGrading.shadows.hue, 1e-4f)
        assertEquals("4:5", result.merged.crop.aspectRatio)
        assertEquals(1.5f, result.merged.crop.straightenAngle, 1e-4f)
        assertEquals(2_500L, result.merged.updatedAt)
        assertTrue(result.mergedSectionsFromRemote.contains("colorGrading"))
        assertTrue(result.mergedSectionsFromRemote.contains("crop"))
        assertFalse(result.mergedSectionsFromRemote.contains("basic"))
    }

    @Test
    fun `merge resolves same-section conflict by newer updatedAt while keeping other disjoint edits`() {
        val base = EditRecipe(assetId = "photo_2", updatedAt = 1_000L)
        val localOlder = base.copy(
            updatedAt = 2_000L,
            basic = BasicAdjustments(exposure = 0.5f),
            effects = EffectsAdjustments(clarity = 22f)
        )
        val remoteNewer = base.copy(
            updatedAt = 3_000L,
            basic = BasicAdjustments(exposure = -0.4f)
        )

        val remoteWins = RecipeDeltaMerger.merge(base = base, local = localOlder, remote = remoteNewer)
        assertTrue("Overlapping edit to 'basic' must mark conflict", remoteWins.hadSectionConflicts)
        assertEquals(-0.4f, remoteWins.merged.basic.exposure, 1e-4f)
        assertEquals(22f, remoteWins.merged.effects.clarity, 1e-4f)

        val localNewer = localOlder.copy(updatedAt = 4_000L)
        val localWins = RecipeDeltaMerger.merge(base = base, local = localNewer, remote = remoteNewer)
        assertTrue(localWins.hadSectionConflicts)
        assertEquals(0.5f, localWins.merged.basic.exposure, 1e-4f)
        assertEquals(22f, localWins.merged.effects.clarity, 1e-4f)
        assertEquals(4_000L, localWins.merged.updatedAt)
    }

    @Test
    fun `merge treats identical edits to the same section as non-conflicting`() {
        val base = EditRecipe(assetId = "photo_3", updatedAt = 1_000L)
        val edited = BasicAdjustments(exposure = 1.0f)
        val local = base.copy(updatedAt = 2_000L, basic = edited)
        val remote = base.copy(updatedAt = 3_000L, basic = edited)

        val result = RecipeDeltaMerger.merge(base = base, local = local, remote = remote)
        assertFalse(result.hadSectionConflicts)
        assertEquals(1.0f, result.merged.basic.exposure, 1e-4f)
    }
}
