package com.cleanlr.stability

import android.content.ComponentCallbacks2
import com.cleanlr.ai.ModelSource
import com.cleanlr.ai.OnnxSessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class StabilityHardeningTest {

    @Test
    fun onnxMemoryPressureCallbackIsIdempotentAndIncrementsCounter() {
        val before = OnnxSessionManager.trimMemoryReleaseCount
        OnnxSessionManager.onMemoryPressure(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        OnnxSessionManager.onMemoryPressure(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(before + 2, OnnxSessionManager.trimMemoryReleaseCount)
        assertEquals(null, OnnxSessionManager.activeLoadedModelId)
    }

    @Test
    fun onnxRunSequentialEnforcesSingleConcurrentSession() = runBlocking {
        val activeNow = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)

        val jobs = (1..4).map { idx ->
            async {
                OnnxSessionManager.runSequential(
                    modelId = "test_model_$idx",
                    source = ModelSource.Missing
                ) {
                    val concurrent = activeNow.incrementAndGet()
                    maxObserved.accumulateAndGet(concurrent, ::maxOf)
                    Thread.sleep(15L)
                    activeNow.decrementAndGet()
                    idx
                }
            }
        }
        val results = jobs.awaitAll()
        assertEquals(listOf(1, 2, 3, 4), results)
        assertEquals(1, maxObserved.get())
        assertTrue(OnnxSessionManager.peakConcurrentModels <= 1)
    }

    @Test
    fun monotonicPhotoGenerationTokenRejectsStaleEmission() {
        val photoGeneration = AtomicLong(0L)
        val firstGen = photoGeneration.incrementAndGet()
        val secondGen = photoGeneration.incrementAndGet()

        val staleAccepted = (photoGeneration.get() == firstGen)
        val latestAccepted = (photoGeneration.get() == secondGen)

        assertEquals(false, staleAccepted)
        assertEquals(true, latestAccepted)
    }

    @Test
    fun v14OnnxMemoryBudgetsAllowBundledFp16ModelsOn6GbPhone() {
        val models = listOf(
            "birefnet_lite_fp16",
            "depth_anything_v2_small_fp16",
            "mobilesam_int8",
            "lama_fp16"
        )
        for (modelId in models) {
            val (allowed, msg) = OnnxSessionManager.canScheduleOnBudget(
                modelId = modelId,
                sizeBytes = 100L * 1024L * 1024L,
                availMb = 620L,
                totalMb = 6144L,
                isLowMem = false,
                isEmulator = false
            )
            assertTrue("Expected $modelId allowed on 6GB phone ($msg)", allowed)
        }
    }

    @Test
    fun v15SegFormerSkyModelIsBundledInRegistryAndFixedSet() {
        val skySpec = com.cleanlr.ai.ModelRegistry.byId(com.cleanlr.ai.ModelRegistry.ID_SEGFORMER_SKY)
        assertTrue("SegFormer Sky spec missing", skySpec != null)
        assertTrue("SegFormer Sky must be bundledInApk=true", skySpec!!.bundledInApk)
        assertTrue(
            "SegFormer Sky must be in FIXED_BUNDLED_IDS",
            com.cleanlr.ai.ModelRegistry.ID_SEGFORMER_SKY in com.cleanlr.ai.ModelRegistry.FIXED_BUNDLED_IDS
        )
        assertEquals("9a98d6daf3d926869ab8cc4c2ed7374a2bc23b889bb7ca3b0915d15e3c4756bb", skySpec.expectedSha256)
    }

    @Test
    fun v15NativeRawDemosaicProducesValidHalfFloatRgbaBuffer() {
        val w = 8
        val h = 8
        val bayer = ShortArray(w * h) { 8192.toShort() }
        val outHalf = com.cleanlr.raw.NativeRawDemosaic.demosaicBayer16ToHalfBuffer(
            bayer16 = bayer,
            width = w,
            height = h,
            cfaPattern = com.cleanlr.raw.NativeRawDemosaic.CFA_RGGB,
            blackLevel = 0f,
            whiteLevel = 16383f
        )
        assertEquals(w * h * 4, outHalf.size)
        // Center pixel R/G/B/A half-floats should be non-zero
        val centerIdx = ((h / 2) * w + (w / 2)) * 4
        assertTrue(outHalf[centerIdx].toInt() != 0)
        assertTrue(outHalf[centerIdx + 1].toInt() != 0)
        assertTrue(outHalf[centerIdx + 2].toInt() != 0)
        assertEquals(com.cleanlr.raw.NativeRawDemosaic.floatToHalfBits(1f), outHalf[centerIdx + 3])
    }

    @Test
    fun v15AiOpticalMathLetterboxCoCAndDepthNormalization() {
        val lb = com.cleanlr.ai.AiOpticalMath.computeLetterbox(4000, 3000, 512, 512)
        assertEquals(512, lb.scaledWidth)
        assertEquals(384, lb.scaledHeight)
        assertEquals(0, lb.padLeft)
        assertEquals(64, lb.padTop)

        val coc = com.cleanlr.ai.AiOpticalMath.computePhysicalCoC(
            depthZ = 0.8f,
            focalPlaneS = 0.3f,
            apertureK = 16f,
            maxRadius = 15f
        )
        assertEquals(10f, coc, 0.001f)

        // Outlier-resilient p02-p98 depth normalization
        val raw = FloatArray(100) { i -> i.toFloat() }
        raw[0] = -9999f
        raw[99] = 9999f
        val norm = com.cleanlr.ai.AiOpticalMath.normalizeDepthArray(raw, raw.size)
        assertEquals(0f, norm[0], 0.001f)
        assertEquals(1f, norm[99], 0.001f)
        assertTrue("Midpoint should remain near 0.5 despite outliers, was ${norm[50]}", norm[50] in 0.45f..0.55f)
    }
}
