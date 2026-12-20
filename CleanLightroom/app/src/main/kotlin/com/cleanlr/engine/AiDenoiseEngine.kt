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
     * Quantized NAFNet ONNX denoising when installed via ModelManager, falling back to edge-preserving
     * bilateral denoising when offline/model-free.
     */
    suspend fun denoiseBitmapWithOnnxFallback(context: Context, bitmap: Bitmap, strength: Float): Bitmap {
        val mgr = ModelManager(context)
        val src = mgr.resolveModelSource(ModelRegistry.ID_AI_DENOISE)
        if (src !is ModelSource.Missing && bitmap.width <= 1024 && bitmap.height <= 1024 && strength > 1f) {
            val onnxResult = runCatching {
                val w = bitmap.width
                val h = bitmap.height
                val px = IntArray(w * h)
                bitmap.getPixels(px, 0, w, 0, 0, w, h)
                val hw = w * h
                val input = FloatArray(3 * hw)
                for (i in 0 until hw) {
                    val c = px[i]
                    input[i] = ((c shr 16) and 0xFF) / 255f
                    input[hw + i] = ((c shr 8) and 0xFF) / 255f
                    input[2 * hw + i] = (c and 0xFF) / 255f
                }
                val out = OnnxSessionManager.runSequential(ModelRegistry.ID_AI_DENOISE, src, context) { session ->
                    val inName = session?.inputNames?.firstOrNull() ?: return@runSequential null
                    session.runTensorWithShape(floatInputs = mapOf(inName to (input to longArrayOf(1L, 3L, h.toLong(), w.toLong()))))
                } ?: return@runCatching null
                if (out.data.size < 3 * hw) return@runCatching null
                val alpha = (strength / 100f).coerceIn(0f, 1f)
                val outPx = IntArray(hw)
                for (i in 0 until hw) {
                    val sr = ((px[i] shr 16) and 0xFF) / 255f
                    val sg = ((px[i] shr 8) and 0xFF) / 255f
                    val sb = (px[i] and 0xFF) / 255f
                    val dr = out.data[i].coerceIn(0f, 1f)
                    val dg = out.data[hw + i].coerceIn(0f, 1f)
                    val db = out.data[2 * hw + i].coerceIn(0f, 1f)
                    val r = ((sr + (dr - sr) * alpha) * 255f).roundToInt().coerceIn(0, 255)
                    val g = ((sg + (dg - sg) * alpha) * 255f).roundToInt().coerceIn(0, 255)
                    val b = ((sb + (db - sb) * alpha) * 255f).roundToInt().coerceIn(0, 255)
                    outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(outPx, 0, w, 0, 0, w, h) }
            }.getOrNull()
            if (onnxResult != null) return onnxResult
        }
        return denoiseBitmap(bitmap, strength)
    }
}
