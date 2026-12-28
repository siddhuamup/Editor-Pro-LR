package com.cleanlr.export

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.model.EditRecipe
import java.io.OutputStream

/**
 * Task T9: MediaStore Scoped Storage Writer & Native Share Sheet Helper
 *
 * Enforces atomic IS_PENDING write transactions into Pictures/CleanLightroom,
 * zero partial-file leaks on error, Exif/XMP metadata checklist adherence,
 * graphic PNG logo & text watermark rendering, Baseline DNG TIFF-EP tags,
 * and compliant ACTION_SEND sharing.
 */
object MediaStoreWriter {

    const val TAG = "MediaStoreWriter"
    const val DIRECTORY_PICTURES = "Pictures"
    const val ALBUM_DIRECTORY = "StudioRAW"
    const val RELATIVE_PATH = "$DIRECTORY_PICTURES/$ALBUM_DIRECTORY"

    /**
     * Specification for native share sheet dispatch.
     */
    data class ShareRequest(
        val uriString: String,
        val mimeType: String,
        val chooserTitle: String = "Share Photo",
        val grantReadPermission: Boolean = true
    )

    /**
     * Builds a [ShareRequest] configuration for sharing.
     */
    fun buildShareRequest(
        imageUriString: String,
        format: ExportFormat,
        chooserTitle: String = "Share Photo"
    ): ShareRequest {
        return ShareRequest(
            uriString = imageUriString,
            mimeType = getMimeType(format),
            chooserTitle = chooserTitle,
            grantReadPermission = true
        )
    }

    /**
     * Resolves appropriate MIME type string based on [ExportFormat].
     */
    fun getMimeType(format: ExportFormat): String = when (format) {
        ExportFormat.JPEG -> "image/jpeg"
        ExportFormat.PNG -> "image/png"
        ExportFormat.WEBP -> "image/webp"
        ExportFormat.TIFF -> "image/tiff"
        ExportFormat.AVIF -> "image/avif"
        ExportFormat.DNG_ORIGINAL -> "image/x-adobe-dng"
    }

    /**
     * Resolves standard file extension string based on [ExportFormat].
     */
    fun getExtension(format: ExportFormat): String = when (format) {
        ExportFormat.JPEG -> "jpg"
        ExportFormat.PNG -> "png"
        ExportFormat.WEBP -> "webp"
        ExportFormat.TIFF -> "tif"
        ExportFormat.AVIF -> "avif"
        ExportFormat.DNG_ORIGINAL -> "dng"
    }

    /**
     * Resolves [Bitmap.CompressFormat] compatible across Android API levels.
     */
    fun getCompressFormat(format: ExportFormat): Bitmap.CompressFormat = when (format) {
        ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
        ExportFormat.PNG, ExportFormat.TIFF, ExportFormat.DNG_ORIGINAL -> Bitmap.CompressFormat.PNG
        ExportFormat.AVIF -> runCatching { Bitmap.CompressFormat.valueOf("AVIF") }
            .getOrElse {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
                else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            }
        ExportFormat.WEBP -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
    }

    fun resolveFilename(config: ExportConfig, customFilename: String?): String {
        val ext = getExtension(config.format)
        if (customFilename != null) return "$customFilename.$ext"
        val tpl = config.filenameTemplate.ifBlank { "{name}_{date}" }
        val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val base = tpl
            .replace("{name}", "StudioRAW")
            .replace("{date}", dateStr)
            .replace("{format}", ext.uppercase())
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")
        return "$base.$ext"
    }

    fun postProcessExportBitmap(source: Bitmap, config: ExportConfig): Bitmap {
        var working = source
        val targetMax = config.customWidthPx?.coerceAtLeast(64) ?: config.maxDimension?.coerceAtLeast(64)
        val targetMinH = config.customHeightPx?.coerceAtLeast(64)
        if (targetMax != null || targetMinH != null) {
            val aspect = source.width.toFloat() / source.height.coerceAtLeast(1)
            val newW: Int
            val newH: Int
            if (targetMax != null && targetMinH != null) {
                newW = targetMax
                newH = targetMinH
            } else if (targetMax != null) {
                if (source.width >= source.height) {
                    newW = targetMax
                    newH = (targetMax / aspect).toInt().coerceAtLeast(1)
                } else {
                    newH = targetMax
                    newW = (targetMax * aspect).toInt().coerceAtLeast(1)
                }
            } else {
                newH = targetMinH!!
                newW = (newH * aspect).toInt().coerceAtLeast(1)
            }
            if (newW != working.width || newH != working.height) {
                working = Bitmap.createScaledBitmap(working, newW, newH, true)
            }
        }
        if (config.outputSharpening != OutputSharpening.NONE) {
            val sharpened = applyUnsharpMaskPass(working, config.outputSharpening.amount)
            if (working !== source && !working.isRecycled) working.recycle()
            working = sharpened
        }

        val isLogoWatermark = config.includeWatermark &&
            config.watermarkStyle == "PNG Logo" &&
            !config.watermarkImagePath.isNullOrBlank()
        val isTextWatermark = config.includeWatermark &&
            !isLogoWatermark &&
            config.watermarkText.isNotBlank()

        if (isLogoWatermark) {
            val logoBmp = runCatching { BitmapFactory.decodeFile(config.watermarkImagePath) }.getOrNull()
            if (logoBmp != null && !logoBmp.isRecycled && logoBmp.width > 0 && logoBmp.height > 0) {
                val out = ensureMutableArgb8888(working, source)
                val canvas = android.graphics.Canvas(out)
                val alphaInt = (config.watermarkOpacity.coerceIn(0.1f, 1.0f) * 255).toInt()
                val margin = (out.width * 0.03f).coerceAtLeast(16f)
                val requestedW = (out.width * (config.watermarkSizePercent.coerceIn(1.0f, 40.0f) / 100f))
                    .coerceIn(24f, out.width * 0.6f)
                val logoAspect = logoBmp.height.toFloat() / logoBmp.width.coerceAtLeast(1)
                val targetH = (requestedW * logoAspect).coerceIn(16f, out.height * 0.6f)
                val targetW = targetH / logoAspect

                val pos = config.watermarkPosition.coerceIn(0, 8)
                val col = pos % 3
                val row = pos / 3
                val left = when (col) {
                    0 -> margin
                    1 -> (out.width - targetW) * 0.5f
                    else -> out.width - margin - targetW
                }
                val top = when (row) {
                    0 -> margin
                    1 -> (out.height - targetH) * 0.5f
                    else -> out.height - margin - targetH
                }
                val dstRect = android.graphics.RectF(left, top, left + targetW, top + targetH)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = alphaInt
                }
                canvas.drawBitmap(logoBmp, null, dstRect, paint)
                logoBmp.recycle()
                working = out
            }
        } else if (isTextWatermark) {
            val out = ensureMutableArgb8888(working, source)
            val c = android.graphics.Canvas(out)
            val alphaInt = (config.watermarkOpacity.coerceIn(0.1f, 1.0f) * 255).toInt()
            val tf = when (config.watermarkFont) {
                "Serif" -> android.graphics.Typeface.SERIF
                "Mono" -> android.graphics.Typeface.MONOSPACE
                else -> android.graphics.Typeface.SANS_SERIF
            }
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(alphaInt, 255, 255, 255)
                textSize = (out.width * (config.watermarkSizePercent.coerceIn(1.0f, 8.0f) / 100f)).coerceIn(18f, 140f)
                typeface = android.graphics.Typeface.create(tf, android.graphics.Typeface.BOLD)
                setShadowLayer(4f, 1.5f, 1.5f, android.graphics.Color.argb((alphaInt * 0.75f).toInt(), 0, 0, 0))
            }
            val margin = (out.width * 0.03f).coerceAtLeast(16f)
            val pos = config.watermarkPosition.coerceIn(0, 8)
            val col = pos % 3
            val row = pos / 3
            p.textAlign = when (col) {
                0 -> android.graphics.Paint.Align.LEFT
                1 -> android.graphics.Paint.Align.CENTER
                else -> android.graphics.Paint.Align.RIGHT
            }
            val x = when (col) {
                0 -> margin
                1 -> out.width * 0.5f
                else -> out.width - margin
            }
            val fm = p.fontMetrics
            val y = when (row) {
                0 -> margin - fm.ascent
                1 -> out.height * 0.5f - (fm.ascent + fm.descent) * 0.5f
                else -> out.height - margin - fm.descent
            }
            if (config.watermarkStyle == "Badge") {
                val tw = p.measureText(config.watermarkText)
                val padX = p.textSize * 0.55f
                val padY = p.textSize * 0.35f
                val bxLeft = when (col) {
                    0 -> x - padX
                    1 -> x - tw * 0.5f - padX
                    else -> x - tw - padX
                }
                val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb((alphaInt * 0.48f).toInt(), 18, 18, 22)
                }
                val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = (p.textSize * 0.06f).coerceAtLeast(1.5f)
                    color = android.graphics.Color.argb((alphaInt * 0.8f).toInt(), 255, 255, 255)
                }
                val rect = android.graphics.RectF(bxLeft, y + fm.ascent - padY, bxLeft + tw + padX * 2f, y + fm.descent + padY)
                c.drawRoundRect(rect, p.textSize * 0.4f, p.textSize * 0.4f, bgPaint)
                c.drawRoundRect(rect, p.textSize * 0.4f, p.textSize * 0.4f, strokePaint)
            }
            c.drawText(config.watermarkText, x, y, p)
            working = out
        }
        if (config.borderStyle != ExportBorderStyle.NONE) {
            val framed = GalleryFrameRenderer.applyFrame(working, config)
            if (framed !== working && working !== source && !working.isRecycled) {
                working.recycle()
            }
            working = framed
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && config.colorSpace != ExportColorSpace.SRGB) {
            runCatching {
                val targetCs = when (config.colorSpace) {
                    ExportColorSpace.DISPLAY_P3 -> android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3)
                    ExportColorSpace.ADOBE_RGB -> android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.ADOBE_RGB)
                    ExportColorSpace.SRGB -> android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
                }
                val converted = Bitmap.createBitmap(working.width, working.height, Bitmap.Config.ARGB_8888, true, targetCs)
                val c = android.graphics.Canvas(converted)
                c.drawBitmap(working, 0f, 0f, null)
                if (working !== source && !working.isRecycled) working.recycle()
                working = converted
            }
        }
        return working
    }

    private fun ensureMutableArgb8888(working: Bitmap, originalSource: Bitmap): Bitmap {
        return if (working === originalSource || !working.isMutable || working.config != Bitmap.Config.ARGB_8888) {
            working.copy(Bitmap.Config.ARGB_8888, true).also {
                if (working !== originalSource && !working.isRecycled) working.recycle()
            }
        } else {
            working
        }
    }

    private fun applyUnsharpMaskPass(bmp: Bitmap, strength: Float): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w < 3 || h < 3) return bmp
        val src = IntArray(w * h)
        bmp.getPixels(src, 0, w, 0, 0, w, h)
        val dst = src.copyOf()
        val k = strength.coerceIn(0f, 1f) * 0.65f
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val c = src[row + x]
                val up = src[row - w + x]
                val dn = src[row + w + x]
                val lf = src[row + x - 1]
                val rt = src[row + x + 1]
                val avgR = (((up shr 16) and 0xFF) + ((dn shr 16) and 0xFF) + ((lf shr 16) and 0xFF) + ((rt shr 16) and 0xFF)) * 0.25f
                val avgG = (((up shr 8) and 0xFF) + ((dn shr 8) and 0xFF) + ((lf shr 8) and 0xFF) + ((rt shr 8) and 0xFF)) * 0.25f
                val avgB = ((up and 0xFF) + (dn and 0xFF) + (lf and 0xFF) + (rt and 0xFF)) * 0.25f
                val r = ((c shr 16) and 0xFF)
                val g = ((c shr 8) and 0xFF)
                val b = (c and 0xFF)
                val nr = (r + (r - avgR) * k).toInt().coerceIn(0, 255)
                val ng = (g + (g - avgG) * k).toInt().coerceIn(0, 255)
                val nb = (b + (b - avgB) * k).toInt().coerceIn(0, 255)
                dst[row + x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun srgbToLinear16(c8: Int): Int {
        val c = (c8 and 0xFF) / 255.0
        val lin = if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        return (lin * 65535.0).toInt().coerceIn(0, 65535)
    }

    /**
     * Baseline Little-Endian TIFF / 16-bit LinearRaw DNG Encoder.
     * - When [includeDngTags] is false: writes uncompressed 32-bit 8-bit/channel RGBA TIFF.
     * - When [includeDngTags] is true: writes a genuine 16-bit LinearRaw DNG (DNG v1.4 spec)
     *   with linearized 16-bit RGB channels, PhotometricInterpretation = 34892 (LinearRaw),
     *   DNGVersion, DNGBackwardVersion, UniqueCameraModel, ColorMatrix1 (D65),
     *   AsShotNeutral, and CalibrationIlluminant1 = 21 (D65).
     */
    private fun writeUncompressedTiff(
        bitmap: Bitmap,
        outStream: OutputStream,
        includeDngTags: Boolean = false,
        cameraModel: String = "StudioRAW Mobile"
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val ifdOffset = 8

        if (includeDngTags) {
            val rowBytes = w * 6 // 3 channels * 16 bits
            val stripByteCount = rowBytes * h
            val entryCount = 17
            val nextIfdOffsetPos = ifdOffset + 2 + entryCount * 12
            val bitsPerSampleOffset = nextIfdOffsetPos + 4 // 3 * SHORT = 6 bytes

            val cleanModel = cameraModel.trim().let { raw ->
                when {
                    raw.isBlank() -> "StudioRAW Mobile"
                    raw.length < 4 -> "CleanLightroom $raw"
                    else -> raw
                }
            }
            val modelBytes = (cleanModel + "\u0000").toByteArray(Charsets.US_ASCII)
            val paddedModelBytes = if (modelBytes.size % 2 == 0) modelBytes else modelBytes + byteArrayOf(0)
            val uniqueCameraModelOffset = bitsPerSampleOffset + 6
            val colorMatrix1Offset = uniqueCameraModelOffset + paddedModelBytes.size // 9 * SRATIONAL (8 bytes) = 72 bytes
            val asShotNeutralOffset = colorMatrix1Offset + 72 // 3 * RATIONAL (8 bytes) = 24 bytes
            val pixelDataOffset = asShotNeutralOffset + 24

            val header = java.nio.ByteBuffer.allocate(pixelDataOffset).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            header.put(0x49.toByte()); header.put(0x49.toByte()) // "II" little endian
            header.putShort(42)
            header.putInt(ifdOffset)
            header.putShort(entryCount.toShort())

            fun putTag(tag: Int, type: Int, count: Int, valueOrOffset: Int) {
                header.putShort(tag.toShort())
                header.putShort(type.toShort())
                header.putInt(count)
                header.putInt(valueOrOffset)
            }

            fun putByte4InlineTag(tag: Int, b0: Int, b1: Int, b2: Int, b3: Int) {
                header.putShort(tag.toShort())
                header.putShort(1.toShort()) // BYTE
                header.putInt(4)
                header.put(b0.toByte())
                header.put(b1.toByte())
                header.put(b2.toByte())
                header.put(b3.toByte())
            }

            // Strictly ascending IFD0 tags per TIFF/EP & Adobe DNG 1.4 spec
            putTag(254, 4, 1, 0)                                     // NewSubfileType = Full-res
            putTag(256, 4, 1, w)                                     // ImageWidth
            putTag(257, 4, 1, h)                                     // ImageLength
            putTag(258, 3, 3, bitsPerSampleOffset)                   // BitsPerSample = [16, 16, 16]
            putTag(259, 3, 1, 1)                                     // Compression = None
            putTag(262, 3, 1, 34892)                                 // PhotometricInterpretation = LinearRaw
            putTag(273, 4, 1, pixelDataOffset)                       // StripOffsets
            putTag(277, 3, 1, 3)                                     // SamplesPerPixel = 3 (RGB LinearRaw)
            putTag(278, 4, 1, h)                                     // RowsPerStrip
            putTag(279, 4, 1, stripByteCount)                        // StripByteCounts
            putTag(284, 3, 1, 1)                                     // PlanarConfiguration = Chunky
            putByte4InlineTag(50706, 1, 4, 0, 0)                     // DNGVersion = [1, 4, 0, 0]
            putByte4InlineTag(50707, 1, 4, 0, 0)                     // DNGBackwardVersion = [1, 4, 0, 0]
            putTag(50708, 2, modelBytes.size, uniqueCameraModelOffset) // UniqueCameraModel
            putTag(50721, 10, 9, colorMatrix1Offset)                 // ColorMatrix1 (SRATIONAL x 9)
            putTag(50728, 5, 3, asShotNeutralOffset)                 // AsShotNeutral (RATIONAL x 3)
            putTag(50778, 3, 1, 21)                                  // CalibrationIlluminant1 = D65 (21)
            header.putInt(0)                                         // Next IFD = 0

            // BitsPerSample [16, 16, 16]
            repeat(3) { header.putShort(16) }
            // UniqueCameraModel
            header.put(paddedModelBytes)
            // ColorMatrix1: Standard CIE XYZ D65 -> Linear sRGB matrix (scaled by 10000)
            val d65XyzToSrgb = intArrayOf(
                32406, -15372, -4986,
                -9689, 18758, 415,
                557, -2040, 10570
            )
            for (v in d65XyzToSrgb) {
                header.putInt(v)
                header.putInt(10000)
            }
            // AsShotNeutral = [1/1, 1/1, 1/1]
            repeat(3) {
                header.putInt(1)
                header.putInt(1)
            }
            outStream.write(header.array())

            val pixels = IntArray(w)
            val rowBuf = ByteArray(rowBytes)
            for (y in 0 until h) {
                bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val p = pixels[x]
                    val r16 = srgbToLinear16(p shr 16)
                    val g16 = srgbToLinear16(p shr 8)
                    val b16 = srgbToLinear16(p)
                    val off = x * 6
                    rowBuf[off] = (r16 and 0xFF).toByte()
                    rowBuf[off + 1] = ((r16 shr 8) and 0xFF).toByte()
                    rowBuf[off + 2] = (g16 and 0xFF).toByte()
                    rowBuf[off + 3] = ((g16 shr 8) and 0xFF).toByte()
                    rowBuf[off + 4] = (b16 and 0xFF).toByte()
                    rowBuf[off + 5] = ((b16 shr 8) and 0xFF).toByte()
                }
                outStream.write(rowBuf)
            }
            outStream.flush()
            return
        }

        val rowBytes = w * 4
        val stripByteCount = rowBytes * h
        val entryCount = 11
        val nextIfdOffsetPos = ifdOffset + 2 + entryCount * 12
        val bitsPerSampleOffset = nextIfdOffsetPos + 4
        val pixelDataOffset = bitsPerSampleOffset + 8

        val header = java.nio.ByteBuffer.allocate(pixelDataOffset).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put(0x49.toByte()); header.put(0x49.toByte()) // "II" little endian
        header.putShort(42)
        header.putInt(ifdOffset)
        header.putShort(entryCount.toShort())

        fun putTag(tag: Int, type: Int, count: Int, valueOrOffset: Int) {
            header.putShort(tag.toShort())
            header.putShort(type.toShort())
            header.putInt(count)
            header.putInt(valueOrOffset)
        }

        putTag(256, 4, 1, w)                    // ImageWidth
        putTag(257, 4, 1, h)                    // ImageLength
        putTag(258, 3, 4, bitsPerSampleOffset)  // BitsPerSample [8,8,8,8]
        putTag(259, 3, 1, 1)                    // Compression = None
        putTag(262, 3, 1, 2)                    // PhotometricInterpretation = RGB
        putTag(273, 4, 1, pixelDataOffset)      // StripOffsets
        putTag(277, 3, 1, 4)                    // SamplesPerPixel
        putTag(278, 4, 1, h)                    // RowsPerStrip
        putTag(279, 4, 1, stripByteCount)       // StripByteCounts
        putTag(284, 3, 1, 1)                    // PlanarConfiguration = Chunky
        putTag(338, 3, 1, 2)                    // ExtraSamples = Unassociated Alpha
        header.putInt(0)                        // Next IFD = 0
        repeat(4) { header.putShort(8) }
        outStream.write(header.array())

        val pixels = IntArray(w)
        val rowBuf = ByteArray(rowBytes)
        for (y in 0 until h) {
            bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = pixels[x]
                val off = x * 4
                rowBuf[off] = ((p shr 16) and 0xFF).toByte()
                rowBuf[off + 1] = ((p shr 8) and 0xFF).toByte()
                rowBuf[off + 2] = (p and 0xFF).toByte()
                rowBuf[off + 3] = ((p shr 24) and 0xFF).toByte()
            }
            outStream.write(rowBuf)
        }
        outStream.flush()
    }

    private fun isRawSource(resolver: ContentResolver, sourceUri: Uri?): Boolean {
        if (sourceUri == null) return false
        val mime = runCatching { resolver.getType(sourceUri) }.getOrNull()
        if (mime != null && mime.lowercase() in MediaAsset.RAW_MIME_TYPES) return true

        val displayName = runCatching {
            resolver.query(sourceUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: sourceUri.lastPathSegment.orEmpty()

        return MediaAsset.isRawFile(displayName, mime)
    }

    /**
     * Saves a rendered [bitmap] to Android MediaStore in Pictures/CleanLightroom
     * using atomic [MediaStore.Images.Media.IS_PENDING] protection.
     */
    suspend fun saveImage(
        context: Context,
        bitmap: Bitmap,
        config: ExportConfig,
        recipe: EditRecipe? = null,
        sourceUri: Uri? = null,
        customFilename: String? = null
    ): Uri {
        val resolver = context.contentResolver
        val mimeType = getMimeType(config.format)
        val compressFormat = getCompressFormat(config.format)
        val filename = resolveFilename(config, customFilename)
        val srBitmap = if (config.superResolution2x) {
            runCatching {
                com.cleanlr.ai.AiExtendedPipelines.upscaleSuperRes(context, bitmap, 2)
            }.getOrDefault(bitmap)
        } else {
            bitmap
        }
        val processedBitmap = postProcessExportBitmap(srBitmap, config)
        if (srBitmap !== bitmap && srBitmap !== processedBitmap && !srBitmap.isRecycled) {
            srBitmap.recycle()
        }
        var signedC2pa: C2paSignedManifest? = null
        val sourceExif = sourceUri?.let { sUri ->
            runCatching {
                resolver.openInputStream(sUri)?.use { inStream ->
                    androidx.exifinterface.media.ExifInterface(inStream)
                }
            }.getOrNull()
        }

        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val targetUri = resolver.insert(collectionUri, contentValues)
            ?: throw IllegalStateException("MediaStore insert returned null for $filename")

        try {
            // 1. Stream bitmap encoding or RAW/DNG copy or Baseline DNG TIFF-EP synthesis
            resolver.openOutputStream(targetUri)?.use { outStream: OutputStream ->
                when (config.format) {
                    ExportFormat.TIFF -> writeUncompressedTiff(processedBitmap, outStream, includeDngTags = false)
                    ExportFormat.DNG_ORIGINAL -> {
                        val rawSource = isRawSource(resolver, sourceUri)
                        val copied = if (rawSource && sourceUri != null) {
                            resolver.openInputStream(sourceUri)?.use { inp -> inp.copyTo(outStream) > 0L } ?: false
                        } else {
                            false
                        }
                        if (!copied) {
                            val make = sourceExif?.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE).orEmpty()
                            val model = sourceExif?.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL).orEmpty()
                            val uniqueModel = listOf(make, model).filter { it.isNotBlank() }.joinToString(" ")
                                .ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "StudioRAW Mobile" } }
                            writeUncompressedTiff(
                                bitmap = processedBitmap,
                                outStream = outStream,
                                includeDngTags = true,
                                cameraModel = uniqueModel
                            )
                        }
                    }
                    else -> {
                        if (config.includeContentCredentials && config.format == ExportFormat.JPEG) {
                            val baos = java.io.ByteArrayOutputStream()
                            val ok = processedBitmap.compress(compressFormat, config.quality, baos)
                            if (!ok) throw IllegalStateException("Failed to compress JPEG")
                            val jpegBytes = baos.toByteArray()
                            signedC2pa = C2paManifestSigner.buildAndSignManifest(
                                assetBytes = jpegBytes,
                                recipe = recipe ?: EditRecipe()
                            )
                            val tempFile = java.io.File(context.cacheDir, "c2pa_${System.currentTimeMillis()}.jpg")
                            tempFile.writeBytes(jpegBytes)
                            C2paManifestSigner.injectJpegJumbfBox(tempFile, signedC2pa!!)
                            tempFile.inputStream().use { it.copyTo(outStream) }
                            tempFile.delete()
                        } else {
                            val compressed = processedBitmap.compress(compressFormat, config.quality, outStream)
                            if (!compressed) {
                                throw IllegalStateException("Failed to compress bitmap into $mimeType")
                            }
                        }
                    }
                }
            } ?: throw IllegalStateException("Failed to open output stream for $targetUri")
            if (processedBitmap !== bitmap && !processedBitmap.isRecycled) {
                processedBitmap.recycle()
            }

            // 2. Exif / IPTC / XMP metadata checklist & non-destructive recipe embedding
            val supportsExifWrite = config.format == ExportFormat.JPEG ||
                config.format == ExportFormat.WEBP ||
                config.format == ExportFormat.PNG
            if (config.includeExif && supportsExifWrite) {
                try {
                    resolver.openFileDescriptor(targetUri, "rw")?.use { pfd ->
                        val targetExif = androidx.exifinterface.media.ExifInterface(pfd.fileDescriptor)
                        ExportMetadataWriter.applyConfigMetadata(
                            source = sourceExif,
                            target = targetExif,
                            recipe = recipe,
                            config = config,
                            signedC2pa = signedC2pa
                        )
                        targetExif.saveAttributes()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Exif preservation skipped on target storage: ${e.message}")
                }
            }

            // 3. Atomically publish image by clearing IS_PENDING
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentValues.clear()
                contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(targetUri, contentValues, null, null)
            }

            return targetUri
        } catch (e: Exception) {
            // Rollback and delete broken / 0-byte pending record
            runCatching { resolver.delete(targetUri, null, null) }
            throw e
        }
    }

    /**
     * Builds an [Intent.ACTION_SEND] intent to share an exported image with other apps.
     */
    fun createShareIntent(
        imageUri: Uri,
        mimeType: String = "image/jpeg",
        chooserTitle: String = "Share Image"
    ): Intent {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Directly launches the native Android share sheet for [imageUri].
     */
    fun launchShare(
        context: Context,
        imageUri: Uri,
        mimeType: String = "image/jpeg",
        chooserTitle: String = "Share Image"
    ) {
        val intent = createShareIntent(imageUri, mimeType, chooserTitle)
        context.startActivity(intent)
    }

    /**
     * Launches the Android share sheet for one or more selected photo URIs.
     */
    fun launchShareMultiple(
        context: Context,
        imageUris: List<Uri>,
        mimeType: String = "image/*",
        chooserTitle: String = "Share Photos"
    ) {
        if (imageUris.isEmpty()) return
        if (imageUris.size == 1) {
            launchShare(context, imageUris.first(), if (mimeType == "image/*") "image/jpeg" else mimeType, chooserTitle)
            return
        }
        val multiIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mimeType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(imageUris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(multiIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
