package com.cleanlr.mask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeAwareBrushRefinerTest {

    private fun grayArgb(v: Int): Int {
        val c = v.coerceIn(0, 255)
        return (c shl 24) or (c shl 16) or (c shl 8) or c
    }

    @Test
    fun `refinePixels preserves mask core on guide edge and attenuates bleed across sharp boundary`() {
        val w = 32
        val h = 32
        // High-contrast vertical edge at x = 16: dark subject left (20), bright background right (235)
        val guidePx = IntArray(w * h) { idx ->
            val x = idx % w
            val luma = if (x < 16) 20 else 235
            (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
        }

        // Sloppy brush stroke intentionally overshoots 3px past boundary (x < 19 full mask, else 0)
        val roughMaskPx = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < 19) grayArgb(255) else grayArgb(0)
        }

        val refined = EdgeAwareBrushRefiner.refinePixels(
            guidePx = guidePx,
            maskPx = roughMaskPx,
            w = w,
            h = h,
            radius = 5,
            epsilon = 0.002f
        )

        assertEquals(w * h, refined.size)

        // Core subject pixels well inside the left side must stay strongly selected
        val insideAlpha = (refined[16 * w + 4] ushr 24) and 0xFF
        assertTrue("Subject core alpha should remain high (>= 220), was $insideAlpha", insideAlpha >= 220)

        // Overshoot pixel just across the sharp edge (x = 18) should be attenuated far below raw 255
        val bleedAlpha = (refined[16 * w + 18] ushr 24) and 0xFF
        val subjectEdgeAlpha = (refined[16 * w + 14] ushr 24) and 0xFF
        assertTrue(
            "Edge bleed across guide boundary must drop sharply ($bleedAlpha < 120) and stay well below subject side ($subjectEdgeAlpha)",
            bleedAlpha < 120 && subjectEdgeAlpha > bleedAlpha + 100
        )

        // Output grayscale channels must match alpha cleanly
        val px = refined[16 * w + 14]
        assertEquals((px ushr 24) and 0xFF, (px ushr 16) and 0xFF)
        assertEquals((px ushr 16) and 0xFF, (px ushr 8) and 0xFF)
        assertEquals((px ushr 8) and 0xFF, px and 0xFF)
    }

    @Test
    fun `refinePixels keeps solid mask invariant across uniform guide`() {
        val w = 16
        val h = 16
        val uniformGuide = IntArray(w * h) { (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128 }
        val solidMask = IntArray(w * h) { grayArgb(200) }

        val refined = EdgeAwareBrushRefiner.refinePixels(uniformGuide, solidMask, w, h, radius = 4)
        for (px in refined) {
            val a = (px ushr 24) and 0xFF
            assertTrue("Expected near-200 uniform alpha, was $a", a in 198..202)
        }
    }
}
