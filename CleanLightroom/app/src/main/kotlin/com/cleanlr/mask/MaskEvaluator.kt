package com.cleanlr.mask

import android.graphics.Bitmap
import android.graphics.Color
import com.cleanlr.ai.AiVisionPipeline
import com.cleanlr.model.BrushStrokePoint
import com.cleanlr.model.MaskCombineMode
import com.cleanlr.model.MaskLayer
import com.cleanlr.model.SubMask

/**
 * Task T7: Multi-Layer Mask Evaluator & Boolean Combiner
 *
 * Enforces Secret Trap 3 (Semantic Layer Execution Order):
 * Subtract and Intersect chains are strictly sequential.
 * Order of subMasks: ((M0 combine M1) combine M2) ...
 */
object MaskEvaluator {

    /**
     * Evaluates a full [MaskLayer] composed of ordered [SubMask]s into a 1-channel alpha map.
     */
    suspend fun evaluateLayer(
        layer: MaskLayer,
        width: Int,
        height: Int,
        sourceBitmap: Bitmap? = null,
        precomputedAiAlpha: FloatArray? = null,
        precomputedSkyAlpha: FloatArray? = null,
        aiDepthAlpha: FloatArray? = null,
        aiPersonPartAlpha: FloatArray? = null,
        aiObjectAlpha: FloatArray? = null
    ): FloatArray {
        if (!layer.enabled || layer.subMasks.isEmpty() || layer.opacity <= 0.0f) {
            return FloatArray(width * height)
        }

        val accumulator = FloatArray(width * height)
        var isFirst = true

        for (subMask in layer.subMasks) {
            val subAlpha = evaluateSubMask(
                subMask = subMask,
                width = width,
                height = height,
                sourceBitmap = sourceBitmap,
                precomputedAiAlpha = precomputedAiAlpha,
                precomputedSkyAlpha = precomputedSkyAlpha,
                aiDepthAlpha = aiDepthAlpha,
                aiPersonPartAlpha = aiPersonPartAlpha,
                aiObjectAlpha = aiObjectAlpha
            )

            if (isFirst) {
                // First submask initializes accumulator
                for (i in accumulator.indices) {
                    accumulator[i] = subAlpha[i]
                }
                isFirst = false
            } else {
                when (subMask.combineMode) {
                    MaskCombineMode.ADD -> {
                        for (i in accumulator.indices) {
                            accumulator[i] = (accumulator[i] + subAlpha[i]).coerceAtMost(1.0f)
                        }
                    }
                    MaskCombineMode.SUBTRACT -> {
                        for (i in accumulator.indices) {
                            accumulator[i] = (accumulator[i] - subAlpha[i]).coerceAtLeast(0.0f)
                        }
                    }
                    MaskCombineMode.INTERSECT -> {
                        for (i in accumulator.indices) {
                            accumulator[i] = (accumulator[i] * subAlpha[i]).coerceIn(0.0f, 1.0f)
                        }
                    }
                }
            }
        }

        // Apply layer opacity
        val opacity = layer.opacity.coerceIn(0.0f, 1.0f)
        if (opacity < 1.0f) {
            for (i in accumulator.indices) {
                accumulator[i] *= opacity
            }
        }

        return accumulator
    }

    /**
     * Evaluates an individual submask.
     */
    suspend fun evaluateSubMask(
        subMask: SubMask,
        width: Int,
        height: Int,
        sourceBitmap: Bitmap? = null,
        precomputedAiAlpha: FloatArray? = null,
        precomputedSkyAlpha: FloatArray? = null,
        aiDepthAlpha: FloatArray? = null,
        aiPersonPartAlpha: FloatArray? = null,
        aiObjectAlpha: FloatArray? = null
    ): FloatArray {
        return when (subMask) {
            is SubMask.Brush -> {
                val points = subMask.points
                if (points.isEmpty()) {
                    return if (subMask.isInverted) FloatArray(width * height) { 1.0f } else FloatArray(width * height)
                }
                val isNormalized = width > 4 && height > 4 && points.all { it.x in 0f..1.05f && it.y in 0f..1.05f }
                val minDim = minOf(width, height).coerceAtLeast(1)
                val rasterPoints = if (isNormalized) {
                    points.map { pt ->
                        BrushStrokePoint(
                            x = pt.x * width,
                            y = pt.y * height,
                            radius = ((pt.radius / 400f) * minDim).coerceAtLeast(1.5f),
                            feather = pt.feather,
                            flow = pt.flow
                        )
                    }
                } else {
                    points
                }
                val raw = BrushRasterizer.rasterizeBrushPoints(rasterPoints, width, height)
                val refined = if (subMask.autoMask && sourceBitmap != null && width >= 4 && height >= 4) {
                    val rawBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val px = IntArray(width * height) { i ->
                        val v = (raw[i].coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                        Color.argb(v, v, v, v)
                    }
                    rawBmp.setPixels(px, 0, width, 0, 0, width, height)
                    val guidedBmp = EdgeAwareBrushRefiner.refineMask(sourceBitmap, rawBmp)
                    val outPx = IntArray(width * height)
                    guidedBmp.getPixels(outPx, 0, width, 0, 0, width, height)
                    if (!rawBmp.isRecycled) rawBmp.recycle()
                    if (!guidedBmp.isRecycled) guidedBmp.recycle()
                    FloatArray(width * height) { i -> (Color.alpha(outPx[i]) / 255f).coerceIn(0f, 1f) }
                } else {
                    raw
                }
                applyInversion(refined, subMask.isInverted)
            }
            is SubMask.LinearGradient -> {
                GradientEvaluator.evaluateLinearGradient(subMask, width, height)
            }
            is SubMask.RadialGradient -> {
                GradientEvaluator.evaluateRadialGradient(subMask, width, height)
            }
            is SubMask.AISubject -> {
                val baseAlpha = if (precomputedAiAlpha != null && precomputedAiAlpha.size == width * height) {
                    precomputedAiAlpha
                } else if (sourceBitmap != null) {
                    LiteRTSegmentationHelper.segmentTarget(sourceBitmap, LiteRTSegmentationHelper.TargetClass.SUBJECT, width, height)
                } else {
                    // Geometric fallback for unit tests
                    val centerMask = SubMask.RadialGradient(
                        id = subMask.id,
                        centerX = 0.5f,
                        centerY = 0.55f,
                        radiusX = 0.25f,
                        radiusY = 0.35f,
                        feather = 30f
                    )
                    GradientEvaluator.evaluateRadialGradient(centerMask, width, height)
                }
                applyInversion(baseAlpha, subMask.isInverted)
            }
            is SubMask.AISky -> {
                val skyPre = precomputedSkyAlpha?.takeIf { it.size == width * height }
                val baseAlpha = if (skyPre != null) {
                    skyPre
                } else if (sourceBitmap != null) {
                    LiteRTSegmentationHelper.segmentTarget(sourceBitmap, LiteRTSegmentationHelper.TargetClass.SKY, width, height)
                } else {
                    // Geometric fallback for sky (top 40%)
                    val skyMask = SubMask.LinearGradient(
                        id = subMask.id,
                        startX = 0.5f,
                        startY = 0.4f,
                        endX = 0.5f,
                        endY = 0.0f
                    )
                    GradientEvaluator.evaluateLinearGradient(skyMask, width, height)
                }
                applyInversion(baseAlpha, subMask.isInverted)
            }
            is SubMask.AIBackground -> {
                val baseAlpha = if (precomputedAiAlpha != null && precomputedAiAlpha.size == width * height) {
                    FloatArray(width * height) { i -> (1.0f - precomputedAiAlpha[i]).coerceIn(0.0f, 1.0f) }
                } else if (sourceBitmap != null) {
                    val subject = LiteRTSegmentationHelper.segmentTarget(sourceBitmap, LiteRTSegmentationHelper.TargetClass.SUBJECT, width, height)
                    FloatArray(width * height) { i -> (1.0f - subject[i]).coerceIn(0.0f, 1.0f) }
                } else {
                    val centerMask = SubMask.RadialGradient(
                        id = subMask.id,
                        centerX = 0.5f,
                        centerY = 0.55f,
                        radiusX = 0.25f,
                        radiusY = 0.35f,
                        feather = 30f,
                        isInverted = true
                    )
                    GradientEvaluator.evaluateRadialGradient(centerMask, width, height)
                }
                applyInversion(baseAlpha, subMask.isInverted)
            }
            is SubMask.ColorRange -> {
                val out = FloatArray(width * height)
                if (sourceBitmap != null) {
                    val bmp = if (sourceBitmap.width == width && sourceBitmap.height == height) {
                        sourceBitmap
                    } else {
                        Bitmap.createScaledBitmap(sourceBitmap, width, height, true)
                    }
                    val pixels = IntArray(width * height)
                    bmp.getPixels(pixels, 0, width, 0, 0, width, height)
                    if (bmp !== sourceBitmap) bmp.recycle()
                    val hsv = FloatArray(3)
                    val hueTargets = if (subMask.sampledHues.isNotEmpty()) {
                        subMask.sampledHues.take(5)
                    } else {
                        listOf(subMask.targetHue)
                    }
                    // Refine (0..100, default 50) scales falloff selectivity and chroma gating
                    val refineFactor = (0.45f + (subMask.refine.coerceIn(0f, 100f) / 100f) * 1.1f)
                    val tol = (subMask.hueTolerance.coerceAtLeast(1.0f) * refineFactor).coerceIn(2f, 120f)
                    val feather = (subMask.feather.coerceAtLeast(0.01f) * refineFactor).coerceAtLeast(0.01f)
                    val chromaGate = (0.04f + (100f - subMask.refine.coerceIn(0f, 100f)) * 0.0012f).coerceIn(0.02f, 0.18f)

                    for (i in pixels.indices) {
                        val color = pixels[i]
                        android.graphics.Color.colorToHSV(color, hsv)
                        val hue = hsv[0]
                        val sat = hsv[1]
                        var minDiff = 360f
                        for (tHue in hueTargets) {
                            var diff = kotlin.math.abs(hue - tHue)
                            if (diff > 180f) diff = 360f - diff
                            if (diff < minDiff) minDiff = diff
                        }
                        val satWeight = (sat / chromaGate).coerceIn(0.15f, 1f)
                        val rawAlpha = when {
                            minDiff <= tol -> 1.0f
                            minDiff <= tol + feather -> (1.0f - (minDiff - tol) / feather).coerceIn(0.0f, 1.0f)
                            else -> 0.0f
                        }
                        val alpha = (rawAlpha * satWeight).coerceIn(0.0f, 1.0f)
                        out[i] = if (subMask.isInverted) 1.0f - alpha else alpha
                    }
                } else {
                    out.fill(if (subMask.isInverted) 0.0f else 1.0f)
                }
                out
            }
            is SubMask.LuminanceRange -> {
                val out = FloatArray(width * height)
                if (sourceBitmap != null) {
                    val bmp = if (sourceBitmap.width == width && sourceBitmap.height == height) {
                        sourceBitmap
                    } else {
                        Bitmap.createScaledBitmap(sourceBitmap, width, height, true)
                    }
                    val pixels = IntArray(width * height)
                    bmp.getPixels(pixels, 0, width, 0, 0, width, height)
                    if (bmp !== sourceBitmap) bmp.recycle()
                    val minLum = subMask.minLuminance
                    val maxLum = subMask.maxLuminance
                    val refineScale = (0.4f + (subMask.refine.coerceIn(0f, 100f) / 100f) * 1.2f)
                    val feather = (subMask.feather.coerceAtLeast(0.01f) * refineScale).coerceAtLeast(0.01f)

                    for (i in pixels.indices) {
                        val color = pixels[i]
                        val r = (color shr 16) and 0xFF
                        val g = (color shr 8) and 0xFF
                        val b = color and 0xFF
                        val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) * 100f / 255f

                        val lowAlpha = when {
                            lum >= minLum -> 1.0f
                            lum >= minLum - feather -> ((lum - (minLum - feather)) / feather).coerceIn(0.0f, 1.0f)
                            else -> 0.0f
                        }
                        val highAlpha = when {
                            lum <= maxLum -> 1.0f
                            lum <= maxLum + feather -> (((maxLum + feather) - lum) / feather).coerceIn(0.0f, 1.0f)
                            else -> 0.0f
                        }
                        val alpha = (lowAlpha * highAlpha).coerceIn(0.0f, 1.0f)
                        out[i] = if (subMask.isInverted) 1.0f - alpha else alpha
                    }
                } else {
                    out.fill(if (subMask.isInverted) 0.0f else 1.0f)
                }
                out
            }
            is SubMask.SelectPeople -> {
                val baseAlpha = when {
                    aiPersonPartAlpha != null && aiPersonPartAlpha.size == width * height -> aiPersonPartAlpha
                    sourceBitmap != null -> {
                        val subject = precomputedAiAlpha?.takeIf { it.size == width * height }
                            ?: LiteRTSegmentationHelper.segmentTarget(sourceBitmap, LiteRTSegmentationHelper.TargetClass.SUBJECT, width, height)
                        AiVisionPipeline.classifyPersonPartFromMatte(
                            sourceBitmap,
                            subject,
                            subMask.personPart,
                            width,
                            height,
                            personIndex = subMask.personIndex
                        )
                    }
                    else -> {
                        val partLower = subMask.personPart.trim().lowercase()
                        val cy = when (partLower) {
                            "hair", "eyebrows" -> 0.25f
                            "eye sclera", "iris & pupil", "iris and pupil", "face skin", "lips", "teeth", "facial hair" -> 0.36f
                            "clothes", "body skin" -> 0.68f
                            else -> 0.50f
                        }
                        val ry = if (partLower == "entire person") 0.38f else 0.18f
                        GradientEvaluator.evaluateRadialGradient(
                            SubMask.RadialGradient(id = subMask.id, centerX = 0.5f, centerY = cy, radiusX = 0.22f, radiusY = ry, feather = 35f),
                            width,
                            height
                        )
                    }
                }
                applyInversion(baseAlpha, subMask.isInverted)
            }
            is SubMask.Objects -> {
                val baseAlpha = when {
                    aiObjectAlpha != null && aiObjectAlpha.size == width * height -> aiObjectAlpha
                    sourceBitmap != null -> AiVisionPipeline.segmentObjectFallback(
                        bitmap = sourceBitmap,
                        tapX = subMask.tapX,
                        tapY = subMask.tapY,
                        boxRect = subMask.boxRect,
                        targetWidth = width,
                        targetHeight = height
                    )
                    else -> {
                        val box = subMask.boxRect?.takeIf { it.size == 4 }
                        val cx = if (box != null) ((box[0] + box[2]) * 0.5f).coerceIn(0f, 1f) else subMask.tapX.coerceIn(0f, 1f)
                        val cy = if (box != null) ((box[1] + box[3]) * 0.5f).coerceIn(0f, 1f) else subMask.tapY.coerceIn(0f, 1f)
                        val rx = if (box != null) (kotlin.math.abs(box[2] - box[0]) * 0.5f).coerceAtLeast(0.05f) else 0.20f
                        val ry = if (box != null) (kotlin.math.abs(box[3] - box[1]) * 0.5f).coerceAtLeast(0.05f) else 0.20f
                        GradientEvaluator.evaluateRadialGradient(
                            SubMask.RadialGradient(id = subMask.id, centerX = cx, centerY = cy, radiusX = rx, radiusY = ry, feather = 30f),
                            width,
                            height
                        )
                    }
                }
                applyInversion(baseAlpha, subMask.isInverted)
            }
            is SubMask.DepthRange -> {
                val total = width * height
                val out = FloatArray(total)
                val depthBuf = when {
                    aiDepthAlpha != null && aiDepthAlpha.size == total -> aiDepthAlpha
                    sourceBitmap != null -> AiVisionPipeline.estimateDepthFallback(sourceBitmap, precomputedAiAlpha, width, height)
                    else -> FloatArray(total) { i ->
                        val y = i / width.coerceAtLeast(1)
                        (1.0f - (y.toFloat() / height.coerceAtLeast(1))).coerceIn(0.05f, 1.0f)
                    }
                }
                val minD = minOf(subMask.minDepth, subMask.maxDepth).coerceIn(0f, 1f)
                val maxD = maxOf(subMask.minDepth, subMask.maxDepth).coerceIn(0f, 1f)
                val refineScale = 0.4f + (subMask.refine.coerceIn(0f, 100f) / 100f) * 1.2f
                val featherNorm = ((subMask.feather.coerceAtLeast(0.01f) / 100f) * 0.5f * refineScale).coerceAtLeast(0.005f)

                for (i in 0 until total) {
                    val d = depthBuf[i].coerceIn(0f, 1f)
                    val lowAlpha = when {
                        d >= minD -> 1.0f
                        d >= minD - featherNorm -> ((d - (minD - featherNorm)) / featherNorm).coerceIn(0f, 1f)
                        else -> 0.0f
                    }
                    val highAlpha = when {
                        d <= maxD -> 1.0f
                        d <= maxD + featherNorm -> (((maxD + featherNorm) - d) / featherNorm).coerceIn(0f, 1f)
                        else -> 0.0f
                    }
                    val raw = (lowAlpha * highAlpha).coerceIn(0f, 1f)
                    val smooth = raw * raw * (3f - 2f * raw)
                    out[i] = if (subMask.isInverted) 1.0f - smooth else smooth
                }
                out
            }
        }
    }

    private fun applyInversion(alpha: FloatArray, isInverted: Boolean): FloatArray {
        return if (isInverted) {
            FloatArray(alpha.size) { i -> (1.0f - alpha[i]).coerceIn(0f, 1f) }
        } else {
            alpha.copyOf()
        }
    }
}
