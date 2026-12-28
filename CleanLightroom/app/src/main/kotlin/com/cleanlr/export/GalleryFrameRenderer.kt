package com.cleanlr.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Phase 5 Beat-Lightroom Export Finishing:
 * Renders museum-grade gallery borders, Polaroid EXIF frames, and 2.39:1 cinema letterbox frames
 * around exported bitmaps without altering the underlying pixel color science.
 */
object GalleryFrameRenderer {

    data class FrameGeometry(
        val outWidth: Int,
        val outHeight: Int,
        val imageLeft: Float,
        val imageTop: Float,
        val bottomChinHeight: Float
    )

    /**
     * Pure deterministic frame geometry calculator (JVM-testable without Android Canvas).
     */
    fun computeFrameGeometry(
        srcWidth: Int,
        srcHeight: Int,
        style: ExportBorderStyle
    ): FrameGeometry {
        val w = srcWidth.coerceAtLeast(1)
        val h = srcHeight.coerceAtLeast(1)
        val shortEdge = minOf(w, h).toFloat()

        return when (style) {
            ExportBorderStyle.NONE -> FrameGeometry(w, h, 0f, 0f, 0f)
            ExportBorderStyle.GALLERY_WHITE,
            ExportBorderStyle.GALLERY_MATTE_DARK -> {
                val pad = (shortEdge * 0.055f).roundToInt().coerceIn(24, 240)
                val bottomExtra = (shortEdge * 0.045f).roundToInt().coerceIn(20, 180)
                FrameGeometry(
                    outWidth = w + pad * 2,
                    outHeight = h + pad * 2 + bottomExtra,
                    imageLeft = pad.toFloat(),
                    imageTop = pad.toFloat(),
                    bottomChinHeight = (pad + bottomExtra).toFloat()
                )
            }
            ExportBorderStyle.POLAROID_EXIF -> {
                val sidePad = (shortEdge * 0.06f).roundToInt().coerceIn(28, 260)
                val topPad = (shortEdge * 0.065f).roundToInt().coerceIn(30, 280)
                val bottomChin = (shortEdge * 0.19f).roundToInt().coerceIn(72, 640)
                FrameGeometry(
                    outWidth = w + sidePad * 2,
                    outHeight = h + topPad + bottomChin,
                    imageLeft = sidePad.toFloat(),
                    imageTop = topPad.toFloat(),
                    bottomChinHeight = bottomChin.toFloat()
                )
            }
            ExportBorderStyle.CINEMA_LETTERBOX -> {
                // Guarantee at least 8% top/bottom cinema bars so portrait & landscape both get a clean letterbox look.
                val bar = max((h * 0.09f).roundToInt(), 36).coerceAtMost(420)
                FrameGeometry(
                    outWidth = w,
                    outHeight = h + bar * 2,
                    imageLeft = 0f,
                    imageTop = bar.toFloat(),
                    bottomChinHeight = bar.toFloat()
                )
            }
        }
    }

    /**
     * Resolves the footer caption text for framed exports.
     */
    fun resolveCaption(config: ExportConfig): String {
        val custom = config.borderCaption.trim()
        if (custom.isNotEmpty()) return custom
        val title = config.customTitle.trim()
        if (title.isNotEmpty()) return title
        return "SHOT ON STUDIORAW"
    }

    /**
     * Renders the framed bitmap for [style]. Returns [source] directly if [style] is [ExportBorderStyle.NONE].
     */
    fun applyFrame(source: Bitmap, config: ExportConfig): Bitmap {
        val style = config.borderStyle
        if (style == ExportBorderStyle.NONE) return source

        val geom = computeFrameGeometry(source.width, source.height, style)
        val out = Bitmap.createBitmap(geom.outWidth, geom.outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val bgColor = when (style) {
            ExportBorderStyle.GALLERY_WHITE -> Color.rgb(248, 248, 246)
            ExportBorderStyle.POLAROID_EXIF -> Color.rgb(252, 250, 245)
            ExportBorderStyle.GALLERY_MATTE_DARK -> Color.rgb(18, 18, 20)
            ExportBorderStyle.CINEMA_LETTERBOX -> Color.BLACK
            ExportBorderStyle.NONE -> Color.BLACK
        }
        canvas.drawColor(bgColor)

        val imageRect = RectF(
            geom.imageLeft,
            geom.imageTop,
            geom.imageLeft + source.width,
            geom.imageTop + source.height
        )

        // Subtle gallery hairline matte border around the photograph
        if (style != ExportBorderStyle.CINEMA_LETTERBOX) {
            val hairline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = (minOf(source.width, source.height) * 0.0022f).coerceIn(1.5f, 6f)
                color = if (style == ExportBorderStyle.GALLERY_MATTE_DARK) {
                    Color.argb(65, 255, 255, 255)
                } else {
                    Color.argb(38, 0, 0, 0)
                }
            }
            canvas.drawRect(
                imageRect.left - hairline.strokeWidth * 0.5f,
                imageRect.top - hairline.strokeWidth * 0.5f,
                imageRect.right + hairline.strokeWidth * 0.5f,
                imageRect.bottom + hairline.strokeWidth * 0.5f,
                hairline
            )
        }

        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, geom.imageLeft, geom.imageTop, bitmapPaint)

        // Draw clean typography footer in the bottom chin
        val caption = resolveCaption(config)
        if (caption.isNotBlank() && geom.bottomChinHeight >= 24f) {
            val isDarkBg = style == ExportBorderStyle.GALLERY_MATTE_DARK || style == ExportBorderStyle.CINEMA_LETTERBOX
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isDarkBg) Color.argb(210, 238, 238, 242) else Color.argb(215, 30, 30, 34)
                textAlign = Paint.Align.CENTER
                textSize = (geom.bottomChinHeight * if (style == ExportBorderStyle.POLAROID_EXIF) 0.22f else 0.30f)
                    .coerceIn(16f, 84f)
                letterSpacing = 0.12f
                typeface = Typeface.create(
                    if (style == ExportBorderStyle.POLAROID_EXIF) Typeface.MONOSPACE else Typeface.SANS_SERIF,
                    Typeface.BOLD
                )
            }
            val fm = textPaint.fontMetrics
            val chinTop = imageRect.bottom
            val centerY = chinTop + geom.bottomChinHeight * 0.5f - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(caption, geom.outWidth * 0.5f, centerY, textPaint)
        }

        return out
    }
}
