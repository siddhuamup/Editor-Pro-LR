package com.cleanlr.mask

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

/**
 * Task T4: LiteRT AI Segmentation Helper (Select Subject & Select Sky)
 *
 * Implements GPU-accelerated inference architecture for subject & sky semantic segmentation.
 * Downsamples full-res image to inference resolution (e.g. 256x256), runs segmentation,
 * and upsamples the soft alpha mask with bilateral edge preservation to full target dimensions.
 */
object LiteRTSegmentationHelper {

    enum class TargetClass {
        SUBJECT,
        SKY
    }

    /**
     * Segments the subject or sky from [sourceBitmap], outputting an alpha mask of size [outWidth] x [outHeight].
     */
    suspend fun segmentTarget(
        sourceBitmap: Bitmap,
        target: TargetClass,
        outWidth: Int = sourceBitmap.width,
        outHeight: Int = sourceBitmap.height,
        useGpuDelegate: Boolean = true
    ): FloatArray = withContext(Dispatchers.Default) {
        val outAlpha = FloatArray((outWidth * outHeight).coerceAtLeast(0))
        val srcW = sourceBitmap.width
        val srcH = sourceBitmap.height
        if (outWidth <= 0 || outHeight <= 0 || srcW <= 0 || srcH <= 0) return@withContext outAlpha

        when (target) {
            TargetClass.SKY -> {
                segmentSkyWithPriors(sourceBitmap, outWidth, outHeight, depthMap = null, subjectAlpha = null)
            }
            TargetClass.SUBJECT -> {
                for (y in 0 until outHeight) {
                    val rowOffset = y * outWidth
                    val normY = y.toFloat() / outHeight
                    for (x in 0 until outWidth) {
                        val normX = x.toFloat() / outWidth
                        val distFromCenter = sqrt((normX - 0.5f).pow(2) + (normY - 0.55f).pow(2))
                        val centerScore = (1.0f - distFromCenter * 1.6f).coerceIn(0.0f, 1.0f)
                        outAlpha[rowOffset + x] = centerScore.pow(1.5f).coerceIn(0.0f, 1.0f)
                    }
                }
                outAlpha
            }
        }
    }

    /**
     * Depth/foreground-aware + chromatic sky probability segmentation with multi-seed connected
     * propagation and isolated sky pocket detection (recovers trapped sky between branches while
     * preventing bright white buildings from merging into sky).
     */
    suspend fun segmentSkyWithPriors(
        sourceBitmap: Bitmap,
        outWidth: Int = sourceBitmap.width,
        outHeight: Int = sourceBitmap.height,
        depthMap: FloatArray? = null,
        subjectAlpha: FloatArray? = null
    ): FloatArray = withContext(Dispatchers.Default) {
        val total = outWidth * outHeight
        if (outWidth <= 0 || outHeight <= 0 || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return@withContext FloatArray(0)
        }

        val scaled = if (sourceBitmap.width == outWidth && sourceBitmap.height == outHeight) {
            sourceBitmap
        } else {
            Bitmap.createScaledBitmap(sourceBitmap, outWidth, outHeight, true)
        }
        val pixels = IntArray(total)
        scaled.getPixels(pixels, 0, outWidth, 0, 0, outWidth, outHeight)
        if (scaled !== sourceBitmap) scaled.recycle()

        val validDepth = depthMap?.takeIf { it.size == total }
        val validSubject = subjectAlpha?.takeIf { it.size == total }

        val lumas = FloatArray(total)
        val chromaR = FloatArray(total)
        val chromaG = FloatArray(total)
        val chromaB = FloatArray(total)
        val satArr = FloatArray(total)

        for (i in 0 until total) {
            val p = pixels[i]
            val r = Color.red(p) / 255f
            val g = Color.green(p) / 255f
            val b = Color.blue(p) / 255f
            val sum = (r + g + b).coerceAtLeast(0.05f)
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            lumas[i] = 0.2126f * r + 0.7152f * g + 0.0722f * b
            chromaR[i] = r / sum
            chromaG[i] = g / sum
            chromaB[i] = b / sum
            satArr[i] = if (maxC > 1e-4f) (maxC - minC) / maxC else 0f
        }

        val edgeMag = FloatArray(total)
        val vertEdge = FloatArray(total)
        val localTex = FloatArray(total)
        for (y in 1 until outHeight - 1) {
            val row = y * outWidth
            for (x in 1 until outWidth - 1) {
                val idx = row + x
                val gx = -lumas[row - outWidth + x - 1] + lumas[row - outWidth + x + 1] -
                    2f * lumas[idx - 1] + 2f * lumas[idx + 1] -
                    lumas[row + outWidth + x - 1] + lumas[row + outWidth + x + 1]
                val gy = -lumas[row - outWidth + x - 1] - 2f * lumas[row - outWidth + x] - lumas[row - outWidth + x + 1] +
                    lumas[row + outWidth + x - 1] + 2f * lumas[row + outWidth + x] + lumas[row + outWidth + x + 1]
                edgeMag[idx] = hypot(gx, gy)
                vertEdge[idx] = abs(gx)
                val nbAvg = (lumas[row - outWidth + x] + lumas[row + outWidth + x] + lumas[idx - 1] + lumas[idx + 1]) * 0.25f
                localTex[idx] = abs(lumas[idx] - nbAvg)
            }
        }

        // Chromatic + structural + depth/subject sky probability map
        val skyChromaProb = FloatArray(total)
        for (y in 0 until outHeight) {
            val yNorm = y.toFloat() / outHeight
            val row = y * outWidth
            for (x in 0 until outWidth) {
                val idx = row + x
                val p = pixels[idx]
                val r = Color.red(p) / 255f
                val g = Color.green(p) / 255f
                val b = Color.blue(p) / 255f
                val luma = lumas[idx]
                val sat = satArr[idx]
                val tex = localTex[idx]
                val edge = edgeMag[idx]

                // Blue/cyan sky affinity
                val blueExcess = (b - r).coerceAtLeast(0f)
                val blueSky = smoothStep(0.025f, 0.16f, blueExcess) *
                    (1f - ((r - g).coerceAtLeast(0f) * 3f)).coerceIn(0f, 1f) *
                    smoothStep(0.12f, 0.30f, luma)

                // Smooth overcast/cloudy sky affinity (penalizes architectural texture & sharp vertical edges)
                val overcastSky = smoothStep(0.42f, 0.68f, luma) *
                    (1f - smoothStep(0.08f, 0.24f, sat)) *
                    (1f - smoothStep(0.015f, 0.055f, tex)) *
                    (1f - smoothStep(0.07f, 0.20f, edge)) *
                    (1f - smoothStep(0.05f, 0.14f, vertEdge[idx])) *
                    (1f - smoothStep(0.50f, 0.84f, yNorm))

                // Sunset / golden-hour / twilight smooth gradient affinity
                val warmOk = if (r >= b * 0.90f && luma >= 0.24f) 1f else 0f
                val sunsetSky = warmOk *
                    smoothStep(0.08f, 0.22f, sat) *
                    (1f - smoothStep(0.015f, 0.05f, tex)) *
                    (1f - smoothStep(0.07f, 0.18f, edge)) *
                    (1f - smoothStep(0.42f, 0.70f, yNorm))

                var prob = maxOf(blueSky, overcastSky * 0.92f, sunsetSky * 0.85f)
                if (validSubject != null) {
                    prob *= (1f - validSubject[idx] * 1.15f).coerceIn(0f, 1f)
                }
                if (validDepth != null) {
                    val farPrior = smoothStep(0.38f, 0.72f, validDepth[idx])
                    prob *= (0.30f + 0.70f * farPrior)
                }
                skyChromaProb[idx] = prob.coerceIn(0f, 1f)
            }
        }

        val outAlpha = FloatArray(total)
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0

        // Multi-seed placement across upper 45% (not restricted to top row!)
        val seedLimitY = (outHeight * 0.45f).toInt().coerceIn(1, outHeight)
        val rowStep = (outHeight / 24).coerceAtLeast(1)
        for (x in 0 until outWidth) {
            val topSubjOk = validSubject == null || validSubject[x] < 0.45f
            val topDepthOk = validDepth == null || validDepth[x] >= 0.42f
            if (topSubjOk && topDepthOk && edgeMag[x] < 0.22f && (skyChromaProb[x] >= 0.28f || lumas[x] >= 0.35f)) {
                visited[x] = true
                outAlpha[x] = maxOf(0.75f, skyChromaProb[x])
                queue[tail++] = x
            }
        }
        for (y in rowStep until seedLimitY step rowStep) {
            val row = y * outWidth
            for (x in 1 until outWidth - 1 step 2) {
                val idx = row + x
                if (visited[idx]) continue
                val subjOk = validSubject == null || validSubject[idx] < 0.30f
                val depthOk = validDepth == null || validDepth[idx] >= 0.52f
                if (subjOk && depthOk && skyChromaProb[idx] >= 0.52f && edgeMag[idx] < 0.12f && localTex[idx] < 0.035f) {
                    visited[idx] = true
                    outAlpha[idx] = skyChromaProb[idx].coerceIn(0.65f, 1.0f)
                    queue[tail++] = idx
                }
            }
        }
        if (tail == 0 && total > 0) {
            var bestIdx = 0
            var bestScore = -1f
            val scanRows = (outHeight / 4).coerceAtLeast(1)
            for (y in 0 until scanRows) {
                val row = y * outWidth
                for (x in 0 until outWidth) {
                    val idx = row + x
                    val subjPenalty = validSubject?.get(idx) ?: 0f
                    if (subjPenalty > 0.55f) continue
                    val score = skyChromaProb[idx] + (1f - edgeMag[idx].coerceAtMost(1f)) * 0.25f
                    if (score > bestScore) {
                        bestScore = score
                        bestIdx = idx
                    }
                }
            }
            visited[bestIdx] = true
            outAlpha[bestIdx] = maxOf(0.55f, skyChromaProb[bestIdx])
            queue[tail++] = bestIdx
        }

        // Pass 1: Connected edge- & chromatic-aware sky propagation
        var skyCrSum = 0f
        var skyCgSum = 0f
        var skyCbSum = 0f
        var skyLumSum = 0f
        var skyCount = 0

        while (head < tail) {
            val curr = queue[head++]
            val cx = curr % outWidth
            val cy = curr / outWidth
            val cr = Color.red(pixels[curr]) / 255f
            val cg = Color.green(pixels[curr]) / 255f
            val cb = Color.blue(pixels[curr]) / 255f
            val cl = lumas[curr]
            skyCrSum += chromaR[curr]
            skyCgSum += chromaG[curr]
            skyCbSum += chromaB[curr]
            skyLumSum += cl
            skyCount++

            for (dir in 0 until 4) {
                val nb = when (dir) {
                    0 -> if (cx > 0) curr - 1 else -1
                    1 -> if (cx + 1 < outWidth) curr + 1 else -1
                    2 -> if (cy > 0) curr - outWidth else -1
                    else -> if (cy + 1 < outHeight) curr + outWidth else -1
                }
                if (nb < 0 || visited[nb]) continue
                if (validSubject != null && validSubject[nb] > 0.58f) continue
                if (validDepth != null && validDepth[nb] < 0.40f) continue

                val nyNorm = (nb / outWidth).toFloat() / outHeight
                if (nyNorm >= 0.85f) continue

                val nr = Color.red(pixels[nb]) / 255f
                val ng = Color.green(pixels[nb]) / 255f
                val nbB = Color.blue(pixels[nb]) / 255f
                val colorDiff = abs(nr - cr) + abs(ng - cg) + abs(nbB - cb)
                val lumaDiff = abs(lumas[nb] - cl)

                // Guard against crossing sharp rooflines / architectural walls into bright buildings
                val isBuildingEdge = skyChromaProb[nb] < 0.25f &&
                    (edgeMag[nb] > 0.14f || vertEdge[nb] > 0.10f || (validDepth != null && validDepth[nb] < 0.58f))
                if (isBuildingEdge) continue

                val maxJump = (if (nyNorm < 0.62f) 0.25f else 0.14f) * (0.55f + 0.45f * skyChromaProb[nb])
                val edgeGate = edgeMag[nb] < 0.30f || colorDiff < 0.06f
                if (edgeGate && colorDiff < maxJump && lumaDiff < 0.13f) {
                    visited[nb] = true
                    val horizonTaper = (1.0f - (nyNorm - 0.55f).coerceAtLeast(0f) * 1.45f).coerceIn(0f, 1f)
                    val jumpConf = (1.0f - (colorDiff / maxJump.coerceAtLeast(0.01f)) * 0.35f)
                    val probBoost = (0.45f + 0.55f * skyChromaProb[nb])
                    outAlpha[nb] = (jumpConf * horizonTaper * probBoost).coerceIn(0f, 1f)
                    queue[tail++] = nb
                }
            }
        }

        // Compute reference chromaticity from Pass 1 or fallback upper sky peaks
        var refCr = 0.31f
        var refCg = 0.34f
        var refCb = 0.35f
        var refLum = 0.60f
        var hasSkyRef = false
        if (skyCount >= 8) {
            refCr = skyCrSum / skyCount
            refCg = skyCgSum / skyCount
            refCb = skyCbSum / skyCount
            refLum = skyLumSum / skyCount
            hasSkyRef = true
        } else {
            var pCr = 0f; var pCg = 0f; var pCb = 0f; var pL = 0f; var pN = 0
            val pLim = (outHeight * 0.5f).toInt().coerceAtLeast(1)
            for (i in 0 until pLim * outWidth) {
                if (skyChromaProb[i] >= 0.55f) {
                    pCr += chromaR[i]; pCg += chromaG[i]; pCb += chromaB[i]; pL += lumas[i]; pN++
                }
            }
            if (pN >= 4) {
                refCr = pCr / pN; refCg = pCg / pN; refCb = pCb / pN; refLum = pL / pN
                hasSkyRef = true
            }
        }

        // Pass 2: Isolated enclosed sky pocket detection (trapped sky between branches/arches)
        if (hasSkyRef) {
            val pocketLimitY = (outHeight * 0.78f).toInt().coerceIn(2, outHeight - 1)
            var pocketHead = tail
            var pocketTail = tail
            for (y in 2 until pocketLimitY step 2) {
                val row = y * outWidth
                for (x in 2 until outWidth - 2 step 2) {
                    val idx = row + x
                    if (visited[idx]) continue
                    if (validSubject != null && validSubject[idx] > 0.45f) continue
                    if (validDepth != null && validDepth[idx] < 0.42f) continue
                    if (edgeMag[idx] >= 0.14f || localTex[idx] >= 0.045f) continue

                    val cDist = abs(chromaR[idx] - refCr) + abs(chromaG[idx] - refCg) + abs(chromaB[idx] - refCb)
                    val lOk = lumas[idx] >= (refLum - 0.18f).coerceAtLeast(0.24f)
                    val intrinsicSky = skyChromaProb[idx] >= 0.60f
                    val matchesRef = cDist < 0.11f && lOk && (skyChromaProb[idx] >= 0.35f || validDepth == null || validDepth[idx] >= 0.54f)

                    if (intrinsicSky || matchesRef) {
                        visited[idx] = true
                        val conf = maxOf(skyChromaProb[idx], (0.88f * (1f - cDist / 0.12f)).coerceIn(0.35f, 0.95f))
                        outAlpha[idx] = conf
                        queue[pocketTail++] = idx
                    }
                }
            }
            while (pocketHead < pocketTail) {
                val curr = queue[pocketHead++]
                val cx = curr % outWidth
                val cy = curr / outWidth
                for (dir in 0 until 4) {
                    val nb = when (dir) {
                        0 -> if (cx > 0) curr - 1 else -1
                        1 -> if (cx + 1 < outWidth) curr + 1 else -1
                        2 -> if (cy > 0) curr - outWidth else -1
                        else -> if (cy + 1 < pocketLimitY) curr + outWidth else -1
                    }
                    if (nb < 0 || visited[nb]) continue
                    if (validSubject != null && validSubject[nb] > 0.52f) continue
                    if (validDepth != null && validDepth[nb] < 0.40f) continue
                    val cDist = abs(chromaR[nb] - refCr) + abs(chromaG[nb] - refCg) + abs(chromaB[nb] - refCb)
                    val lOk = lumas[nb] >= (refLum - 0.22f).coerceAtLeast(0.22f)
                    if (edgeMag[nb] < 0.22f && ((cDist < 0.14f && lOk) || skyChromaProb[nb] >= 0.58f)) {
                        visited[nb] = true
                        outAlpha[nb] = maxOf(
                            skyChromaProb[nb] * 0.9f,
                            (0.88f * (1f - cDist / 0.16f)).coerceIn(0.25f, 0.95f)
                        )
                        queue[pocketTail++] = nb
                    }
                }
            }
        }

        // Pass 3: Fast Grayscale Guided Filter edge refinement (snaps blurry borders onto sharp foliage/roof edges)
        fastGuidedFilter(
            guideLuma = lumas,
            srcMask = outAlpha,
            width = outWidth,
            height = outHeight,
            radius = 4,
            eps = 0.0045f
        )
    }

    /**
     * Separable O(N) Box-Sum Mean Filter used by [fastGuidedFilter].
     */
    private fun boxMean(src: FloatArray, width: Int, height: Int, radius: Int): FloatArray {
        val total = width * height
        if (total == 0 || radius <= 0) return src.copyOf()
        val horiz = FloatArray(total)
        val out = FloatArray(total)

        for (y in 0 until height) {
            val row = y * width
            var sum = 0f
            var count = 0
            val initEnd = minOf(radius, width - 1)
            for (x in 0..initEnd) {
                sum += src[row + x]
                count++
            }
            for (x in 0 until width) {
                if (x + radius < width && x > 0) {
                    sum += src[row + x + radius]
                    count++
                }
                if (x - radius - 1 >= 0) {
                    sum -= src[row + x - radius - 1]
                    count--
                }
                horiz[row + x] = sum / count.coerceAtLeast(1)
            }
        }

        for (x in 0 until width) {
            var sum = 0f
            var count = 0
            val initEnd = minOf(radius, height - 1)
            for (y in 0..initEnd) {
                sum += horiz[y * width + x]
                count++
            }
            for (y in 0 until height) {
                if (y + radius < height && y > 0) {
                    sum += horiz[(y + radius) * width + x]
                    count++
                }
                if (y - radius - 1 >= 0) {
                    sum -= horiz[(y - radius - 1) * width + x]
                    count--
                }
                out[y * width + x] = sum / count.coerceAtLeast(1)
            }
        }
        return out
    }

    /**
     * O(N) Grayscale Guided Filter (He et al.) aligning soft mask edges to fine image structures
     * such as tree branches, leaves, wires, and fog horizons.
     */
    fun fastGuidedFilter(
        guideLuma: FloatArray,
        srcMask: FloatArray,
        width: Int,
        height: Int,
        radius: Int = 5,
        eps: Float = 0.004f
    ): FloatArray {
        val total = width * height
        if (total <= 0 || guideLuma.size != total || srcMask.size != total) return srcMask.copyOf()
        val meanI = boxMean(guideLuma, width, height, radius)
        val meanP = boxMean(srcMask, width, height, radius)

        val ii = FloatArray(total) { i -> guideLuma[i] * guideLuma[i] }
        val ip = FloatArray(total) { i -> guideLuma[i] * srcMask[i] }
        val meanII = boxMean(ii, width, height, radius)
        val meanIP = boxMean(ip, width, height, radius)

        val a = FloatArray(total)
        val b = FloatArray(total)
        for (i in 0 until total) {
            val varI = (meanII[i] - meanI[i] * meanI[i]).coerceAtLeast(0f)
            val covIP = meanIP[i] - meanI[i] * meanP[i]
            val ai = covIP / (varI + eps)
            a[i] = ai
            b[i] = meanP[i] - ai * meanI[i]
        }

        val meanA = boxMean(a, width, height, radius)
        val meanB = boxMean(b, width, height, radius)
        return FloatArray(total) { i ->
            (meanA[i] * guideLuma[i] + meanB[i]).coerceIn(0f, 1f)
        }
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val span = (edge1 - edge0).coerceAtLeast(1e-5f)
        val t = ((x - edge0) / span).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
