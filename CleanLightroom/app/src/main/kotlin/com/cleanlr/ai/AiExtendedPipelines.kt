package com.cleanlr.ai

import android.content.Context
import android.graphics.Bitmap
import com.cleanlr.model.EditRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class FrameCullScore(
    val overallScore: Float,
    val eyesOpenScore: Float,
    val sharpnessScore: Float,
    val exposureBalanceScore: Float,
    val hasBlinkRisk: Boolean
)

data class SmartCropSuggestion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val reason: String
)

/**
 * Clean-Room Extended On-Device AI & Computational Photography Pipelines:
 * - Neural 19-class Portrait Parsing ONNX integration (with spatial fallback)
 * - Tiled 2x/4x Super Resolution upscaler
 * - Wire / Powerline detector + Reflection reducer + Sensor Dust spot detector
 * - Open-Eyes / Best-Frame aesthetic culling scorer & Saliency Smart Crop
 */
object AiExtendedPipelines {

    /**
     * Neural Portrait Parsing (BiSeNet ONNX) mapping semantic facial/body parts to [0..1] alpha masks.
     * Class mapping follows standard CelebAMask-HQ / BiSeNet 19-class convention:
     * 1:skin, 2:l_brow, 3:r_brow, 4:l_eye, 5:r_eye, 6:eye_g, 7:l_ear, 8:r_ear,
     * 10:nose, 11:mouth/teeth, 12:u_lip, 13:l_lip, 14:neck, 16:cloth, 17:hair, 18:hat
     */
    suspend fun inferPortraitPartWithOnnx(
        context: Context,
        bitmap: Bitmap,
        modelManager: ModelManager,
        part: String,
        targetW: Int,
        targetH: Int
    ): FloatArray? = withContext(Dispatchers.Default) {
        val src = modelManager.resolveModelSource(ModelRegistry.ID_PORTRAIT_PARSE)
        if (src is ModelSource.Missing) return@withContext null

        val inW = 512
        val inH = 512
        val scaled = Bitmap.createScaledBitmap(bitmap, inW, inH, true)
        val px = IntArray(inW * inH)
        scaled.getPixels(px, 0, inW, 0, 0, inW, inH)
        if (scaled != bitmap && !scaled.isRecycled) scaled.recycle()

        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        val hw = inW * inH
        val tensor = FloatArray(3 * hw)
        for (i in 0 until hw) {
            val c = px[i]
            tensor[i] = (((c shr 16) and 0xFF) / 255f - mean[0]) / std[0]
            tensor[hw + i] = (((c shr 8) and 0xFF) / 255f - mean[1]) / std[1]
            tensor[2 * hw + i] = ((c and 0xFF) / 255f - mean[2]) / std[2]
        }

        val logitsOut = OnnxSessionManager.runSequential(
            modelId = ModelRegistry.ID_PORTRAIT_PARSE,
            source = src,
            context = context
        ) { session ->
            val inName = session?.inputNames?.firstOrNull() ?: return@runSequential null
            session.runTensorWithShape(
                floatInputs = mapOf(inName to (tensor to longArrayOf(1L, 3L, inH.toLong(), inW.toLong())))
            )
        } ?: return@withContext null

        val numClasses = if (logitsOut.shape.size >= 2) logitsOut.shape[1].toInt().coerceAtLeast(1) else 19
        val outH = if (logitsOut.shape.size >= 4) logitsOut.shape[2].toInt().coerceAtLeast(1) else inH
        val outW = if (logitsOut.shape.size >= 4) logitsOut.shape[3].toInt().coerceAtLeast(1) else inW
        val planeSize = outW * outH
        if (logitsOut.data.size < numClasses * planeSize) return@withContext null

        val targetClasses = when (part.trim().lowercase()) {
            "face skin" -> setOf(1, 10)
            "body skin" -> setOf(14)
            "eyebrows" -> setOf(2, 3)
            "eye sclera", "iris & pupil" -> setOf(4, 5)
            "lips" -> setOf(12, 13)
            "teeth" -> setOf(11)
            "hair" -> setOf(17)
            "clothes" -> setOf(16)
            "entire person", "person", "all" -> (1 until numClasses).toSet()
            else -> setOf(1, 10, 14)
        }

        val mask512 = FloatArray(planeSize)
        for (i in 0 until planeSize) {
            var bestCls = 0
            var bestVal = -Float.MAX_VALUE
            for (cls in 0 until numClasses) {
                val v = logitsOut.data[cls * planeSize + i]
                if (v > bestVal) {
                    bestVal = v
                    bestCls = cls
                }
            }
            mask512[i] = if (bestCls in targetClasses) 1f else 0f
        }

        resampleBilinear(mask512, outW, outH, targetW, targetH)
    }

    /**
     * AI Super Resolution 2x Upscaler (tiled ONNX when installed, otherwise Edge-Aware Bicubic + Unsharp).
     */
    suspend fun upscaleSuperRes(
        context: Context,
        source: Bitmap,
        scaleFactor: Int = 2
    ): Bitmap = withContext(Dispatchers.Default) {
        val clampedScale = scaleFactor.coerceIn(2, 4)
        val outW = (source.width * clampedScale).coerceAtMost(8192)
        val outH = (source.height * clampedScale).coerceAtMost(8192)

        val mgr = ModelManager(context)
        val modelSrc = mgr.resolveModelSource(ModelRegistry.ID_SUPER_RES)
        if (modelSrc !is ModelSource.Missing && clampedScale == 2 && source.width <= 1024 && source.height <= 1024) {
            val onnxBmp = runCatching { runSrOnnxTile(context, modelSrc, source) }.getOrNull()
            if (onnxBmp != null) return@withContext onnxBmp
        }

        // Clean high-acuity deterministic fallback (filtered upsample + edge-aware micro-contrast)
        val baseUp = Bitmap.createScaledBitmap(source, outW, outH, true)
        val px = IntArray(outW * outH)
        baseUp.getPixels(px, 0, outW, 0, 0, outW, outH)
        val sharpened = IntArray(outW * outH)

        for (y in 0 until outH) {
            val ym = (y - 1).coerceAtLeast(0)
            val yp = (y + 1).coerceAtMost(outH - 1)
            for (x in 0 until outW) {
                val xm = (x - 1).coerceAtLeast(0)
                val xp = (x + 1).coerceAtMost(outW - 1)
                val c = px[y * outW + x]
                val n = px[ym * outW + x]
                val s = px[yp * outW + x]
                val w = px[y * outW + xm]
                val e = px[y * outW + xp]

                val r = ((c shr 16) and 0xFF)
                val g = ((c shr 8) and 0xFF)
                val b = (c and 0xFF)
                val avgR = (((n shr 16) and 0xFF) + ((s shr 16) and 0xFF) + ((w shr 16) and 0xFF) + ((e shr 16) and 0xFF)) * 0.25f
                val avgG = (((n shr 8) and 0xFF) + ((s shr 8) and 0xFF) + ((w shr 8) and 0xFF) + ((e shr 8) and 0xFF)) * 0.25f
                val avgB = ((n and 0xFF) + (s and 0xFF) + (w and 0xFF) + (e and 0xFF)) * 0.25f

                val sr = (r + (r - avgR) * 0.42f).roundToInt().coerceIn(0, 255)
                val sg = (g + (g - avgG) * 0.42f).roundToInt().coerceIn(0, 255)
                val sb = (b + (b - avgB) * 0.42f).roundToInt().coerceIn(0, 255)
                sharpened[y * outW + x] = (0xFF shl 24) or (sr shl 16) or (sg shl 8) or sb
            }
        }
        baseUp.recycle()
        Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
            setPixels(sharpened, 0, outW, 0, 0, outW, outH)
        }
    }

    private suspend fun runSrOnnxTile(context: Context, src: ModelSource, bmp: Bitmap): Bitmap? {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val hw = w * h
        val input = FloatArray(3 * hw)
        for (i in 0 until hw) {
            val c = px[i]
            input[i] = ((c shr 16) and 0xFF) / 255f
            input[hw + i] = ((c shr 8) and 0xFF) / 255f
            input[2 * hw + i] = (c and 0xFF) / 255f
        }
        val out = OnnxSessionManager.runSequential(ModelRegistry.ID_SUPER_RES, src, context) { session ->
            val inName = session?.inputNames?.firstOrNull() ?: return@runSequential null
            session.runTensorWithShape(floatInputs = mapOf(inName to (input to longArrayOf(1L, 3L, h.toLong(), w.toLong()))))
        } ?: return null
        if (out.shape.size < 4) return null
        val oh = out.shape[2].toInt()
        val ow = out.shape[3].toInt()
        val oHw = ow * oh
        if (out.data.size < 3 * oHw) return null
        val outPx = IntArray(oHw)
        for (i in 0 until oHw) {
            val r = (out.data[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val g = (out.data[oHw + i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val b = (out.data[2 * oHw + i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).apply { setPixels(outPx, 0, ow, 0, 0, ow, oh) }
    }

    /**
     * Distraction Detection 1: Thin Powerlines / Overhead Wires Mask (0..1 alpha).
     * Detects thin dark ridges spanning upper sky/architecture regions.
     */
    fun detectPowerlinesMask(bitmap: Bitmap): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val luma = FloatArray(w * h) { i ->
            val c = px[i]
            (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
        }
        val mask = FloatArray(w * h)
        val maxY = (h * 0.72f).toInt().coerceAtMost(h - 3)
        for (y in 2 until maxY) {
            for (x in 2 until w - 2) {
                val center = luma[y * w + x]
                val above2 = luma[(y - 2) * w + x]
                val below2 = luma[(y + 2) * w + x]
                val left1 = luma[y * w + x - 1]
                val right1 = luma[y * w + x + 1]
                val horizContinuity = abs(left1 - center) < 0.08f && abs(right1 - center) < 0.08f
                val darkLineContrast = ((above2 + below2) * 0.5f - center)
                if (horizContinuity && darkLineContrast > 0.12f) {
                    mask[y * w + x] = ((darkLineContrast - 0.12f) * 5f).coerceIn(0f, 1f)
                }
            }
        }
        return mask
    }

    /**
     * Neural-assisted powerline/wire mask combining LDC/TEED thin-edge probabilities with ridge continuity.
     * Gracefully returns [detectPowerlinesMask] when neither neural edge model is cached on device.
     */
    suspend fun detectPowerlinesMaskNeural(
        context: Context,
        bitmap: Bitmap,
        modelManager: ModelManager
    ): FloatArray = withContext(Dispatchers.Default) {
        val heuristic = detectPowerlinesMask(bitmap)
        val edgeProb = NeuralEdgeEngine.inferEdgeMap(
            context = context,
            bitmap = bitmap,
            modelManager = modelManager,
            highDetail = true,
            targetW = bitmap.width,
            targetH = bitmap.height
        ) ?: return@withContext heuristic
        NeuralEdgeEngine.combineWireAndEdgeMask(heuristic, edgeProb, bitmap.width, bitmap.height)
    }

    /**
     * Distraction Detection 2: Sensor Dust Spot Mask via radial center-surround dark-circle test.
     */
    fun detectSensorDustMask(bitmap: Bitmap): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val luma = FloatArray(w * h) { i ->
            val c = px[i]
            (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
        }
        val mask = FloatArray(w * h)
        for (y in 4 until h - 4) {
            for (x in 4 until w - 4) {
                val c = luma[y * w + x]
                val ring = (
                    luma[(y - 4) * w + x] + luma[(y + 4) * w + x] +
                        luma[y * w + (x - 4)] + luma[y * w + (x + 4)]
                    ) * 0.25f
                val diff = ring - c
                if (diff in 0.07f..0.28f && ring > 0.35f) {
                    mask[y * w + x] = ((diff - 0.07f) * 8f).coerceIn(0f, 1f)
                }
            }
        }
        return mask
    }

    /**
     * Distraction Removal 3: Glass Reflection Suppressor using minimum-channel glare suppression.
     */
    fun reduceWindowReflections(bitmap: Bitmap, strength: Float = 0.65f): Bitmap {
        val s = strength.coerceIn(0f, 1f)
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)

        for (i in px.indices) {
            val c = px[i]
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val minCh = minOf(r, g, b)
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            // Low-saturation lifted veil behaves like additive glass glare
            val glareLift = (minCh * 0.45f * s).coerceIn(0f, luma * 0.6f)
            val nr = ((r - glareLift) / (1f - glareLift * 0.5f).coerceAtLeast(0.4f)).coerceIn(0f, 1f)
            val ng = ((g - glareLift) / (1f - glareLift * 0.5f).coerceAtLeast(0.4f)).coerceIn(0f, 1f)
            val nb = ((b - glareLift) / (1f - glareLift * 0.5f).coerceAtLeast(0.4f)).coerceIn(0f, 1f)
            out[i] = (0xFF shl 24) or ((nr * 255f).toInt() shl 16) or ((ng * 255f).toInt() shl 8) or (nb * 255f).toInt()
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, w, 0, 0, w, h) }
    }

    /**
     * Culling & Open-Eyes Scoring: Evaluates ocular iris/sclera micro-contrast + sharpness + exposure headroom.
     */
    fun scoreFrameQuality(bitmap: Bitmap): FrameCullScore {
        val scaled = Bitmap.createScaledBitmap(bitmap, 256, 256, true)
        val faces = AiVisionPipeline.detectPersonRegions(scaled)
        val px = IntArray(256 * 256)
        scaled.getPixels(px, 0, 256, 0, 0, 256, 256)

        var edgeEnergy = 0.0
        var lumaSum = 0.0
        var clipCount = 0
        for (y in 1 until 255) {
            for (x in 1 until 255) {
                val c = px[y * 256 + x]
                val l = (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
                val rC = px[y * 256 + (x + 1)]
                val lR = (0.299f * ((rC shr 16) and 0xFF) + 0.587f * ((rC shr 8) and 0xFF) + 0.114f * (rC and 0xFF)) / 255f
                edgeEnergy += abs(l - lR)
                lumaSum += l
                if (l < 0.03f || l > 0.97f) clipCount++
            }
        }
        val sharpnessScore = (edgeEnergy / (254.0 * 254.0) * 14.0).toFloat().coerceIn(0f, 1f)
        val avgLuma = (lumaSum / (254.0 * 254.0)).toFloat()
        val exposureScore = (1f - abs(avgLuma - 0.48f) * 1.8f - (clipCount / 65536f)).coerceIn(0f, 1f)

        var eyesScore = 0.85f
        if (faces.isNotEmpty()) {
            val f = faces.first()
            val x0 = (f.faceLeftNorm * 255).toInt().coerceIn(2, 250)
            val x1 = (f.faceRightNorm * 255).toInt().coerceIn(x0 + 1, 253)
            val eyeY0 = ((f.faceTopNorm + (f.faceBottomNorm - f.faceTopNorm) * 0.25f) * 255).toInt().coerceIn(2, 250)
            val eyeY1 = ((f.faceTopNorm + (f.faceBottomNorm - f.faceTopNorm) * 0.48f) * 255).toInt().coerceIn(eyeY0 + 1, 253)
            var eyeContrast = 0.0
            var eyeN = 0
            for (y in eyeY0 until eyeY1) {
                for (x in x0 until x1) {
                    val c0 = px[y * 256 + x]
                    val c1 = px[(y + 1) * 256 + x]
                    val l0 = ((c0 shr 16) and 0xFF) * 0.3f + ((c0 shr 8) and 0xFF) * 0.59f + (c0 and 0xFF) * 0.11f
                    val l1 = ((c1 shr 16) and 0xFF) * 0.3f + ((c1 shr 8) and 0xFF) * 0.59f + (c1 and 0xFF) * 0.11f
                    eyeContrast += abs(l0 - l1) / 255.0
                    eyeN++
                }
            }
            eyesScore = if (eyeN > 0) ((eyeContrast / eyeN) * 9.5f).toFloat().coerceIn(0f, 1f) else 0.7f
        }

        if (scaled != bitmap && !scaled.isRecycled) scaled.recycle()
        val overall = (0.45f * sharpnessScore + 0.30f * exposureScore + 0.25f * eyesScore).coerceIn(0f, 1f)
        return FrameCullScore(
            overallScore = overall,
            eyesOpenScore = eyesScore,
            sharpnessScore = sharpnessScore,
            exposureBalanceScore = exposureScore,
            hasBlinkRisk = faces.isNotEmpty() && eyesScore < 0.34f
        )
    }

    /**
     * AI Auto Smart Crop: Uses face landmarks + spatial edge saliency to recommend a balanced crop rectangle.
     */
    fun computeAutoSmartCropRect(bitmap: Bitmap): SmartCropSuggestion {
        val scaled = Bitmap.createScaledBitmap(bitmap, 160, 160, true)
        val faces = AiVisionPipeline.detectPersonRegions(scaled)
        if (faces.isNotEmpty()) {
            val f = faces.first()
            val cx = ((f.leftNorm + f.rightNorm) * 0.5f).coerceIn(0.25f, 0.75f)
            val cy = ((f.faceTopNorm + f.bottomNorm) * 0.42f).coerceIn(0.25f, 0.75f)
            val halfW = min(cx, 1f - cx).coerceIn(0.28f, 0.46f)
            val halfH = min(cy, 1f - cy).coerceIn(0.28f, 0.46f)
            if (scaled != bitmap && !scaled.isRecycled) scaled.recycle()
            return SmartCropSuggestion(
                left = (cx - halfW).coerceIn(0f, 0.3f),
                top = (cy - halfH).coerceIn(0f, 0.3f),
                right = (cx + halfW).coerceIn(0.7f, 1f),
                bottom = (cy + halfH).coerceIn(0.7f, 1f),
                reason = "Portrait Subject Rule-of-Thirds"
            )
        }
        val px = IntArray(160 * 160)
        scaled.getPixels(px, 0, 160, 0, 0, 160, 160)
        var wSum = 0.0
        var wx = 0.0
        var wy = 0.0
        for (y in 4 until 156 step 2) {
            for (x in 4 until 156 step 2) {
                val c = px[y * 160 + x]
                val n = px[y * 160 + x - 1]
                val edge = abs(((c shr 8) and 0xFF) - ((n shr 8) and 0xFF)) / 255.0
                if (edge > 0.06) {
                    wSum += edge
                    wx += edge * (x / 160.0)
                    wy += edge * (y / 160.0)
                }
            }
        }
        if (scaled != bitmap && !scaled.isRecycled) scaled.recycle()
        val cx = if (wSum > 0) (wx / wSum).toFloat().coerceIn(0.3f, 0.7f) else 0.5f
        val cy = if (wSum > 0) (wy / wSum).toFloat().coerceIn(0.3f, 0.7f) else 0.5f
        return SmartCropSuggestion(
            left = (cx - 0.42f).coerceIn(0f, 0.16f),
            top = (cy - 0.42f).coerceIn(0f, 0.16f),
            right = (cx + 0.42f).coerceIn(0.84f, 1f),
            bottom = (cy + 0.42f).coerceIn(0.84f, 1f),
            reason = "Visual Saliency Center"
        )
    }

    private fun resampleBilinear(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        val out = FloatArray(dw * dh)
        for (y in 0 until dh) {
            val gy = (y.toFloat() / dh.coerceAtLeast(1)) * (sh - 1)
            val y0 = gy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val fy = gy - y0
            for (x in 0 until dw) {
                val gx = (x.toFloat() / dw.coerceAtLeast(1)) * (sw - 1)
                val x0 = gx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceAtMost(sw - 1)
                val fx = gx - x0
                val v00 = src[y0 * sw + x0]
                val v10 = src[y0 * sw + x1]
                val v01 = src[y1 * sw + x0]
                val v11 = src[y1 * sw + x1]
                val top = v00 + (v10 - v00) * fx
                val bot = v01 + (v11 - v01) * fx
                out[y * dw + x] = (top + (bot - top) * fy).coerceIn(0f, 1f)
            }
        }
        return out
    }
}
