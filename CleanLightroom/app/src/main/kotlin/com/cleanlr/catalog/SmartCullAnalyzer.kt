package com.cleanlr.catalog

import android.graphics.Bitmap
import kotlin.math.sqrt

/**
 * Beat-Lightroom Feature: Offline Smart Auto-Cull Analyzer.
 *
 * Scores photos in milliseconds on-device using Laplacian variance sharpness +
 * highlight/shadow clipping balance so photographers can auto-flag blurry or
 * blown-out frames across large shoots without cloud uploads.
 */
enum class CullVerdict(val label: String) {
    PICK("Pick"),
    REVIEW("Review"),
    REJECT_BLURRY("Reject (Blurry)"),
    REJECT_EXPOSURE("Reject (Exposure)")
}

data class SmartCullReport(
    val sharpnessScore: Float,        // 0..100 normalized focus sharpness
    val highlightClipRatio: Float,    // 0..1 fraction of blown pixels (>= 250)
    val shadowCrushRatio: Float,      // 0..1 fraction of crushed pixels (<= 5)
    val overallScore: Int,            // 0..100 composite quality grade
    val verdict: CullVerdict
)

object SmartCullAnalyzer {

    /**
     * Evaluates focus sharpness and exposure health on a fast downsampled analysis copy.
     */
    fun analyze(bitmap: Bitmap, analysisMaxEdge: Int = 320): SmartCullReport {
        val longest = maxOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scale = (analysisMaxEdge.toFloat() / longest.toFloat()).coerceAtMost(1f)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(16)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(16)

        val sample = if (w == bitmap.width && h == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        }

        val count = w * h
        val pixels = IntArray(count)
        sample.getPixels(pixels, 0, w, 0, 0, w, h)
        if (sample !== bitmap) sample.recycle()

        return analyzePixels(pixels, w, h)
    }

    /**
     * Pure pixel-array sharpness & clipping scorer shared between Android [Bitmap] analysis
     * and JVM unit tests.
     */
    internal fun analyzePixels(pixels: IntArray, w: Int, h: Int): SmartCullReport {
        val count = (w * h).coerceAtMost(pixels.size).coerceAtLeast(1)
        val luma = FloatArray(count)
        var blownCount = 0
        var crushedCount = 0

        for (i in 0 until count) {
            val px = pixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            luma[i] = l
            if (r >= 250 && g >= 250 && b >= 250) blownCount++
            if (r <= 5 && g <= 5 && b <= 5) crushedCount++
        }

        // 4-neighbor Laplacian variance across inner pixels (focus sharpness metric)
        var sumLap = 0.0
        var sumLapSq = 0.0
        var innerCount = 0
        for (y in 1 until (h - 1)) {
            val row = y * w
            for (x in 1 until (w - 1)) {
                val idx = row + x
                val lap = (
                    -4f * luma[idx] +
                        luma[idx - 1] + luma[idx + 1] +
                        luma[idx - w] + luma[idx + w]
                    ).toDouble()
                sumLap += lap
                sumLapSq += lap * lap
                innerCount++
            }
        }

        val meanLap = if (innerCount > 0) sumLap / innerCount else 0.0
        val variance = if (innerCount > 0) (sumLapSq / innerCount - meanLap * meanLap).coerceAtLeast(0.0) else 0.0
        val stdDev = sqrt(variance).toFloat()

        // Normalize Laplacian stdDev (~2..45 typical on 320px analysis edge) to 0..100
        val sharpnessScore = ((stdDev - 3f) / 28f * 100f).coerceIn(0f, 100f)
        val highlightClipRatio = blownCount.toFloat() / count.toFloat()
        val shadowCrushRatio = crushedCount.toFloat() / count.toFloat()

        val exposurePenalty = ((highlightClipRatio - 0.12f).coerceAtLeast(0f) * 140f) +
            ((shadowCrushRatio - 0.22f).coerceAtLeast(0f) * 110f)
        val exposureScore = (100f - exposurePenalty).coerceIn(0f, 100f)

        val overall = (sharpnessScore * 0.68f + exposureScore * 0.32f).toInt().coerceIn(0, 100)

        val verdict = when {
            sharpnessScore < 22f -> CullVerdict.REJECT_BLURRY
            highlightClipRatio > 0.35f || shadowCrushRatio > 0.45f -> CullVerdict.REJECT_EXPOSURE
            overall >= 68 -> CullVerdict.PICK
            else -> CullVerdict.REVIEW
        }

        return SmartCullReport(
            sharpnessScore = sharpnessScore,
            highlightClipRatio = highlightClipRatio,
            shadowCrushRatio = shadowCrushRatio,
            overallScore = overall,
            verdict = verdict
        )
    }
}
