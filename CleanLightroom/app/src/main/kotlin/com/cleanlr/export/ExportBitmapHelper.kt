package com.cleanlr.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.cleanlr.engine.CropGeometryEngine
import com.cleanlr.model.CropAdjustments
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared export bitmap decoding and geometric crop utilities.
 * Ensures exported images obey EXIF orientation and exact canvas crop/aspect ratios
 * even when full-resolution tiled rendering is used.
 */
object ExportBitmapHelper {

    fun loadOrientedBitmap(
        context: Context,
        uri: Uri,
        maxSourceEdge: Int = 4096
    ): Bitmap? {
        // Priority 1: Native 16-bit C++ LibRaw decode for RAW/DNG when compiled
        com.cleanlr.raw.NativeRawDemosaic.decodeRawFileToHighBitDepthBitmap(context, uri, maxSourceEdge)?.let {
            return it
        }

        // Priority 2: Android API 28+ ImageDecoder with Display P3 wide color space
        // Guarantees 1:1 Preview == Full-Res Export parity on RAW (.dng) and wide-gamut (.heic) photos
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val p3Decoded = runCatching {
                val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
                android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3))
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val longest = max(srcW, srcH)
                    if (longest > maxSourceEdge && maxSourceEdge > 0) {
                        val scale = maxSourceEdge.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (srcW * scale).toInt().coerceAtLeast(1),
                            (srcH * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }.onFailure { e ->
                android.util.Log.w("ExportBitmapHelper", "ImageDecoder P3 export fallback for $uri: ${e.message}")
            }.getOrNull()
            if (p3Decoded != null) return p3Decoded
        }

        // Priority 3: Legacy API < 28 / fallback BitmapFactory with smart sub-sampling & EXIF orientation
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { exifStream ->
                ExifInterface(exifStream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        var sampleSize = 1
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        if (maxDim > maxSourceEdge && maxSourceEdge > 0) {
            while ((maxDim / sampleSize) > maxSourceEdge) {
                sampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val matrix = Matrix()
        var needsTransform = false
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> {
                matrix.postRotate(90f)
                needsTransform = true
            }
            ExifInterface.ORIENTATION_ROTATE_180 -> {
                matrix.postRotate(180f)
                needsTransform = true
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> {
                matrix.postRotate(270f)
                needsTransform = true
            }
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
                matrix.postScale(-1f, 1f)
                needsTransform = true
            }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.postScale(1f, -1f)
                needsTransform = true
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
                needsTransform = true
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
                needsTransform = true
            }
        }

        if (!needsTransform) return decoded

        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }
        return oriented
    }

    fun computeCroppedOutputDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        crop: CropAdjustments
    ): Pair<Int, Int> {
        val (effW, effH) = CropGeometryEngine.effectiveImageDimensions(
            sourceWidth,
            sourceHeight,
            crop.rotationDegrees
        )
        val spanW = (crop.right - crop.left).coerceIn(CropGeometryEngine.MIN_CROP_SPAN, 1f)
        val spanH = (crop.bottom - crop.top).coerceIn(CropGeometryEngine.MIN_CROP_SPAN, 1f)
        val outW = (effW * spanW).roundToInt().coerceAtLeast(1)
        val outH = (effH * spanH).roundToInt().coerceAtLeast(1)
        return outW to outH
    }

    fun hasActiveCropOrGeometry(crop: CropAdjustments): Boolean {
        return abs(crop.left) > 0.0005f ||
            abs(crop.top) > 0.0005f ||
            abs(crop.right - 1f) > 0.0005f ||
            abs(crop.bottom - 1f) > 0.0005f ||
            abs(crop.rotationDegrees % 360f) > 0.01f ||
            abs(crop.straightenAngle) > 0.01f ||
            crop.flipHorizontal ||
            crop.flipVertical ||
            abs(crop.verticalPerspective) > 0.01f ||
            abs(crop.horizontalPerspective) > 0.01f ||
            abs(crop.distortion) > 0.01f ||
            abs(crop.geometryRotate) > 0.01f ||
            abs(crop.geometryAspect) > 0.01f ||
            abs(crop.geometryScale - 100f) > 0.01f ||
            abs(crop.geometryXOffset) > 0.01f ||
            abs(crop.geometryYOffset) > 0.01f ||
            crop.constrainCrop
    }

    /**
     * Exact CPU inverse-mapping fallback matching Stage 9 geometry & crop math
     * for ultra-high-res bitmaps (> GL_MAX_TEXTURE_SIZE) after Stage 1..8 tile grading.
     */
    fun applyCropAndGeometryToBitmap(
        gradedSource: Bitmap,
        crop: CropAdjustments
    ): Bitmap {
        val srcW = gradedSource.width.coerceAtLeast(1)
        val srcH = gradedSource.height.coerceAtLeast(1)
        val (outW, outH) = computeCroppedOutputDimensions(srcW, srcH, crop)

        val (effW, effH) = CropGeometryEngine.effectiveImageDimensions(srcW, srcH, crop.rotationDegrees)
        val effAspect = (effW / effH).coerceAtLeast(0.05f)
        val normRot = (((crop.rotationDegrees % 360f) + 360f) % 360f)
        val rotSteps = ((normRot / 90f).roundToInt()) % 4
        val totalAngleRad = Math.toRadians((crop.straightenAngle + crop.geometryRotate).toDouble()).toFloat()
        val constrainedExtraScale = CropGeometryEngine.computeConstrainedScale(crop, effAspect)
        val safeScale = ((crop.geometryScale / 100f).coerceIn(0.25f, 4.0f) * constrainedExtraScale).coerceAtLeast(0.1f)
        val stretchX = 2.0.pow((crop.geometryAspect / 100.0) * 0.5).toFloat()
        val vPersp = (crop.verticalPerspective / 100f) * 0.45f
        val hPersp = (crop.horizontalPerspective / 100f) * 0.45f
        val flipX = if (crop.flipHorizontal) -1f else 1f
        val flipY = if (crop.flipVertical) -1f else 1f
        val offsetX = (crop.geometryXOffset / 100f) * 0.5f
        val offsetY = (crop.geometryYOffset / 100f) * 0.5f
        val distortion = crop.distortion / 100f
        val cosA = cos(totalAngleRad)
        val sinA = sin(totalAngleRad)
        val hasAngle = abs(totalAngleRad) > 0.00001f
        val hasDistortion = abs(distortion) > 0.0001f

        val srcPixels = IntArray(srcW * srcH)
        gradedSource.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)
        val outPixels = IntArray(outW * outH)
        val matteColor = if (crop.isExpandEnabled) 0xFF202024.toInt() else 0xFF121212.toInt()

        for (y in 0 until outH) {
            val ly = crop.top + (crop.bottom - crop.top) * ((y + 0.5f) / outH)
            val rowOff = y * outW
            for (x in 0 until outW) {
                val lx = crop.left + (crop.right - crop.left) * ((x + 0.5f) / outW)
                var cx = (lx - 0.5f - offsetX) / safeScale * stretchX
                var cy = (ly - 0.5f - offsetY) / safeScale / stretchX

                val denom = 1f + vPersp * cy + hPersp * cx
                if (denom <= 0.08f) {
                    outPixels[rowOff + x] = matteColor
                    continue
                }
                cx /= denom
                cy /= denom

                if (hasAngle) {
                    val ax = cx * effAspect
                    val rx = ax * cosA + cy * sinA
                    val ry = -ax * sinA + cy * cosA
                    cx = rx / effAspect
                    cy = ry
                }

                if (hasDistortion) {
                    val dx = cx * effAspect
                    val r2 = dx * dx + cy * cy
                    val factor = 1f + distortion * 0.35f * r2
                    cx *= factor
                    cy *= factor
                }

                cx *= flipX
                cy *= flipY

                val rcX: Float
                val rcY: Float
                when (rotSteps) {
                    1 -> {
                        rcX = cy
                        rcY = -cx
                    }
                    2 -> {
                        rcX = -cx
                        rcY = -cy
                    }
                    3 -> {
                        rcX = -cy
                        rcY = cx
                    }
                    else -> {
                        rcX = cx
                        rcY = cy
                    }
                }

                val sxNorm = rcX + 0.5f
                val syNorm = rcY + 0.5f
                if (sxNorm < 0f || sxNorm > 1f || syNorm < 0f || syNorm > 1f) {
                    outPixels[rowOff + x] = matteColor
                    continue
                }

                val sx = (sxNorm * (srcW - 1)).coerceIn(0f, (srcW - 1).toFloat())
                val sy = (syNorm * (srcH - 1)).coerceIn(0f, (srcH - 1).toFloat())
                val x0 = sx.toInt()
                val y0 = sy.toInt()
                val x1 = (x0 + 1).coerceAtMost(srcW - 1)
                val y1 = (y0 + 1).coerceAtMost(srcH - 1)
                val fx = sx - x0
                val fy = sy - y0

                val c00 = srcPixels[y0 * srcW + x0]
                val c10 = srcPixels[y0 * srcW + x1]
                val c01 = srcPixels[y1 * srcW + x0]
                val c11 = srcPixels[y1 * srcW + x1]

                val r = bilerpChannel(c00, c10, c01, c11, 16, fx, fy)
                val g = bilerpChannel(c00, c10, c01, c11, 8, fx, fy)
                val b = bilerpChannel(c00, c10, c01, c11, 0, fx, fy)
                outPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, outW, 0, 0, outW, outH)
        }
    }

    private fun bilerpChannel(
        c00: Int,
        c10: Int,
        c01: Int,
        c11: Int,
        shift: Int,
        fx: Float,
        fy: Float
    ): Int {
        val v00 = (c00 ushr shift) and 0xFF
        val v10 = (c10 ushr shift) and 0xFF
        val v01 = (c01 ushr shift) and 0xFF
        val v11 = (c11 ushr shift) and 0xFF
        val top = v00 + (v10 - v00) * fx
        val bot = v01 + (v11 - v01) * fx
        return (top + (bot - top) * fy).roundToInt().coerceIn(0, 255)
    }
}
