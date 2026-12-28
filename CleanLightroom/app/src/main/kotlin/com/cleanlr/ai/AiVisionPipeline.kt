package com.cleanlr.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.cleanlr.engine.GenerativeExpandEngine
import com.cleanlr.engine.PoissonBlender
import com.cleanlr.engine.RoiPatchExtractor
import com.cleanlr.model.BrushStrokePoint
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.*

/**
 * All-In-One Bundled Offline AI Vision Pipeline (Zero Downloads, Zero Storage Duplication).
 *
 * Orchestrates all 5 bundled ONNX models directly from uncompressed APK assets (`MappedByteBuffer`):
 *  1. `mobilesam_int8.onnx`             — Interactive Tap / Box / Lasso Segmentation
 *  2. `birefnet_lite_fp16.onnx`         — Continuous Hair-Level Alpha Matting (0.0..1.0) + Foreground Decontamination
 *  3. `depth_anything_v2_small_fp16.onnx` — 16-bit Normalized Depth Map with Ground-Plane Continuity
 *  4. `lama_fp16.onnx`                  — Smart Bounding-Box Cropping Offline Remove & Clean-Plate Fill
 *  5. `sd_turbo_inpaint_int8.onnx`      — 4-Step Quantized Offline Mobile AI Expand (512x512 tiled + 24px cosine feather + border histogram & grain match)
 *
 * Every stage executes STRICTLY SEQUENTIALLY through [SequentialOnnxRunner] under the global Mutex.
 */
object AiVisionPipeline {

    private val subjectAlphaCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Int>>()
    private val subjectFloatCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, FloatArray>>()
    private val depthFloatCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, FloatArray>>()
    private val skyFloatCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, FloatArray>>()
    private val personPartCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, FloatArray>>()
    private val objectFloatCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, FloatArray>>()
    private val detectedPersonsCache = java.util.concurrent.ConcurrentHashMap<String, List<DetectedPersonRegion>>()

    data class DetectedPersonRegion(
        val index: Int,
        val leftNorm: Float,
        val topNorm: Float,
        val rightNorm: Float,
        val bottomNorm: Float,
        val faceLeftNorm: Float,
        val faceTopNorm: Float,
        val faceRightNorm: Float,
        val faceBottomNorm: Float,
        val confidence: Float
    )

    private fun bitmapSignature(bmp: Bitmap): String = "${bmp.width}x${bmp.height}_${bmp.hashCode()}"

    data class LetterboxTransform(
        val srcWidth: Int,
        val srcHeight: Int,
        val dstWidth: Int,
        val dstHeight: Int,
        val padLeft: Int,
        val padTop: Int,
        val scaledWidth: Int,
        val scaledHeight: Int
    ) {
        fun imageNormToDstNorm(nx: Float, ny: Float): Pair<Float, Float> {
            val x = (padLeft + nx.coerceIn(0f, 1f) * scaledWidth) / dstWidth.coerceAtLeast(1)
            val y = (padTop + ny.coerceIn(0f, 1f) * scaledHeight) / dstHeight.coerceAtLeast(1)
            return Pair(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        }
    }

    fun computeLetterbox(srcW: Int, srcH: Int, dstW: Int, dstH: Int): LetterboxTransform {
        val sw = srcW.coerceAtLeast(1)
        val sh = srcH.coerceAtLeast(1)
        val scale = min(dstW.toFloat() / sw, dstH.toFloat() / sh)
        val scaledW = (sw * scale).roundToInt().coerceIn(1, dstW)
        val scaledH = (sh * scale).roundToInt().coerceIn(1, dstH)
        val padLeft = (dstW - scaledW) / 2
        val padTop = (dstH - scaledH) / 2
        return LetterboxTransform(sw, sh, dstW, dstH, padLeft, padTop, scaledW, scaledH)
    }

    /**
     * Aspect-preserving letterbox resize + ImageNet RGB NCHW normalization (`(c - mean) / std`)
     * using edge replication padding so transformer & BiRefNet models avoid dark border artifacts.
     */
    fun bitmapToLetterboxNormalizedChw(bitmap: Bitmap, dstW: Int, dstH: Int): Pair<FloatArray, LetterboxTransform> {
        val lb = computeLetterbox(bitmap.width, bitmap.height, dstW, dstH)
        val scaled = if (bitmap.width == lb.scaledWidth && bitmap.height == lb.scaledHeight) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, lb.scaledWidth, lb.scaledHeight, true)
        }
        val px = IntArray(lb.scaledWidth * lb.scaledHeight)
        scaled.getPixels(px, 0, lb.scaledWidth, 0, 0, lb.scaledWidth, lb.scaledHeight)
        if (scaled !== bitmap) scaled.recycle()

        val plane = dstW * dstH
        val chw = FloatArray(plane * 3)
        for (y in 0 until dstH) {
            val sy = (y - lb.padTop).coerceIn(0, lb.scaledHeight - 1)
            val srcRow = sy * lb.scaledWidth
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = (x - lb.padLeft).coerceIn(0, lb.scaledWidth - 1)
                val p = px[srcRow + sx]
                val idx = dstRow + x
                chw[idx] = ((Color.red(p) / 255f) - 0.485f) / 0.229f
                chw[plane + idx] = ((Color.green(p) / 255f) - 0.456f) / 0.224f
                chw[2 * plane + idx] = ((Color.blue(p) / 255f) - 0.406f) / 0.225f
            }
        }
        return Pair(chw, lb)
    }

    /**
     * Un-pads a letterboxed neural output tensor `(modelOutW x modelOutH)` back to the content ROI
     * and bilinearly upscales cleanly to `(targetW x targetH)`.
     */
    fun unpadAndBilinearUpscale(
        tensor2d: FloatArray,
        modelOutW: Int,
        modelOutH: Int,
        lb: LetterboxTransform,
        targetW: Int,
        targetH: Int
    ): FloatArray {
        val dst = FloatArray(targetW * targetH)
        if (tensor2d.size < modelOutW * modelOutH || modelOutW <= 0 || modelOutH <= 0 || targetW <= 0 || targetH <= 0) {
            return dst
        }
        val sX = modelOutW.toFloat() / lb.dstWidth.coerceAtLeast(1)
        val sY = modelOutH.toFloat() / lb.dstHeight.coerceAtLeast(1)
        val minX = (lb.padLeft * sX).coerceIn(0f, (modelOutW - 1).toFloat())
        val minY = (lb.padTop * sY).coerceIn(0f, (modelOutH - 1).toFloat())
        val maxX = ((lb.padLeft + lb.scaledWidth) * sX - 1f).coerceIn(minX, (modelOutW - 1).toFloat())
        val maxY = ((lb.padTop + lb.scaledHeight) * sY - 1f).coerceIn(minY, (modelOutH - 1).toFloat())
        val minXInt = minX.toInt()
        val maxXInt = kotlin.math.ceil(maxX.toDouble()).toInt().coerceIn(minXInt, modelOutW - 1)
        val minYInt = minY.toInt()
        val maxYInt = kotlin.math.ceil(maxY.toDouble()).toInt().coerceIn(minYInt, modelOutH - 1)
        val roiW = (maxX - minX).coerceAtLeast(0f)
        val roiH = (maxY - minY).coerceAtLeast(0f)

        for (y in 0 until targetH) {
            val v = if (targetH > 1) y.toFloat() / (targetH - 1) else 0f
            val fy = (minY + v * roiH).coerceIn(minY, maxY)
            val y0 = fy.toInt().coerceIn(minYInt, maxYInt)
            val y1 = (y0 + 1).coerceIn(minYInt, maxYInt)
            val wy = (fy - y0).coerceIn(0f, 1f)
            for (x in 0 until targetW) {
                val u = if (targetW > 1) x.toFloat() / (targetW - 1) else 0f
                val fx = (minX + u * roiW).coerceIn(minX, maxX)
                val x0 = fx.toInt().coerceIn(minXInt, maxXInt)
                val x1 = (x0 + 1).coerceIn(minXInt, maxXInt)
                val wx = (fx - x0).coerceIn(0f, 1f)
                val top = tensor2d[y0 * modelOutW + x0] * (1f - wx) + tensor2d[y0 * modelOutW + x1] * wx
                val bot = tensor2d[y1 * modelOutW + x0] * (1f - wx) + tensor2d[y1 * modelOutW + x1] * wx
                dst[y * targetW + x] = top * (1f - wy) + bot * wy
            }
        }
        return dst
    }

    /**
     * Extracts class `2` (`sky`) softmax probability from SegFormer-B0 ADE20K `[1, C, H, W]` logits
     * (or binary sky probability map if exported with `C == 1`).
     */
    fun extractSegFormerSkyProbability(
        tensor: FloatArray,
        shape: LongArray,
        skyClassIndex: Int = 2
    ): Triple<FloatArray, Int, Int>? {
        val (channels, h, w) = when (shape.size) {
            4 -> Triple(shape[1].toInt().coerceAtLeast(1), shape[2].toInt(), shape[3].toInt())
            3 -> Triple(1, shape[1].toInt(), shape[2].toInt())
            2 -> Triple(1, shape[0].toInt(), shape[1].toInt())
            else -> return null
        }
        val plane = h * w
        if (plane <= 0 || tensor.size < channels * plane) return null
        val skyIdx = skyClassIndex.coerceIn(0, channels - 1)
        val prob = FloatArray(plane)
        if (channels == 1) {
            for (i in 0 until plane) {
                val v = tensor[i]
                prob[i] = if (v in 0f..1f) v else sigmoid(v)
            }
            return Triple(prob, w, h)
        }
        for (i in 0 until plane) {
            var maxLogit = -Float.MAX_VALUE
            for (c in 0 until channels) {
                val v = tensor[c * plane + i]
                if (v > maxLogit) maxLogit = v
            }
            var sumExp = 0f
            var skyExp = 0f
            for (c in 0 until channels) {
                val e = exp((tensor[c * plane + i] - maxLogit).coerceIn(-30f, 30f))
                sumExp += e
                if (c == skyIdx) skyExp = e
            }
            prob[i] = (skyExp / sumExp.coerceAtLeast(1e-7f)).coerceIn(0f, 1f)
        }
        return Triple(prob, w, h)
    }

    /**
     * Hairline-preserving Fast Guided Filter edge refinement for any continuous subject alpha matte.
     * Preserves confident interior/exterior matte values while snapping fine hair strands and fur
     * along the edge transition band `4 * a * (1 - a)` to the RGB photo edges.
     */
    fun refineHairlineAlpha(
        bitmap: Bitmap,
        rawAlpha: FloatArray,
        targetW: Int,
        targetH: Int
    ): FloatArray {
        if (rawAlpha.size != targetW * targetH) return rawAlpha
        val guideBmp = if (bitmap.width == targetW && bitmap.height == targetH) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }
        val guidePx = IntArray(targetW * targetH)
        guideBmp.getPixels(guidePx, 0, targetW, 0, 0, targetW, targetH)
        if (guideBmp !== bitmap && !guideBmp.isRecycled) guideBmp.recycle()
        val guideLuma = FloatArray(targetW * targetH) { i ->
            val p = guidePx[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        }
        val guided = com.cleanlr.mask.LiteRTSegmentationHelper.fastGuidedFilter(
            guideLuma = guideLuma,
            srcMask = rawAlpha,
            width = targetW,
            height = targetH,
            radius = 4,
            eps = 0.0025f
        )
        return FloatArray(targetW * targetH) { i ->
            val a = rawAlpha[i]
            val g = guided[i]
            val edgeBand = (4f * a * (1f - a)).coerceIn(0f, 1f)
            (a * (1f - edgeBand * 0.65f) + g * (edgeBand * 0.65f)).coerceIn(0f, 1f)
        }
    }

    /**
     * Fast cached BiRefNet-Lite Subject matte (1024x1024 aspect-preserving letterbox + un-pad),
     * with optional MobileSAM tap/box refinement when targeting a specific subject.
     */
    suspend fun segmentSubjectAlpha(
        bitmap: Bitmap,
        modelManager: ModelManager,
        targetW: Int = 512,
        targetH: Int = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * 512f).roundToInt().coerceIn(64, 512),
        refineTapX: Float? = null,
        refineTapY: Float? = null,
        refineBox: List<Float>? = null
    ): FloatArray {
        val sig = bitmapSignature(bitmap)
        var baseSubject = subjectFloatCache[sig]?.let { (cw, cached) ->
            val ch = cached.size / cw.coerceAtLeast(1)
            if (cw == targetW && ch == targetH) cached else resampleFloatGridBilinear(cached, cw, ch, targetW, targetH)
        }

        if (baseSubject == null) {
            val scale = min(1f, max(targetW, targetH).toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1))
            val w = (bitmap.width * scale).roundToInt().coerceAtLeast(48)
            val h = (bitmap.height * scale).roundToInt().coerceAtLeast(48)
            val workBmp = if (w != bitmap.width || h != bitmap.height) Bitmap.createScaledBitmap(bitmap, w, h, true) else bitmap
            val workPixels = IntArray(w * h)
            workBmp.getPixels(workPixels, 0, w, 0, 0, w, h)
            if (workBmp !== bitmap) workBmp.recycle()

            val biRefSource = modelManager.resolveModelSource(ModelRegistry.ID_BIREFNET_LITE)
            if (biRefSource !is ModelSource.Missing) {
                val sourceForBiRefNet = downscaleForConstrainedBiRefNet(bitmap, modelManager.context)
                val rawBiRef = OnnxSessionManager.runSequential(
                    modelId = ModelRegistry.ID_BIREFNET_LITE,
                    source = biRefSource,
                    context = modelManager.context
                ) { session ->
                    runBiRefNetInference(session, sourceForBiRefNet, targetW, targetH)
                        ?: run {
                            val fb = computeContinuousAlphaMatteFallback(workPixels, w, h)
                            resampleFloatGridBilinear(fb, w, h, targetW, targetH)
                        }
                }
                // Hairline-preserving edge-guided alpha refinement on target photo grid
                baseSubject = refineHairlineAlpha(bitmap, rawBiRef, targetW, targetH)
                if (sourceForBiRefNet !== bitmap && !sourceForBiRefNet.isRecycled) {
                    sourceForBiRefNet.recycle()
                }
            } else {
                val fb = resampleFloatGridBilinear(
                    computeContinuousAlphaMatteFallback(workPixels, w, h),
                    w, h, targetW, targetH
                )
                // Use bundled MobileSAM + TEED edge detector when optional BiRefNet HD is not installed
                val samSubject = segmentInteractive(bitmap, modelManager, 0.5f, 0.45f)
                val samW = samSubject.width
                val samH = samSubject.height
                val samPx = IntArray(samW * samH)
                samSubject.getPixels(samPx, 0, samW, 0, 0, samW, samH)
                samSubject.recycle()
                val samFloat = FloatArray(samPx.size) { i -> Color.red(samPx[i]) / 255f }
                val samResized = resampleFloatGridBilinear(samFloat, samW, samH, targetW, targetH)
                baseSubject = FloatArray(targetW * targetH) { i ->
                    (0.58f * fb[i] + 0.42f * samResized[i]).coerceIn(0f, 1f)
                }
            }

            if (subjectFloatCache.size > 4) subjectFloatCache.clear()
            subjectFloatCache[sig] = targetW to baseSubject
        }

        if (refineTapX != null && refineTapY != null) {
            val samAlpha = segmentObjectAlpha(
                bitmap = bitmap,
                modelManager = modelManager,
                tapX = refineTapX,
                tapY = refineTapY,
                boxRect = refineBox,
                targetWidth = targetW,
                targetHeight = targetH
            )
            if (samAlpha != null && samAlpha.size == baseSubject.size) {
                return FloatArray(baseSubject.size) { i ->
                    // Intersect MobileSAM instance localization with BiRefNet fine hair boundaries
                    (samAlpha[i] * (0.28f + 0.72f * baseSubject[i])).coerceIn(0f, 1f)
                }
            }
        }
        return baseSubject
    }

    /**
     * Fast cached DepthAnythingV2 normalized depth map (`0.0 = near`, `1.0 = far`)
     * using aspect-preserving multiple-of-14 letterbox resize + un-pad bilinear upscale.
     */
    suspend fun segmentDepthAlpha(
        bitmap: Bitmap,
        modelManager: ModelManager,
        targetWidth: Int = 512,
        targetHeight: Int = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * 512f).roundToInt().coerceIn(64, 512)
    ): FloatArray? {
        if (targetWidth <= 0 || targetHeight <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return null
        val sig = bitmapSignature(bitmap)
        depthFloatCache[sig]?.let { (dw, cached) ->
            val dh = cached.size / dw.coerceAtLeast(1)
            return if (dw == targetWidth && dh == targetHeight) cached else resampleFloatGridBilinear(cached, dw, dh, targetWidth, targetHeight)
        }

        val dw = ((targetWidth.coerceIn(56, 518) / 14).coerceAtLeast(4)) * 14
        val dh = ((targetHeight.coerceIn(56, 518) / 14).coerceAtLeast(4)) * 14

        val computed = OnnxSessionManager.runSequential(
            modelId = ModelRegistry.ID_DEPTH_ANYTHING_V2,
            source = modelManager.resolveModelSource(ModelRegistry.ID_DEPTH_ANYTHING_V2),
            context = modelManager.context
        ) { session ->
            if (session != null) {
                val (tensor, lb) = bitmapToLetterboxNormalizedChw(bitmap, dw, dh)
                val inName = session.inputNames.firstOrNull() ?: "pixel_values"
                val outTensor = session.runTensorWithShape(
                    floatInputs = mapOf(inName to Pair(tensor, longArrayOf(1, 3, dh.toLong(), dw.toLong())))
                )
                val data = outTensor?.data
                val outH = outTensor?.shape?.getOrNull(outTensor.shape.size - 2)?.toInt() ?: dh
                val outW = outTensor?.shape?.lastOrNull()?.toInt() ?: dw
                if (data != null && data.size >= outW * outH) {
                    val normD = normalizeDepthArray(data, outW * outH)
                    return@runSequential unpadAndBilinearUpscale(normD, outW, outH, lb, targetWidth, targetHeight)
                }
            }
            null
        } ?: run {
            val subjectAlpha = segmentSubjectAlpha(bitmap, modelManager, targetWidth, targetHeight)
            estimateDepthFallback(bitmap, subjectAlpha, targetWidth, targetHeight)
        }

        if (depthFloatCache.size > 4) depthFloatCache.clear()
        depthFloatCache[sig] = targetWidth to computed
        return computed
    }

    /**
     * Semantic AI Sky Segmentation powered by SegFormer-B0 ADE20K INT8 (`segformer_b0_ade20k_int8.onnx`),
     * with depth/prior fusion and Fast Guided Filter edge alignment (plus GPU GLSL Fast Guided Filter pass on render).
     */
    suspend fun segmentSkyAlpha(
        bitmap: Bitmap,
        modelManager: ModelManager,
        targetW: Int = 512,
        targetH: Int = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * 512f).roundToInt().coerceIn(64, 512)
    ): FloatArray {
        val sig = bitmapSignature(bitmap)
        skyFloatCache[sig]?.let { (sw, cached) ->
            val sh = cached.size / sw.coerceAtLeast(1)
            return if (sw == targetW && sh == targetH) cached else resampleFloatGridBilinear(cached, sw, sh, targetW, targetH)
        }

        val sfSz = 512
        val neuralSkyProb: FloatArray? = OnnxSessionManager.runSequential(
            modelId = ModelRegistry.ID_SEGFORMER_SKY,
            source = modelManager.resolveModelSource(ModelRegistry.ID_SEGFORMER_SKY),
            context = modelManager.context
        ) { session ->
            if (session == null) return@runSequential null
            val (tensor, lb) = bitmapToLetterboxNormalizedChw(bitmap, sfSz, sfSz)
            val inName = session.inputNames.firstOrNull() ?: "pixel_values"
            val outTensor = session.runTensorWithShape(
                floatInputs = mapOf(inName to Pair(tensor, longArrayOf(1, 3, sfSz.toLong(), sfSz.toLong())))
            ) ?: return@runSequential null
            val extracted = extractSegFormerSkyProbability(outTensor.data, outTensor.shape)
                ?: return@runSequential null
            val (skyProb, outW, outH) = extracted
            unpadAndBilinearUpscale(skyProb, outW, outH, lb, targetW, targetH)
        }

        val sBmp = if (bitmap.width == targetW && bitmap.height == targetH) bitmap else Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val sPx = IntArray(targetW * targetH)
        sBmp.getPixels(sPx, 0, targetW, 0, 0, targetW, targetH)
        if (sBmp !== bitmap) sBmp.recycle()
        val guideLuma = FloatArray(targetW * targetH) { i ->
            val p = sPx[i]
            (0.2126f * Color.red(p) + 0.7152f * Color.green(p) + 0.0722f * Color.blue(p)) / 255f
        }

        val rawSky: FloatArray = if (neuralSkyProb != null && neuralSkyProb.size == targetW * targetH) {
            neuralSkyProb
        } else {
            val subjectAlpha = segmentSubjectAlpha(bitmap, modelManager, targetW, targetH)
            val depthFloat = segmentDepthAlpha(bitmap, modelManager, targetW, targetH)
                ?: estimateDepthFallback(bitmap, subjectAlpha, targetW, targetH)

            val skyPriorMap = com.cleanlr.mask.LiteRTSegmentationHelper.segmentSkyWithPriors(
                sourceBitmap = bitmap,
                outWidth = targetW,
                outHeight = targetH,
                depthMap = depthFloat,
                subjectAlpha = subjectAlpha
            )

            var upperMaxD = 0.72f
            val upperRows = (targetH * 0.55f).toInt().coerceIn(1, targetH)
            for (i in 0 until upperRows * targetW) {
                if (subjectAlpha[i] < 0.35f && depthFloat[i] > upperMaxD) {
                    upperMaxD = depthFloat[i]
                }
            }
            val farLow = (upperMaxD - 0.36f).coerceIn(0.38f, 0.56f)
            val farHigh = (upperMaxD - 0.08f).coerceIn(farLow + 0.14f, 0.88f)

            FloatArray(targetW * targetH) { i ->
                val yNorm = (i / targetW).toFloat() / targetH
                val luma = guideLuma[i]
                val farPlane = smoothStep(farLow, farHigh, depthFloat[i])
                val nonSubj = (1f - subjectAlpha[i] * 1.15f).coerceIn(0f, 1f)
                val prior = skyPriorMap[i]
                val branchGapBoost = if (prior > 0.68f && luma > 0.45f && depthFloat[i] > 0.32f) 0.25f else 0f
                val depthGate = (farPlane + branchGapBoost).coerceIn(0f, 1f)
                val horizonGate = (1f - ((yNorm - 0.76f).coerceAtLeast(0f) * 2.8f)).coerceIn(0f, 1f)
                val rawScore = prior * (0.38f + 0.62f * depthGate) * nonSubj * horizonGate
                ((rawScore - 0.14f) / 0.38f).coerceIn(0f, 1f)
            }
        }

        // Edge-aware guided filter refinement snaps boundaries onto foliage & rooflines cleanly
        val outSky = com.cleanlr.mask.LiteRTSegmentationHelper.fastGuidedFilter(
            guideLuma = guideLuma,
            srcMask = rawSky,
            width = targetW,
            height = targetH,
            radius = 5,
            eps = 0.003f
        )

        if (skyFloatCache.size > 4) skyFloatCache.clear()
        skyFloatCache[sig] = targetW to outSky
        return outSky
    }

    /**
     * Offline multi-person face & upper-body region detector powered by [android.media.FaceDetector].
     * Sorted deterministically left-to-right so `Person 1`, `Person 2`, etc. indices remain stable
     * between UI thumbnail cards, per-person Select People masking, and Library People clustering.
     */
    fun detectPersonRegions(bitmap: Bitmap): List<DetectedPersonRegion> {
        if (bitmap.width < 8 || bitmap.height < 8) return emptyList()
        val sig = bitmapSignature(bitmap)
        detectedPersonsCache[sig]?.let { return it }

        val maxDim = 512f
        val scale = min(1f, maxDim / max(bitmap.width, bitmap.height).coerceAtLeast(1))
        val fdW = ((bitmap.width * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
        val fdH = ((bitmap.height * scale).roundToInt() and 1.inv()).coerceAtLeast(2)

        val regions = mutableListOf<DetectedPersonRegion>()
        runCatching {
            val rgb565 = Bitmap.createBitmap(fdW, fdH, Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(rgb565)
            canvas.drawBitmap(
                bitmap,
                android.graphics.Rect(0, 0, bitmap.width, bitmap.height),
                android.graphics.Rect(0, 0, fdW, fdH),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            )
            val detector = android.media.FaceDetector(fdW, fdH, 8)
            val found = arrayOfNulls<android.media.FaceDetector.Face>(8)
            val count = detector.findFaces(rgb565, found)
            rgb565.recycle()

            val midPt = android.graphics.PointF()
            data class RawFace(
                val cx: Float,
                val cy: Float,
                val rx: Float,
                val ry: Float,
                val conf: Float
            )
            val rawFaces = mutableListOf<RawFace>()
            for (fi in 0 until count) {
                val f = found[fi] ?: continue
                val conf = f.confidence()
                if (conf < 0.26f) continue
                f.getMidPoint(midPt)
                val eyeDist = f.eyesDistance().coerceIn(6f, fdW * 0.45f)
                val rx = (eyeDist * 1.15f).coerceIn(fdW * 0.035f, fdW * 0.40f)
                val ry = (eyeDist * 1.48f).coerceIn(fdH * 0.045f, fdH * 0.45f)
                val fCx = midPt.x.coerceIn(0f, (fdW - 1).toFloat())
                val fCy = (midPt.y + ry * 0.22f).coerceIn(0f, (fdH - 1).toFloat())
                rawFaces.add(RawFace(fCx, fCy, rx, ry, conf))
            }
            rawFaces.sortBy { it.cx }
            rawFaces.forEachIndexed { idx, rf ->
                val fL = ((rf.cx - rf.rx * 1.35f) / fdW).coerceIn(0f, 1f)
                val fT = ((rf.cy - rf.ry * 1.35f) / fdH).coerceIn(0f, 1f)
                val fR = ((rf.cx + rf.rx * 1.35f) / fdW).coerceIn(0f, 1f)
                val fB = ((rf.cy + rf.ry * 1.35f) / fdH).coerceIn(0f, 1f)

                val pL = ((rf.cx - rf.rx * 2.5f) / fdW).coerceIn(0f, 1f)
                val pT = ((rf.cy - rf.ry * 1.5f) / fdH).coerceIn(0f, 1f)
                val pR = ((rf.cx + rf.rx * 2.5f) / fdW).coerceIn(0f, 1f)
                val pB = ((rf.cy + rf.ry * 5.4f) / fdH).coerceIn(0f, 1f)
                regions.add(
                    DetectedPersonRegion(
                        index = idx,
                        leftNorm = pL,
                        topNorm = pT,
                        rightNorm = pR,
                        bottomNorm = pB,
                        faceLeftNorm = fL,
                        faceTopNorm = fT,
                        faceRightNorm = fR,
                        faceBottomNorm = fB,
                        confidence = rf.conf
                    )
                )
            }
        }
        if (detectedPersonsCache.size > 32) detectedPersonsCache.clear()
        detectedPersonsCache[sig] = regions
        return regions
    }

    /**
     * Cached Semantic Person Part Segmentation supporting:
     * "Entire Person", "Face Skin", "Body Skin", "Eyebrows", "Eye Sclera",
     * "Iris & Pupil", "Lips", "Teeth", "Hair", "Facial Hair", "Clothes".
     */
    suspend fun segmentPersonPartAlpha(
        bitmap: Bitmap,
        modelManager: ModelManager,
        part: String,
        targetWidth: Int = 512,
        targetHeight: Int = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * 512f).roundToInt().coerceIn(64, 512),
        personIndex: Int? = null
    ): FloatArray? {
        if (targetWidth <= 0 || targetHeight <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return null
        val sig = bitmapSignature(bitmap)
        val normPart = part.trim().lowercase()
        val key = "${sig}_${normPart}_${personIndex ?: -1}"
        personPartCache[key]?.let { (pw, cached) ->
            val ph = cached.size / pw.coerceAtLeast(1)
            return if (pw == targetWidth && ph == targetHeight) cached else resampleFloatGridBilinear(cached, pw, ph, targetWidth, targetHeight)
        }

        val subjectAlpha = segmentSubjectAlpha(bitmap, modelManager, targetWidth, targetHeight)
        val result = if ((normPart == "entire person" || normPart == "person" || normPart == "all") && personIndex == null) {
            subjectAlpha.copyOf()
        } else {
            val onnxPart = if (personIndex == null) {
                AiExtendedPipelines.inferPortraitPartWithOnnx(
                    context = modelManager.context,
                    bitmap = bitmap,
                    modelManager = modelManager,
                    part = part,
                    targetW = targetWidth,
                    targetH = targetHeight
                )
            } else null
            onnxPart ?: classifyPersonPartFromMatte(bitmap, subjectAlpha, part, targetWidth, targetHeight, personIndex = personIndex)
        }

        if (personPartCache.size > 24) personPartCache.clear()
        personPartCache[key] = targetWidth to result
        return result
    }

    /**
     * Cached Interactive Object Segmentation backed by MobileSAM (`mobilesam_int8.onnx` via [segmentInteractive]).
     */
    suspend fun segmentObjectAlpha(
        bitmap: Bitmap,
        modelManager: ModelManager,
        tapX: Float,
        tapY: Float,
        boxRect: List<Float>? = null,
        targetWidth: Int = 512,
        targetHeight: Int = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * 512f).roundToInt().coerceIn(64, 512)
    ): FloatArray? {
        if (targetWidth <= 0 || targetHeight <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return null
        val sanitizedBox = if (boxRect != null && boxRect.size == 4) {
            val x0 = min(boxRect[0], boxRect[2]).coerceIn(0f, 1f)
            val y0 = min(boxRect[1], boxRect[3]).coerceIn(0f, 1f)
            val x1 = max(boxRect[0], boxRect[2]).coerceIn(0f, 1f)
            val y1 = max(boxRect[1], boxRect[3]).coerceIn(0f, 1f)
            if (x1 - x0 > 0.005f && y1 - y0 > 0.005f) floatArrayOf(x0, y0, x1, y1) else null
        } else null

        val resolvedTapX = if (sanitizedBox != null && tapX !in sanitizedBox[0]..sanitizedBox[2]) {
            (sanitizedBox[0] + sanitizedBox[2]) * 0.5f
        } else tapX.coerceIn(0f, 1f)
        val resolvedTapY = if (sanitizedBox != null && tapY !in sanitizedBox[1]..sanitizedBox[3]) {
            (sanitizedBox[1] + sanitizedBox[3]) * 0.5f
        } else tapY.coerceIn(0f, 1f)

        val sig = bitmapSignature(bitmap)
        val boxTag = sanitizedBox?.joinToString(",") { ((it * 1000f).roundToInt()).toString() } ?: "none"
        val key = "${sig}_${(resolvedTapX * 1000f).roundToInt()}_${(resolvedTapY * 1000f).roundToInt()}_$boxTag"
        objectFloatCache[key]?.let { (ow, cached) ->
            val oh = cached.size / ow.coerceAtLeast(1)
            return if (ow == targetWidth && oh == targetHeight) cached else resampleFloatGridBilinear(cached, ow, oh, targetWidth, targetHeight)
        }

        val maskBmp = segmentInteractive(
            bitmap = bitmap,
            modelManager = modelManager,
            tapNormX = resolvedTapX,
            tapNormY = resolvedTapY,
            boxNorm = sanitizedBox
        )
        val mw = maskBmp.width
        val mh = maskBmp.height
        val px = IntArray(mw * mh)
        maskBmp.getPixels(px, 0, mw, 0, 0, mw, mh)
        if (maskBmp !== bitmap) maskBmp.recycle()

        val rawAlpha = FloatArray(mw * mh) { i -> Color.red(px[i]) / 255f }
        val resampled = if (mw == targetWidth && mh == targetHeight) rawAlpha else resampleFloatGridBilinear(rawAlpha, mw, mh, targetWidth, targetHeight)
        // Hairline-level edge snapping for Select Objects via Fast Guided Filter
        var refined = refineHairlineAlpha(bitmap, resampled, targetWidth, targetHeight)
        // If BiRefNet-Lite hairline subject matte is cached and tap falls on the primary subject,
        // intersect outer silhouette with BiRefNet fine hair strands for studio-grade precision
        val cachedSub = subjectFloatCache[sig]
        if (cachedSub != null) {
            val (sw, sAlpha) = cachedSub
            val sh = sAlpha.size / sw.coerceAtLeast(1)
            val subjGrid = if (sw == targetWidth && sh == targetHeight) sAlpha else resampleFloatGridBilinear(sAlpha, sw, sh, targetWidth, targetHeight)
            val seedX = (resolvedTapX * (targetWidth - 1)).roundToInt().coerceIn(0, targetWidth - 1)
            val seedY = (resolvedTapY * (targetHeight - 1)).roundToInt().coerceIn(0, targetHeight - 1)
            if (subjGrid[seedY * targetWidth + seedX] > 0.45f) {
                refined = FloatArray(targetWidth * targetHeight) { i ->
                    val o = refined[i]
                    val s = subjGrid[i]
                    if (o > 0.15f) (o * 0.35f + min(o, s) * 0.65f).coerceIn(0f, 1f) else (o * s).coerceIn(0f, 1f)
                }
            }
        }
        if (objectFloatCache.size > 16) objectFloatCache.clear()
        objectFloatCache[key] = targetWidth to refined
        return refined
    }

    /**
     * Pure algorithmic person-part classifier operating on an existing subject matte + RGB bitmap.
     * Supports all 11 Lightroom People mask categories.
     */
    fun classifyPersonPartFromMatte(
        bitmap: Bitmap,
        subjectAlpha: FloatArray,
        part: String,
        width: Int,
        height: Int,
        personIndex: Int? = null
    ): FloatArray {
        val total = width * height
        if (total <= 0 || subjectAlpha.size != total) return FloatArray(total.coerceAtLeast(0))
        val normPart = part.trim().lowercase()
        val isEntirePerson = normPart == "entire person" || normPart == "person" || normPart == "all"
        if (isEntirePerson && personIndex == null) {
            return subjectAlpha.copyOf()
        }

        val workBmp = if (bitmap.width == width && bitmap.height == height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
        val pixels = IntArray(total)
        workBmp.getPixels(pixels, 0, width, 0, 0, width, height)
        if (workBmp !== bitmap) workBmp.recycle()

        // 1. Compute subject bounding box & per-pixel skin/luma/YCbCr/HSV attributes
        var subjMinX = width - 1
        var subjMaxX = 0
        var subjMinY = height - 1
        var subjMaxY = 0
        var subjAny = false

        val luma = FloatArray(total)
        val sat = FloatArray(total)
        val skinProb = FloatArray(total)
        val crMinusCb = FloatArray(total)
        val redExcess = FloatArray(total)
        val hsv = FloatArray(3)

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                val a = subjectAlpha[idx]
                if (a > 0.30f) {
                    subjAny = true
                    if (x < subjMinX) subjMinX = x
                    if (x > subjMaxX) subjMaxX = x
                    if (y < subjMinY) subjMinY = y
                    if (y > subjMaxY) subjMaxY = y
                }
                val p = pixels[idx]
                val r = Color.red(p).toFloat()
                val g = Color.green(p).toFloat()
                val b = Color.blue(p).toFloat()
                val rN = r / 255f
                val gN = g / 255f
                val bN = b / 255f
                luma[idx] = 0.2126f * rN + 0.7152f * gN + 0.0722f * bN
                Color.colorToHSV(p, hsv)
                sat[idx] = hsv[1]

                // YCbCr skin ellipsoid (covers light, olive, brown, and deep skin tones smoothly)
                val cb = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
                val cr = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
                crMinusCb[idx] = cr - cb
                redExcess[idx] = rN - (gN + bN) * 0.5f

                val dCb = (cb - 103f) / 26f
                val dCr = (cr - 152f) / 24f
                val ycbcrScore = exp(-0.5f * (dCb * dCb + dCr * dCr))
                val warmRule = if (rN >= bN * 0.90f && luma[idx] in 0.08f..0.95f) 1f else 0.25f
                skinProb[idx] = (ycbcrScore * warmRule).coerceIn(0f, 1f)
            }
        }

        if (!subjAny) {
            subjMinX = (width * 0.2f).toInt()
            subjMaxX = (width * 0.8f).toInt()
            subjMinY = (height * 0.1f).toInt()
            subjMaxY = (height * 0.95f).toInt()
        }
        val subjW = (subjMaxX - subjMinX + 1).coerceAtLeast(width / 6)
        val subjH = (subjMaxY - subjMinY + 1).coerceAtLeast(height / 6)

        // 2. Multi-Person Face Landmark Detection using Android FaceDetector (up to 8 faces)
        data class PersonFaceAnchor(
            val cx: Float,
            val cy: Float,
            val rx: Float,
            val ry: Float,
            val eyeMidX: Float,
            val eyeMidY: Float,
            val eyeHalfDist: Float,
            val hasExactLandmarks: Boolean,
            val baseFaceLuma: Float,
            val baseFaceCrCb: Float
        )

        val rawAnchors = mutableListOf<PersonFaceAnchor>()
        runCatching {
            val fdW = (width and 1.inv()).coerceAtLeast(2)
            val fdH = (height and 1.inv()).coerceAtLeast(2)
            if (fdW <= width && fdH <= height) {
                val rgb565 = Bitmap.createBitmap(fdW, fdH, Bitmap.Config.RGB_565)
                rgb565.setPixels(pixels, 0, width, 0, 0, fdW, fdH)
                val detector = android.media.FaceDetector(fdW, fdH, 8)
            val found = arrayOfNulls<android.media.FaceDetector.Face>(8)
            val count = detector.findFaces(rgb565, found)
            rgb565.recycle()
            val midPt = android.graphics.PointF()
            for (fi in 0 until count) {
                val f = found[fi] ?: continue
                if (f.confidence() < 0.28f) continue
                f.getMidPoint(midPt)
                val eyeDist = f.eyesDistance().coerceIn(8f, width * 0.45f)
                val rx = (eyeDist * 1.15f).coerceIn(width * 0.04f, width * 0.40f)
                val ry = (eyeDist * 1.48f).coerceIn(height * 0.05f, height * 0.45f)
                // Eye midpoint sits ~22% above face oval center
                val fCx = midPt.x.coerceIn(0f, (width - 1).toFloat())
                val fCy = (midPt.y + ry * 0.22f).coerceIn(0f, (height - 1).toFloat())
                rawAnchors.add(
                    PersonFaceAnchor(
                        cx = fCx,
                        cy = fCy,
                        rx = rx,
                        ry = ry,
                        eyeMidX = fCx,
                        eyeMidY = midPt.y,
                        eyeHalfDist = eyeDist * 0.5f,
                        hasExactLandmarks = true,
                        baseFaceLuma = 0.52f,
                        baseFaceCrCb = 44f
                    )
                )
            }
            }
        }

        // Fallback / side-profile skin-cluster scanner if FaceDetector finds no frontal faces
        if (rawAnchors.isEmpty()) {
            val upperLimitY = (subjMinY + (subjH * 0.62f).toInt()).coerceIn(subjMinY + 1, subjMaxY + 1)
            val colsSplit = 3
            val colSpan = (subjW / colsSplit).coerceAtLeast(1)
            for (band in 0 until colsSplit) {
                val bx0 = (subjMinX + band * colSpan).coerceIn(0, width - 1)
                val bx1 = if (band == colsSplit - 1) subjMaxX else (bx0 + colSpan - 1).coerceAtMost(subjMaxX)
                var sumW = 0.0; var sumX = 0.0; var sumY = 0.0
                for (y in subjMinY until upperLimitY) {
                    val row = y * width
                    for (x in bx0..bx1) {
                        val idx = row + x
                        val w = (subjectAlpha[idx] * skinProb[idx]).toDouble()
                        if (w > 0.24) { sumW += w; sumX += x * w; sumY += y * w }
                    }
                }
                if (sumW > 18.0) {
                    val fCx = (sumX / sumW).toFloat()
                    val fCy = (sumY / sumW).toFloat()
                    var varX = 0.0; var varY = 0.0
                    for (y in subjMinY until upperLimitY) {
                        val row = y * width
                        for (x in bx0..bx1) {
                            val idx = row + x
                            val w = (subjectAlpha[idx] * skinProb[idx]).toDouble()
                            if (w > 0.24) { varX += (x - fCx) * (x - fCx) * w; varY += (y - fCy) * (y - fCy) * w }
                        }
                    }
                    val fRx = (sqrt(varX / sumW).toFloat() * 1.65f).coerceIn(subjW * 0.12f, subjW * 0.42f)
                    val fRy = (sqrt(varY / sumW).toFloat() * 1.65f).coerceIn(subjH * 0.10f, subjH * 0.38f)
                    // Avoid duplicate close anchors across horizontal split boundaries
                    val tooClose = rawAnchors.any { hypot(it.cx - fCx, it.cy - fCy) < minOf(it.rx, fRx) * 1.1f }
                    if (!tooClose) {
                        rawAnchors.add(
                            PersonFaceAnchor(
                                cx = fCx,
                                cy = fCy,
                                rx = fRx,
                                ry = fRy,
                                eyeMidX = fCx,
                                eyeMidY = fCy - fRy * 0.22f,
                                eyeHalfDist = fRx * 0.36f,
                                hasExactLandmarks = false,
                                baseFaceLuma = 0.52f,
                                baseFaceCrCb = 44f
                            )
                        )
                    }
                }
            }
            if (rawAnchors.isEmpty()) {
                val fCx = (subjMinX + subjMaxX) * 0.5f
                val fCy = subjMinY + subjH * 0.22f
                val fRx = subjW * 0.26f
                val fRy = subjH * 0.17f
                rawAnchors.add(
                    PersonFaceAnchor(
                        cx = fCx, cy = fCy, rx = fRx, ry = fRy,
                        eyeMidX = fCx, eyeMidY = fCy - fRy * 0.22f, eyeHalfDist = fRx * 0.36f,
                        hasExactLandmarks = false, baseFaceLuma = 0.52f, baseFaceCrCb = 44f
                    )
                )
            }
        }

        // Compute baseline skin luma & redness per detected face anchor, sorted left-to-right
        rawAnchors.sortBy { it.cx }
        val anchors = rawAnchors.map { a ->
            var faceLumaSum = 0f; var faceCrCbSum = 0f; var faceSamples = 0
            val yStart = (a.cy - a.ry * 1.1f).toInt().coerceIn(0, height - 1)
            val yEnd = (a.cy + a.ry * 1.1f).toInt().coerceIn(0, height - 1)
            val xStart = (a.cx - a.rx * 1.1f).toInt().coerceIn(0, width - 1)
            val xEnd = (a.cx + a.rx * 1.1f).toInt().coerceIn(0, width - 1)
            for (y in yStart..yEnd) {
                val fy = (y - a.cy) / a.ry
                val row = y * width
                for (x in xStart..xEnd) {
                    val fx = (x - a.cx) / a.rx
                    if (fx * fx + fy * fy > 1.0f) continue
                    val idx = row + x
                    if (subjectAlpha[idx] > 0.45f && skinProb[idx] > 0.45f) {
                        faceLumaSum += luma[idx]
                        faceCrCbSum += crMinusCb[idx]
                        faceSamples++
                    }
                }
            }
            a.copy(
                baseFaceLuma = if (faceSamples > 4) (faceLumaSum / faceSamples).coerceIn(0.18f, 0.85f) else 0.52f,
                baseFaceCrCb = if (faceSamples > 4) faceCrCbSum / faceSamples else 44f
            )
        }

        if (personIndex != null && personIndex !in anchors.indices) {
            return FloatArray(total)
        }
        val activeAnchors = if (personIndex != null) listOf(anchors[personIndex]) else anchors

        fun personRegionGate(px: Int, py: Int, target: PersonFaceAnchor): Float {
            if (anchors.size <= 1) return 1f
            fun bodyDist(a: PersonFaceAnchor): Float {
                val dx = (px - a.cx) / (a.rx * 2.1f).coerceAtLeast(4f)
                val dy = ((py - (a.cy + a.ry * 1.6f)) * 0.45f) / (a.ry * 3.2f).coerceAtLeast(4f)
                return hypot(dx, dy)
            }
            val dTarget = bodyDist(target)
            var minOther = Float.MAX_VALUE
            for (other in anchors) {
                if (other === target) continue
                val d = bodyDist(other)
                if (d < minOther) minOther = d
            }
            return smoothStep(-0.18f, 0.22f, minOther - dTarget)
        }

        val rawOut = FloatArray(total)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                val subj = subjectAlpha[idx]
                if (subj <= 0.02f) continue

                val lum = luma[idx]
                val s = sat[idx]
                val sp = skinProb[idx]

                var bestScore = 0f
                for (a in activeAnchors) {
                    val pGate = if (personIndex != null) personRegionGate(x, y, a) else 1f
                    if (pGate <= 0.01f) continue
                    if (isEntirePerson) {
                        val sEntire = subj * pGate
                        if (sEntire > bestScore) bestScore = sEntire
                        continue
                    }
                    val fx = (x - a.cx) / a.rx
                    val fy = (y - a.cy) / a.ry
                    val absFx = abs(fx)
                    val faceEllipseDist = hypot(fx / 1.12f, fy / 1.22f)
                    val faceGate = 1f - smoothStep(0.78f, 1.15f, faceEllipseDist)

                    // Exact inter-ocular eye geometry when FaceDetector landmarks exist
                    val eyeGate: Float
                    val browGate: Float
                    val irisXDist: Float
                    val irisYDist: Float
                    if (a.hasExactLandmarks) {
                        val halfD = a.eyeHalfDist.coerceAtLeast(3f)
                        val dLeft = hypot((x - (a.eyeMidX - halfD)) / (halfD * 0.55f), (y - a.eyeMidY) / (halfD * 0.34f))
                        val dRight = hypot((x - (a.eyeMidX + halfD)) / (halfD * 0.55f), (y - a.eyeMidY) / (halfD * 0.34f))
                        val minEyeD = minOf(dLeft, dRight)
                        eyeGate = 1f - smoothStep(0.55f, 1.05f, minEyeD)

                        val browY = a.eyeMidY - halfD * 0.34f
                        val bLeft = hypot((x - (a.eyeMidX - halfD)) / (halfD * 0.65f), (y - browY) / (halfD * 0.24f))
                        val bRight = hypot((x - (a.eyeMidX + halfD)) / (halfD * 0.65f), (y - browY) / (halfD * 0.24f))
                        browGate = 1f - smoothStep(0.55f, 1.10f, minOf(bLeft, bRight))

                        irisXDist = minOf(abs(x - (a.eyeMidX - halfD)), abs(x - (a.eyeMidX + halfD))) / (halfD * 0.32f)
                        irisYDist = abs(y - a.eyeMidY) / (halfD * 0.26f)
                    } else {
                        val eyeBandY = smoothStep(-0.36f, -0.22f, fy) * (1f - smoothStep(0.02f, 0.16f, fy))
                        val eyeHoriz = smoothStep(0.12f, 0.22f, absFx) * (1f - smoothStep(0.54f, 0.70f, absFx))
                        eyeGate = eyeBandY * eyeHoriz
                        val browY = smoothStep(-0.62f, -0.45f, fy) * (1f - smoothStep(-0.18f, -0.04f, fy))
                        val browX = smoothStep(0.12f, 0.22f, absFx) * (1f - smoothStep(0.58f, 0.74f, absFx))
                        browGate = browY * browX
                        irisXDist = abs(absFx - 0.36f) / 0.14f
                        irisYDist = abs(fy + 0.16f) / 0.16f
                    }

                    val lipRedness = smoothStep(a.baseFaceCrCb + 6f, a.baseFaceCrCb + 26f, crMinusCb[idx])
                        .coerceAtLeast(smoothStep(0.08f, 0.22f, redExcess[idx]))
                    val lipGate = if (a.hasExactLandmarks) {
                        val mouthCy = a.eyeMidY + a.eyeHalfDist * 1.15f
                        val dm = hypot((x - a.eyeMidX) / (a.eyeHalfDist * 0.72f), (y - mouthCy) / (a.eyeHalfDist * 0.42f))
                        1f - smoothStep(0.65f, 1.15f, dm)
                    } else {
                        (1f - smoothStep(0.28f, 0.50f, absFx)) *
                            smoothStep(0.14f, 0.28f, fy) * (1f - smoothStep(0.56f, 0.76f, fy))
                    }
                    val lipProb = (lipGate * lipRedness * (1f - smoothStep(0.76f, 0.92f, lum))).coerceIn(0f, 1f)

                    val score = when (normPart) {
                        "face skin" -> {
                            val notHairOrEye = (1f - eyeGate * 0.7f * (1f - sp)) * (1f - lipProb * 0.85f)
                            subj * sp * faceGate * notHairOrEye
                        }
                        "body skin" -> {
                            val outsideFace = smoothStep(0.88f, 1.20f, faceEllipseDist)
                            val lowerOrNeck = smoothStep(0.70f, 1.05f, fy).coerceAtLeast(outsideFace)
                            subj * sp * lowerOrNeck * pGate
                        }
                        "eyebrows" -> {
                            val darkHair = 1f - smoothStep(a.baseFaceLuma * 0.55f, a.baseFaceLuma * 0.88f, lum)
                            subj * browGate * darkHair * (1f - sp * 0.65f)
                        }
                        "eye sclera" -> {
                            val brightWhite = smoothStep(maxOf(0.50f, a.baseFaceLuma * 1.02f), maxOf(0.68f, a.baseFaceLuma * 1.25f), lum)
                            val neutralWhite = 1f - smoothStep(0.14f, 0.30f, s)
                            subj * eyeGate * brightWhite * neutralWhite
                        }
                        "iris & pupil", "iris and pupil", "iris", "eyes" -> {
                            val irisDist = hypot(irisXDist, irisYDist)
                            val irisLoc = 1f - smoothStep(0.55f, 1.05f, irisDist)
                            val darkIris = 1f - smoothStep(a.baseFaceLuma * 0.42f, a.baseFaceLuma * 0.78f, lum)
                            subj * irisLoc * darkIris * (1f - sp * 0.50f)
                        }
                        "lips" -> {
                            subj * lipProb
                        }
                        "teeth" -> {
                            val teethGate = if (a.hasExactLandmarks) {
                                val mouthCy = a.eyeMidY + a.eyeHalfDist * 1.15f
                                val dm = hypot((x - a.eyeMidX) / (a.eyeHalfDist * 0.55f), (y - mouthCy) / (a.eyeHalfDist * 0.28f))
                                1f - smoothStep(0.55f, 1.05f, dm)
                            } else {
                                (1f - smoothStep(0.22f, 0.38f, absFx)) *
                                    smoothStep(0.24f, 0.36f, fy) * (1f - smoothStep(0.52f, 0.68f, fy))
                            }
                            val brightWhite = smoothStep(maxOf(0.54f, a.baseFaceLuma * 1.04f), maxOf(0.72f, a.baseFaceLuma * 1.28f), lum)
                            val lowSat = 1f - smoothStep(0.15f, 0.32f, s)
                            subj * teethGate * brightWhite * lowSat
                        }
                        "hair" -> {
                            val crownGate = (1f - smoothStep(0.15f, 0.68f, fy)) * (1f - smoothStep(1.25f, 1.75f, absFx))
                            val upperHead = if (y <= a.cy + a.ry * 0.35f) 1f else (1f - smoothStep(0.35f, 0.70f, fy))
                            val nonSkin = 1f - smoothStep(0.28f, 0.55f, sp)
                            val notEyeWhite = 1f - (eyeGate * (1f - smoothStep(0.22f, 0.36f, s)) * smoothStep(0.65f, 0.85f, lum))
                            subj * crownGate * upperHead * nonSkin * notEyeWhite
                        }
                        "facial hair" -> {
                            val beardGate = (1f - smoothStep(0.62f, 0.92f, absFx)) *
                                smoothStep(0.05f, 0.25f, fy) * (1f - smoothStep(0.95f, 1.22f, fy))
                            val darkHair = 1f - smoothStep(a.baseFaceLuma * 0.52f, a.baseFaceLuma * 0.82f, lum)
                            val lowRed = 1f - lipProb
                            val nonSkin = 1f - smoothStep(0.28f, 0.58f, sp)
                            subj * beardGate * darkHair * lowRed * nonSkin
                        }
                        "clothes", "clothing" -> {
                            val torsoGate = smoothStep(0.65f, 1.15f, fy).coerceAtLeast(smoothStep(1.25f, 1.65f, absFx))
                            val nonSkin = 1f - smoothStep(0.32f, 0.62f, sp)
                            subj * torsoGate * nonSkin * pGate
                        }
                        else -> subj
                    }
                    if (score > bestScore) bestScore = score
                }
                rawOut[idx] = bestScore.coerceIn(0f, 1f)
            }
        }

        // Gentle 3x3 tent filter to eliminate hard pixel edges on small facial regions
        val smoothed = rawOut.copyOf()
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val avg = rawOut[idx] * 0.4f +
                    (rawOut[idx - 1] + rawOut[idx + 1] + rawOut[idx - width] + rawOut[idx + width]) * 0.1f +
                    (rawOut[idx - width - 1] + rawOut[idx - width + 1] + rawOut[idx + width - 1] + rawOut[idx + width + 1]) * 0.05f
                smoothed[idx] = (avg * subjectAlpha[idx].coerceIn(0f, 1f)).coerceIn(0f, 1f)
            }
        }
        return smoothed
    }

    /**
     * Pure algorithmic interactive object segmentation fallback (color affinity + spatial + optional box gate).
     */
    fun segmentObjectFallback(
        bitmap: Bitmap,
        tapX: Float,
        tapY: Float,
        boxRect: List<Float>?,
        targetWidth: Int,
        targetHeight: Int
    ): FloatArray {
        val total = targetWidth * targetHeight
        if (total <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return FloatArray(total.coerceAtLeast(0))
        val scaled = if (bitmap.width == targetWidth && bitmap.height == targetHeight) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        }
        val pixels = IntArray(total)
        scaled.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
        if (scaled !== bitmap) scaled.recycle()

        val boxNorm = if (boxRect != null && boxRect.size == 4) {
            val x0 = min(boxRect[0], boxRect[2]).coerceIn(0f, 1f)
            val y0 = min(boxRect[1], boxRect[3]).coerceIn(0f, 1f)
            val x1 = max(boxRect[0], boxRect[2]).coerceIn(0f, 1f)
            val y1 = max(boxRect[1], boxRect[3]).coerceIn(0f, 1f)
            if (x1 - x0 > 0.005f && y1 - y0 > 0.005f) floatArrayOf(x0, y0, x1, y1) else null
        } else null

        val rTapX = if (boxNorm != null && tapX !in boxNorm[0]..boxNorm[2]) (boxNorm[0] + boxNorm[2]) * 0.5f else tapX.coerceIn(0f, 1f)
        val rTapY = if (boxNorm != null && tapY !in boxNorm[1]..boxNorm[3]) (boxNorm[1] + boxNorm[3]) * 0.5f else tapY.coerceIn(0f, 1f)

        val sx = (rTapX * (targetWidth - 1)).toInt().coerceIn(0, targetWidth - 1)
        val sy = (rTapY * (targetHeight - 1)).toInt().coerceIn(0, targetHeight - 1)
        val seedColor = pixels[sy * targetWidth + sx]
        val sr = Color.red(seedColor).toFloat()
        val sg = Color.green(seedColor).toFloat()
        val sb = Color.blue(seedColor).toFloat()

        val mask = FloatArray(total)
        val maxDist = hypot(targetWidth.toFloat(), targetHeight.toFloat()) * 0.42f
        for (y in 0 until targetHeight) {
            val ny = y.toFloat() / targetHeight
            val row = y * targetWidth
            for (x in 0 until targetWidth) {
                if (boxNorm != null) {
                    val nx = x.toFloat() / targetWidth
                    if (nx !in boxNorm[0]..boxNorm[2] || ny !in boxNorm[1]..boxNorm[3]) continue
                }
                val idx = row + x
                val p = pixels[idx]
                val dc = sqrt(
                    (Color.red(p) - sr).pow(2) +
                        (Color.green(p) - sg).pow(2) +
                        (Color.blue(p) - sb).pow(2)
                ) / 441.67f
                val ds = hypot((x - sx).toFloat(), (y - sy).toFloat()) / maxDist
                val score = exp(-(dc * dc) / 0.055f) * exp(-(ds * ds) / 0.85f)
                mask[idx] = ((score - 0.18f) / 0.45f).coerceIn(0f, 1f)
            }
        }
        return mask
    }

    /**
     * Pure algorithmic ground-plane-aware depth estimation fallback (`0.0 = near`, `1.0 = far`).
     */
    fun estimateDepthFallback(
        bitmap: Bitmap,
        subjectAlpha: FloatArray?,
        targetWidth: Int,
        targetHeight: Int
    ): FloatArray {
        val total = targetWidth * targetHeight
        if (total <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return FloatArray(total.coerceAtLeast(0))
        val scaled = if (bitmap.width == targetWidth && bitmap.height == targetHeight) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        }
        val px = IntArray(total)
        scaled.getPixels(px, 0, targetWidth, 0, 0, targetWidth, targetHeight)
        if (scaled !== bitmap) scaled.recycle()

        val alpha = if (subjectAlpha != null && subjectAlpha.size == total) {
            subjectAlpha
        } else {
            computeContinuousAlphaMatteFallback(px, targetWidth, targetHeight)
        }
        return computeGroundPlaneAwareDepthFallback(px, alpha, targetWidth, targetHeight)
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val span = (edge1 - edge0).coerceAtLeast(1e-5f)
        val t = ((x - edge0) / span).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun sampleDepthAt(pack: OpticalBlurPack, normX: Float, normY: Float): Float {
        val bmp = pack.depthMap16Bit
        val x = (normX.coerceIn(0f, 1f) * (bmp.width - 1)).toInt()
        val y = (normY.coerceIn(0f, 1f) * (bmp.height - 1)).toInt()
        val p = bmp.getPixel(x, y)
        return ((Color.red(p) shl 8) or Color.green(p)).toFloat() / 65535f
    }

    fun computeDepthHistogramBins(depthMap16Bit: Bitmap, numBins: Int = 28): FloatArray {
        val bins = FloatArray(numBins)
        val w = depthMap16Bit.width
        val h = depthMap16Bit.height
        val px = IntArray(w * h)
        depthMap16Bit.getPixels(px, 0, w, 0, 0, w, h)
        for (p in px) {
            val z = ((Color.red(p) shl 8) or Color.green(p)).toFloat() / 65535f
            val b = (z * (numBins - 1)).roundToInt().coerceIn(0, numBins - 1)
            bins[b] += 1f
        }
        val mx = bins.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        for (i in bins.indices) bins[i] = (bins[i] / mx).coerceIn(0.03f, 1f)
        return bins
    }

    fun paintDepthRefinement(
        pack: OpticalBlurPack,
        normX: Float,
        normY: Float,
        radiusNorm: Float,
        feather: Float,
        flow: Float,
        targetDepthZ: Float,
        isFocusBrush: Boolean = targetDepthZ > 0.35f,
        sourceBitmap: Bitmap? = null,
        autoMask: Boolean = false
    ): OpticalBlurPack {
        val oldDepth = pack.depthMap16Bit
        val oldAlpha = pack.alphaMatte
        val w = oldDepth.width
        val h = oldDepth.height
        val px = IntArray(w * h)
        oldDepth.getPixels(px, 0, w, 0, 0, w, h)

        val alphaPx = IntArray(w * h)
        val sameAlphaDims = (oldAlpha.width == w && oldAlpha.height == h)
        if (sameAlphaDims) {
            oldAlpha.getPixels(alphaPx, 0, w, 0, 0, w, h)
        } else {
            val scaledAlpha = Bitmap.createScaledBitmap(oldAlpha, w, h, true)
            scaledAlpha.getPixels(alphaPx, 0, w, 0, 0, w, h)
            if (scaledAlpha !== oldAlpha) scaledAlpha.recycle()
        }

        val srcPx: IntArray? = if (autoMask && sourceBitmap != null) {
            val scaled = if (sourceBitmap.width == w && sourceBitmap.height == h) sourceBitmap
            else Bitmap.createScaledBitmap(sourceBitmap, w, h, true)
            IntArray(w * h).also {
                scaled.getPixels(it, 0, w, 0, 0, w, h)
                if (scaled !== sourceBitmap) scaled.recycle()
            }
        } else null
        val seedColor = if (srcPx != null) {
            val sx = (normX * (w - 1)).roundToInt().coerceIn(0, w - 1)
            val sy = (normY * (h - 1)).roundToInt().coerceIn(0, h - 1)
            srcPx[sy * w + sx]
        } else 0
        val seedR = Color.red(seedColor)
        val seedG = Color.green(seedColor)
        val seedB = Color.blue(seedColor)

        val cx = normX * w
        val cy = normY * h
        val rPx = (radiusNorm * max(w, h)).coerceAtLeast(6f)
        val innerR = rPx * (1f - (feather / 100f).coerceIn(0.05f, 0.95f))
        val flowAlpha = (flow / 100f).coerceIn(0.08f, 1f) * 0.85f
        val targetAlphaByte = if (isFocusBrush) 255f else 0f
        val x0 = max(0, (cx - rPx).toInt())
        val x1 = min(w - 1, (cx + rPx).toInt())
        val y0 = max(0, (cy - rPx).toInt())
        val y1 = min(h - 1, (cy + rPx).toInt())

        for (y in y0..y1) {
            val row = y * w
            for (x in x0..x1) {
                val dist = hypot(x - cx, y - cy)
                if (dist > rPx) continue
                val falloff = if (dist <= innerR) 1f else (1f - (dist - innerR) / (rPx - innerR).coerceAtLeast(1f)).coerceIn(0f, 1f)
                val edgeGate = if (srcPx != null) {
                    val p = srcPx[row + x]
                    val cDist = (abs(Color.red(p) - seedR) + abs(Color.green(p) - seedG) + abs(Color.blue(p) - seedB)) / (3f * 255f)
                    (1f - ((cDist - 0.08f) / 0.16f)).coerceIn(0.08f, 1f)
                } else 1f
                val blend = (falloff * falloff * (3f - 2f * falloff) * flowAlpha * edgeGate).coerceIn(0f, 1f)
                val oldZ = ((Color.red(px[row + x]) shl 8) or Color.green(px[row + x])) / 65535f
                val newZ = (oldZ * (1f - blend) + targetDepthZ * blend).coerceIn(0.04f, 1f)
                val v16 = (newZ * 65535f).roundToInt().coerceIn(0, 65535)
                val hi = (v16 shr 8) and 0xFF
                val lo = v16 and 0xFF
                px[row + x] = Color.argb(255, hi, lo, hi)

                val curAlpha = Color.red(alphaPx[row + x]).toFloat()
                val newAlpha = (curAlpha * (1f - blend) + targetAlphaByte * blend).roundToInt().coerceIn(0, 255)
                alphaPx[row + x] = Color.argb(255, newAlpha, newAlpha, newAlpha)
            }
        }
        val newDepthBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
        val newAlphaBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(alphaPx, 0, w, 0, 0, w, h)
        }
        return pack.copy(depthMap16Bit = newDepthBmp, alphaMatte = newAlphaBmp)
    }

    data class OpticalBlurPack(
        val decontaminatedForeground: Bitmap,
        val cleanBackgroundPlate: Bitmap,
        val alphaMatte: Bitmap,          // 8-bit continuous alpha encoded in R/G/B (0..255)
        val depthMap16Bit: Bitmap,       // 16-bit depth packed in R (high byte) + G (low byte)
        val focalPlaneDepthS: Float,     // Sampled at subject anchor (feet/eyes)
        val subjectNoiseSigma: Float,    // High-frequency luminance noise variance measured on subject
        val usedNativeOnnxModels: List<String>
    )

    data class ExpandTile(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    )

    data class ExpandOutput(
        val bitmap: Bitmap,
        val usedNativeOnnx: Boolean,
        val tilesProcessed: Int,
        val matchedGrainSigma: Float,
        val delegateName: String
    )

    private data class CachedSam21Embeddings(
        val signature: String,
        val lb: LetterboxTransform,
        val emb0: Pair<FloatArray, LongArray>,
        val emb1: Pair<FloatArray, LongArray>,
        val emb2: Pair<FloatArray, LongArray>
    )

    @Volatile
    private var lastSam21Embeddings: CachedSam21Embeddings? = null

    /**
     * Stage 1 (SAM 2.1 Tiny): Interactive Tap / Box Segmentation backed by bundled `mobilesam_int8.onnx`
     * encoder + `mobilesam_decoder_fp16.onnx` prompt/mask decoder (strictly sequential RAM discipline),
     * with automatic 3x3 prototype + connected-component fallback when decoder weights are not yet present.
     */
    suspend fun segmentInteractive(
        bitmap: Bitmap,
        modelManager: ModelManager,
        tapNormX: Float,
        tapNormY: Float,
        boxNorm: FloatArray? = null
    ): Bitmap {
        val w = 256
        val h = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * w).roundToInt().coerceIn(64, 384)
        val sig = bitmapSignature(bitmap)
        val samSz = 1024

        // Step A: Run or reuse cached SAM 2.1 Tiny 3-scale pyramid embeddings (`mobilesam_int8.onnx`)
        var cached = lastSam21Embeddings?.takeIf { it.signature == sig }
        if (cached == null) {
            val encoderSource = modelManager.resolveModelSource(ModelRegistry.ID_MOBILESAM)
            if (encoderSource !is ModelSource.Missing) {
                cached = SequentialOnnxRunner.runSequential(
                    modelId = ModelRegistry.ID_MOBILESAM,
                    source = encoderSource,
                    context = modelManager.context
                ) { session ->
                    if (session == null) return@runSequential null
                    val (inputTensor, lb) = bitmapToLetterboxNormalizedChw(bitmap, samSz, samSz)
                    val inName = session.inputNames.firstOrNull() ?: "pixel_values"
                    val outputs = session.runAllOutputsWithShapes(
                        floatInputs = mapOf(inName to Pair(inputTensor, longArrayOf(1, 3, samSz.toLong(), samSz.toLong())))
                    )
                    val e0 = outputs["image_embeddings.0"] ?: outputs.values.elementAtOrNull(0)
                    val e1 = outputs["image_embeddings.1"] ?: outputs.values.elementAtOrNull(1)
                    val e2 = outputs["image_embeddings.2"] ?: outputs.values.elementAtOrNull(2)
                    if (e0 != null && e1 != null && e2 != null) {
                        CachedSam21Embeddings(
                            signature = sig,
                            lb = lb,
                            emb0 = e0.data to e0.shape,
                            emb1 = e1.data to e1.shape,
                            emb2 = e2.data to e2.shape
                        )
                    } else null
                }
                if (cached != null) lastSam21Embeddings = cached
            }
        }

        // Step B: If SAM 2.1 Tiny Prompt/Mask Decoder (`mobilesam_decoder_fp16.onnx`) is bundled/present,
        // run full native prompt-conditioned decoding -> pick highest-IoU mask of 3 candidates -> sigmoid
        val decoderSource = modelManager.resolveModelSource(ModelRegistry.ID_MOBILESAM_DECODER)
        if (cached != null && decoderSource !is ModelSource.Missing) {
            val decodedMask: FloatArray? = SequentialOnnxRunner.runSequential(
                modelId = ModelRegistry.ID_MOBILESAM_DECODER,
                source = decoderSource,
                context = modelManager.context
            ) { decSession ->
                if (decSession == null) return@runSequential null
                val (tapLbX, tapLbY) = cached.lb.imageNormToDstNorm(tapNormX, tapNormY)
                val px = tapLbX * samSz
                val py = tapLbY * samSz

                val floatInputs = LinkedHashMap<String, Pair<FloatArray, LongArray>>()
                val longInputs = LinkedHashMap<String, Pair<LongArray, LongArray>>()
                val inNames = decSession.inputNames

                if ("image_embeddings.0" in inNames) floatInputs["image_embeddings.0"] = cached.emb0
                if ("image_embeddings.1" in inNames) floatInputs["image_embeddings.1"] = cached.emb1
                if ("image_embeddings.2" in inNames) floatInputs["image_embeddings.2"] = cached.emb2

                if (boxNorm != null && boxNorm.size == 4) {
                    val (bx0, by0) = cached.lb.imageNormToDstNorm(boxNorm[0], boxNorm[1])
                    val (bx1, by1) = cached.lb.imageNormToDstNorm(boxNorm[2], boxNorm[3])
                    if ("input_boxes" in inNames) {
                        floatInputs["input_boxes"] = Pair(
                            floatArrayOf(bx0 * samSz, by0 * samSz, bx1 * samSz, by1 * samSz),
                            longArrayOf(1, 1, 4)
                        )
                    }
                    if ("input_points" in inNames) {
                        floatInputs["input_points"] = Pair(floatArrayOf(px, py), longArrayOf(1, 1, 1, 2))
                    }
                    if ("input_labels" in inNames) {
                        longInputs["input_labels"] = Pair(longArrayOf(1L), longArrayOf(1, 1, 1))
                    }
                } else {
                    if ("input_points" in inNames) {
                        floatInputs["input_points"] = Pair(floatArrayOf(px, py), longArrayOf(1, 1, 1, 2))
                    }
                    if ("input_labels" in inNames) {
                        longInputs["input_labels"] = Pair(longArrayOf(1L), longArrayOf(1, 1, 1))
                    }
                    if ("input_boxes" in inNames) {
                        floatInputs["input_boxes"] = Pair(FloatArray(0), longArrayOf(1, 0, 4))
                    }
                }

                val decOut = decSession.runAllOutputsWithShapes(floatInputs, longInputs)
                val predMasks = decOut["pred_masks"] ?: decOut.values.firstOrNull { it.data.size >= 256 * 256 }
                val iouScores = decOut["iou_scores"]
                if (predMasks != null && predMasks.data.size >= 256 * 256) {
                    val maskPlane = 256 * 256
                    val numMasks = (predMasks.data.size / maskPlane).coerceAtLeast(1)
                    var bestIdx = 0
                    if (iouScores != null && iouScores.data.size >= numMasks) {
                        var bestIou = Float.NEGATIVE_INFINITY
                        for (m in 0 until numMasks) {
                            if (iouScores.data[m] > bestIou) {
                                bestIou = iouScores.data[m]
                                bestIdx = m
                            }
                        }
                    }
                    val offset = bestIdx * maskPlane
                    val prob256 = FloatArray(maskPlane) { i ->
                        val logit = predMasks.data[offset + i].coerceIn(-16f, 16f)
                        (1f / (1f + exp(-logit))).coerceIn(0f, 1f)
                    }
                    unpadAndBilinearUpscale(prob256, 256, 256, cached.lb, w, h)
                } else null
            }
            if (decodedMask != null) {
                return floatMaskToBitmap(decodedMask, w, h)
            }
        }

        // Step C: Encoder-only fallback (3x3 Gaussian prototype + Connected-Component BFS on cached emb0)
        if (cached != null && cached.emb0.first.size >= 32 * 256 * 256) {
            val emb = cached.emb0.first
            val lb = cached.lb
            val featDim = 256
            val channels = 32
            val (tapLbX, tapLbY) = lb.imageNormToDstNorm(tapNormX, tapNormY)
            val tx = (tapLbX * (featDim - 1)).toInt().coerceIn(0, featDim - 1)
            val ty = (tapLbY * (featDim - 1)).toInt().coerceIn(0, featDim - 1)
            val lbBox = if (boxNorm != null && boxNorm.size == 4) {
                val (bx0, by0) = lb.imageNormToDstNorm(boxNorm[0], boxNorm[1])
                val (bx1, by1) = lb.imageNormToDstNorm(boxNorm[2], boxNorm[3])
                floatArrayOf(bx0, by0, bx1, by1)
            } else null
            val plane = featDim * featDim
            val seedFeat = FloatArray(channels)
            var seedWeightSum = 0f
            for (dy in -1..1) {
                val sy = (ty + dy).coerceIn(0, featDim - 1)
                for (dx in -1..1) {
                    val sx = (tx + dx).coerceIn(0, featDim - 1)
                    val wgt = if (dx == 0 && dy == 0) 4f else if (dx == 0 || dy == 0) 2f else 1f
                    val sIdx = sy * featDim + sx
                    for (c in 0 until channels) seedFeat[c] += emb[c * plane + sIdx] * wgt
                    seedWeightSum += wgt
                }
            }
            var seedNorm = 0f
            for (c in 0 until channels) {
                seedFeat[c] /= seedWeightSum
                seedNorm += seedFeat[c] * seedFeat[c]
            }
            seedNorm = sqrt(seedNorm).coerceAtLeast(1e-6f)

            val rawFeatMask = FloatArray(plane)
            for (fy in 0 until featDim) {
                for (fx in 0 until featDim) {
                    val fIdx = fy * featDim + fx
                    val inBox = if (lbBox != null) {
                        val nx = fx.toFloat() / featDim
                        val ny = fy.toFloat() / featDim
                        nx in lbBox[0]..lbBox[2] && ny in lbBox[1]..lbBox[3]
                    } else true
                    if (!inBox) continue
                    var dot = 0f
                    var normSq = 0f
                    for (c in 0 until channels) {
                        val v = emb[c * plane + fIdx]
                        dot += v * seedFeat[c]
                        normSq += v * v
                    }
                    val cosSim = dot / (sqrt(normSq).coerceAtLeast(1e-6f) * seedNorm)
                    rawFeatMask[fIdx] = ((cosSim - 0.52f) / 0.30f).coerceIn(0f, 1f)
                }
            }
            val visited = BooleanArray(plane)
            val queue = IntArray(plane)
            var qHead = 0
            var qTail = 0
            val seedFlat = ty * featDim + tx
            visited[seedFlat] = true
            queue[qTail++] = seedFlat
            rawFeatMask[seedFlat] = max(rawFeatMask[seedFlat], 0.9f)
            while (qHead < qTail) {
                val cur = queue[qHead++]
                val cx = cur % featDim
                val cy = cur / featDim
                if (cx > 0) {
                    val n = cur - 1
                    if (!visited[n] && rawFeatMask[n] > 0.14f) { visited[n] = true; queue[qTail++] = n }
                }
                if (cx + 1 < featDim) {
                    val n = cur + 1
                    if (!visited[n] && rawFeatMask[n] > 0.14f) { visited[n] = true; queue[qTail++] = n }
                }
                if (cy > 0) {
                    val n = cur - featDim
                    if (!visited[n] && rawFeatMask[n] > 0.14f) { visited[n] = true; queue[qTail++] = n }
                }
                if (cy + 1 < featDim) {
                    val n = cur + featDim
                    if (!visited[n] && rawFeatMask[n] > 0.14f) { visited[n] = true; queue[qTail++] = n }
                }
            }
            val featMask = FloatArray(plane) { i -> if (visited[i]) rawFeatMask[i] else 0f }
            val resampled = unpadAndBilinearUpscale(featMask, featDim, featDim, lb, w, h)
            return floatMaskToBitmap(resampled, w, h)
        }

        // Step D: Pure RGB edge-aware fallback if neither ONNX model is available
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val sx = (tapNormX.coerceIn(0f, 1f) * (w - 1)).toInt()
        val sy = (tapNormY.coerceIn(0f, 1f) * (h - 1)).toInt()
        val seedColor = pixels[sy * w + sx]
        val sr = Color.red(seedColor).toFloat()
        val sg = Color.green(seedColor).toFloat()
        val sb = Color.blue(seedColor).toFloat()

        val mask = FloatArray(w * h)
        val maxDist = hypot(w.toFloat(), h.toFloat()) * 0.42f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val inBox = if (boxNorm != null && boxNorm.size == 4) {
                    val nx = x.toFloat() / w
                    val ny = y.toFloat() / h
                    nx in boxNorm[0]..boxNorm[2] && ny in boxNorm[1]..boxNorm[3]
                } else true
                if (!inBox) continue

                val p = pixels[idx]
                val dc = sqrt(
                    (Color.red(p) - sr).pow(2) +
                        (Color.green(p) - sg).pow(2) +
                        (Color.blue(p) - sb).pow(2)
                ) / 441.67f
                val ds = hypot((x - sx).toFloat(), (y - sy).toFloat()) / maxDist
                val score = exp(-(dc * dc) / 0.055f) * exp(-(ds * ds) / 0.85f)
                mask[idx] = ((score - 0.18f) / 0.45f).coerceIn(0f, 1f)
            }
        }
        return floatMaskToBitmap(mask, w, h)
    }

    /**
     * Complete 5-Stage Optical Lens Blur Preparation Pipeline (STRICT Sequential Execution!):
     *  Step 1: `birefnet_lite_fp16.onnx` -> continuous AlphaMatte (A) -> session.close()
     *  Step 2: `depth_anything_v2_small_fp16.onnx` -> 16-bit DepthMap (Z) & focal depth (S) -> session.close()
     *  Step 3: Subtract Subject (A > 0.05) -> `lama_fp16.onnx` -> Clean Background Plate -> session.close()
     *  Step 4: Foreground Color Decontamination + Unblurred Subject Sensor Noise Variance (sigma)
     */
    suspend fun buildOpticalBlurPack(
        bitmap: Bitmap,
        modelManager: ModelManager,
        onProgress: ((String) -> Unit)? = null
    ): OpticalBlurPack {
        val usedNative = mutableListOf<String>()
        val maxEdge = 512
        val scale = min(1f, maxEdge.toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1))
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(64)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(64)
        val workBmp = if (w != bitmap.width || h != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else bitmap
        val workPixels = IntArray(w * h)
        workBmp.getPixels(workPixels, 0, w, 0, 0, w, h)

        // ─── STEP 1: BiRefNet-Lite (if installed) or Bundled MobileSAM + Salient Matte ───
        onProgress?.invoke("Stage 1/4: Subject Segmentation...")
        val biRefSource = modelManager.resolveModelSource(ModelRegistry.ID_BIREFNET_LITE)
        val alphaFloat: FloatArray = if (biRefSource !is ModelSource.Missing) {
            val sourceForBiRefNet = downscaleForConstrainedBiRefNet(bitmap, modelManager.context)
            val res = OnnxSessionManager.runSequential(
                modelId = ModelRegistry.ID_BIREFNET_LITE,
                source = biRefSource,
                context = modelManager.context,
                onStageLog = onProgress
            ) { session ->
                val nativeAlpha = runBiRefNetInference(session, sourceForBiRefNet, w, h)
                if (nativeAlpha != null) {
                    usedNative.add(ModelRegistry.ID_BIREFNET_LITE)
                    nativeAlpha
                } else {
                    computeContinuousAlphaMatteFallback(workPixels, w, h)
                }
            }
            if (sourceForBiRefNet !== bitmap && !sourceForBiRefNet.isRecycled) {
                sourceForBiRefNet.recycle()
            }
            res
        } else {
            val fb = computeContinuousAlphaMatteFallback(workPixels, w, h)
            val samBmp = segmentInteractive(workBmp, modelManager, 0.5f, 0.45f)
            val sw = samBmp.width
            val sh = samBmp.height
            val spx = IntArray(sw * sh)
            samBmp.getPixels(spx, 0, sw, 0, 0, sw, sh)
            samBmp.recycle()
            val samResized = resampleFloatGridBilinear(
                FloatArray(spx.size) { i -> Color.red(spx[i]) / 255f },
                sw, sh, w, h
            )
            if (modelManager.isInstalled(ModelRegistry.ID_MOBILESAM)) {
                usedNative.add(ModelRegistry.ID_MOBILESAM)
            }
            FloatArray(w * h) { i -> (0.58f * fb[i] + 0.42f * samResized[i]).coerceIn(0f, 1f) }
        }

        // ─── STEP 2: Depth Anything V2 Small FP16 (Aspect-Preserving Letterbox 16-bit Depth) ───
        onProgress?.invoke("Stage 2/4: Depth Anything V2 FP16 (16-bit Depth)...")
        val depthFloat: FloatArray = OnnxSessionManager.runSequential(
            modelId = ModelRegistry.ID_DEPTH_ANYTHING_V2,
            source = modelManager.resolveModelSource(ModelRegistry.ID_DEPTH_ANYTHING_V2),
            context = modelManager.context,
            onStageLog = onProgress
        ) { session ->
            if (session != null) {
                val dw = ((w / 14).coerceAtLeast(4)) * 14
                val dh = ((h / 14).coerceAtLeast(4)) * 14
                val (tensor, lb) = bitmapToLetterboxNormalizedChw(workBmp, dw, dh)
                val inName = session.inputNames.firstOrNull() ?: "pixel_values"
                val outTensor = session.runTensorWithShape(
                    floatInputs = mapOf(inName to Pair(tensor, longArrayOf(1, 3, dh.toLong(), dw.toLong())))
                )
                val data = outTensor?.data
                val outH = outTensor?.shape?.getOrNull(outTensor.shape.size - 2)?.toInt() ?: dh
                val outW = outTensor?.shape?.lastOrNull()?.toInt() ?: dw
                if (data != null && data.size >= outW * outH) {
                    usedNative.add(ModelRegistry.ID_DEPTH_ANYTHING_V2)
                    val normD = normalizeDepthArray(data, outW * outH)
                    return@runSequential unpadAndBilinearUpscale(normD, outW, outH, lb, w, h)
                }
            }
            computeGroundPlaneAwareDepthFallback(workPixels, alphaFloat, w, h)
        }

        val focalPlaneS = sampleSubjectFocalDepth(alphaFloat, depthFloat, w, h)
        val sig = bitmapSignature(bitmap)
        if (subjectFloatCache.size > 4) subjectFloatCache.clear()
        subjectFloatCache[sig] = w to alphaFloat
        if (depthFloatCache.size > 4) depthFloatCache.clear()
        depthFloatCache[sig] = w to depthFloat

        // ─── STEP 3: LaMa FP16 Clean-Plate Background Reconstruction (Subtract A > 0.05) ───
        onProgress?.invoke("Stage 3/4: LaMa FP16 Clean-Plate Reconstruction...")
        val subjectMaskBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val subjMaskPixels = IntArray(w * h) { i ->
            if (alphaFloat[i] > 0.05f) Color.WHITE else Color.BLACK
        }
        subjectMaskBmp.setPixels(subjMaskPixels, 0, w, 0, 0, w, h)

        val cleanPlateBmp: Bitmap = SequentialOnnxRunner.runSequential(
            modelId = ModelRegistry.ID_LAMA,
            source = modelManager.resolveModelSource(ModelRegistry.ID_LAMA),
            context = modelManager.context,
            onStageLog = onProgress
        ) { session ->
            if (session != null) {
                val lamaOut = runLama512Session(session, workBmp, subjectMaskBmp)
                if (lamaOut != null) {
                    usedNative.add(ModelRegistry.ID_LAMA)
                    return@runSequential lamaOut
                }
            }
            PoissonBlender.localContentAwareRemove(
                originalBitmap = workBmp,
                maskBitmap = subjectMaskBmp,
                offsetX = 0,
                offsetY = 0,
                iterations = 140
            )
        }
        subjectMaskBmp.recycle()

        // ─── STEP 4: Foreground Color Decontamination + Subject Sensor Noise Sigma ───
        onProgress?.invoke("Stage 4/4: Foreground Decontamination & Sensor Grain Match...")
        val decontaminatedFg = decontaminateForegroundEdges(workPixels, cleanPlateBmp, alphaFloat, w, h)
        val noiseSigma = measureSubjectNoiseSigma(workPixels, alphaFloat, w, h)
        val alphaMatteBmp = floatMaskToBitmap(alphaFloat, w, h)
        val depth16Bmp = pack16BitDepthBitmap(depthFloat, w, h)

        if (workBmp !== bitmap) workBmp.recycle()

        return OpticalBlurPack(
            decontaminatedForeground = decontaminatedFg,
            cleanBackgroundPlate = cleanPlateBmp,
            alphaMatte = alphaMatteBmp,
            depthMap16Bit = depth16Bmp,
            focalPlaneDepthS = focalPlaneS,
            subjectNoiseSigma = noiseSigma,
            usedNativeOnnxModels = usedNative
        )
    }

    /**
     * Expands an object-remove mask downward/laterally into contiguous dark cast shadows
     * adjacent to the brushed region without bleeding into midtone/highlight textures.
     */
    fun dilateMaskWithShadows(cropBmp: Bitmap, maskBmp: Bitmap): Bitmap {
        val w = maskBmp.width
        val h = maskBmp.height
        if (w < 4 || h < 4) return maskBmp.copy(Bitmap.Config.ARGB_8888, true)
        val scaledCrop = if (cropBmp.width != w || cropBmp.height != h) {
            Bitmap.createScaledBitmap(cropBmp, w, h, true)
        } else cropBmp
        val cPx = IntArray(w * h)
        val mPx = IntArray(w * h)
        scaledCrop.getPixels(cPx, 0, w, 0, 0, w, h)
        maskBmp.getPixels(mPx, 0, w, 0, 0, w, h)
        if (scaledCrop !== cropBmp && !scaledCrop.isRecycled) scaledCrop.recycle()

        var borderLumaSum = 0L
        var borderCnt = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                if ((android.graphics.Color.red(mPx[row + x])) <= 128) {
                    val adjMask = android.graphics.Color.red(mPx[row + x - 1]) > 128 ||
                        android.graphics.Color.red(mPx[row + x + 1]) > 128 ||
                        android.graphics.Color.red(mPx[row - w + x]) > 128 ||
                        android.graphics.Color.red(mPx[row + w + x]) > 128
                    if (adjMask) {
                        val c = cPx[row + x]
                        val lum = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                        borderLumaSum += lum
                        borderCnt++
                    }
                }
            }
        }
        val refLuma = if (borderCnt > 0) (borderLumaSum / borderCnt.toFloat()).coerceIn(60f, 235f) else 140f
        val shadowThresh = refLuma * 0.78f
        val maxShadowReachY = (h * 0.14f).toInt().coerceIn(8, 36)
        val maxShadowReachX = (w * 0.08f).toInt().coerceIn(4, 20)

        val out = mPx.copyOf()
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (android.graphics.Color.red(mPx[row + x]) > 140) {
                    val yEnd = (y + maxShadowReachY).coerceAtMost(h - 1)
                    val xStart = (x - maxShadowReachX).coerceAtLeast(0)
                    val xEnd = (x + maxShadowReachX).coerceAtMost(w - 1)
                    for (sy in y..yEnd) {
                        val sRow = sy * w
                        for (sx in xStart..xEnd) {
                            val sc = cPx[sRow + sx]
                            val r = (sc shr 16) and 0xFF
                            val g = (sc shr 8) and 0xFF
                            val b = sc and 0xFF
                            val lum = (r * 77 + g * 150 + b * 29) shr 8
                            val chroma = maxOf(r, g, b) - minOf(r, g, b)
                            if (lum < shadowThresh && chroma < 38) {
                                out[sRow + sx] = android.graphics.Color.WHITE
                            }
                        }
                    }
                }
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Offline Instant Generative Remove (`lama_fp16.onnx` directly from APK asset + Smart Bounding-Box Cropping + Poisson Blend).
     */
    suspend fun runOfflineLamaRemove(
        originalBitmap: Bitmap,
        strokes: List<BrushStrokePoint>,
        modelManager: ModelManager,
        variationSeed: Int = 0,
        dilateShadows: Boolean = false
    ): Bitmap {
        val shiftedStrokes = when (variationSeed) {
            0 -> strokes
            1 -> strokes.map {
                it.copy(
                    x = (it.x + 0.009f).coerceIn(0f, 1f),
                    y = (it.y - 0.005f).coerceIn(0f, 1f),
                    radius = (it.radius * 1.14f).coerceIn(4f, 120f)
                )
            }
            else -> strokes.map {
                it.copy(
                    x = (it.x - 0.008f).coerceIn(0f, 1f),
                    y = (it.y + 0.007f).coerceIn(0f, 1f),
                    radius = (it.radius * 1.26f).coerceIn(4f, 125f)
                )
            }
        }
        val extracted = RoiPatchExtractor.extractRemoveRoi(
            originalBitmap = originalBitmap,
            strokes = shiftedStrokes,
            maxUploadEdge = 512
        ) ?: return originalBitmap

        val workingMask = if (dilateShadows) {
            dilateMaskWithShadows(extracted.croppedImage, extracted.binaryMask)
        } else {
            extracted.binaryMask
        }

        return try {
            val source = modelManager.resolveModelSource(ModelRegistry.ID_LAMA)
            val generatedPatch: Bitmap = SequentialOnnxRunner.runSequential(
                modelId = ModelRegistry.ID_LAMA,
                source = source,
                context = modelManager.context
            ) { session ->
                if (session != null) {
                    val lamaOut = runLama512Session(session, extracted.croppedImage, workingMask)
                    if (lamaOut != null) {
                        if (variationSeed == 0) return@runSequential lamaOut
                        // Blend distinct texture/smoothness synthesis pass for variations 2 & 3
                        val blendAlt = PoissonBlender.localContentAwareRemove(
                            originalBitmap = lamaOut,
                            maskBitmap = workingMask,
                            offsetX = if (variationSeed == 1) 4 else -4,
                            offsetY = if (variationSeed == 1) -3 else 4,
                            iterations = 90 + variationSeed * 50
                        )
                        lamaOut.recycle()
                        return@runSequential blendAlt
                    }
                }
                PoissonBlender.localContentAwareRemove(
                    originalBitmap = extracted.croppedImage,
                    maskBitmap = workingMask,
                    offsetX = when (variationSeed) { 1 -> 5; 2 -> -5; else -> 0 },
                    offsetY = when (variationSeed) { 1 -> -4; 2 -> 5; else -> 0 },
                    iterations = 180 + variationSeed * 75
                )
            }
            PoissonBlender.blendPatchIntoOriginal(
                originalBitmap = originalBitmap,
                sourcePatch = generatedPatch,
                maskBitmap = workingMask,
                offsetX = extracted.roiBounds.left,
                offsetY = extracted.roiBounds.top,
                iterations = 100 + variationSeed * 25
            ).also {
                generatedPatch.recycle()
            }
        } finally {
            if (workingMask !== extracted.binaryMask && !workingMask.isRecycled) workingMask.recycle()
            extracted.croppedImage.recycle()
            extracted.binaryMask.recycle()
        }
    }

    /**
     * Single-session 3-variation Offline Generative Remove:
     * Opens `lama_fp16.onnx` ONCE and synthesizes 3 distinct blended variations (~3x faster than reopening 3 times).
     */
    suspend fun runOfflineLamaRemoveVariations(
        originalBitmap: Bitmap,
        strokes: List<BrushStrokePoint>,
        modelManager: ModelManager,
        dilateShadows: Boolean = false
    ): List<Bitmap> {
        val extracted = RoiPatchExtractor.extractRemoveRoi(
            originalBitmap = originalBitmap,
            strokes = strokes,
            maxUploadEdge = 512
        ) ?: return listOf(originalBitmap)

        val workingMask = if (dilateShadows) {
            dilateMaskWithShadows(extracted.croppedImage, extracted.binaryMask)
        } else {
            extracted.binaryMask
        }

        return try {
            val source = modelManager.resolveModelSource(ModelRegistry.ID_LAMA)
            val patches: List<Bitmap> = SequentialOnnxRunner.runSequential(
                modelId = ModelRegistry.ID_LAMA,
                source = source,
                context = modelManager.context
            ) { session ->
                val basePatch = if (session != null) {
                    runLama512Session(session, extracted.croppedImage, workingMask)
                } else null

                if (basePatch != null) {
                    val p1 = PoissonBlender.localContentAwareRemove(
                        originalBitmap = basePatch,
                        maskBitmap = workingMask,
                        offsetX = 4,
                        offsetY = -3,
                        iterations = 120
                    )
                    val p2 = PoissonBlender.localContentAwareRemove(
                        originalBitmap = basePatch,
                        maskBitmap = workingMask,
                        offsetX = -4,
                        offsetY = 4,
                        iterations = 180
                    )
                    listOf(basePatch, p1, p2)
                } else {
                    listOf(0, 1, 2).map { seed ->
                        PoissonBlender.localContentAwareRemove(
                            originalBitmap = extracted.croppedImage,
                            maskBitmap = workingMask,
                            offsetX = when (seed) { 1 -> 5; 2 -> -5; else -> 0 },
                            offsetY = when (seed) { 1 -> -4; 2 -> 5; else -> 0 },
                            iterations = 180 + seed * 75
                        )
                    }
                }
            }

            patches.mapIndexed { idx, patch ->
                PoissonBlender.blendPatchIntoOriginal(
                    originalBitmap = originalBitmap,
                    sourcePatch = patch,
                    maskBitmap = workingMask,
                    offsetX = extracted.roiBounds.left,
                    offsetY = extracted.roiBounds.top,
                    iterations = 100 + idx * 25
                ).also {
                    if (!patch.isRecycled) patch.recycle()
                }
            }
        } finally {
            if (workingMask !== extracted.binaryMask && !workingMask.isRecycled) workingMask.recycle()
            extracted.croppedImage.recycle()
            extracted.binaryMask.recycle()
        }
    }

    /**
     * AI Expand / Outpaint (`LaMa FP16` Fast Mode default + `SD-Turbo Inpaint INT8` Generative Mode):
     *  1. Pad canvas with seamless mirror-reflection border initialization
     *  2. Build multi-band feathered boundary seam masks (`0.0 = interior original`, `1.0 = outpaint`)
     *  3. Fast Mode: tiled 512x512 LaMa FP16 inference (clean skies, backgrounds, natural textures)
     *     Generative Mode: sequential VAE Encoder -> 4-step SD-Turbo UNet -> VAE Decoder
     *  4. Border histogram & sensor grain matching + soft multi-band seam composite preserving 100% interior pixels
     */
    suspend fun runOfflineMobileExpand(
        originalBitmap: Bitmap,
        region: GenerativeExpandEngine.ExpandRegion,
        modelManager: ModelManager,
        expandMode: GenerativeExpandEngine.ExpandAiMode = GenerativeExpandEngine.ExpandAiMode.FAST_LAMA,
        onProgress: ((String) -> Unit)? = null
    ): ExpandOutput {
        val callerCtx = currentCoroutineContext()
        callerCtx.ensureActive()
        val fullW = region.originalWidth + region.padLeftPx + region.padRightPx
        val fullH = region.originalHeight + region.padTopPx + region.padBottomPx
        val origLeft = region.padLeftPx
        val origTop = region.padTopPx
        val origRight = region.padLeftPx + region.originalWidth
        val origBottom = region.padTopPx + region.originalHeight

        val srcBmp = if (originalBitmap.width != region.originalWidth || originalBitmap.height != region.originalHeight) {
            Bitmap.createScaledBitmap(originalBitmap, region.originalWidth, region.originalHeight, true)
        } else originalBitmap

        val origPixels = IntArray(region.originalWidth * region.originalHeight)
        srcBmp.getPixels(origPixels, 0, region.originalWidth, 0, 0, region.originalWidth, region.originalHeight)

        val origLuma = FloatArray(origPixels.size) { i ->
            val p = origPixels[i]
            (0.2126f * Color.red(p) + 0.7152f * Color.green(p) + 0.0722f * Color.blue(p)) / 255f
        }
        val onesAlpha = FloatArray(origPixels.size) { 1f }
        val sensorSigma = measureNoiseSigmaFromLuma(origLuma, onesAlpha, region.originalWidth, region.originalHeight)

        onProgress?.invoke("Expand 1/4: Preparing canvas (${fullW}×${fullH}) & multi-band seam masks...")
        val canvasPixels = buildMirrorPaddedCanvas(
            origPixels = origPixels,
            origW = region.originalWidth,
            origH = region.originalHeight,
            padLeft = region.padLeftPx,
            padTop = region.padTopPx,
            fullW = fullW,
            fullH = fullH
        )

        val featherMask = computeCosineFeatherMask(
            fullW = fullW,
            fullH = fullH,
            origLeft = origLeft,
            origTop = origTop,
            origRight = origRight,
            origBottom = origBottom,
            featherPx = 24
        )

        val tiles = computeExpandTiles(
            fullW = fullW,
            fullH = fullH,
            origLeft = origLeft,
            origTop = origTop,
            origRight = origRight,
            origBottom = origBottom,
            tileSize = 512,
            overlap = 64
        )

        var usedNativeOnnx = false
        var activeDelegateName = OnnxSessionManager.lastActiveDelegate.providerName
        val synthPixels = canvasPixels.copyOf()
        var decodedTiles: List<IntArray?>? = null

        if (expandMode == GenerativeExpandEngine.ExpandAiMode.FAST_LAMA) {
            val lamaSrc = modelManager.resolveModelSource(ModelRegistry.ID_LAMA)
            if (lamaSrc !is ModelSource.Missing) {
                onProgress?.invoke("Expand 2/4: Fast Mode (LaMa FP16) outpainting (${tiles.size} tiles)...")
                val outTiles = ArrayList<IntArray?>(tiles.size)
                OnnxSessionManager.runSequential(
                    modelId = ModelRegistry.ID_LAMA,
                    source = lamaSrc,
                    context = modelManager.context,
                    onStageLog = onProgress
                ) { session ->
                    if (session != null) activeDelegateName = session.activeDelegate.providerName
                    for ((tIdx, tile) in tiles.withIndex()) {
                        callerCtx.ensureActive()
                        if (session == null) {
                            outTiles.add(null)
                            continue
                        }
                        onProgress?.invoke("Expand 2/4: LaMa FP16 tile ${tIdx + 1}/${tiles.size}...")
                        val tilePx = runLamaExpandTile512(session, synthPixels, featherMask, fullW, fullH, tile)
                        if (tilePx != null) usedNativeOnnx = true
                        outTiles.add(tilePx)
                    }
                }
                decodedTiles = outTiles
            }
        } else {
            val clipEmbeds = modelManager.loadSdPromptEmbeds()
            val vaeEncSrc = modelManager.resolveModelSource(ModelRegistry.ID_SD_VAE_ENCODER)
            val unetSrc = modelManager.resolveModelSource(ModelRegistry.ID_SD_TURBO_INPAINT)
            val vaeDecSrc = modelManager.resolveModelSource(ModelRegistry.ID_SD_VAE_DECODER)

            val canRunFullLatentDiffusion =
                clipEmbeds != null &&
                    vaeEncSrc !is ModelSource.Missing &&
                    unetSrc !is ModelSource.Missing &&
                    vaeDecSrc !is ModelSource.Missing

            if (canRunFullLatentDiffusion) {
                onProgress?.invoke("Expand 2/4: Generative Mode (SD-Turbo INT8) (${tiles.size} tiles)...")
                val latentSize = 64
                val latentPlane = latentSize * latentSize
                val latentCount = 4 * latentPlane
                val vaeScale = 0.18215f

                val encodedOrigLatents = ArrayList<FloatArray?>(tiles.size)
                val latentMasks = ArrayList<FloatArray>(tiles.size)
                OnnxSessionManager.runSequential(
                    modelId = ModelRegistry.ID_SD_VAE_ENCODER,
                    source = vaeEncSrc,
                    context = modelManager.context,
                    onStageLog = onProgress
                ) { vaeEnc ->
                    for ((tIdx, tile) in tiles.withIndex()) {
                        callerCtx.ensureActive()
                        onProgress?.invoke("Expand 2a/4: VAE Encoding tile ${tIdx + 1}/${tiles.size}...")
                        val (tile512Chw, tileMask64) = extractTile512AndMask64(synthPixels, featherMask, fullW, fullH, tile)
                        latentMasks.add(tileMask64)
                        val zRaw = vaeEnc?.runFloatTensor("sample", tile512Chw, longArrayOf(1, 3, 512, 512))
                        if (zRaw != null && zRaw.size >= latentCount) {
                            encodedOrigLatents.add(FloatArray(latentCount) { i -> zRaw[i] * vaeScale })
                        } else {
                            encodedOrigLatents.add(null)
                        }
                    }
                }

                val denoisedLatents = ArrayList<FloatArray?>(tiles.size)
                if (encodedOrigLatents.any { it != null }) {
                    val alphasCumprod = computeScaledLinearAlphasCumprod()
                    val timesteps = longArrayOf(799L, 599L, 399L, 199L)
                    val posEmbed = clipEmbeds.first

                    OnnxSessionManager.runSequential(
                        modelId = ModelRegistry.ID_SD_TURBO_INPAINT,
                        source = unetSrc,
                        context = modelManager.context,
                        onStageLog = onProgress
                    ) { unet ->
                        if (unet != null) activeDelegateName = unet.activeDelegate.providerName
                        for ((tIdx, tile) in tiles.withIndex()) {
                            callerCtx.ensureActive()
                            val zOrig = encodedOrigLatents[tIdx]
                            if (unet == null || zOrig == null) {
                                denoisedLatents.add(null)
                                continue
                            }
                            val mLat = latentMasks[tIdx]
                            val rng = java.util.Random(42L + tIdx * 1337L)
                            val noise = FloatArray(latentCount) { rng.nextGaussian().toFloat() }
                            val alphaStart = alphasCumprod[timesteps[0].toInt()]
                            val sqrtAStart = sqrt(alphaStart)
                            val sqrtOneMinusAStart = sqrt((1f - alphaStart).coerceAtLeast(1e-6f))
                            var zt = FloatArray(latentCount) { i ->
                                sqrtAStart * zOrig[i] + sqrtOneMinusAStart * noise[i]
                            }

                            var stepOk = true
                            for (sIdx in timesteps.indices) {
                                callerCtx.ensureActive()
                                val tVal = timesteps[sIdx]
                                onProgress?.invoke("Expand 2b/4: SD-Turbo UNet tile ${tIdx + 1}/${tiles.size} step ${sIdx + 1}/4...")
                                val eps = unet.runMixedTensors(
                                    floatInputs = mapOf(
                                        "sample" to Pair(zt, longArrayOf(1, 4, 64, 64)),
                                        "encoder_hidden_states" to Pair(posEmbed, longArrayOf(1, 77, 768))
                                    ),
                                    longInputs = mapOf(
                                        "timestep" to Pair(longArrayOf(tVal), longArrayOf(1))
                                    )
                                )
                                if (eps == null || eps.size < latentCount) {
                                    stepOk = false
                                    break
                                }
                                val aT = alphasCumprod[tVal.toInt()]
                                val sqrtAT = sqrt(aT).coerceAtLeast(1e-5f)
                                val sqrt1mAT = sqrt((1f - aT).coerceAtLeast(1e-6f))
                                val z0Pred = FloatArray(latentCount) { i ->
                                    ((zt[i] - sqrt1mAT * eps[i]) / sqrtAT).coerceIn(-6f, 6f)
                                }
                                if (sIdx == timesteps.lastIndex) {
                                    zt = FloatArray(latentCount) { i ->
                                        val m = mLat[i % latentPlane]
                                        zOrig[i] * (1f - m) + z0Pred[i] * m
                                    }
                                } else {
                                    val nextT = timesteps[sIdx + 1].toInt()
                                    val aNext = alphasCumprod[nextT]
                                    val sqrtANext = sqrt(aNext)
                                    val sqrt1mANext = sqrt((1f - aNext).coerceAtLeast(1e-6f))
                                    zt = FloatArray(latentCount) { i ->
                                        val m = mLat[i % latentPlane]
                                        val zGenNext = sqrtANext * z0Pred[i] + sqrt1mANext * eps[i]
                                        val zOrigNext = sqrtANext * zOrig[i] + sqrt1mANext * noise[i]
                                        zOrigNext * (1f - m) + zGenNext * m
                                    }
                                }
                            }
                            denoisedLatents.add(if (stepOk) zt else null)
                        }
                    }
                }

                if (denoisedLatents.any { it != null }) {
                    val outTiles = ArrayList<IntArray?>(tiles.size)
                    OnnxSessionManager.runSequential(
                        modelId = ModelRegistry.ID_SD_VAE_DECODER,
                        source = vaeDecSrc,
                        context = modelManager.context,
                        onStageLog = onProgress
                    ) { vaeDec ->
                        for ((tIdx, tile) in tiles.withIndex()) {
                            callerCtx.ensureActive()
                            val zFinal = denoisedLatents[tIdx]
                            if (vaeDec == null || zFinal == null) {
                                outTiles.add(null)
                                continue
                            }
                            onProgress?.invoke("Expand 3/4: VAE Decoding tile ${tIdx + 1}/${tiles.size}...")
                            val scaled = FloatArray(latentCount) { i -> zFinal[i] / vaeScale }
                            val rgb = vaeDec.runFloatTensor("latent_sample", scaled, longArrayOf(1, 4, 64, 64))
                            if (rgb != null && rgb.size >= 3 * 512 * 512) {
                                outTiles.add(vaeRgbToPixels512(rgb))
                                usedNativeOnnx = true
                            } else {
                                outTiles.add(null)
                            }
                        }
                    }
                    decodedTiles = outTiles
                }
            }
        }

        for ((tileIdx, tile) in tiles.withIndex()) {
            callerCtx.ensureActive()
            val neuralPx512 = decodedTiles?.getOrNull(tileIdx)
            if (neuralPx512 != null) {
                blitTile512IntoCanvas(synthPixels, featherMask, fullW, fullH, tile, neuralPx512)
            } else {
                onProgress?.invoke("Expand 3/4: Structural outpaint tile ${tileIdx + 1}/${tiles.size}...")
                refineOutpaintTile4Steps(
                    pixels = synthPixels,
                    mask = featherMask,
                    fullW = fullW,
                    fullH = fullH,
                    tile = tile,
                    origLeft = origLeft,
                    origTop = origTop,
                    origRight = origRight,
                    origBottom = origBottom,
                    steps = 4
                )
            }
        }

        onProgress?.invoke("Expand 4/4: Multi-band seam blend & grain match (σ=${String.format(java.util.Locale.US, "%.3f", sensorSigma)})...")
        matchBorderHistogramAndGrain(
            synthPixels = synthPixels,
            origPixels = origPixels,
            featherMask = featherMask,
            fullW = fullW,
            fullH = fullH,
            origLeft = origLeft,
            origTop = origTop,
            origW = region.originalWidth,
            origH = region.originalHeight,
            noiseSigma = sensorSigma
        )

        val outPixels = applyMultiBandFeatheredComposite(
            origPixels = origPixels,
            synthPixels = synthPixels,
            fullW = fullW,
            fullH = fullH,
            origLeft = origLeft,
            origTop = origTop,
            origW = region.originalWidth,
            origH = region.originalHeight
        )

        if (srcBmp !== originalBitmap) srcBmp.recycle()

        val resultBmp = Bitmap.createBitmap(fullW, fullH, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, fullW, 0, 0, fullW, fullH)
        }
        return ExpandOutput(
            bitmap = resultBmp,
            usedNativeOnnx = usedNativeOnnx,
            tilesProcessed = tiles.size,
            matchedGrainSigma = sensorSigma,
            delegateName = activeDelegateName
        )
    }

    /**
     * Soft Two-Band (Low-Frequency 40px + High-Frequency 16px) Laplacian Feathered Seam Blend.
     * Guarantees 100% original interior pixels remain bit-exact outside the seam transition while
     * hiding boundary illumination & texture seams seamlessly.
     */
    fun applyMultiBandFeatheredComposite(
        origPixels: IntArray,
        synthPixels: IntArray,
        fullW: Int,
        fullH: Int,
        origLeft: Int,
        origTop: Int,
        origW: Int,
        origH: Int
    ): IntArray {
        val total = fullW * fullH
        val origRight = origLeft + origW
        val origBottom = origTop + origH
        val lowMask = computeCosineFeatherMask(fullW, fullH, origLeft, origTop, origRight, origBottom, featherPx = 40)
        val highMask = computeCosineFeatherMask(fullW, fullH, origLeft, origTop, origRight, origBottom, featherPx = 16)

        // Build full-canvas mirror-aligned original buffer for crisp low-band decomposition across seam
        val baseFull = buildMirrorPaddedCanvas(origPixels, origW, origH, origLeft, origTop, fullW, fullH)
        val outPixels = IntArray(total)

        for (y in 0 until fullH) {
            val row = y * fullW
            val yUp = (y - 2).coerceAtLeast(0)
            val yDn = (y + 2).coerceAtMost(fullH - 1)
            for (x in 0 until fullW) {
                val idx = row + x
                val insideOrig = x in origLeft until origRight && y in origTop until origBottom
                val mLow = lowMask[idx]
                val mHigh = highMask[idx]
                if (insideOrig && mLow <= 0.001f && mHigh <= 0.001f) {
                    outPixels[idx] = origPixels[(y - origTop) * origW + (x - origLeft)]
                    continue
                }
                if (!insideOrig) {
                    outPixels[idx] = synthPixels[idx]
                    continue
                }
                val xLt = (x - 2).coerceAtLeast(0)
                val xRt = (x + 2).coerceAtMost(fullW - 1)

                val bo = baseFull[idx]
                val bs = synthPixels[idx]

                fun lowAvg(buf: IntArray, shift: Int): Float {
                    val c0 = (buf[idx] shr shift) and 0xFF
                    val c1 = (buf[row + xLt] shr shift) and 0xFF
                    val c2 = (buf[row + xRt] shr shift) and 0xFF
                    val c3 = (buf[yUp * fullW + x] shr shift) and 0xFF
                    val c4 = (buf[yDn * fullW + x] shr shift) and 0xFF
                    return (c0 * 2f + c1 + c2 + c3 + c4) / 6f
                }

                val loR = lowAvg(baseFull, 16); val loG = lowAvg(baseFull, 8); val loB = lowAvg(baseFull, 0)
                val lsR = lowAvg(synthPixels, 16); val lsG = lowAvg(synthPixels, 8); val lsB = lowAvg(synthPixels, 0)

                val hiOR = ((bo shr 16) and 0xFF) - loR
                val hiOG = ((bo shr 8) and 0xFF) - loG
                val hiOB = (bo and 0xFF) - loB
                val hiSR = ((bs shr 16) and 0xFF) - lsR
                val hiSG = ((bs shr 8) and 0xFF) - lsG
                val hiSB = (bs and 0xFF) - lsB

                val r = ((loR * (1f - mLow) + lsR * mLow) + (hiOR * (1f - mHigh) + hiSR * mHigh)).roundToInt().coerceIn(0, 255)
                val g = ((loG * (1f - mLow) + lsG * mLow) + (hiOG * (1f - mHigh) + hiSG * mHigh)).roundToInt().coerceIn(0, 255)
                val b = ((loB * (1f - mLow) + lsB * mLow) + (hiOB * (1f - mHigh) + hiSB * mHigh)).roundToInt().coerceIn(0, 255)
                outPixels[idx] = Color.argb(255, r, g, b)
            }
        }
        return outPixels
    }

    private fun runLamaExpandTile512(
        session: InferenceSessionHandle,
        canvasPixels: IntArray,
        featherMask: FloatArray,
        fullW: Int,
        fullH: Int,
        tile: ExpandTile
    ): IntArray? {
        val sz = 512
        val plane = sz * sz
        val imgChw = FloatArray(plane * 3)
        val mskChw = FloatArray(plane)
        val tw = tile.width.coerceAtLeast(1)
        val th = tile.height.coerceAtLeast(1)
        for (y in 0 until sz) {
            val sy = (tile.top + ((y.toFloat() / sz) * th).toInt()).coerceIn(0, fullH - 1)
            val srcRow = sy * fullW
            for (x in 0 until sz) {
                val sx = (tile.left + ((x.toFloat() / sz) * tw).toInt()).coerceIn(0, fullW - 1)
                val p = canvasPixels[srcRow + sx]
                val idx = y * sz + x
                imgChw[idx] = Color.red(p) / 255f
                imgChw[plane + idx] = Color.green(p) / 255f
                imgChw[2 * plane + idx] = Color.blue(p) / 255f
                mskChw[idx] = if (featherMask[srcRow + sx] >= 0.08f) 1f else 0f
            }
        }
        val inputs = LinkedHashMap<String, Pair<FloatArray, LongArray>>()
        val imgKey = session.inputNames.firstOrNull { it.contains("image", ignoreCase = true) } ?: "image"
        val mskKey = session.inputNames.firstOrNull { it.contains("mask", ignoreCase = true) } ?: "mask"
        inputs[imgKey] = Pair(imgChw, longArrayOf(1, 3, sz.toLong(), sz.toLong()))
        if (mskKey in session.inputNames) {
            inputs[mskKey] = Pair(mskChw, longArrayOf(1, 1, sz.toLong(), sz.toLong()))
        }
        val out = session.runFloatTensors(inputs) ?: return null
        if (out.size < plane * 3) return null
        var maxV = 0f
        for (i in 0 until min(out.size, 4096)) if (out[i] > maxV) maxV = out[i]
        val normScale = if (maxV > 2.0f) 1f / 255f else 1f
        return IntArray(plane) { i ->
            val r = ((out[i] * normScale).coerceIn(0f, 1f) * 255f).roundToInt()
            val g = ((out[plane + i] * normScale).coerceIn(0f, 1f) * 255f).roundToInt()
            val b = ((out[2 * plane + i] * normScale).coerceIn(0f, 1f) * 255f).roundToInt()
            Color.argb(255, r, g, b)
        }
    }

    // ─── Pure JVM-Testable Mathematical Primitives ───────────────────────────

    /**
     * Pure JVM-testable 24px Cosine Feathered Border Mask:
     *  - `0.0` strictly inside the original photo (> featherPx from edge)
     *  - Smooth `0.5 * (1 - cos(pi * t))` cosine ramp across the 24px boundary zone
     *  - `1.0` strictly in the expanded outpaint region
     */
    fun computeCosineFeatherMask(
        fullW: Int,
        fullH: Int,
        origLeft: Int,
        origTop: Int,
        origRight: Int,
        origBottom: Int,
        featherPx: Int = 24
    ): FloatArray {
        val mask = FloatArray(fullW * fullH)
        val f = featherPx.coerceAtLeast(1).toFloat()
        for (y in 0 until fullH) {
            val row = y * fullW
            for (x in 0 until fullW) {
                val insideX = x in origLeft until origRight
                val insideY = y in origTop until origBottom
                if (!insideX || !insideY) {
                    mask[row + x] = 1.0f
                } else {
                    // Distance to nearest expanded border (ignore borders that were NOT expanded)
                    var distToExpandedEdge = Float.MAX_VALUE
                    if (origLeft > 0) distToExpandedEdge = min(distToExpandedEdge, (x - origLeft).toFloat())
                    if (origRight < fullW) distToExpandedEdge = min(distToExpandedEdge, (origRight - 1 - x).toFloat())
                    if (origTop > 0) distToExpandedEdge = min(distToExpandedEdge, (y - origTop).toFloat())
                    if (origBottom < fullH) distToExpandedEdge = min(distToExpandedEdge, (origBottom - 1 - y).toFloat())

                    mask[row + x] = if (distToExpandedEdge >= f) {
                        0.0f
                    } else {
                        val t = (1f - (distToExpandedEdge / f)).coerceIn(0f, 1f)
                        (0.5f * (1f - cos(PI.toFloat() * t))).coerceIn(0f, 1f)
                    }
                }
            }
        }
        return mask
    }

    /**
     * Pure JVM-testable 512x512 Tile Partitioner returning only tiles that overlap expanded borders.
     */
    fun computeExpandTiles(
        fullW: Int,
        fullH: Int,
        origLeft: Int,
        origTop: Int,
        origRight: Int,
        origBottom: Int,
        tileSize: Int = 512,
        overlap: Int = 64
    ): List<ExpandTile> {
        val stride = (tileSize - overlap).coerceAtLeast(64)
        val tiles = ArrayList<ExpandTile>()
        var y = 0
        while (y < fullH) {
            val th = min(tileSize, fullH - y)
            val ty = if (y + th >= fullH && fullH > tileSize) fullH - tileSize else y
            val actualH = min(tileSize, fullH - ty)
            var x = 0
            while (x < fullW) {
                val tw = min(tileSize, fullW - x)
                val tx = if (x + tw >= fullW && fullW > tileSize) fullW - tileSize else x
                val actualW = min(tileSize, fullW - tx)

                val fullyInsideOriginal = tx >= origLeft && (tx + actualW) <= origRight &&
                    ty >= origTop && (ty + actualH) <= origBottom
                if (!fullyInsideOriginal) {
                    val candidate = ExpandTile(tx, ty, actualW, actualH)
                    if (candidate !in tiles) tiles.add(candidate)
                }
                if (tx + actualW >= fullW) break
                x += stride
            }
            if (ty + actualH >= fullH) break
            y += stride
        }
        return tiles
    }

    /**
     * Pure JVM-testable physical Circle of Confusion equation (Spec Stage 2):
     * CoC(Z) = clamp(K * |Z - S| / max(Z, 0.05), 0.0, R_max)
     */
    fun computePhysicalCoC(depthZ: Float, focalPlaneS: Float, apertureK: Float, maxRadius: Float): Float {
        val safeZ = max(depthZ, 0.05f)
        return (apertureK * abs(depthZ - focalPlaneS) / safeZ).coerceIn(0f, maxRadius)
    }

    /**
     * Pure JVM-testable high-frequency luminance noise variance (sigma_noise) estimator
     * using mean absolute Laplacian response inside the sharp unblurred region.
     */
    fun measureNoiseSigmaFromLuma(luma: FloatArray, alpha: FloatArray, w: Int, h: Int): Float {
        var sumAbsLap = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                if (alpha[idx] < 0.7f) continue
                val lap = abs(
                    4f * luma[idx] - luma[idx - 1] - luma[idx + 1] - luma[idx - w] - luma[idx + w]
                )
                if (lap < 0.14f) {
                    sumAbsLap += lap
                    count++
                }
            }
        }
        if (count < 16) return 0.012f
        val meanLap = (sumAbsLap / count).toFloat()
        return (meanLap * 0.45f).coerceIn(0.004f, 0.055f)
    }

    /**
     * Pure JVM-testable Foreground Color Decontamination (Spec Stage 1):
     * F = (C_observed - (1 - A) * B) / A
     */
    fun decontaminatePixel(observed: Float, cleanBg: Float, alpha: Float): Float {
        if (alpha >= 0.96f || alpha <= 0.05f) return observed
        val rawFg = (observed - (1f - alpha) * cleanBg) / alpha
        val conf = ((alpha - 0.05f) / 0.35f).coerceIn(0f, 1f)
        return (observed * (1f - conf) + rawFg.coerceIn(0f, 255f) * conf).coerceIn(0f, 255f)
    }

    // ─── Internal Native Session & Image Processing Helpers ──────────────────

    private fun runLama512Session(
        session: InferenceSessionHandle,
        imageBmp: Bitmap,
        maskBmp: Bitmap
    ): Bitmap? {
        val sz = 512
        val img512 = Bitmap.createScaledBitmap(imageBmp, sz, sz, true)
        val msk512 = Bitmap.createScaledBitmap(maskBmp, sz, sz, false)
        return try {
            val imgPx = IntArray(sz * sz)
            val mskPx = IntArray(sz * sz)
            img512.getPixels(imgPx, 0, sz, 0, 0, sz, sz)
            msk512.getPixels(mskPx, 0, sz, 0, 0, sz, sz)

            val imgChw = bitmapPixelsToChwFloat(imgPx, sz, sz)
            val mskChw = FloatArray(sz * sz) { i -> if (Color.red(mskPx[i]) > 127) 1f else 0f }

            val inputs = LinkedHashMap<String, Pair<FloatArray, LongArray>>()
            val imgKey = session.inputNames.firstOrNull { it.contains("image", ignoreCase = true) } ?: "image"
            val mskKey = session.inputNames.firstOrNull { it.contains("mask", ignoreCase = true) } ?: "mask"
            inputs[imgKey] = Pair(imgChw, longArrayOf(1, 3, sz.toLong(), sz.toLong()))
            if (mskKey in session.inputNames) {
                inputs[mskKey] = Pair(mskChw, longArrayOf(1, 1, sz.toLong(), sz.toLong()))
            }

            val out = session.runFloatTensors(inputs) ?: return null
            if (out.size < sz * sz * 3) return null
            // LaMa outputs either [0..1] or [0..255] depending on export; auto-detect scale
            var maxV = 0f
            for (i in 0 until min(out.size, 4096)) if (out[i] > maxV) maxV = out[i]
            val normScale = if (maxV > 2.0f) 1f / 255f else 1f
            val plane = sz * sz
            val outPx = IntArray(plane) { i ->
                val r = ((out[i] * normScale).coerceIn(0f, 1f) * 255f).roundToInt()
                val g = ((out[plane + i] * normScale).coerceIn(0f, 1f) * 255f).roundToInt()
                val b = ((out[2 * plane + i] * normScale).coerceIn(0f, 1f) * 255f).roundToInt()
                Color.argb(255, r, g, b)
            }
            val raw512 = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888).apply {
                setPixels(outPx, 0, sz, 0, 0, sz, sz)
            }
            if (imageBmp.width != sz || imageBmp.height != sz) {
                Bitmap.createScaledBitmap(raw512, imageBmp.width, imageBmp.height, true).also { raw512.recycle() }
            } else raw512
        } finally {
            if (img512 !== imageBmp) img512.recycle()
            if (msk512 !== maskBmp) msk512.recycle()
        }
    }

    /**
     * Exact SDXS / Stable Diffusion scaled-linear `alphas_cumprod` schedule
     * matching `kmpartner/sdxs-dreamshaper-onnx/scheduler/scheduler_config.json`
     * (`beta_start = 0.00085`, `beta_end = 0.012`, `num_train_timesteps = 1000`).
     */
    fun computeScaledLinearAlphasCumprod(
        numSteps: Int = 1000,
        betaStart: Float = 0.00085f,
        betaEnd: Float = 0.012f
    ): FloatArray {
        val sqrtStart = sqrt(betaStart)
        val sqrtEnd = sqrt(betaEnd)
        val alphasCumprod = FloatArray(numSteps)
        var prod = 1.0
        for (i in 0 until numSteps) {
            val bSqrt = sqrtStart + (i.toFloat() / (numSteps - 1).coerceAtLeast(1)) * (sqrtEnd - sqrtStart)
            val beta = (bSqrt * bSqrt).toDouble()
            prod *= (1.0 - beta)
            alphasCumprod[i] = prod.toFloat().coerceIn(1e-6f, 1f)
        }
        return alphasCumprod
    }

    private fun extractTile512AndMask64(
        canvasPixels: IntArray,
        featherMask: FloatArray,
        fullW: Int,
        fullH: Int,
        tile: ExpandTile
    ): Pair<FloatArray, FloatArray> {
        val sz = 512
        val plane = sz * sz
        val chw = FloatArray(3 * plane)
        for (y in 0 until sz) {
            val sy = (tile.top + ((y.toFloat() / sz) * tile.height).toInt()).coerceIn(0, fullH - 1)
            val srcRow = sy * fullW
            for (x in 0 until sz) {
                val sx = (tile.left + ((x.toFloat() / sz) * tile.width).toInt()).coerceIn(0, fullW - 1)
                val p = canvasPixels[srcRow + sx]
                val idx = y * sz + x
                // AutoencoderKL expects [-1.0, 1.0] CHW float32
                chw[idx] = (Color.red(p) / 127.5f) - 1f
                chw[plane + idx] = (Color.green(p) / 127.5f) - 1f
                chw[2 * plane + idx] = (Color.blue(p) / 127.5f) - 1f
            }
        }
        val m64 = FloatArray(64 * 64)
        for (ly in 0 until 64) {
            val sy = (tile.top + ((ly.toFloat() / 64f) * tile.height).toInt()).coerceIn(0, fullH - 1)
            for (lx in 0 until 64) {
                val sx = (tile.left + ((lx.toFloat() / 64f) * tile.width).toInt()).coerceIn(0, fullW - 1)
                m64[ly * 64 + lx] = featherMask[sy * fullW + sx]
            }
        }
        return Pair(chw, m64)
    }

    private fun vaeRgbToPixels512(rgbChw: FloatArray): IntArray {
        val plane = 512 * 512
        return IntArray(plane) { i ->
            val r = (((rgbChw[i] * 0.5f) + 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
            val g = (((rgbChw[plane + i] * 0.5f) + 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
            val b = (((rgbChw[2 * plane + i] * 0.5f) + 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
            Color.argb(255, r, g, b)
        }
    }

    private fun blitTile512IntoCanvas(
        canvasPixels: IntArray,
        featherMask: FloatArray,
        fullW: Int,
        fullH: Int,
        tile: ExpandTile,
        tile512Px: IntArray
    ) {
        val tw = tile.width.coerceAtLeast(1)
        val th = tile.height.coerceAtLeast(1)
        for (ly in 0 until th) {
            val cy = tile.top + ly
            if (cy !in 0 until fullH) continue
            val sy = ((ly.toFloat() / th) * 512f).toInt().coerceIn(0, 511)
            for (lx in 0 until tw) {
                val cx = tile.left + lx
                if (cx !in 0 until fullW) continue
                val idx = cy * fullW + cx
                val m = featherMask[idx]
                if (m <= 0.01f) continue
                val sx = ((lx.toFloat() / tw) * 512f).toInt().coerceIn(0, 511)
                val np = tile512Px[sy * 512 + sx]
                val op = canvasPixels[idx]
                val r = (Color.red(op) * (1f - m) + Color.red(np) * m).roundToInt().coerceIn(0, 255)
                val g = (Color.green(op) * (1f - m) + Color.green(np) * m).roundToInt().coerceIn(0, 255)
                val b = (Color.blue(op) * (1f - m) + Color.blue(np) * m).roundToInt().coerceIn(0, 255)
                canvasPixels[idx] = Color.argb(255, r, g, b)
            }
        }
    }

    private fun resampleFloatGridBilinear(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        if (sw == dw && sh == dh) return src
        val dst = FloatArray(dw * dh)
        val scaleX = (sw - 1).toFloat() / (dw - 1).coerceAtLeast(1)
        val scaleY = (sh - 1).toFloat() / (dh - 1).coerceAtLeast(1)
        for (y in 0 until dh) {
            val fy = y * scaleY
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceIn(0, sh - 1)
            val wy = fy - y0
            for (x in 0 until dw) {
                val fx = x * scaleX
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceIn(0, sw - 1)
                val wx = fx - x0
                val top = src[y0 * sw + x0] * (1f - wx) + src[y0 * sw + x1] * wx
                val bot = src[y1 * sw + x0] * (1f - wx) + src[y1 * sw + x1] * wx
                dst[y * dw + x] = top * (1f - wy) + bot * wy
            }
        }
        return dst
    }

    private fun buildMirrorPaddedCanvas(
        origPixels: IntArray,
        origW: Int,
        origH: Int,
        padLeft: Int,
        padTop: Int,
        fullW: Int,
        fullH: Int
    ): IntArray {
        val out = IntArray(fullW * fullH)
        for (y in 0 until fullH) {
            val sy = mirrorIndex(y - padTop, origH)
            val srcRow = sy * origW
            val dstRow = y * fullW
            for (x in 0 until fullW) {
                val sx = mirrorIndex(x - padLeft, origW)
                out[dstRow + x] = origPixels[srcRow + sx]
            }
        }
        return out
    }

    private fun mirrorIndex(v: Int, limit: Int): Int {
        if (limit <= 1) return 0
        var idx = v
        while (idx < 0 || idx >= limit) {
            if (idx < 0) idx = -idx - 1
            if (idx >= limit) idx = 2 * limit - idx - 1
        }
        return idx.coerceIn(0, limit - 1)
    }

    /**
     * 4-step progressive anisotropic diffusion + directional border extrapolation inside a 512x512 tile,
     * eliminating mirror-seam repetition while preserving horizon/sky/ground continuity.
     */
    private fun refineOutpaintTile4Steps(
        pixels: IntArray,
        mask: FloatArray,
        fullW: Int,
        fullH: Int,
        tile: ExpandTile,
        origLeft: Int,
        origTop: Int,
        origRight: Int,
        origBottom: Int,
        steps: Int
    ) {
        val x0 = tile.left.coerceAtLeast(1)
        val y0 = tile.top.coerceAtLeast(1)
        val x1 = (tile.left + tile.width).coerceAtMost(fullW - 1)
        val y1 = (tile.top + tile.height).coerceAtMost(fullH - 1)

        val scratch = IntArray(tile.width * tile.height)
        for (step in 0 until steps) {
            val radius = (steps - step) * 2
            for (y in y0 until y1) {
                val row = y * fullW
                val ly = y - tile.top
                for (x in x0 until x1) {
                    val idx = row + x
                    val m = mask[idx]
                    val lx = x - tile.left
                    if (m <= 0.02f) {
                        scratch[ly * tile.width + lx] = pixels[idx]
                        continue
                    }
                    // Distance outside original photo determines progressive softening + extrapolation
                    val dxOut = when {
                        x < origLeft -> origLeft - x
                        x >= origRight -> x - origRight + 1
                        else -> 0
                    }
                    val dyOut = when {
                        y < origTop -> origTop - y
                        y >= origBottom -> y - origBottom + 1
                        else -> 0
                    }
                    val distOut = hypot(dxOut.toFloat(), dyOut.toFloat())
                    val blendAlpha = (0.35f + (distOut / 120f).coerceIn(0f, 0.45f)) * m

                    val xL = (x - radius).coerceIn(0, fullW - 1)
                    val xR = (x + radius).coerceIn(0, fullW - 1)
                    val yU = (y - radius).coerceIn(0, fullH - 1)
                    val yD = (y + radius).coerceIn(0, fullH - 1)

                    val c0 = pixels[idx]
                    val cL = pixels[row + xL]
                    val cR = pixels[row + xR]
                    val cU = pixels[yU * fullW + x]
                    val cD = pixels[yD * fullW + x]

                    val avgR = (Color.red(cL) + Color.red(cR) + Color.red(cU) + Color.red(cD)) * 0.25f
                    val avgG = (Color.green(cL) + Color.green(cR) + Color.green(cU) + Color.green(cD)) * 0.25f
                    val avgB = (Color.blue(cL) + Color.blue(cR) + Color.blue(cU) + Color.blue(cD)) * 0.25f

                    val nr = (Color.red(c0) * (1f - blendAlpha) + avgR * blendAlpha).roundToInt().coerceIn(0, 255)
                    val ng = (Color.green(c0) * (1f - blendAlpha) + avgG * blendAlpha).roundToInt().coerceIn(0, 255)
                    val nb = (Color.blue(c0) * (1f - blendAlpha) + avgB * blendAlpha).roundToInt().coerceIn(0, 255)
                    scratch[ly * tile.width + lx] = Color.argb(255, nr, ng, nb)
                }
            }
            // Write tile scratch back
            for (y in y0 until y1) {
                val row = y * fullW
                val ly = y - tile.top
                for (x in x0 until x1) {
                    val idx = row + x
                    if (mask[idx] > 0.02f) {
                        pixels[idx] = scratch[ly * tile.width + (x - tile.left)]
                    }
                }
            }
        }
    }

    /**
     * Border Histogram Matching (Reinhard per-channel mean/std alignment against adjacent 32px photo rim)
     * + Deterministic Sensor Grain Re-Injection matching `noiseSigma`.
     */
    private fun matchBorderHistogramAndGrain(
        synthPixels: IntArray,
        origPixels: IntArray,
        featherMask: FloatArray,
        fullW: Int,
        fullH: Int,
        origLeft: Int,
        origTop: Int,
        origW: Int,
        origH: Int,
        noiseSigma: Float
    ) {
        val rim = 32
        var refR = 0.0; var refG = 0.0; var refB = 0.0
        var refR2 = 0.0; var refG2 = 0.0; var refB2 = 0.0
        var refN = 0L

        for (y in 0 until origH) {
            val onBorderY = y < rim || y >= origH - rim
            val row = y * origW
            for (x in 0 until origW) {
                if (!onBorderY && x >= rim && x < origW - rim) continue
                val p = origPixels[row + x]
                val r = Color.red(p).toDouble(); val g = Color.green(p).toDouble(); val b = Color.blue(p).toDouble()
                refR += r; refG += g; refB += b
                refR2 += r * r; refG2 += g * g; refB2 += b * b
                refN++
            }
        }
        if (refN < 16L) return

        val mRefR = refR / refN; val mRefG = refG / refN; val mRefB = refB / refN
        val sRefR = sqrt(max(1.0, refR2 / refN - mRefR * mRefR))
        val sRefG = sqrt(max(1.0, refG2 / refN - mRefG * mRefG))
        val sRefB = sqrt(max(1.0, refB2 / refN - mRefB * mRefB))

        var synR = 0.0; var synG = 0.0; var synB = 0.0
        var synR2 = 0.0; var synG2 = 0.0; var synB2 = 0.0
        var synN = 0L
        for (i in synthPixels.indices) {
            if (featherMask[i] < 0.5f) continue
            val p = synthPixels[i]
            val r = Color.red(p).toDouble(); val g = Color.green(p).toDouble(); val b = Color.blue(p).toDouble()
            synR += r; synG += g; synB += b
            synR2 += r * r; synG2 += g * g; synB2 += b * b
            synN++
        }
        if (synN < 16L) return

        val mSynR = synR / synN; val mSynG = synG / synN; val mSynB = synB / synN
        val sSynR = sqrt(max(1.0, synR2 / synN - mSynR * mSynR))
        val sSynG = sqrt(max(1.0, synG2 / synN - mSynG * mSynG))
        val sSynB = sqrt(max(1.0, synB2 / synN - mSynB * mSynB))

        val gainR = (sRefR / sSynR).coerceIn(0.75, 1.35)
        val gainG = (sRefG / sSynG).coerceIn(0.75, 1.35)
        val gainB = (sRefB / sSynB).coerceIn(0.75, 1.35)
        val grainAmp = (noiseSigma * 255f).coerceIn(1.2f, 12f)

        for (y in 0 until fullH) {
            val row = y * fullW
            for (x in 0 until fullW) {
                val idx = row + x
                val m = featherMask[idx]
                if (m <= 0.01f) continue
                val p = synthPixels[idx]
                val r0 = Color.red(p).toDouble()
                val g0 = Color.green(p).toDouble()
                val b0 = Color.blue(p).toDouble()

                // Soft 45% histogram pull toward original rim statistics so local color tone stays natural
                val tr = mRefR + (r0 - mSynR) * gainR
                val tg = mRefG + (g0 - mSynG) * gainG
                val tb = mRefB + (b0 - mSynB) * gainB

                val hBlend = 0.45 * m
                val grain = (deterministicHashSigned(x, y) * grainAmp * m).toDouble()

                val fr = (r0 * (1.0 - hBlend) + tr * hBlend + grain).roundToInt().coerceIn(0, 255)
                val fg = (g0 * (1.0 - hBlend) + tg * hBlend + grain).roundToInt().coerceIn(0, 255)
                val fb = (b0 * (1.0 - hBlend) + tb * hBlend + grain).roundToInt().coerceIn(0, 255)
                synthPixels[idx] = Color.argb(255, fr, fg, fb)
            }
        }
    }

    private fun deterministicHashSigned(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        val u = ((n xor (n ushr 16)) and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat()
        return (u * 2f) - 1f
    }

    private fun downscaleForConstrainedBiRefNet(bitmap: Bitmap, context: Context?): Bitmap {
        val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = am?.let { android.app.ActivityManager.MemoryInfo().also(it::getMemoryInfo) }
        val totalMb = (mi?.totalMem ?: 0L) / (1024L * 1024L)
        val maxSide = if (totalMb in 1L..3_200L) 768 else 1024
        val curMax = max(bitmap.width, bitmap.height)
        if (curMax <= maxSide) return bitmap
        val s = maxSide.toFloat() / curMax.coerceAtLeast(1)
        val nw = (bitmap.width * s).roundToInt().coerceAtLeast(64)
        val nh = (bitmap.height * s).roundToInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(bitmap, nw, nh, true)
    }

    private fun runBiRefNetInference(
        session: InferenceSessionHandle?,
        bitmap: Bitmap,
        targetW: Int,
        targetH: Int
    ): FloatArray? {
        if (session == null) return null
        val brSz = 1024 // birefnet_lite_fp16.onnx expects static [1, 3, 1024, 1024]
        val (tensor, lb) = bitmapToLetterboxNormalizedChw(bitmap, brSz, brSz)
        val inName = session.inputNames.firstOrNull() ?: "input_image"
        val outTensor = session.runTensorWithShape(
            floatInputs = mapOf(inName to Pair(tensor, longArrayOf(1, 3, brSz.toLong(), brSz.toLong())))
        )
        val outH = outTensor?.shape?.getOrNull(outTensor.shape.size - 2)?.toInt() ?: brSz
        val outW = outTensor?.shape?.lastOrNull()?.toInt() ?: brSz
        val data = outTensor?.data ?: return null
        if (data.size < outW * outH) return null
        val fullAlpha = FloatArray(outW * outH) { sigmoid(data[it]) }
        return unpadAndBilinearUpscale(fullAlpha, outW, outH, lb, targetW, targetH)
    }

    private fun computeContinuousAlphaMatteFallback(pixels: IntArray, w: Int, h: Int): FloatArray =
        com.cleanlr.mask.SaliencyMattingFallback.computeSubjectSaliencyMatte(pixels, w, h)

    private fun computeGroundPlaneAwareDepthFallback(pixels: IntArray, alpha: FloatArray, w: Int, h: Int): FloatArray =
        com.cleanlr.mask.SaliencyMattingFallback.computeEdgeAwareDepthMap(pixels, alpha, w, h)

    private fun sampleSubjectFocalDepth(alpha: FloatArray, depth: FloatArray, w: Int, h: Int): Float {
        var sum = 0.0
        var wSum = 0.0
        for (i in 0 until w * h) {
            if (alpha[i] > 0.65f) {
                sum += depth[i] * alpha[i]
                wSum += alpha[i]
            }
        }
        return if (wSum > 10.0) (sum / wSum).toFloat().coerceIn(0.1f, 0.9f) else 0.42f
    }

    private fun decontaminateForegroundEdges(
        origPixels: IntArray,
        cleanPlate: Bitmap,
        alpha: FloatArray,
        w: Int,
        h: Int
    ): Bitmap {
        val bgPixels = IntArray(w * h)
        cleanPlate.getPixels(bgPixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (i in 0 until w * h) {
            val a = alpha[i]
            val op = origPixels[i]
            if (a <= 0.05f || a >= 0.96f) {
                out[i] = op
            } else {
                val bp = bgPixels[i]
                val fr = decontaminatePixel(Color.red(op).toFloat(), Color.red(bp).toFloat(), a).roundToInt()
                val fg = decontaminatePixel(Color.green(op).toFloat(), Color.green(bp).toFloat(), a).roundToInt()
                val fb = decontaminatePixel(Color.blue(op).toFloat(), Color.blue(bp).toFloat(), a).roundToInt()
                out[i] = Color.argb(255, fr, fg, fb)
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }

    private fun measureSubjectNoiseSigma(pixels: IntArray, alpha: FloatArray, w: Int, h: Int): Float {
        val luma = FloatArray(w * h) { i ->
            val p = pixels[i]
            (0.2126f * Color.red(p) + 0.7152f * Color.green(p) + 0.0722f * Color.blue(p)) / 255f
        }
        return measureNoiseSigmaFromLuma(luma, alpha, w, h)
    }

    private fun pack16BitDepthBitmap(depth: FloatArray, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h) { i ->
            val v16 = (depth[i].coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
            val hi = (v16 shr 8) and 0xFF
            val lo = v16 and 0xFF
            Color.argb(255, hi, lo, hi)
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    private fun floatMaskToBitmap(mask: FloatArray, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h) { i ->
            val v = (mask[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            Color.argb(255, v, v, v)
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    private fun normalizeDepthArray(raw: FloatArray, count: Int): FloatArray {
        var mn = Float.MAX_VALUE; var mx = -Float.MAX_VALUE
        for (i in 0 until count) {
            if (raw[i] < mn) mn = raw[i]
            if (raw[i] > mx) mx = raw[i]
        }
        val span = (mx - mn).coerceAtLeast(1e-5f)
        // Depth Anything V2 outputs inverse disparity (larger = closer); invert to physical distance Z
        return FloatArray(count) { i -> (1f - ((raw[i] - mn) / span)).coerceIn(0.05f, 1f) }
    }

    private fun resampleFloatGrid(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        if (sw == dw && sh == dh) return src
        val dst = FloatArray(dw * dh)
        for (y in 0 until dh) {
            val sy = ((y.toFloat() / dh) * sh).toInt().coerceIn(0, sh - 1)
            for (x in 0 until dw) {
                val sx = ((x.toFloat() / dw) * sw).toInt().coerceIn(0, sw - 1)
                dst[y * dw + x] = src[sy * sw + sx]
            }
        }
        return dst
    }

    private fun bitmapPixelsToChwFloat(pixels: IntArray, w: Int, h: Int): FloatArray {
        val plane = w * h
        val out = FloatArray(plane * 3)
        for (i in 0 until plane) {
            val p = pixels[i]
            out[i] = Color.red(p) / 255f
            out[plane + i] = Color.green(p) / 255f
            out[2 * plane + i] = Color.blue(p) / 255f
        }
        return out
    }

    private fun bitmapPixelsToNormalizedChwFloat(pixels: IntArray, w: Int, h: Int): FloatArray {
        val plane = w * h
        val out = FloatArray(plane * 3)
        for (i in 0 until plane) {
            val p = pixels[i]
            out[i] = ((Color.red(p) / 255f) - 0.485f) / 0.229f
            out[plane + i] = ((Color.green(p) / 255f) - 0.456f) / 0.224f
            out[2 * plane + i] = ((Color.blue(p) / 255f) - 0.406f) / 0.225f
        }
        return out
    }

    private fun sigmoid(x: Float): Float = (1f / (1f + exp(-x.coerceIn(-20f, 20f))))

    /**
     * Sharpens soft Subject/Sky/Object mask halos along crisp neural boundaries detected by TEED/LDC.
     * Falls back cleanly to the input [mask] unchanged when neither edge model is installed offline.
     */
    suspend fun refineMaskEdgesWithNeuralMap(
        context: Context,
        bitmap: Bitmap,
        mask: FloatArray,
        maskW: Int,
        maskH: Int,
        modelManager: ModelManager,
        highDetail: Boolean = false,
        strength: Float = 0.6f
    ): FloatArray {
        val edgeProb = NeuralEdgeEngine.inferEdgeMap(
            context = context,
            bitmap = bitmap,
            modelManager = modelManager,
            highDetail = highDetail,
            targetW = maskW,
            targetH = maskH
        ) ?: return mask
        return NeuralEdgeEngine.applyEdgeStopToMask(mask, edgeProb, strength)
    }
}
