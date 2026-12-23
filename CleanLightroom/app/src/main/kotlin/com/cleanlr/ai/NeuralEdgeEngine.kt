package com.cleanlr.ai

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device neural edge detection engine powered by:
 *  - **TEED** (`teed_biped_fp32.onnx`, ~58K params, BIPED checkpoint 7) — ultra-fast edge guidance
 *  - **LDC-B4** (`ldc_biped_fp32.onnx`, ~0.7M params, BIPED checkpoint 16) — high-detail multi-scale edges
 *
 * Preprocessing matches the official BIPED dataset convention in both repositories:
 *  - Aspect-preserving resize with H & W rounded to multiples of 8
 *  - Channel order: **BGR** float32 NCHW (`[1, 3, H, W]`)
 *  - Mean subtraction: `B -= 103.939`, `G -= 116.779`, `R -= 123.68`
 * Output tensor `[1, 1, H, W]` contains sigmoid edge probabilities in `[0.0, 1.0]`.
 */
object NeuralEdgeEngine {
    const val BIPED_MEAN_B = 103.939f
    const val BIPED_MEAN_G = 116.779f
    const val BIPED_MEAN_R = 123.68f

    const val TEED_MAX_EDGE = 352
    const val LDC_MAX_EDGE = 512

    /**
     * Rounds a target dimension to the nearest positive multiple of 8 (min 64), matching TEED/LDC pooling strides.
     */
    fun roundToMultipleOf8(value: Int): Int {
        val clamped = value.coerceAtLeast(64)
        return ((clamped + 4) / 8) * 8
    }

    /**
     * Computes aspect-preserving inference dimensions `(inferW, inferH)` rounded to multiples of 8.
     */
    fun computeInferenceSize(srcW: Int, srcH: Int, maxEdge: Int): Pair<Int, Int> {
        val safeW = srcW.coerceAtLeast(1)
        val safeH = srcH.coerceAtLeast(1)
        val scale = maxEdge.toFloat() / max(safeW, safeH).toFloat()
        val w = roundToMultipleOf8((safeW * scale).roundToInt())
        val h = roundToMultipleOf8((safeH * scale).roundToInt())
        return w to h
    }

    /**
     * Packs ARGB pixel buffer into BGR NCHW float32 tensor with exact BIPED mean subtraction.
     * Pure JVM function for direct unit testing.
     */
    fun packBgrMeanSubtractedNchw(argbPixels: IntArray, width: Int, height: Int): FloatArray {
        val hw = width * height
        require(argbPixels.size >= hw) { "Pixel buffer (${argbPixels.size}) smaller than $width x $height" }
        val tensor = FloatArray(3 * hw)
        for (i in 0 until hw) {
            val c = argbPixels[i]
            val r = ((c shr 16) and 0xFF).toFloat()
            val g = ((c shr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            tensor[i] = b - BIPED_MEAN_B
            tensor[hw + i] = g - BIPED_MEAN_G
            tensor[2 * hw + i] = r - BIPED_MEAN_R
        }
        return tensor
    }

    /**
     * Runs neural edge detection via LDC (when [highDetail] is true and available) or TEED fallback.
     * Returns a `[targetW * targetH]` normalized float array (`0.0..1.0`) or `null` if neither model is cached.
     */
    suspend fun inferEdgeMap(
        context: Context,
        bitmap: Bitmap,
        modelManager: ModelManager,
        highDetail: Boolean = false,
        targetW: Int = bitmap.width,
        targetH: Int = bitmap.height
    ): FloatArray? = withContext(Dispatchers.Default) {
        val candidateIds = if (highDetail) {
            listOf(ModelRegistry.ID_LDC_EDGE, ModelRegistry.ID_TEED_EDGE)
        } else {
            listOf(ModelRegistry.ID_TEED_EDGE, ModelRegistry.ID_LDC_EDGE)
        }

        val chosen = candidateIds.firstNotNullOfOrNull { id ->
            val src = modelManager.resolveModelSource(id)
            if (src is ModelSource.Missing) null else (id to src)
        } ?: return@withContext null

        val (modelId, modelSource) = chosen
        val maxEdge = if (modelId == ModelRegistry.ID_LDC_EDGE) LDC_MAX_EDGE else TEED_MAX_EDGE
        val (inW, inH) = computeInferenceSize(bitmap.width, bitmap.height, maxEdge)

        val scaled = if (bitmap.width == inW && bitmap.height == inH) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, inW, inH, true)
        }
        val px = IntArray(inW * inH)
        scaled.getPixels(px, 0, inW, 0, 0, inW, inH)
        if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()

        val inputTensor = packBgrMeanSubtractedNchw(px, inW, inH)
        val out = OnnxSessionManager.runSequential(
            modelId = modelId,
            source = modelSource,
            context = context
        ) { session ->
            val inName = session?.inputNames?.firstOrNull() ?: return@runSequential null
            session.runTensorWithShape(
                floatInputs = mapOf(inName to (inputTensor to longArrayOf(1L, 3L, inH.toLong(), inW.toLong())))
            )
        } ?: return@withContext null

        val outH = if (out.shape.size >= 4) out.shape[2].toInt().coerceAtLeast(1) else inH
        val outW = if (out.shape.size >= 4) out.shape[3].toInt().coerceAtLeast(1) else inW
        val planeSize = outW * outH
        if (out.data.size < planeSize) return@withContext null

        val clamped = FloatArray(planeSize) { i -> out.data[i].coerceIn(0f, 1f) }
        if (outW == targetW && outH == targetH) {
            clamped
        } else {
            resampleBilinear(clamped, outW, outH, targetW, targetH)
        }
    }

    /**
     * Sharpens soft transition halos in a segmentation mask using neural edge probability as an edge-stop weight.
     * Strong edges snap uncertain transition pixels (`0.15..0.85`) closer to crisp foreground/background boundaries.
     */
    fun applyEdgeStopToMask(
        mask: FloatArray,
        edgeProb: FloatArray,
        strength: Float = 0.6f
    ): FloatArray {
        val len = min(mask.size, edgeProb.size)
        val s = strength.coerceIn(0f, 1f)
        val out = FloatArray(mask.size)
        for (i in mask.indices) {
            val m = mask[i].coerceIn(0f, 1f)
            if (i >= len) {
                out[i] = m
                continue
            }
            val e = edgeProb[i].coerceIn(0f, 1f)
            // Contrast curve strengthens decision right along detected object boundaries
            val snapped = if (m >= 0.5f) {
                (m + (1f - m) * 0.55f * e * s).coerceIn(0f, 1f)
            } else {
                (m - m * 0.55f * e * s).coerceIn(0f, 1f)
            }
            out[i] = snapped
        }
        return out
    }

    /**
     * Fuses heuristic dark-ridge powerline confidence with neural thin-edge probability in upper frame regions.
     * Preserves true overhead wires against bright skies while suppressing broad solid building edges.
     */
    fun combineWireAndEdgeMask(
        heuristicWireMask: FloatArray,
        edgeProb: FloatArray,
        width: Int,
        height: Int
    ): FloatArray {
        val len = min(heuristicWireMask.size, min(edgeProb.size, width * height))
        val out = FloatArray(width * height)
        val maxY = (height * 0.78f).toInt().coerceAtMost(height - 1)
        for (y in 0 until maxY) {
            val rowOff = y * width
            for (x in 0 until width) {
                val idx = rowOff + x
                if (idx >= len) break
                val h = heuristicWireMask[idx].coerceIn(0f, 1f)
                val e = edgeProb[idx].coerceIn(0f, 1f)
                // Boost heuristic detections corroborated by neural edges; allow strong thin neural lines
                val corroborated = (h * 0.75f + e * 0.45f).coerceIn(0f, 1f)
                val neuralBoost = if (e > 0.55f && h > 0.08f) max(corroborated, e * 0.9f) else corroborated
                out[idx] = if (h > 0.05f || e > 0.72f) neuralBoost else 0f
            }
        }
        return out
    }

    internal fun resampleBilinear(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): FloatArray {
        if (srcW == dstW && srcH == dstH) return src.copyOf()
        val dst = FloatArray(dstW * dstH)
        val scaleX = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val scaleY = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1).toFloat() else 0f
        for (y in 0 until dstH) {
            val sy = y * scaleY
            val y0 = sy.toInt().coerceIn(0, srcH - 1)
            val y1 = (y0 + 1).coerceIn(0, srcH - 1)
            val fy = sy - y0
            val r0 = y0 * srcW
            val r1 = y1 * srcW
            for (x in 0 until dstW) {
                val sx = x * scaleX
                val x0 = sx.toInt().coerceIn(0, srcW - 1)
                val x1 = (x0 + 1).coerceIn(0, srcW - 1)
                val fx = sx - x0
                val top = src[r0 + x0] + (src[r0 + x1] - src[r0 + x0]) * fx
                val bot = src[r1 + x0] + (src[r1 + x1] - src[r1 + x0]) * fx
                dst[y * dstW + x] = top + (bot - top) * fy
            }
        }
        return dst
    }
}
