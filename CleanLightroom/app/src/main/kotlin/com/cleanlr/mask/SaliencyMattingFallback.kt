package com.cleanlr.mask

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure-Kotlin border-contrast saliency + edge-aware guided filter matting fallback.
 * Replaces naive center-circle heuristics so Select Subject, Background, and Lens Blur
 * respect actual object contours and remain low-response on uniform backgrounds even before
 * optional ONNX model weights are cached locally.
 */
object SaliencyMattingFallback {

    private data class RgbMean(val r: Float, val g: Float, val b: Float)

    private fun sampleRegionMean(
        pixels: IntArray,
        w: Int,
        xRange: IntRange,
        yRange: IntRange
    ): RgbMean {
        var sr = 0f
        var sg = 0f
        var sb = 0f
        var n = 0
        for (y in yRange) {
            val row = y * w
            for (x in xRange) {
                val p = pixels[row + x]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
                n++
            }
        }
        val d = n.coerceAtLeast(1).toFloat()
        return RgbMean(sr / d, sg / d, sb / d)
    }

    /**
     * Computes a continuous `[0f..1f]` foreground subject alpha matte from ARGB `pixels` of size `w * h`.
     */
    fun computeSubjectSaliencyMatte(pixels: IntArray, w: Int, h: Int): FloatArray {
        val total = w * h
        if (w <= 2 || h <= 2 || pixels.size < total) return FloatArray(total.coerceAtLeast(0))

        val rim = min(max(1, min(w, h) / 24), 4)
        val topMean = sampleRegionMean(pixels, w, 0 until w, 0 until rim)
        val bottomMean = sampleRegionMean(pixels, w, 0 until w, (h - rim).coerceAtLeast(0) until h)
        val leftMean = sampleRegionMean(pixels, w, 0 until rim, 0 until h)
        val rightMean = sampleRegionMean(pixels, w, (w - rim).coerceAtLeast(0) until w, 0 until h)
        val globalMean = RgbMean(
            (topMean.r + bottomMean.r + leftMean.r + rightMean.r) * 0.25f,
            (topMean.g + bottomMean.g + leftMean.g + rightMean.g) * 0.25f,
            (topMean.b + bottomMean.b + leftMean.b + rightMean.b) * 0.25f
        )

        val luma = FloatArray(total)
        val rawContrast = FloatArray(total)
        var maxContrast = 0f

        for (i in 0 until total) {
            val p = pixels[i]
            val r = ((p ushr 16) and 0xFF).toFloat()
            val g = ((p ushr 8) and 0xFF).toFloat()
            val b = (p and 0xFF).toFloat()
            luma[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f

            val dTop = dist(r, g, b, topMean)
            val dBot = dist(r, g, b, bottomMean)
            val dLeft = dist(r, g, b, leftMean)
            val dRight = dist(r, g, b, rightMean)
            val minRimDist = min(min(dTop, dBot), min(dLeft, dRight))
            val globDist = dist(r, g, b, globalMean)
            val contrast = 0.72f * minRimDist + 0.28f * globDist
            rawContrast[i] = contrast
            if (contrast > maxContrast) maxContrast = contrast
        }

        // On flat/uniform frames (no distinct foreground object), avoid inventing fake center halos.
        if (maxContrast < 14f) {
            return FloatArray(total)
        }

        val normScale = max(maxContrast * 0.75f, 38f)
        val coarse = FloatArray(total)
        for (y in 0 until h) {
            val ny = (y.toFloat() / (h - 1)) - 0.50f
            val ym1 = max(0, y - 1)
            val yp1 = min(h - 1, y + 1)
            for (x in 0 until w) {
                val nx = (x.toFloat() / (w - 1)) - 0.50f
                val idx = y * w + x
                val xm1 = max(0, x - 1)
                val xp1 = min(w - 1, x + 1)

                val gx = abs(luma[y * w + xp1] - luma[y * w + xm1])
                val gy = abs(luma[yp1 * w + x] - luma[ym1 * w + x])
                val edgeEnergy = (hypot(gx, gy) * 2.2f).coerceIn(0f, 1f)

                val colorSal = (rawContrast[idx] / normScale).coerceIn(0f, 1f)
                val edgeMarginX = min(x, w - 1 - x).toFloat() / max(2f, w * 0.06f)
                val edgeMarginY = min(y, h - 1 - y).toFloat() / max(2f, h * 0.06f)
                val borderAtten = min(edgeMarginX, edgeMarginY).coerceIn(0.15f, 1f)
                val centerBias = (1f - hypot(nx * 1.15f, ny * 1.05f) * 0.45f).coerceIn(0.35f, 1f)

                val score = (colorSal * 0.78f + edgeEnergy * 0.14f + colorSal * centerBias * 0.22f) * borderAtten
                // Soft gate suppressing border-matching pixels
                val t = ((score - 0.18f) / 0.46f).coerceIn(0f, 1f)
                coarse[idx] = t * t * (3f - 2f * t)
            }
        }

        val radius = max(2, min(6, min(w, h) / 28))
        return LiteRTSegmentationHelper.fastGuidedFilter(
            guideLuma = luma,
            srcMask = coarse,
            width = w,
            height = h,
            radius = radius,
            eps = 0.01f
        )
    }

    /**
     * Multi-cue monocular depth estimator combining:
     *  1. Per-column foreground contact stratification (`colAnchorY` across horizontal slices)
     *  2. Multi-scale Laplacian / edge sharpness defocus cue (sharp textured regions read closer)
     *  3. Chromatic atmospheric haze & cool-bright upper-plane cue (hazy background recedes farther)
     *  4. Edge-aware Fast Guided Filter alignment onto real object boundaries (`[0.05f..1.0f]`, near -> far)
     */
    fun computeEdgeAwareDepthMap(pixels: IntArray, alpha: FloatArray, w: Int, h: Int): FloatArray {
        val total = w * h
        if (w <= 2 || h <= 2 || pixels.size < total || alpha.size < total) {
            return FloatArray(total.coerceAtLeast(0)) { 0.5f }
        }

        val luma = FloatArray(total)
        val edgeSharpness = FloatArray(total)
        val hazeScore = FloatArray(total)

        for (i in 0 until total) {
            val p = pixels[i]
            val r = ((p ushr 16) and 0xFF) / 255f
            val g = ((p ushr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = lum
            // Atmospheric haze: bright, cool-tinted, lower saturation
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = if (maxC > 1e-4f) (maxC - minC) / maxC else 0f
            val coolBias = (b - r * 0.85f).coerceIn(0f, 1f)
            hazeScore[i] = ((lum * 0.55f + coolBias * 0.45f) * (1f - sat * 0.55f)).coerceIn(0f, 1f)
        }

        // Compute multi-scale local Laplacian edge energy & propagate column-wise foreground contact rows
        for (y in 0 until h) {
            val ym1 = max(0, y - 1)
            val yp1 = min(h - 1, y + 1)
            for (x in 0 until w) {
                val xm1 = max(0, x - 1)
                val xp1 = min(w - 1, x + 1)
                val idx = y * w + x
                val lap = abs(
                    4f * luma[idx] -
                        luma[y * w + xm1] -
                        luma[y * w + xp1] -
                        luma[ym1 * w + x] -
                        luma[yp1 * w + x]
                )
                val diag = abs(luma[ym1 * w + xm1] - luma[yp1 * w + xp1]) +
                    abs(luma[ym1 * w + xp1] - luma[yp1 * w + xm1])
                edgeSharpness[idx] = ((lap * 2.4f + diag * 1.1f)).coerceIn(0f, 1f)
            }
        }

        // Aggregate sharpness density over a 5x5 neighborhood via two-pass separable mean
        val regionSharpness = LiteRTSegmentationHelper.fastGuidedFilter(
            guideLuma = luma,
            srcMask = edgeSharpness,
            width = w,
            height = h,
            radius = max(2, min(5, min(w, h) / 16)),
            eps = 0.02f
        )

        // Per-column bottom-most foreground anchor row (curved ground plane instead of flat line)
        val colAnchorY = FloatArray(w) { h * 0.78f }
        for (x in 0 until w) {
            for (y in h - 1 downTo h / 4) {
                if (alpha[y * w + x] > 0.45f) {
                    colAnchorY[x] = y.toFloat()
                    break
                }
            }
        }
        val smoothedAnchorY = FloatArray(w) { x ->
            val lo = max(0, x - 4)
            val hi = min(w - 1, x + 4)
            var sum = 0f
            for (k in lo..hi) sum += colAnchorY[k]
            sum / (hi - lo + 1)
        }

        val rawDepth = FloatArray(total)
        for (y in 0 until h) {
            val yNorm = y.toFloat() / (h - 1).coerceAtLeast(1)
            for (x in 0 until w) {
                val idx = y * w + x
                val a = alpha[idx].coerceIn(0f, 1f)
                val anchorY = smoothedAnchorY[x].coerceIn(1f, (h - 1).toFloat())

                val groundZ = if (y >= anchorY) {
                    val t = ((y - anchorY) / max(1f, h - anchorY)).coerceIn(0f, 1f)
                    0.38f - t * 0.20f
                } else {
                    val t = ((anchorY - y) / anchorY).coerceIn(0f, 1f)
                    0.38f + t.pow(1.08f) * 0.50f
                }

                // Textured sharp details pull closer; soft hazy upper background recedes farther
                val sharpCue = (0.5f - regionSharpness[idx]).coerceIn(-0.45f, 0.35f) * 0.24f
                val upperHazeCue = hazeScore[idx] * (1f - yNorm).coerceIn(0.15f, 1f) * 0.22f
                val bgDepth = (groundZ + sharpCue + upperHazeCue).coerceIn(0.08f, 0.99f)

                // Stratified foreground relief: core subject closer (~0.32..0.40) while preserving edge texture
                val subjDepth = (0.37f - regionSharpness[idx] * 0.08f).coerceIn(0.22f, 0.44f)
                rawDepth[idx] = (bgDepth * (1f - a) + subjDepth * a).coerceIn(0.05f, 1.0f)
            }
        }

        val radius = max(2, min(5, min(w, h) / 24))
        return LiteRTSegmentationHelper.fastGuidedFilter(
            guideLuma = luma,
            srcMask = rawDepth,
            width = w,
            height = h,
            radius = radius,
            eps = 0.012f
        )
    }

    private fun dist(r: Float, g: Float, b: Float, mean: RgbMean): Float {
        val dr = r - mean.r
        val dg = g - mean.g
        val db = b - mean.b
        return sqrt(dr * dr + dg * dg + db * db)
    }
}
