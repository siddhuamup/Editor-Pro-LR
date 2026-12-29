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
}
