package com.cleanlr.schema

import com.cleanlr.ai.AiVisionPipeline
import com.cleanlr.ai.DownloadProgressState
import com.cleanlr.ai.HardwareDelegate
import com.cleanlr.ai.ModelManager
import com.cleanlr.ai.ModelRegistry
import com.cleanlr.ai.ModelStatus
import com.cleanlr.ai.OnnxSessionManager
import com.cleanlr.ai.SequentialOnnxRunner
import com.cleanlr.engine.GenerativeAiBackend
import com.cleanlr.engine.GenerativeAiConfig
import com.cleanlr.engine.GenerativeExpandEngine
import com.cleanlr.engine.stage.StageOpticalLensBlur
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * Verifies CleanLR / Editor-Pro-LR On-Demand Lightweight AI Suite & Optical Blur Engine:
 * - Phase 1: On-Demand ModelRegistry (`TODO_MODEL_URL`, zero bundled heavy `.onnx` bloat, SegFormer-B0 sky model, SHA-256 helpers).
 * - Phase 2: `OnnxSessionManager` strict single-session Mutex & Hardware Delegate Priority Chain (QNN -> NNAPI -> GPU -> XNNPACK).
 * - Phase 3: Aspect-preserving `LetterboxTransform` pad/un-pad & SegFormer-B0 ADE20K sky class softmax probability extraction.
 * - Phase 4: Physical CoC ground-plane continuity, Foreground Color Decontamination, Sensor Noise Sigma, 7 Aperture Blades.
 * - Phase 5: AI Expand `FAST_LAMA` vs `GENERATIVE_SD_TURBO` modes & soft multi-band seam composite keeping interior untouched.
 */
class NextGenOpticalAiTest {

    @Test
    fun testOnDemandModelRegistryLightweightConfigAndSha256() {
        val ids = ModelRegistry.ALL_MODELS.map { it.id }.toSet()
        assertEquals(17, ModelRegistry.ALL_MODELS.size)
        val bundledIds = ModelRegistry.BUNDLED_MOBILE_MODELS.map { it.id }.toSet()
        assertEquals(
            setOf(
                ModelRegistry.ID_BIREFNET_LITE,
                ModelRegistry.ID_MOBILESAM,
                ModelRegistry.ID_MOBILESAM_DECODER,
                ModelRegistry.ID_DEPTH_ANYTHING_V2,
                ModelRegistry.ID_LAMA,
                ModelRegistry.ID_TEED_EDGE,
                ModelRegistry.ID_LDC_EDGE
            ),
            bundledIds
        )
        assertTrue(ModelRegistry.EXPAND_DOWNLOAD_IDS.none { ModelRegistry.byId(it)?.bundledInApk == true })
        assertTrue(ModelRegistry.ID_BIREFNET_LITE in ids)
        assertTrue(ModelRegistry.ID_MOBILESAM in ids)
        assertTrue(ModelRegistry.ID_MOBILESAM_DECODER in ids)
        assertTrue(ModelRegistry.ID_SEGFORMER_SKY in ids)
        assertTrue(ModelRegistry.ID_DEPTH_ANYTHING_V2 in ids)
        assertTrue(ModelRegistry.ID_LAMA in ids)
        assertTrue(ModelRegistry.ID_SD_TURBO_INPAINT in ids)
        assertTrue(ModelRegistry.ID_SD_VAE_ENCODER in ids)
        assertTrue(ModelRegistry.ID_SD_VAE_DECODER in ids)
        assertTrue(ModelRegistry.ID_FLUX2_KLEIN in ids)
        assertTrue(ModelRegistry.ID_MOBILECLIP_IMAGE in ids)
        assertTrue(ModelRegistry.ID_MOBILECLIP_TEXT in ids)
        assertTrue(ModelRegistry.ID_PORTRAIT_PARSE in ids)
        assertTrue(ModelRegistry.ID_SUPER_RES in ids)
        assertTrue(ModelRegistry.ID_AI_DENOISE in ids)
        assertTrue(ModelRegistry.ID_TEED_EDGE in ids)
        assertTrue(ModelRegistry.ID_LDC_EDGE in ids)

        // Every registry entry now resolves to the FastAPI model server base URL (overrideable for HTTPS production)
        ModelRegistry.ALL_MODELS.forEach { spec ->
            assertFalse("Expected resolved URL on ${spec.id}", ModelRegistry.isPlaceholderUrl(spec.downloadUrl))
            assertTrue(spec.downloadUrl.startsWith(ModelRegistry.DEFAULT_MODEL_BASE_URL))
        }
        assertTrue(ModelRegistry.isPlaceholderUrl("TODO_MODEL_URL/example.onnx"))
        assertFalse(ModelRegistry.isPlaceholderUrl("https://huggingface.co/example/model.onnx"))
        assertEquals("READY", ModelStatus.READY.name)
        assertEquals("IDLE", ModelStatus.IDLE.name)
        val idleProgress: DownloadProgressState = DownloadProgressState.Idle
        assertEquals(DownloadProgressState.Idle, idleProgress)

        // Verify SDXS scaled-linear alphas_cumprod schedule monotonicity & bounds
        val alphas = AiVisionPipeline.computeScaledLinearAlphasCumprod()
        assertEquals(1000, alphas.size)
        assertTrue("alpha_cumprod[0] must be near 1.0", alphas[0] > 0.99f)
        assertTrue("alpha_cumprod[999] must be near 0.0", alphas[999] < 0.01f)
        assertTrue("alpha_cumprod must be strictly decreasing", alphas[199] > alphas[399] && alphas[399] > alphas[799])

        // Verify deterministic SHA-256 digest helper
        val sha = ModelManager.computeSha256Bytes("CleanLR-OnDemand-Test".toByteArray())
        assertEquals(64, sha.length)
        assertEquals(sha, ModelManager.computeSha256Bytes("CleanLR-OnDemand-Test".toByteArray()))
    }

    @Test
    fun testLetterboxTransformAndSegFormerSkySoftmax() {
        // Landscape 16:9 image (1600x900) packed into square 1024x1024 preserves aspect cleanly
        val lb = AiVisionPipeline.computeLetterbox(1600, 900, 1024, 1024)
        assertEquals(1024, lb.scaledWidth)
        assertEquals(576, lb.scaledHeight)
        assertEquals(0, lb.padLeft)
        assertEquals(224, lb.padTop)

        // Synthetic 1024x1024 mask where ONLY content region has 1.0 and padding bars have 0.0
        val outGrid = FloatArray(1024 * 1024)
        for (y in lb.padTop until (lb.padTop + lb.scaledHeight)) {
            for (x in 0 until 1024) {
                outGrid[y * 1024 + x] = 0.85f
            }
        }
        val unpadded = AiVisionPipeline.unpadAndBilinearUpscale(outGrid, 1024, 1024, lb, 160, 90)
        assertEquals(160 * 90, unpadded.size)
        // Top & bottom pixels inside unpadded 160x90 must recover ~0.85 without dark padding bleed
        assertEquals(0.85f, unpadded[0], 0.02f)
        assertEquals(0.85f, unpadded[89 * 160 + 80], 0.02f)

        // SegFormer ADE20K [1, 150, 2, 2]: pixel 0 sky logit >> others; pixel 1 foliage/ground logit >> sky
        val channels = 150
        val logits = FloatArray(channels * 4) { 0f }
        // Pixel 0 -> class 2 (sky) = 8.0
        logits[2 * 4 + 0] = 8.0f
        // Pixel 1 -> class 4 (tree) = 8.0, class 2 (sky) = -4.0
        logits[4 * 4 + 1] = 8.0f
        logits[2 * 4 + 1] = -4.0f
        val extracted = AiVisionPipeline.extractSegFormerSkyProbability(
            logits,
            longArrayOf(1, channels.toLong(), 2, 2),
            skyClassIndex = 2
        )
        assertNotNull(extracted)
        val (probs, w, h) = extracted!!
        assertEquals(2, w)
        assertEquals(2, h)
        assertTrue("Sky pixel probability must be > 0.9", probs[0] > 0.9f)
        assertTrue("Tree pixel sky probability must be < 0.01", probs[1] < 0.01f)
    }

    @Test
    fun testMultiBandExpandModesFeatherMaskAndTiling() {
        assertEquals(GenerativeExpandEngine.ExpandAiMode.FAST_LAMA, GenerativeExpandEngine.ExpandAiMode.fromId("FAST_LAMA"))
        assertEquals(GenerativeExpandEngine.ExpandAiMode.GENERATIVE_SD_TURBO, GenerativeExpandEngine.ExpandAiMode.fromId("GENERATIVE_SD_TURBO"))
        assertEquals(GenerativeExpandEngine.ExpandAiMode.FAST_LAMA, GenerativeExpandEngine.ExpandAiMode.fromId(null))

        // 200x200 original photo padded by 40px on all sides -> 280x280
        val mask = AiVisionPipeline.computeCosineFeatherMask(
            fullW = 280,
            fullH = 280,
            origLeft = 40,
            origTop = 40,
            origRight = 240,
            origBottom = 240,
            featherPx = 24
        )
        assertEquals(0.0f, mask[140 * 280 + 140], 0.0001f)
        assertEquals(1.0f, mask[10 * 280 + 10], 0.0001f)
        assertEquals(0.5f, mask[140 * 280 + 52], 0.05f)

        // Multi-band composite keeps interior pixels 100% untouched
        val origW = 120
        val origH = 120
        val origPx = IntArray(origW * origH) { (0xFF shl 24) or (200 shl 16) or (120 shl 8) or 80 }
        val fullW = 220
        val fullH = 220
        val synthPx = IntArray(fullW * fullH) { (0xFF shl 24) or (30 shl 16) or (60 shl 8) or 210 }
        val blended = AiVisionPipeline.applyMultiBandFeatheredComposite(
            origPixels = origPx,
            synthPixels = synthPx,
            fullW = fullW,
            fullH = fullH,
            origLeft = 50,
            origTop = 50,
            origW = origW,
            origH = origH
        )
        assertEquals("Interior pixel must remain 100% bit-exact", origPx[60 * origW + 60], blended[110 * fullW + 110])
        assertEquals("Outer expanded pixel must equal synthesized pixel", synthPx[5 * fullW + 5], blended[5 * fullW + 5])

        val tiles = AiVisionPipeline.computeExpandTiles(
            fullW = 1200,
            fullH = 900,
            origLeft = 100,
            origTop = 100,
            origRight = 1100,
            origBottom = 800,
            tileSize = 512,
            overlap = 64
        )
        assertTrue("Border-touching 512x512 tiles must be generated", tiles.isNotEmpty())
        assertTrue("All tiles must be <= 512x512", tiles.all { it.width <= 512 && it.height <= 512 })
    }

    @Test
    fun testOnnxSessionManagerNeverLoadsTwoModelsConcurrently() = runTest {
        assertEquals(
            listOf(
                HardwareDelegate.QNN_NPU,
                HardwareDelegate.NNAPI,
                HardwareDelegate.GPU,
                HardwareDelegate.XNNPACK_CPU
            ),
            OnnxSessionManager.delegatePriorityOrder
        )

        val job1 = async {
            SequentialOnnxRunner.runSequential(ModelRegistry.ID_BIREFNET_LITE, null) {
                Thread.sleep(30)
                "birefnet_done"
            }
        }
        val job2 = async {
            OnnxSessionManager.runSequential(ModelRegistry.ID_DEPTH_ANYTHING_V2, null) {
                Thread.sleep(30)
                "depth_done"
            }
        }
        assertEquals("birefnet_done", job1.await())
        assertEquals("depth_done", job2.await())

        assertEquals("Peak concurrent loaded models must never exceed 1", 1, OnnxSessionManager.peakConcurrentModels)
        assertNull("Session must be closed and cleared after inference", OnnxSessionManager.activeLoadedModelId)
    }

    @Test
    fun testPhysicalCircleOfConfusionGroundPlaneContinuity() {
        val focalS = 0.42f
        val apertureK = 0.032f
        val maxR = 0.036f

        val cocAtFeet = AiVisionPipeline.computePhysicalCoC(0.42f, focalS, apertureK, maxR)
        assertEquals(0.0f, cocAtFeet, 0.0001f)

        val cocMid = AiVisionPipeline.computePhysicalCoC(0.55f, focalS, apertureK, maxR)
        val cocFar = AiVisionPipeline.computePhysicalCoC(0.95f, focalS, apertureK, maxR)

        assertTrue("Blur must increase smoothly with depth behind focal plane", cocMid > 0f && cocFar > cocMid)
        assertTrue("CoC must respect R_max optical clamp", cocFar <= maxR + 0.0001f)
    }

    @Test
    fun testForegroundColorDecontaminationRemovesBackgroundSpill() {
        val decontaminated = AiVisionPipeline.decontaminatePixel(
            observed = 130f,
            cleanBg = 20f,
            alpha = 0.5f
        )
        assertEquals("Decontamination must recover true foreground color (~240)", 240f, decontaminated, 1.5f)
    }

    @Test
    fun testSubjectNoiseSigmaDistinguishesCleanVsGrainySensor() {
        val w = 32
        val h = 32
        val alpha = FloatArray(w * h) { 1.0f }
        val cleanLuma = FloatArray(w * h) { 0.5f }
        val noisyLuma = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            0.5f + if (((x + y) and 1) == 0) 0.025f else -0.025f
        }

        val sigmaClean = AiVisionPipeline.measureNoiseSigmaFromLuma(cleanLuma, alpha, w, h)
        val sigmaNoisy = AiVisionPipeline.measureNoiseSigmaFromLuma(noisyLuma, alpha, w, h)

        assertTrue("Noisy subject ($sigmaNoisy) must measure higher sensor grain sigma than clean ($sigmaClean)", sigmaNoisy > sigmaClean * 2f)
    }

    @Test
    fun testAllSevenApertureBladesAndLanBridgeConfig() {
        assertEquals(0, StageOpticalLensBlur.bokehShapeToInt("Circle"))
        assertEquals(1, StageOpticalLensBlur.bokehShapeToInt("Bubble"))
        assertEquals(2, StageOpticalLensBlur.bokehShapeToInt("5-blade"))
        assertEquals(3, StageOpticalLensBlur.bokehShapeToInt("7-blade"))
        assertEquals(4, StageOpticalLensBlur.bokehShapeToInt("9-blade"))
        assertEquals(5, StageOpticalLensBlur.bokehShapeToInt("Oval"))
        assertEquals(6, StageOpticalLensBlur.bokehShapeToInt("Cat eye"))
        assertEquals(7, StageOpticalLensBlur.bokehShapeToInt("Ring"))

        val lanCfg = GenerativeAiConfig(
            backend = GenerativeAiBackend.LOCAL_LAN_BRIDGE,
            apiKey = "",
            endpointUrl = "http://192.168.1.42:8000/v1/flux-fill"
        )
        assertTrue("Zero-cost LAN Bridge must be ready without any cloud API key", lanCfg.isReady)
    }

    @Test
    fun testHealCloneRemoveModesFeatherMaskAndCloneStamp() {
        assertEquals(
            listOf("Remove", "Heal", "Clone"),
            com.cleanlr.engine.RemoveToolMode.entries.map { it.label }
        )

        val w = 100
        val h = 100
        val stroke = listOf(com.cleanlr.model.BrushStrokePoint(0.25f, 0.50f, radius = 40f))
        val bounds = com.cleanlr.engine.HealCloneEngine.computeStrokesPixelBounds(stroke, w, h, padPx = 4)
        val roiW = bounds[2] - bounds[0]
        val roiH = bounds[3] - bounds[1]
        val mask = com.cleanlr.engine.HealCloneEngine.computeFeatheredStrokeMask(
            strokes = stroke, imageW = w, imageH = h,
            roiLeft = bounds[0], roiTop = bounds[1], roiW = roiW, roiH = roiH,
            featherNorm = 0.5f
        )
        val centerIdx = (50 - bounds[1]) * roiW + (25 - bounds[0])
        assertEquals(1.0f, mask[centerIdx], 0.01f)

        val origPixels = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < 50) (0xFF shl 24) or (255 shl 16) else (0xFF shl 24) or (255 shl 8)
        }
        val cloned = com.cleanlr.engine.HealCloneEngine.applyClonePixelBuffer(
            origPixels = origPixels, imageW = w, imageH = h,
            roiLeft = bounds[0], roiTop = bounds[1], roiW = roiW, roiH = roiH,
            featherMask = mask, dx = 50, dy = 0, opacityNorm = 1.0f
        )
        val stampedPixel = cloned[50 * w + 25]
        assertEquals("Clone must transfer green channel cleanly", 255, (stampedPixel shr 8) and 0xFF)
        assertEquals("Clone must overwrite red channel at 100% opacity", 0, (stampedPixel shr 16) and 0xFF)
    }

    @Test
    fun testOnnxSessionBudgetAllowsBiRefNetOnConstrainedDevicesAndBlocksSdTurbo() {
        val biRefAllowedEmu = OnnxSessionManager.canScheduleOnBudget(
            modelId = ModelRegistry.ID_BIREFNET_LITE,
            sizeBytes = 110L * 1024L * 1024L,
            availMb = 500L,
            totalMb = 3_000L,
            isLowMem = false,
            isEmulator = true
        )
        assertTrue("BiRefNet must run on emulator with >= 420MB free RAM", biRefAllowedEmu.first)

        val biRefBlockedTight = OnnxSessionManager.canScheduleOnBudget(
            modelId = ModelRegistry.ID_BIREFNET_LITE,
            sizeBytes = 110L * 1024L * 1024L,
            availMb = 300L,
            totalMb = 3_000L,
            isLowMem = false,
            isEmulator = false
        )
        assertFalse("BiRefNet must stay blocked below 420MB free RAM", biRefBlockedTight.first)

        val sdBlocked4Gb = OnnxSessionManager.canScheduleOnBudget(
            modelId = ModelRegistry.ID_SD_TURBO_INPAINT,
            sizeBytes = 1_500L * 1024L * 1024L,
            availMb = 1_400L,
            totalMb = 3_800L,
            isLowMem = false,
            isEmulator = false
        )
        assertFalse("SD-Turbo (>=1100MB budget) must remain blocked on <=4.2GB constrained devices", sdBlocked4Gb.first)
    }

    @Test
    fun testModelRegistryResolveUrlFromBasePreservesPlaceholders() {
        assertTrue(ModelRegistry.ALL_MODELS.all { !ModelRegistry.isPlaceholderUrl(it.downloadUrl) })
        assertTrue(ModelRegistry.ALL_MODELS.all { it.downloadUrl.startsWith(ModelRegistry.DEFAULT_MODEL_BASE_URL) })
        assertEquals(
            "https://models.example.com/releases/birefnet_lite_fp16.onnx",
            ModelRegistry.resolveUrlFromBase("https://models.example.com/releases/", "birefnet_lite_fp16.onnx")
        )
        assertEquals("", ModelRegistry.resolveUrlFromBase("TODO_MODEL_URL/host", "birefnet_lite_fp16.onnx"))
        assertEquals("", ModelRegistry.resolveUrlFromBase("   ", "birefnet_lite_fp16.onnx"))
    }

    @Test
    fun testNeuralEdgeEngineBgrMeanPackingAndRefinement() {
        val teed = ModelRegistry.byId(ModelRegistry.ID_TEED_EDGE)
        val ldc = ModelRegistry.byId(ModelRegistry.ID_LDC_EDGE)
        assertNotNull(teed)
        assertNotNull(ldc)
        assertEquals("teed_biped_fp32.onnx", teed?.fileName)
        assertEquals("ldc_biped_fp32.onnx", ldc?.fileName)
        assertEquals(64, teed?.expectedSha256?.length)
        assertEquals(64, ldc?.expectedSha256?.length)

        // Pure red (255,0,0), pure green (0,255,0), pure blue (0,0,255), mid gray (128,128,128)
        val pixels = intArrayOf(
            (0xFF shl 24) or (255 shl 16),
            (0xFF shl 24) or (255 shl 8),
            (0xFF shl 24) or 255,
            (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128
        )
        val tensor = com.cleanlr.ai.NeuralEdgeEngine.packBgrMeanSubtractedNchw(pixels, 2, 2)
        assertEquals(12, tensor.size)
        // Channel 0 = B, Channel 1 = G, Channel 2 = R
        assertEquals(0f - 103.939f, tensor[0], 1e-3f)
        assertEquals(255f - 103.939f, tensor[2], 1e-3f)
        assertEquals(255f - 116.779f, tensor[4 + 1], 1e-3f)
        assertEquals(255f - 123.68f, tensor[8 + 0], 1e-3f)

        // Inference sizing preserves aspect ratio and rounds to multiples of 8
        val (iw, ih) = com.cleanlr.ai.NeuralEdgeEngine.computeInferenceSize(1600, 900, 352)
        assertEquals(0, iw % 8)
        assertEquals(0, ih % 8)
        assertEquals(352, iw)

        // Edge-stop pushes uncertain transition pixels away from 0.5 only where edge prob is high
        val mask = floatArrayOf(0.65f, 0.35f, 0.65f)
        val edge = floatArrayOf(0.95f, 0.95f, 0.0f)
        val refined = com.cleanlr.ai.NeuralEdgeEngine.applyEdgeStopToMask(mask, edge, strength = 0.8f)
        assertTrue("Foreground boundary pixel must sharpen toward 1.0", refined[0] > mask[0])
        assertTrue("Background boundary pixel must sharpen toward 0.0", refined[1] < mask[1])
        assertEquals("Zero-edge pixel must remain unchanged", mask[2], refined[2], 1e-5f)

        // Wire fusion preserves upper-region corroborated edges and ignores bottom 22%
        val w = 10
        val h = 10
        val heur = FloatArray(w * h) { 0f }
        val edgeMap = FloatArray(w * h) { 0f }
        heur[2 * w + 5] = 0.5f
        edgeMap[2 * w + 5] = 0.8f
        heur[9 * w + 5] = 0.9f
        edgeMap[9 * w + 5] = 0.9f
        val fused = com.cleanlr.ai.NeuralEdgeEngine.combineWireAndEdgeMask(heur, edgeMap, w, h)
        assertTrue("Upper sky wire must be boosted", fused[2 * w + 5] >= 0.7f)
        assertEquals("Lower ground edge (bottom 22%) must be suppressed", 0f, fused[9 * w + 5], 1e-5f)
    }
}
