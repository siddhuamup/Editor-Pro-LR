package com.cleanlr.engine

import com.cleanlr.export.ExportConfig
import com.cleanlr.export.ExportMetadataWriter
import com.cleanlr.mask.MaskEvaluator
import com.cleanlr.mask.SaliencyMattingFallback
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.MaskCombineMode
import com.cleanlr.model.MaskLayer
import com.cleanlr.model.OpticsAdjustments
import com.cleanlr.model.SubMask
import com.cleanlr.profile.ProfileManager
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.storage.TrashEntry
import com.cleanlr.ui.components.RampedSliderMath
import com.cleanlr.ui.editor.computeMaskCentroidFromAlphaArray
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ParityClosureTest {

    @Test
    fun `solveWhiteBalanceFromSampleRgb neutralizes cool and warm casts accurately`() {
        val (neutralK, neutralT) = ColorScience.solveWhiteBalanceFromSampleRgb(0.5f, 0.5f, 0.5f)
        assertTrue("Neutral sample should stay near 5500K, got $neutralK", abs(neutralK - 5500f) < 350f)
        assertTrue("Neutral sample tint should stay near 0, got $neutralT", abs(neutralT) < 15f)

        // Bluish cast sample needs warming (higher Kelvin > 5500K so R boost / B cut aligns R=G=B)
        val (coolK, coolT) = ColorScience.solveWhiteBalanceFromSampleRgb(0.38f, 0.54f, 0.72f)
        assertTrue("Cool blue sample should solve warmer Kelvin (>6500K), got $coolK", coolK > 6500f)
        val gains = ColorScience.kelvinTintToRgbGain(coolK, coolT)
        val balR = 0.38f * gains[0]
        val balG = 0.54f * gains[1]
        val balB = 0.72f * gains[2]
        assertEquals(balG, balR, 0.08f)
        assertEquals(balG, balB, 0.08f)
    }

    @Test
    fun `EditRecipe serializes hdrLimitEv and Optics hue ranges with backward compatibility`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val custom = EditRecipe(
            isHdrEnabled = true,
            hdrLimitEv = 3.2f,
            optics = OpticsAdjustments(
                enableLensCorrections = true,
                defringePurpleAmount = 14f,
                purpleHueMin = 12f,
                purpleHueMax = 84f,
                defringeGreenAmount = 9f,
                greenHueMin = 25f,
                greenHueMax = 75f,
                lensMake = "Apple",
                lensModel = "Apple iPhone Ultra Wide 13mm f/2.2"
            )
        )
        val encoded = json.encodeToString(custom)
        val decoded = json.decodeFromString<EditRecipe>(encoded)
        assertTrue(decoded.isHdrEnabled)
        assertEquals(3.2f, decoded.hdrLimitEv, 0.01f)
        assertEquals(14f, decoded.optics.defringePurpleAmount, 0.01f)
        assertEquals(12f, decoded.optics.purpleHueMin, 0.01f)
        assertEquals(84f, decoded.optics.purpleHueMax, 0.01f)

        val exactLens = OpticsProfileDatabase.matchProfile(lensModel = decoded.optics.lensModel)
        assertEquals("apple_uw_13", exactLens.id)

        // Legacy payload missing new fields should still deserialize cleanly to defaults
        val legacy = json.decodeFromString<EditRecipe>("""{"version":1,"assetId":"legacy"}""")
        assertFalse(legacy.isHdrEnabled)
        assertEquals(1.0f, legacy.hdrLimitEv, 0.001f)
        assertEquals(20f, legacy.optics.purpleHueMin, 0.001f)
    }

    @Test
    fun `AiDenoiseEngine smooths noise while preserving high-contrast boundary`() {
        val w = 32
        val h = 32
        val noisy = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val base = if (x < 16) 40 else 210
                val speckle = if ((x + y) % 2 == 0) 18 else -18
                val v = (base + speckle).coerceIn(0, 255)
                noisy[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        val out = AiDenoiseEngine.denoiseArgbBuffer(noisy, w, h, strength = 75f)
        // Checkerboard alternating +/-18 within flat half should drop substantially
        val pA = (out[8 * w + 6] ushr 16) and 0xFF
        val pB = (out[8 * w + 7] ushr 16) and 0xFF
        assertTrue("Expected noise variation to smooth, delta=${abs(pA - pB)}", abs(pA - pB) < 12)
        // High-contrast edge across x=12 vs x=20 must stay sharp & separated
        val darkSide = (out[8 * w + 10] ushr 16) and 0xFF
        val brightSide = (out[8 * w + 22] ushr 16) and 0xFF
        assertTrue("Edge contrast must remain strong ($darkSide vs $brightSide)", brightSide - darkSide > 130)
    }

    @Test
    fun `ProfileManager exposes Adaptive Portrait Subject Sky profiles with matrices`() {
        val adaptive = ProfileManager.getProfilesByGroup("Adaptive", emptyList(), emptySet())
        val names = adaptive.map { it.name }.toSet()
        assertTrue("Adaptive Color" in names)
        assertTrue("Adaptive: Portrait" in names)
        assertTrue("Adaptive: Subject" in names)
        assertTrue("Adaptive: Sky" in names)

        val skySpec = ProfileManager.computeProfileMatrixSpec("Adaptive: Sky")
        assertFalse(skySpec.isIdentity)
    }

    @Test
    fun `SaliencyMattingFallback suppresses uniform frames and tracks off-center subjects`() {
        val w = 64
        val h = 64
        // 1. Uniform backdrop produces near-zero matte (no fake center halo)
        val uniform = IntArray(w * h) { (0xFF shl 24) or (60 shl 16) or (65 shl 8) or 70 }
        val uniformMatte = SaliencyMattingFallback.computeSubjectSaliencyMatte(uniform, w, h)
        assertTrue("Uniform background matte max should be <0.05", (uniformMatte.maxOrNull() ?: 0f) < 0.05f)

        // 2. Off-center bright subject on right half (x in 38..56, y in 16..48)
        val scene = IntArray(w * h) { (0xFF shl 24) or (20 shl 16) or (24 shl 8) or 30 }
        for (y in 16..48) {
            for (x in 38..56) {
                scene[y * w + x] = (0xFF shl 24) or (225 shl 16) or (170 shl 8) or 95
            }
        }
        val subjectMatte = SaliencyMattingFallback.computeSubjectSaliencyMatte(scene, w, h)
        assertTrue("Subject core alpha should be strong", subjectMatte[32 * w + 47] > 0.55f)
        assertTrue("Distant background alpha should be low", subjectMatte[32 * w + 10] < 0.25f)

        val (cx, cy) = computeMaskCentroidFromAlphaArray(subjectMatte, w, h)
        assertTrue("Centroid X should shift right onto subject ($cx)", cx > 0.58f)
        assertTrue("Centroid Y should stay centered vertically ($cy)", cy in 0.35f..0.65f)
    }

    @Test
    fun `ExportMetadataWriter injects C2PA Content Credentials when enabled`() {
        val xmp = ExportMetadataWriter.buildXmpPacket(
            recipe = EditRecipe(),
            config = ExportConfig(includeContentCredentials = true)
        )
        assertTrue("Expected c2pa claimGenerator in XMP", xmp.contains("c2pa:claimGenerator"))
        assertTrue("Expected c2pa assertions in XMP", xmp.contains("CleanLightroom 1.0"))
    }

    @Test
    fun `RampedSliderMath computes exact tap positions and integer EV stop ticks`() {
        assertEquals(0f, RampedSliderMath.normFromTrackTap(0f, 10f, 220f), 0.001f)
        assertEquals(0.5f, RampedSliderMath.normFromTrackTap(110f, 10f, 220f), 0.001f)
        assertEquals(1f, RampedSliderMath.normFromTrackTap(220f, 10f, 220f), 0.001f)

        val ticks = RampedSliderMath.computeEvStopTicks(-5f, 5f, isBipolar = true, useMiredScale = false)
        assertEquals(11, ticks.size)
        val zeroTick = ticks.first { it.first == 0 }
        assertEquals(0.5f, zeroTick.second, 0.001f)
    }

    @Test
    fun `LocalDocumentStore persists star rating flag color label and catalog stats`() {
        val store = LocalDocumentStore(context = null)
        store.saveAssetMeta("content://photo/1", rating = 4, flagName = "PICK")
        store.saveAssetColorLabel("content://photo/1", "BLUE")
        store.createAlbum("Favorites")
        store.saveRecipe("photo_1", EditRecipe(isHdrEnabled = true))

        assertEquals(4 to "PICK", store.loadAssetMeta("content://photo/1"))
        assertEquals("BLUE", store.loadAssetColorLabel("content://photo/1"))

        val stats = store.getCatalogStats()
        assertEquals(1, stats.recipeCount)
        assertEquals(1, stats.albumCount)
        assertEquals(1, stats.ratedCount)
        assertEquals(1, stats.pickedCount)
        assertEquals(1, stats.colorLabeledCount)
    }

    @Test
    fun `SaliencyMattingFallback computeEdgeAwareDepthMap separates sharp near details from hazy backdrop at equal Y`() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h)
        val alpha = FloatArray(w * h) { 0f }
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = if (x < 32) {
                    // Left half: crisp high-frequency warm textured detail
                    val checkerboard = if (((x + y) and 1) == 0) 220 else 30
                    (0xFF shl 24) or (checkerboard shl 16) or ((checkerboard * 0.7f).toInt() shl 8) or 25
                } else {
                    // Right half: smooth bright cool atmospheric haze at identical Y row
                    (0xFF shl 24) or (170 shl 16) or (195 shl 8) or 235
                }
            }
        }
        val depth = SaliencyMattingFallback.computeEdgeAwareDepthMap(pixels, alpha, w, h)
        val sharpLeftDepth = depth[20 * w + 12]
        val hazyRightDepth = depth[20 * w + 48]
        assertTrue(
            "Sharp foreground detail ($sharpLeftDepth) should read closer (< far) than smooth cool hazy region ($hazyRightDepth) at equal Y",
            sharpLeftDepth + 0.05f < hazyRightDepth
        )
    }

    @Test
    fun `MaskEvaluator evaluates MaskCombineMode INTERSECT and SelectPeople personIndex serialization`() = runTest {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val layer = MaskLayer(
            id = "mask_1",
            name = "Portrait Eye Intersect",
            subMasks = listOf(
                SubMask.LinearGradient(
                    id = "s1",
                    startX = 0f,
                    startY = 0f,
                    endX = 1f,
                    endY = 0f,
                    combineMode = MaskCombineMode.ADD
                ),
                SubMask.LinearGradient(
                    id = "s2",
                    startX = 0f,
                    startY = 0f,
                    endX = 0f,
                    endY = 1f,
                    combineMode = MaskCombineMode.INTERSECT
                )
            )
        )
        val combined = MaskEvaluator.evaluateLayer(layer, width = 40, height = 40)
        // t goes 0 (start) -> 1 (end): s1 is high at right (x=37), s2 is high at bottom (y=37).
        // Therefore INTERSECT keeps only bottom-right high and suppresses the other 3 corners.
        assertTrue("Bottom-right intersection corner must stay positive (${combined[37 * 40 + 37]})", combined[37 * 40 + 37] > 0.6f)
        assertTrue("Top-left corner must intersect to ~0 (${combined[2 * 40 + 2]})", combined[2 * 40 + 2] < 0.1f)
        assertTrue("Top-right corner (only s1 high) must intersect to ~0 (${combined[2 * 40 + 37]})", combined[2 * 40 + 37] < 0.1f)
        assertTrue("Bottom-left corner (only s2 high) must intersect to ~0 (${combined[37 * 40 + 2]})", combined[37 * 40 + 2] < 0.1f)

        val personSub = SubMask.SelectPeople(id = "p2", personPart = "Iris & Pupil", personIndex = 1)
        val encoded = json.encodeToString<SubMask>(personSub)
        val decoded = json.decodeFromString<SubMask>(encoded) as SubMask.SelectPeople
        assertEquals(1, decoded.personIndex)
        assertEquals("Iris & Pupil", decoded.personPart)

        // Legacy payload without personIndex defaults to null ("All People")
        val legacy = json.decodeFromString<SubMask>(
            """{"type":"com.cleanlr.model.SubMask.SelectPeople","id":"p0","personPart":"Face Skin"}"""
        ) as SubMask.SelectPeople
        assertNull(legacy.personIndex)
    }

    @Test
    fun `LocalDocumentStore Trash 60-day soft delete restore and auto-expiry lifecycle`() {
        val store = LocalDocumentStore(context = null)
        val t0 = 1_700_000_000_000L
        val vc = store.createVirtualCopy("content://photo/1", "photo_1")
        store.saveRecipe(vc.recipeKey, EditRecipe(assetId = vc.recipeKey, isHdrEnabled = true))

        val assetTrash = store.softDeleteToTrash(
            uriStrings = listOf("content://photo/2"),
            fileNamesByUri = mapOf("content://photo/2" to "IMG_002.DNG"),
            nowMs = t0
        )
        val vcTrash = store.softDeleteVirtualCopiesToTrash(listOf(vc), nowMs = t0)
        assertEquals(1, assetTrash.size)
        assertEquals(1, vcTrash.size)
        assertTrue("content://photo/2" in store.trashedAssetUriSet(nowMs = t0))
        assertTrue("Virtual copy must hide from active list once moved to Trash", store.loadVirtualCopies().isEmpty())
        assertEquals(60, assetTrash.first().daysRemaining(t0))

        // Restore virtual copy brings it back cleanly
        val restored = store.restoreFromTrash(listOf(vcTrash.first().id), nowMs = t0 + 1000L)
        assertEquals(1, restored.size)
        assertEquals(1, store.loadVirtualCopies().size)

        // Day 61 auto-expires remaining trash entry
        val after60Days = t0 + TrashEntry.TRASH_RETENTION_MS + 1000L
        assertTrue("Expired trash entry must auto-purge after 60 days", store.loadTrashEntries(after60Days).isEmpty())
        assertTrue(store.trashedAssetUriSet(after60Days).isEmpty())
    }
}
