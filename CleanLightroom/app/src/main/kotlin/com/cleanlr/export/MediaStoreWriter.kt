package com.cleanlr.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.cleanlr.model.EditRecipe
import java.io.OutputStream

/**
 * Task T9: MediaStore Scoped Storage Writer & Native Share Sheet Helper
 *
 * Enforces atomic IS_PENDING write transactions into Pictures/CleanLightroom,
 * zero partial-file leaks on error, Exif preservation, and compliant ACTION_SEND sharing.
 */
object MediaStoreWriter {

    const val TAG = "MediaStoreWriter"
    const val DIRECTORY_PICTURES = "Pictures"
    const val ALBUM_DIRECTORY = "CleanLightroom"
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
            .replace("{name}", "CleanLR")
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
        if (config.includeWatermark && config.watermarkText.isNotBlank()) {
            val out = if (working === source || !working.isMutable) {
                working.copy(Bitmap.Config.ARGB_8888, true).also {
                    if (working !== source && !working.isRecycled) working.recycle()
                }
            } else working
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

    /**
     * Baseline Little-Endian Uncompressed 32-bit RGBA TIFF Encoder.
     */
    private fun writeUncompressedTiff(bitmap: Bitmap, outStream: OutputStream) {
        val w = bitmap.width
        val h = bitmap.height
        val rowBytes = w * 4
        val stripByteCount = rowBytes * h
        val ifdOffset = 8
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

    /**
     * Saves a rendered [bitmap] to Android MediaStore in Pictures/CleanLightroom
     * using atomic [MediaStore.Images.Media.IS_PENDING] protection.
     *
     * @param context Application or UI context
     * @param bitmap Master rendered bitmap to encode and write
     * @param config Export configuration (format, quality, Exif toggle)
     * @param recipe Non-destructive EditRecipe for XMP embedding
     * @param sourceUri Original source photo Uri for Exif tag copying
     * @param customFilename Optional custom name without extension
     * @return Content Uri of the published photo in MediaStore
     */
    fun saveImage(
        context: Context,
        bitmap: Bitmap,
        config: ExportConfig,
        recipe: EditRecipe? = null,
        sourceUri: Uri? = null,
        customFilename: String? = null
    ): Uri {
        val resolver = context.contentResolver
        val ext = getExtension(config.format)
        val mimeType = getMimeType(config.format)
        val compressFormat = getCompressFormat(config.format)
        val filename = resolveFilename(config, customFilename)
        val processedBitmap = postProcessExportBitmap(bitmap, config)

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
            // 1. Stream bitmap encoding or DNG/Original copy
            resolver.openOutputStream(targetUri)?.use { outStream: OutputStream ->
                when (config.format) {
                    ExportFormat.TIFF -> writeUncompressedTiff(processedBitmap, outStream)
                    ExportFormat.DNG_ORIGINAL -> {
                        val copied = sourceUri?.let { sUri ->
                            resolver.openInputStream(sUri)?.use { inp -> inp.copyTo(outStream) > 0L }
                        } ?: false
                        if (!copied) {
                            writeUncompressedTiff(processedBitmap, outStream)
                        }
                    }
                    else -> {
                        val compressed = processedBitmap.compress(compressFormat, config.quality, outStream)
                        if (!compressed) {
                            throw IllegalStateException("Failed to compress bitmap into $mimeType")
                        }
                    }
                }
            } ?: throw IllegalStateException("Failed to open output stream for $targetUri")
            if (processedBitmap !== bitmap && !processedBitmap.isRecycled) {
                processedBitmap.recycle()
            }

            // 2. Exif preservation & non-destructive recipe embedding (JPEG only)
            if (config.includeExif && config.format == ExportFormat.JPEG && recipe != null) {
                try {
                    resolver.openFileDescriptor(targetUri, "rw")?.use { pfd ->
                        val targetExif = androidx.exifinterface.media.ExifInterface(pfd.fileDescriptor)
                        val sourceExif = sourceUri?.let { sUri ->
                            resolver.openInputStream(sUri)?.use { inStream ->
                                runCatching { androidx.exifinterface.media.ExifInterface(inStream) }.getOrNull()
                            }
                        }
                        ExportMetadataWriter.copyExifTags(
                            source = sourceExif,
                            target = targetExif,
                            stripLocationInfo = config.stripLocationInfo,
                            colorSpace = config.colorSpace
                        )
                        ExportMetadataWriter.embedRecipe(targetExif, recipe)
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
}
