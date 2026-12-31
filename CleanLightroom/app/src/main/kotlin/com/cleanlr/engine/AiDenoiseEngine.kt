package com.cleanlr.engine

import android.content.Context
import android.graphics.Bitmap
import com.cleanlr.ai.ModelManager
import com.cleanlr.ai.ModelRegistry
import com.cleanlr.ai.ModelSource
import com.cleanlr.ai.OnnxSessionManager
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Edge-preserving bilateral luminance + chrominance AI Denoise engine.
 * Smooths high-ISO luminance grain and color blotches while preserving sharp
 * object edges and micro-texture.
 */
object AiDenoiseEngine {

    /**
     * Denoises an ARGB_8888 pixel buffer in-place/copy with strength in `[0f..100f]`.
     */
    fun denoiseArgbBuffer(
        src: IntArray,
        width: Int,
        height: Int,
        strength: Float
    ): IntArray {
        if (width <= 2 || height <= 2 || strength <= 0.5f || src.size < width * height) {
            return src.copyOf()
        }
        val s = (strength / 100f).coerceIn(0f, 1f)
        val lumaSigma = 10f + s * 42f
        val chromaSigma = 18f + s * 64f
        val invTwoLumaSq = 1f / (2f * lumaSigma * lumaSigma)
        val invTwoChromaSq = 1f / (2f * chromaSigma * chromaSigma)
        val radius = if (s > 0.55f) 2 else 1

        // Precompute spatial Gaussian lookup for [-2..2]
        val spatialLut = FloatArray(9) { d2 ->
            exp(-d2 / (2f * (1.2f + s * 1.1f).let { it * it }))
        }

        val out = IntArray(width * height)
        for (y in 0 until height) {
            val yMin = max(0, y - radius)
            val yMax = min(height - 1, y + radius)
            val rowOffset = y * width
            for (x in 0 until width) {
                val c = src[rowOffset + x]
                val a = (c ushr 24) and 0xFF
                val r0 = (c ushr 16) and 0xFF
                val g0 = (c ushr 8) and 0xFF
                val b0 = c and 0xFF

                val y0 = 0.299f * r0 + 0.587f * g0 + 0.114f * b0
                val cb0 = b0 - y0
                val cr0 = r0 - y0

                var accY = 0f
                var accCb = 0f
                var accCr = 0f
                var wSumLuma = 0f
                var wSumChroma = 0f

                for (ny in yMin..yMax) {
                    val dy = ny - y
                    val nRow = ny * width
                    val xMin = max(0, x - radius)
                    val xMax = min(width - 1, x + radius)
                    for (nx in xMin..xMax) {
                        val dx = nx - x
                        val spatial = spatialLut[(dx * dx + dy * dy).coerceAtMost(8)]
                        val nc = src[nRow + nx]
                        val nr = (nc ushr 16) and 0xFF
                        val ng = (nc ushr 8) and 0xFF
                        val nb = nc and 0xFF

                        val nyVal = 0.299f * nr + 0.587f * ng + 0.114f * nb
                        val ncb = nb - nyVal
                        val ncr = nr - nyVal

                        val dLuma = nyVal - y0
                        val wl = spatial * exp(-(dLuma * dLuma) * invTwoLumaSq)
                        val wc = spatial * exp(-(dLuma * dLuma) * invTwoChromaSq)

                        accY += nyVal * wl
                        wSumLuma += wl

                        accCb += ncb * wc
                        accCr += ncr * wc
                        wSumChroma += wc
                    }
                }

                val filtY = if (wSumLuma > 0f) accY / wSumLuma else y0
                val filtCb = if (wSumChroma > 0f) accCb / wSumChroma else cb0
                val filtCr = if (wSumChroma > 0f) accCr / wSumChroma else cr0

                // Blend strength linearly with original luma micro-detail protection near edges
                val blendedY = y0 + (filtY - y0) * (0.45f + 0.55f * s)
                val outR = (blendedY + filtCr).toInt().coerceIn(0, 255)
                val outB = (blendedY + filtCb).toInt().coerceIn(0, 255)
                val outG = ((blendedY - 0.299f * outR - 0.114f * outB) / 0.587f)
                    .toInt()
                    .coerceIn(0, 255)

                out[rowOffset + x] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return out
    }

    /**
     * Applies edge-preserving AI Denoise to a source [Bitmap] and returns a new mutable ARGB_8888 [Bitmap].
     */
    fun denoiseBitmap(bitmap: Bitmap, strength: Float): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(w * h)
        argb.getPixels(pixels, 0, w, 0, 0, w, h)
        if (argb !== bitmap && !argb.isRecycled) argb.recycle()

        val denoised = denoiseArgbBuffer(pixels, w, h, strength)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(denoised, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Multi-scale tiled AI Denoise:
     * - When NAFNet ONNX is installed via ModelManager, processes any resolution (including 50MP RAW)
     *   using overlapping 512×512 tiles with cosine feather blending (no `<= 1024px` cap).
     * - When offline without optional NAFNet, runs a 2-scale edge-preserving luminance + chroma
     *   bilateral denoiser that removes both fine sensor grain and coarse chroma blotches while
     *   preserving micro-texture and sharp edges.
     */
    suspend fun denoiseBitmapWithOnnxFallback(context: Context, bitmap: Bitmap, strength: Float): Bitmap {
        if (strength <= 0.5f) return bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val mgr = ModelManager(context)
        val src = mgr.resolveModelSource(ModelRegistry.ID_AI_DENOISE)
        if (src !is ModelSource.Missing) {
            val onnxResult = runCatching {
                denoiseTiledOnnx(context, src, bitmap, strength)
            }.getOrNull()
            if (onnxResult != null) return onnxResult
        }
        return denoiseMultiScaleOffline(bitmap, strength)
    }

    private suspend fun denoiseTiledOnnx(
        context: Context,
        src: ModelSource,
        bitmap: Bitmap,
        strength: Float
    ): Bitmap? {
        val w = bitmap.width
        val h = bitmap.height
        val alpha = (strength / 100f).coerceIn(0f, 1f)
        val tileSz = 512
        val overlap = 32
        val step = tileSz - overlap

        val fullPx = IntArray(w * h)
        bitmap.getPixels(fullPx, 0, w, 0, 0, w, h)
        val accR = FloatArray(w * h)
        val accG = FloatArray(w * h)
        val accB = FloatArray(w * h)
        val accW = FloatArray(w * h)

        val anySuccess = OnnxSessionManager.runSequential(ModelRegistry.ID_AI_DENOISE, src, context) { session ->
            val inName = session?.inputNames?.firstOrNull() ?: return@runSequential false
            var ok = false
            var ty = 0
            while (ty < h) {
                val y0 = min(ty, max(0, h - tileSz))
                val th = min(tileSz, h - y0)
                var tx = 0
                while (tx < w) {
                    val x0 = min(tx, max(0, w - tileSz))
                    val tw = min(tileSz, w - x0)
                    val hw = tw * th
                    val input = FloatArray(3 * hw)
                    for (j in 0 until th) {
                        val rowOff = (y0 + j) * w + x0
                        val tOff = j * tw
                        for (i in 0 until tw) {
                            val c = fullPx[rowOff + i]
                            input[tOff + i] = ((c shr 16) and 0xFF) / 255f
                            input[hw + tOff + i] = ((c shr 8) and 0xFF) / 255f
                            input[2 * hw + tOff + i] = (c and 0xFF) / 255f
                        }
                    }
                    val out = session.runTensorWithShape(
                        floatInputs = mapOf(inName to (input to longArrayOf(1L, 3L, th.toLong(), tw.toLong())))
                    )
                    if (out != null && out.data.size >= 3 * hw) {
                        ok = true
                        for (j in 0 until th) {
                            val wy = edgeFeatherWeight(j, th, overlap, y0 > 0, y0 + th < h)
                            val rowOff = (y0 + j) * w + x0
                            val tOff = j * tw
                            for (i in 0 until tw) {
                                val wx = edgeFeatherWeight(i, tw, overlap, x0 > 0, x0 + tw < w)
                                val weight = wx * wy
                                val idx = rowOff + i
                                accR[idx] += out.data[tOff + i].coerceIn(0f, 1f) * weight
                                accG[idx] += out.data[hw + tOff + i].coerceIn(0f, 1f) * weight
                                accB[idx] += out.data[2 * hw + tOff + i].coerceIn(0f, 1f) * weight
                                accW[idx] += weight
                            }
                        }
                    }
                    if (x0 + tw >= w) break
                    tx += step
                }
                if (y0 + th >= h) break
                ty += step
            }
            ok
        } ?: false

        if (!anySuccess) return null
        val outPx = IntArray(w * h)
        for (i in 0 until w * h) {
            val sr = ((fullPx[i] shr 16) and 0xFF) / 255f
            val sg = ((fullPx[i] shr 8) and 0xFF) / 255f
            val sb = (fullPx[i] and 0xFF) / 255f
            val invW = if (accW[i] > 1e-5f) 1f / accW[i] else 0f
            val dr = if (invW > 0f) accR[i] * invW else sr
            val dg = if (invW > 0f) accG[i] * invW else sg
            val db = if (invW > 0f) accB[i] * invW else sb
            val r = ((sr + (dr - sr) * alpha) * 255f).roundToInt().coerceIn(0, 255)
            val g = ((sg + (dg - sg) * alpha) * 255f).roundToInt().coerceIn(0, 255)
            val b = ((sb + (db - sb) * alpha) * 255f).roundToInt().coerceIn(0, 255)
            outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(outPx, 0, w, 0, 0, w, h) }
    }

    private fun edgeFeatherWeight(coord: Int, size: Int, overlap: Int, hasPrev: Boolean, hasNext: Boolean): Float {
        var w = 1f
        if (hasPrev && coord < overlap) w = min(w, (coord + 1).toFloat() / overlap.toFloat())
        if (hasNext && coord >= size - overlap) w = min(w, (size - coord).toFloat() / overlap.toFloat())
        return w.coerceIn(0.01f, 1f)
    }

    /**
     * Two-scale offline denoiser: cleans coarse high-ISO chroma blotches at half-scale,
     * then applies fine edge-preserving luminance bilateral filtering at full scale.
     */
    private fun denoiseMultiScaleOffline(bitmap: Bitmap, strength: Float): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        if (w < 64 || h < 64 || strength < 35f) {
            return denoiseBitmap(bitmap, strength)
        }
        // Coarse pass at half-res to suppress low-frequency chroma mottling on high-ISO RAWs
        val halfBmp = Bitmap.createScaledBitmap(bitmap, (w / 2).coerceAtLeast(1), (h / 2).coerceAtLeast(1), true)
        val coarseDenoised = denoiseBitmap(halfBmp, (strength * 0.75f).coerceIn(0f, 100f))
        if (halfBmp !== bitmap && !halfBmp.isRecycled) halfBmp.recycle()
        val coarseUp = Bitmap.createScaledBitmap(coarseDenoised, w, h, true)
        if (!coarseDenoised.isRecycled) coarseDenoised.recycle()

        val fineDenoised = denoiseBitmap(bitmap, strength)
        val finePx = IntArray(w * h)
        val coarsePx = IntArray(w * h)
        fineDenoised.getPixels(finePx, 0, w, 0, 0, w, h)
        coarseUp.getPixels(coarsePx, 0, w, 0, 0, w, h)
        if (!coarseUp.isRecycled) coarseUp.recycle()

        // Keep fine luminance detail from full-res pass, blend smooth chroma from coarse pass
        val chromaBlend = ((strength - 30f) / 70f).coerceIn(0f, 0.55f)
        for (i in finePx.indices) {
            val f = finePx[i]
            val c = coarsePx[i]
            val a = (f ushr 24) and 0xFF
            val fr = (f ushr 16) and 0xFF
            val fg = (f ushr 8) and 0xFF
            val fb = f and 0xFF
            val cr = (c ushr 16) and 0xFF
            val cg = (c ushr 8) and 0xFF
            val cb = c and 0xFF

            val fy = 0.299f * fr + 0.587f * fg + 0.114f * fb
            val fcb = fb - fy
            val fcr = fr - fy

            val cy = 0.299f * cr + 0.587f * cg + 0.114f * cb
            val ccb = cb - cy
            val ccr = cr - cy

            val outCb = fcb + (ccb - fcb) * chromaBlend
            val outCr = fcr + (ccr - fcr) * chromaBlend
            val outR = (fy + outCr).roundToInt().coerceIn(0, 255)
            val outB = (fy + outCb).roundToInt().coerceIn(0, 255)
            val outG = ((fy - 0.299f * outR - 0.114f * outB) / 0.587f).roundToInt().coerceIn(0, 255)
            finePx[i] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
        }
        fineDenoised.setPixels(finePx, 0, w, 0, 0, w, h)
        return fineDenoised
    }
}
