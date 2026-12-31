package com.cleanlr.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.cleanlr.model.CropAdjustments
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Generative Expand Feature Contract & Canvas Preparation Engine.
 *
 * Ready-to-integrate seam for future AI Outpainting / Generative Fill backends
 * (e.g., on-device diffusion, Gemini Imagen / cloud outpaint API).
 * Right now it handles:
 *  - Exact expanded canvas & padding geometry calculation in pixels
 *  - Binary outpaint mask generation (white = area to synthesize, black = original photo)
 *  - Expansion ratio & target resolution metadata for live UI pills
 *  - Pluggable GenerativeExpandProvider interface
 */
object GenerativeExpandEngine {

    data class ExpandRegion(
        val originalWidth: Int,
        val originalHeight: Int,
        val padLeftPx: Int,
        val padTopPx: Int,
        val padRightPx: Int,
        val padBottomPx: Int,
        val outputWidth: Int,
        val outputHeight: Int,
        val expansionPercent: Int
    ) {
        val hasExpansion: Boolean
            get() = padLeftPx > 0 || padTopPx > 0 || padRightPx > 0 || padBottomPx > 0
    }

    enum class ExpandStatus {
        IDLE,
        READY_TO_GENERATE,
        GENERATING,
        APPLIED,
        BACKEND_NOT_CONFIGURED
    }

    enum class ExpandAiMode(val id: String, val label: String) {
        FAST_LAMA("FAST_LAMA", "Fast (LaMa)"),
        GENERATIVE_SD_TURBO("GENERATIVE_SD_TURBO", "Generative (SD-Turbo)");

        companion object {
            fun fromId(id: String?): ExpandAiMode =
                entries.firstOrNull { it.id == id } ?: FAST_LAMA
        }
    }

    interface GenerativeExpandProvider {
        val providerName: String
        val isConfigured: Boolean
        suspend fun generateExpansion(
            sourceBitmap: Bitmap,
            outpaintMask: Bitmap,
            region: ExpandRegion,
            prompt: String? = null
        ): Result<Bitmap>
    }

    /**
     * Built-in 100% Offline-First Generative Expand provider powered by the bundled
     * LaMa FP16 ONNX model (`lama_fp16.onnx`) with mirror-context initialization,
     * tiled 512×512 outpainting, cosine multi-band seam blending, and matched sensor grain.
     */
    class OfflineLamaExpandProvider(
        private val context: android.content.Context
    ) : GenerativeExpandProvider {
        override val providerName: String = "Offline LaMa FP16 Outpaint (Built-in)"
        override val isConfigured: Boolean = true

        override suspend fun generateExpansion(
            sourceBitmap: Bitmap,
            outpaintMask: Bitmap,
            region: ExpandRegion,
            prompt: String?
        ): Result<Bitmap> = runCatching {
            val modelManager = com.cleanlr.ai.ModelManager(context.applicationContext)
            val output = com.cleanlr.ai.AiVisionPipeline.runOfflineMobileExpand(
                originalBitmap = sourceBitmap,
                region = region,
                modelManager = modelManager,
                expandMode = ExpandAiMode.FAST_LAMA
            )
            output.bitmap
        }
    }

    /**
     * Fallback stub provider for JVM unit tests where no Android Context is available.
     */
    class UnconfiguredExpandProvider : GenerativeExpandProvider {
        override val providerName: String = "Generative Expand (Offline LaMa Ready on Device)"
        override val isConfigured: Boolean = false

        override suspend fun generateExpansion(
            sourceBitmap: Bitmap,
            outpaintMask: Bitmap,
            region: ExpandRegion,
            prompt: String?
        ): Result<Bitmap> {
            return Result.failure(
                IllegalStateException("Initialize OfflineLamaExpandProvider with Android Context for on-device outpainting.")
            )
        }
    }

    @Volatile
    var activeProvider: GenerativeExpandProvider = UnconfiguredExpandProvider()

    fun initOfflineDefault(context: android.content.Context) {
        if (activeProvider is UnconfiguredExpandProvider) {
            activeProvider = OfflineLamaExpandProvider(context.applicationContext)
        }
    }

    /**
     * Computes exact pixel padding and output dimensions from normalized CropAdjustments
     * when Expand mode extends left/top < 0f or right/bottom > 1f.
     */
    fun computeExpandRegion(
        crop: CropAdjustments,
        imageWidth: Int,
        imageHeight: Int
    ): ExpandRegion {
        val (effW, effH) = CropGeometryEngine.effectiveImageDimensions(
            imageWidth,
            imageHeight,
            crop.rotationDegrees
        )
        val wInt = effW.roundToInt().coerceAtLeast(1)
        val hInt = effH.roundToInt().coerceAtLeast(1)

        val padLeft = if (crop.left < 0f) (-crop.left * effW).roundToInt().coerceAtLeast(0) else 0
        val padTop = if (crop.top < 0f) (-crop.top * effH).roundToInt().coerceAtLeast(0) else 0
        val padRight = if (crop.right > 1f) ((crop.right - 1f) * effW).roundToInt().coerceAtLeast(0) else 0
        val padBottom = if (crop.bottom > 1f) ((crop.bottom - 1f) * effH).roundToInt().coerceAtLeast(0) else 0

        val outW = ((crop.right - crop.left) * effW).roundToInt().coerceAtLeast(1)
        val outH = ((crop.bottom - crop.top) * effH).roundToInt().coerceAtLeast(1)

        val origArea = (wInt.toLong() * hInt.toLong()).coerceAtLeast(1L)
        val outArea = (outW.toLong() * outH.toLong()).coerceAtLeast(1L)
        val pct = (((outArea - origArea).toFloat() / origArea.toFloat()) * 100f).roundToInt().coerceAtLeast(0)

        return ExpandRegion(
            originalWidth = wInt,
            originalHeight = hInt,
            padLeftPx = padLeft,
            padTopPx = padTop,
            padRightPx = padRight,
            padBottomPx = padBottom,
            outputWidth = outW,
            outputHeight = outH,
            expansionPercent = pct
        )
    }

    /**
     * Builds the padded RGB canvas and matching outpaint binary mask (white = generate, black = preserve)
     * ready to pass straight into any AI diffusion / outpainting API.
     */
    fun buildOutpaintInputs(sourceBitmap: Bitmap, region: ExpandRegion): Pair<Bitmap, Bitmap> {
        val fullW = region.originalWidth + region.padLeftPx + region.padRightPx
        val fullH = region.originalHeight + region.padTopPx + region.padBottomPx

        val paddedCanvas = Bitmap.createBitmap(fullW, fullH, Bitmap.Config.ARGB_8888)
        Canvas(paddedCanvas).apply {
            drawColor(Color.TRANSPARENT)
            val dst = Rect(
                region.padLeftPx,
                region.padTopPx,
                region.padLeftPx + region.originalWidth,
                region.padTopPx + region.originalHeight
            )
            drawBitmap(sourceBitmap, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        }

        val mask = Bitmap.createBitmap(fullW, fullH, Bitmap.Config.ARGB_8888)
        Canvas(mask).apply {
            drawColor(Color.WHITE) // White = regions to generate
            val keepPaint = Paint().apply { color = Color.BLACK }
            drawRect(
                region.padLeftPx.toFloat(),
                region.padTopPx.toFloat(),
                (region.padLeftPx + region.originalWidth).toFloat(),
                (region.padTopPx + region.originalHeight).toFloat(),
                keepPaint
            )
        }

        return Pair(paddedCanvas, mask)
    }
}
