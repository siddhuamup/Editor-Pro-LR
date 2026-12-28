package com.cleanlr.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCullAnalyzerTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun `sharp high-contrast midtone frame earns PICK verdict`() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            // Fine midtone checkerboard avoids clipping (>=250 / <=5) while yielding high Laplacian energy
            if ((x + y) % 2 == 0) argb(190, 190, 190) else argb(65, 65, 65)
        }

        val report = SmartCullAnalyzer.analyzePixels(pixels, w, h)
        assertEquals(CullVerdict.PICK, report.verdict)
        assertTrue("Expected high sharpness >= 50, was ${report.sharpnessScore}", report.sharpnessScore >= 50f)
        assertTrue("Expected overall >= 68, was ${report.overallScore}", report.overallScore >= 68)
        assertEquals(0f, report.highlightClipRatio, 1e-4f)
        assertEquals(0f, report.shadowCrushRatio, 1e-4f)
    }

    @Test
    fun `uniform blurry frame earns REJECT_BLURRY verdict`() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) { argb(128, 128, 128) }

        val report = SmartCullAnalyzer.analyzePixels(pixels, w, h)
        assertEquals(CullVerdict.REJECT_BLURRY, report.verdict)
        assertTrue("Expected sharpness < 22, was ${report.sharpnessScore}", report.sharpnessScore < 22f)
    }

    @Test
    fun `sharp overexposed frame with blown highlights earns REJECT_EXPOSURE verdict`() {
        val w = 64
        val h = 64
        // Half crisp midtone texture (high sharpness) + 60% completely blown white (>=250)
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (y < 40) {
                argb(254, 254, 254)
            } else {
                if ((x + y) % 2 == 0) argb(200, 200, 200) else argb(60, 60, 60)
            }
        }

        val report = SmartCullAnalyzer.analyzePixels(pixels, w, h)
        assertEquals(CullVerdict.REJECT_EXPOSURE, report.verdict)
        assertTrue("Expected blown ratio > 0.35, was ${report.highlightClipRatio}", report.highlightClipRatio > 0.35f)
        assertTrue("Sharpness must pass blurry threshold so exposure gate is tested", report.sharpnessScore >= 22f)
    }

    @Test
    fun `sharp underexposed frame with crushed shadows earns REJECT_EXPOSURE verdict`() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (y < 42) {
                argb(2, 2, 2)
            } else {
                if ((x + y) % 2 == 0) argb(195, 195, 195) else argb(55, 55, 55)
            }
        }

        val report = SmartCullAnalyzer.analyzePixels(pixels, w, h)
        assertEquals(CullVerdict.REJECT_EXPOSURE, report.verdict)
        assertTrue("Expected crushed ratio > 0.45, was ${report.shadowCrushRatio}", report.shadowCrushRatio > 0.45f)
    }
}
