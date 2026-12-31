package com.cleanlr.ai

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure, stateless, JVM-testable optical & neural tensor math utilities extracted from
 * [AiVisionPipeline] to keep core computer-vision math decoupled from Android/ONNX orchestration.
 */
object AiOpticalMath {

    fun computeLetterbox(srcW: Int, srcH: Int, dstW: Int, dstH: Int): AiVisionPipeline.LetterboxTransform {
        val sw = srcW.coerceAtLeast(1)
        val sh = srcH.coerceAtLeast(1)
        val scale = min(dstW.toFloat() / sw, dstH.toFloat() / sh)
        val scaledW = (sw * scale).roundToInt().coerceIn(1, dstW)
        val scaledH = (sh * scale).roundToInt().coerceIn(1, dstH)
        val padLeft = (dstW - scaledW) / 2
        val padTop = (dstH - scaledH) / 2
        return AiVisionPipeline.LetterboxTransform(sw, sh, dstW, dstH, padLeft, padTop, scaledW, scaledH)
    }

    fun unpadAndBilinearUpscale(
        tensor2d: FloatArray,
        modelOutW: Int,
        modelOutH: Int,
        lb: AiVisionPipeline.LetterboxTransform,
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
        val maxXInt = ceil(maxX.toDouble()).toInt().coerceIn(minXInt, modelOutW - 1)
        val minYInt = minY.toInt()
        val maxYInt = ceil(maxY.toDouble()).toInt().coerceIn(minYInt, modelOutH - 1)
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

    fun computePhysicalCoC(
        depthZ: Float,
        focalPlaneS: Float,
        apertureK: Float,
        maxRadius: Float
    ): Float {
        val safeZ = max(depthZ, 0.05f)
        return (apertureK * abs(depthZ - focalPlaneS) / safeZ).coerceIn(0f, maxRadius)
    }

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

    fun decontaminatePixel(observed: Float, cleanBg: Float, alpha: Float): Float {
        if (alpha >= 0.96f || alpha <= 0.05f) return observed
        val rawFg = (observed - (1f - alpha) * cleanBg) / alpha
        val conf = ((alpha - 0.05f) / 0.35f).coerceIn(0f, 1f)
        return (observed * (1f - conf) + rawFg.coerceIn(0f, 255f) * conf).coerceIn(0f, 255f)
    }

    fun computeScaledLinearAlphasCumprod(
        numSteps: Int = 1000,
        betaStart: Float = 0.00085f,
        betaEnd: Float = 0.012f
    ): FloatArray {
        val startSqrt = sqrt(betaStart)
        val endSqrt = sqrt(betaEnd)
        val out = FloatArray(numSteps)
        var prod = 1.0
        for (i in 0 until numSteps) {
            val t = if (numSteps > 1) i.toFloat() / (numSteps - 1).toFloat() else 0f
            val beta = (startSqrt + (endSqrt - startSqrt) * t).pow(2)
            prod *= (1.0 - beta.toDouble())
            out[i] = prod.toFloat().coerceIn(1e-5f, 1f)
        }
        return out
    }

    /**
     * Robust 2nd–98th percentile depth normalization so outlier bright/dark pixels
     * do not crush mid-ground bokeh depth separation.
     */
    fun normalizeDepthArray(raw: FloatArray, count: Int): FloatArray {
        if (count <= 0) return FloatArray(0)
        val sampleStep = max(1, count / 4096)
        val samples = ArrayList<Float>((count / sampleStep) + 1)
        var i = 0
        while (i < count) {
            val v = raw[i]
            if (v.isFinite()) samples.add(v)
            i += sampleStep
        }
        if (samples.isEmpty()) return FloatArray(count) { 0.5f }
        samples.sort()
        val p02 = samples[((samples.size - 1) * 0.02f).toInt()]
        val p98 = samples[((samples.size - 1) * 0.98f).toInt()]
        val span = (p98 - p02).coerceAtLeast(1e-5f)
        return FloatArray(count) { idx ->
            val v = raw[idx]
            if (v.isFinite()) ((v - p02) / span).coerceIn(0f, 1f) else 0.5f
        }
    }

    fun sigmoid(x: Float): Float = 1f / (1f + exp(-x.coerceIn(-20f, 20f)))

    fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
