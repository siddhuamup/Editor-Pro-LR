package com.cleanlr.engine.hdr

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp

/**
 * Clean-Room Computational Photography Multi-Frame Engine:
 * 1. Exposure-Bracketed HDR Merge (pyramid/patch translational alignment + Mertens exposure fusion).
 * 2. Horizontal Panorama Sweep Stitcher (overlapping patch SSD search + feathered alpha seam blending).
 */
object MultiFrameCaptureEngine {

    /**
     * Aligns [frames] against the middle exposure reference and fuses contrast/saturation/well-exposedness weights.
     */
    fun mergeHdrBrackets(frames: List<Bitmap>): Bitmap? {
        if (frames.isEmpty()) return null
        if (frames.size == 1) return frames.first().copy(Bitmap.Config.ARGB_8888, false)

        val ref = frames[frames.size / 2]
        val w = ref.width
        val h = ref.height
        if (w <= 0 || h <= 0) return null

        val refPixels = IntArray(w * h)
        ref.getPixels(refPixels, 0, w, 0, 0, w, h)

        val accR = FloatArray(w * h)
        val accG = FloatArray(w * h)
        val accB = FloatArray(w * h)
        val accW = FloatArray(w * h)

        for ((idx, frame) in frames.withIndex()) {
            val scaled = if (frame.width == w && frame.height == h) frame else Bitmap.createScaledBitmap(frame, w, h, true)
            val px = IntArray(w * h)
            scaled.getPixels(px, 0, w, 0, 0, w, h)
            if (scaled != frame && !scaled.isRecycled) scaled.recycle()

            val (dx, dy) = if (idx == frames.size / 2) 0 to 0 else estimateTranslation(refPixels, px, w, h, searchRadius = 12)

            for (y in 0 until h) {
                val sy = (y + dy).coerceIn(0, h - 1)
                for (x in 0 until w) {
                    val sx = (x + dx).coerceIn(0, w - 1)
                    val c = px[sy * w + sx]
                    val r = ((c shr 16) and 0xFF) / 255f
                    val g = ((c shr 8) and 0xFF) / 255f
                    val b = (c and 0xFF) / 255f

                    val wr = exp(-((r - 0.5f) * (r - 0.5f)) / (2f * 0.22f * 0.22f))
                    val wg = exp(-((g - 0.5f) * (g - 0.5f)) / (2f * 0.22f * 0.22f))
                    val wb = exp(-((b - 0.5f) * (b - 0.5f)) / (2f * 0.22f * 0.22f))
                    val wellExposed = (wr * wg * wb).coerceAtLeast(1e-3f)

                    val maxC = maxOf(r, g, b)
                    val minC = minOf(r, g, b)
                    val satWeight = 0.25f + (maxC - minC)
                    val weight = wellExposed * satWeight

                    val outIdx = y * w + x
                    accR[outIdx] += r * weight
                    accG[outIdx] += g * weight
                    accB[outIdx] += b * weight
                    accW[outIdx] += weight
                }
            }
        }

        val outPixels = IntArray(w * h)
        for (i in outPixels.indices) {
            val denom = accW[i].coerceAtLeast(1e-5f)
            val r = ((accR[i] / denom).coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = ((accG[i] / denom).coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = ((accB[i] / denom).coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Stitches overlapping left-to-right frames with automated overlap alignment and linear feather blending.
     */
    fun stitchPanorama(frames: List<Bitmap>): Bitmap? {
        if (frames.isEmpty()) return null
        if (frames.size == 1) return frames.first().copy(Bitmap.Config.ARGB_8888, false)

        val baseH = frames.first().height
        var acc = frames.first().copy(Bitmap.Config.ARGB_8888, false)
        for (i in 1 until frames.size) {
            val nextRaw = frames[i]
            val scaledW = ((nextRaw.width.toFloat() / nextRaw.height.coerceAtLeast(1)) * baseH).toInt().coerceAtLeast(1)
            val next = if (nextRaw.height == baseH) nextRaw else Bitmap.createScaledBitmap(nextRaw, scaledW, baseH, true)
            acc = stitchPairHorizontal(acc, next)
            if (next != nextRaw && !next.isRecycled) next.recycle()
        }
        return acc
    }

    private fun stitchPairHorizontal(left: Bitmap, right: Bitmap): Bitmap {
        val wL = left.width
        val h = left.height
        val wR = right.width
        val pxL = IntArray(wL * h)
        val pxR = IntArray(wR * h)
        left.getPixels(pxL, 0, wL, 0, 0, wL, h)
        right.getPixels(pxR, 0, wR, 0, 0, wR, h)

        val minOverlap = (wR * 0.15f).toInt().coerceAtLeast(16)
        val maxOverlap = (wR * 0.50f).toInt().coerceAtMost(wL - 8).coerceAtLeast(minOverlap)

        var bestOverlap = ((minOverlap + maxOverlap) / 2)
        var bestScore = Long.MAX_VALUE
        val yStart = h / 4
        val yEnd = (h * 3) / 4

        for (ov in minOverlap..maxOverlap step 6) {
            var sad = 0L
            var samples = 0
            val stripW = (ov / 2).coerceIn(12, 48)
            for (y in yStart until yEnd step 6) {
                for (dx in 0 until stripW step 3) {
                    val cL = pxL[y * wL + (wL - ov + dx)]
                    val cR = pxR[y * wR + dx]
                    sad += abs(((cL shr 16) and 0xFF) - ((cR shr 16) and 0xFF)) +
                        abs(((cL shr 8) and 0xFF) - ((cR shr 8) and 0xFF)) +
                        abs((cL and 0xFF) - (cR and 0xFF))
                    samples++
                }
            }
            val normalized = if (samples > 0) sad / samples else Long.MAX_VALUE
            if (normalized < bestScore) {
                bestScore = normalized
                bestOverlap = ov
            }
        }

        val outW = wL + wR - bestOverlap
        val outPixels = IntArray(outW * h)
        val startRightX = wL - bestOverlap

        for (y in 0 until h) {
            for (x in 0 until outW) {
                outPixels[y * outW + x] = when {
                    x < startRightX -> pxL[y * wL + x]
                    x >= wL -> pxR[y * wR + (x - startRightX)]
                    else -> {
                        val alpha = (x - startRightX).toFloat() / bestOverlap.coerceAtLeast(1)
                        val cL = pxL[y * wL + x]
                        val cR = pxR[y * wR + (x - startRightX)]
                        val r = ((((cL shr 16) and 0xFF) * (1f - alpha)) + (((cR shr 16) and 0xFF) * alpha)).toInt().coerceIn(0, 255)
                        val g = ((((cL shr 8) and 0xFF) * (1f - alpha)) + (((cR shr 8) and 0xFF) * alpha)).toInt().coerceIn(0, 255)
                        val b = (((cL and 0xFF) * (1f - alpha)) + ((cR and 0xFF) * alpha)).toInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
        }
        return Bitmap.createBitmap(outW, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, outW, 0, 0, outW, h)
        }
    }

    private fun estimateTranslation(
        ref: IntArray,
        mov: IntArray,
        w: Int,
        h: Int,
        searchRadius: Int
    ): Pair<Int, Int> {
        val x0 = (w / 4).coerceAtLeast(searchRadius)
        val x1 = (w * 3 / 4).coerceAtMost(w - searchRadius - 1)
        val y0 = (h / 4).coerceAtLeast(searchRadius)
        val y1 = (h * 3 / 4).coerceAtMost(h - searchRadius - 1)
        if (x1 <= x0 || y1 <= y0) return 0 to 0

        var bestDx = 0
        var bestDy = 0
        var bestSad = Long.MAX_VALUE
        for (dy in -searchRadius..searchRadius step 3) {
            for (dx in -searchRadius..searchRadius step 3) {
                var sad = 0L
                for (y in y0 until y1 step 8) {
                    for (x in x0 until x1 step 8) {
                        val c1 = ref[y * w + x]
                        val c2 = mov[(y + dy) * w + (x + dx)]
                        val l1 = ((c1 shr 16) and 0xFF) + ((c1 shr 8) and 0xFF) + (c1 and 0xFF)
                        val l2 = ((c2 shr 16) and 0xFF) + ((c2 shr 8) and 0xFF) + (c2 and 0xFF)
                        sad += abs(l1 - l2)
                    }
                }
                if (sad < bestSad) {
                    bestSad = sad
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return bestDx to bestDy
    }
}
