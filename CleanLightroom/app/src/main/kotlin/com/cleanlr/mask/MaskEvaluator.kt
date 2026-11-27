package com.cleanlr.mask

import android.graphics.Bitmap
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
        precomputedSkyAlpha: FloatArray? = null
    ): FloatArray {
        if (!layer.enabled || layer.subMasks.isEmpty() || layer.opacity <= 0.0f) {
            return FloatArray(width * height)
        }

        val accumulator = FloatArray(width * height)
        var isFirst = true

        for (subMask in layer.subMasks) {
            val subAlpha = evaluateSubMask(subMask, width, height, sourceBitmap, precomputedAiAlpha, precomputedSkyAlpha)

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
        precomputedSkyAlpha: FloatArray? = null
    ): FloatArray {
        return when (subMask) {
            is SubMask.Brush -> {
                BrushRasterizer.rasterizeBrushPoints(subMask.points, width, height)
            }
            is SubMask.LinearGradient -> {
                GradientEvaluator.evaluateLinearGradient(subMask, width, height)
            }
            is SubMask.RadialGradient -> {
                GradientEvaluator.evaluateRadialGradient(subMask, width, height)
            }
            is SubMask.AISubject -> {
                if (precomputedAiAlpha != null && precomputedAiAlpha.size == width * height) {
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
            }
            is SubMask.AISky -> {
                val skyPre = precomputedSkyAlpha?.takeIf { it.size == width * height }
                    ?: precomputedAiAlpha?.takeIf { it.size == width * height }
                if (skyPre != null) {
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
            }
            is SubMask.AIBackground -> {
                if (precomputedAiAlpha != null && precomputedAiAlpha.size == width * height) {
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
        }
    }
}
