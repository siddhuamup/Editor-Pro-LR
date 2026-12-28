package com.cleanlr.mask

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Beat-Lightroom Feature: Fast Offline Edge-Aware Guided Filter Mask Refinement ("Auto Mask").
 *
 * Refines a rough hand-painted or segmentation alpha mask against the luminance edges of the
 * source photo using a separable O(N) guided filter so masks hug hair, architecture, and subject
 * boundaries cleanly without requiring an external neural model.
 */
object EdgeAwareBrushRefiner {

    /**
     * Refines [maskBitmap] (alpha or grayscale intensity) guided by [guidePhoto].
     * Returns a new [Bitmap.Config.ARGB_8888] mask bitmap of the same size as [maskBitmap].
     */
    fun refineMask(
        guidePhoto: Bitmap,
        maskBitmap: Bitmap,
        radius: Int = 6,
        epsilon: Float = 0.008f
    ): Bitmap {
        val w = maskBitmap.width
        val h = maskBitmap.height

        val scaledGuide = if (guidePhoto.width == w && guidePhoto.height == h) {
            guidePhoto
        } else {
            Bitmap.createScaledBitmap(guidePhoto, w, h, true)
        }

        val count = w * h
        val guidePx = IntArray(count)
        val maskPx = IntArray(count)
        scaledGuide.getPixels(guidePx, 0, w, 0, 0, w, h)
        maskBitmap.getPixels(maskPx, 0, w, 0, 0, w, h)
        if (scaledGuide !== guidePhoto) scaledGuide.recycle()

        val outPx = refinePixels(guidePx, maskPx, w, h, radius, epsilon)

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPx, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Pure pixel-array guided filter refinement shared between [refineMask] and JVM unit tests.
     */
    internal fun refinePixels(
        guidePx: IntArray,
        maskPx: IntArray,
        w: Int,
        h: Int,
        radius: Int = 6,
        epsilon: Float = 0.008f
    ): IntArray {
        val r = radius.coerceIn(2, 24)
        val eps = epsilon.coerceIn(1e-4f, 0.25f)
        val count = w * h

        val I = FloatArray(count)
        val p = FloatArray(count)
        val II = FloatArray(count)
        val Ip = FloatArray(count)

        for (i in 0 until count) {
            val gp = guidePx[i]
            val gr = (gp ushr 16) and 0xFF
            val gg = (gp ushr 8) and 0xFF
            val gb = gp and 0xFF
            val lum = (0.2126f * gr + 0.7152f * gg + 0.0722f * gb) / 255f
            val mp = maskPx[i]
            val ma = (mp ushr 24) and 0xFF
            val mr = (mp ushr 16) and 0xFF
            val alpha = (max(ma, mr)) / 255f
            I[i] = lum
            p[i] = alpha
            II[i] = lum * lum
            Ip[i] = lum * alpha
        }

        val meanI = boxFilter(I, w, h, r)
        val meanP = boxFilter(p, w, h, r)
        val meanII = boxFilter(II, w, h, r)
        val meanIp = boxFilter(Ip, w, h, r)

        val a = FloatArray(count)
        val b = FloatArray(count)
        for (i in 0 until count) {
            val varI = (meanII[i] - meanI[i] * meanI[i]).coerceAtLeast(0f)
            val covIp = meanIp[i] - meanI[i] * meanP[i]
            val ai = covIp / (varI + eps)
            a[i] = ai
            b[i] = meanP[i] - ai * meanI[i]
        }

        val meanA = boxFilter(a, w, h, r)
        val meanB = boxFilter(b, w, h, r)

        val outPx = IntArray(count)
        for (i in 0 until count) {
            val q = (meanA[i] * I[i] + meanB[i]).coerceIn(0f, 1f)
            val v = (q * 255f + 0.5f).toInt().coerceIn(0, 255)
            outPx[i] = (v shl 24) or (v shl 16) or (v shl 8) or v
        }
        return outPx
    }

    /**
     * Separable O(N) sliding-window box filter (horizontal then vertical pass).
     */
    private fun boxFilter(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val temp = FloatArray(w * h)
        val dst = FloatArray(w * h)

        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            var count = 0
            for (x in 0..min(r, w - 1)) {
                sum += src[row + x]
                count++
            }
            for (x in 0 until w) {
                temp[row + x] = sum / count
                val addX = x + r + 1
                if (addX < w) {
                    sum += src[row + addX]
                    count++
                }
                val remX = x - r
                if (remX >= 0) {
                    sum -= src[row + remX]
                    count--
                }
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var sum = 0f
            var count = 0
            for (y in 0..min(r, h - 1)) {
                sum += temp[y * w + x]
                count++
            }
            for (y in 0 until h) {
                dst[y * w + x] = sum / count
                val addY = y + r + 1
                if (addY < h) {
                    sum += temp[addY * w + x]
                    count++
                }
                val remY = y - r
                if (remY >= 0) {
                    sum -= temp[remY * w + x]
                    count--
                }
            }
        }
        return dst
    }
}
