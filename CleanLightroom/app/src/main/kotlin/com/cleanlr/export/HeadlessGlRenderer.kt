package com.cleanlr.export

import android.content.Context
import android.graphics.Bitmap
import android.opengl.*
import android.util.Log
import com.cleanlr.engine.RenderPipeline
import com.cleanlr.engine.SplineInterpolator
import com.cleanlr.model.EditRecipe
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HeadlessGlRenderer(private val context: Context) {

    internal val appContext: Context get() = context

    companion object {
        private const val TAG = "HeadlessGlRenderer"
    }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var activePipeline: RenderPipeline? = null
    private var pboReader: AsyncPboReader? = null
    private var cachedPixelBuffer: ByteBuffer? = null
    private var cachedFlippedBuffer: ByteBuffer? = null
    private var maxGlTextureSize: Int = 4096
    var isSessionActive: Boolean = false
        private set

    /**
     * Initializes the offscreen EGL Pbuffer context, shared 9-Stage RenderPipeline,
     * and dual AsyncPboReader for non-blocking DMA pixel transfers.
     */
    fun beginSession() {
        if (isSessionActive) return
        initEgl()
        val texLim = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, texLim, 0)
        if (texLim[0] > 0) {
            maxGlTextureSize = texLim[0]
        }
        activePipeline = RenderPipeline(context).apply {
            initGL()
        }
        pboReader = AsyncPboReader().apply {
            initGL()
        }
        isSessionActive = true
    }

    /**
     * Releases the RenderPipeline, PBO buffers, working memory pool, and terminates the offscreen EGL context.
     */
    fun endSession() {
        if (!isSessionActive) return
        cachedPixelBuffer = null
        cachedFlippedBuffer = null
        pboReader?.release()
        pboReader = null
        activePipeline?.release()
        activePipeline = null
        destroyEgl()
        isSessionActive = false
    }

    private fun getWorkingBuffers(requiredBytes: Int): Pair<ByteBuffer, ByteBuffer> {
        var pBuf = cachedPixelBuffer
        if (pBuf == null || pBuf.capacity() < requiredBytes) {
            pBuf = ByteBuffer.allocateDirect(requiredBytes).order(ByteOrder.nativeOrder())
            cachedPixelBuffer = pBuf
        } else {
            pBuf.clear()
        }

        var fBuf = cachedFlippedBuffer
        if (fBuf == null || fBuf.capacity() < requiredBytes) {
            fBuf = ByteBuffer.allocateDirect(requiredBytes).order(ByteOrder.nativeOrder())
            cachedFlippedBuffer = fBuf
        } else {
            fBuf.clear()
        }

        return Pair(pBuf, fBuf)
    }

    /**
     * Renders high-resolution image offscreen.
     * Automatically splits images exceeding 2048x2048 into tiles with 64px halo margins
     * via TileProcessor to prevent GPU texture limits and Android OOM.
     */
    suspend fun renderFullResolution(
        sourceBitmap: Bitmap,
        recipe: EditRecipe,
        targetGamut: Int = com.cleanlr.engine.stage.Stage9ColorManagement.GAMUT_SRGB
    ): Bitmap {
        val wasActive = isSessionActive
        if (!wasActive) {
            beginSession()
        }
        val singlePassLimit = minOf(maxGlTextureSize, 4096)
        return try {
            if (sourceBitmap.width > singlePassLimit || sourceBitmap.height > singlePassLimit) {
                TileProcessor(this).renderTiled(sourceBitmap, recipe, targetGamut = targetGamut)
            } else {
                renderBitmap(sourceBitmap, recipe, targetGamut = targetGamut)
            }
        } finally {
            if (!wasActive) {
                endSession()
            }
        }
    }

    /**
     * Renders a single bitmap or tile offscreen using the exact GLES 3.0 shader pipeline.
     */
    suspend fun renderBitmap(
        sourceBitmap: Bitmap,
        recipe: EditRecipe,
        targetGamut: Int = com.cleanlr.engine.stage.Stage9ColorManagement.GAMUT_SRGB,
        precomputedBlurPack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack? = null
    ): Bitmap {
        val crop = recipe.crop
        val (effW, effH) = com.cleanlr.engine.CropGeometryEngine.effectiveImageDimensions(
            sourceBitmap.width, sourceBitmap.height, crop.rotationDegrees
        )
        val spanW = (crop.right - crop.left).coerceIn(com.cleanlr.engine.CropGeometryEngine.MIN_CROP_SPAN, 1f)
        val spanH = (crop.bottom - crop.top).coerceIn(com.cleanlr.engine.CropGeometryEngine.MIN_CROP_SPAN, 1f)
        val width = (effW * spanW).toInt().coerceAtLeast(1)
        val height = (effH * spanH).toInt().coerceAtLeast(1)

        val wasSessionActive = isSessionActive
        if (!wasSessionActive) {
            beginSession()
        }

        val pipeline = activePipeline ?: throw IllegalStateException("Active RenderPipeline required")
        pipeline.loadBitmap(sourceBitmap)
        pipeline.setSurfaceSize(width, height)

        // Upload tone curve LUT
        val lutData = SplineInterpolator.generateLut256(recipe.curves)
        pipeline.updateToneCurve(lutData)

        // Setup FBO & Color Attachment
        val fbo = IntArray(1)
        val renderTex = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glGenTextures(1, renderTex, 0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, renderTex[0])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, renderTex[0], 0
        )

        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Framebuffer incomplete, status: $status")
        }

        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val modelManager by lazy { com.cleanlr.ai.ModelManager(context) }

        // Upload caller-provided OpticalBlurPack (for tiled export) or build once and recycle after GL upload
        if (precomputedBlurPack != null) {
            pipeline.uploadOpticalBlurPack(precomputedBlurPack)
        } else if (recipe.blur.amount > 0.5f) {
            var blurPack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack? = null
            try {
                blurPack = com.cleanlr.ai.AiVisionPipeline.buildOpticalBlurPack(sourceBitmap, modelManager)
                pipeline.uploadOpticalBlurPack(blurPack)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to build OpticalBlurPack during headless export: ${e.message}")
            } finally {
                blurPack?.let { pack ->
                    if (!pack.decontaminatedForeground.isRecycled) pack.decontaminatedForeground.recycle()
                    if (!pack.cleanBackgroundPlate.isRecycled) pack.cleanBackgroundPlate.recycle()
                    if (!pack.alphaMatte.isRecycled) pack.alphaMatte.recycle()
                    if (!pack.depthMap16Bit.isRecycled) pack.depthMap16Bit.recycle()
                }
            }
        }

        // Evaluate and upload all enabled mask layers so full-res export matches live preview
        val activeMasks = recipe.masks.filter { it.enabled && it.subMasks.isNotEmpty() }
        if (activeMasks.isNotEmpty()) {
            val maxEdge = 1024
            val scale = kotlin.math.min(1f, maxEdge.toFloat() / kotlin.math.max(sourceBitmap.width, sourceBitmap.height).coerceAtLeast(1))
            val mw = (sourceBitmap.width * scale).toInt().coerceAtLeast(48)
            val mh = (sourceBitmap.height * scale).toInt().coerceAtLeast(48)
            val anyNeedsSub = activeMasks.any { layer ->
                layer.subMasks.any {
                    it is com.cleanlr.model.SubMask.AISubject ||
                        it is com.cleanlr.model.SubMask.AIBackground ||
                        it is com.cleanlr.model.SubMask.SelectPeople
                }
            }
            val anyNeedsSky = activeMasks.any { layer ->
                layer.subMasks.any { it is com.cleanlr.model.SubMask.AISky }
            }
            val anyNeedsDepth = activeMasks.any { layer ->
                layer.subMasks.any { it is com.cleanlr.model.SubMask.DepthRange }
            }
            val precomputedSubject = if (anyNeedsSub) {
                com.cleanlr.ai.AiVisionPipeline.segmentSubjectAlpha(sourceBitmap, modelManager, mw, mh)
            } else null
            val precomputedSky = if (anyNeedsSky) {
                com.cleanlr.ai.AiVisionPipeline.segmentSkyAlpha(sourceBitmap, modelManager, mw, mh)
            } else null
            val precomputedDepth = if (anyNeedsDepth) {
                com.cleanlr.ai.AiVisionPipeline.segmentDepthAlpha(sourceBitmap, modelManager, mw, mh)
            } else null

            val maskBitmaps = activeMasks.associate { layer ->
                val alphas = com.cleanlr.mask.MaskEvaluator.evaluateLayer(
                    layer = layer,
                    width = mw,
                    height = mh,
                    sourceBitmap = sourceBitmap,
                    precomputedAiAlpha = precomputedSubject,
                    precomputedSkyAlpha = precomputedSky,
                    aiDepthAlpha = precomputedDepth
                )
                val bmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
                val pixels = IntArray(mw * mh) { i ->
                    val a = (alphas[i].coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                    (a shl 24)
                }
                bmp.setPixels(pixels, 0, mw, 0, 0, mw, mh)
                layer.id to bmp
            }
            pipeline.uploadLayerMaskBitmaps(maskBitmaps)
            maskBitmaps.values.firstOrNull()?.let { pipeline.uploadMaskBitmap(it) }
            maskBitmaps.values.forEach { if (!it.isRecycled) it.recycle() }
        }

        // Execute shader pass
        pipeline.render(recipe, altClippingMode = 0, showOriginal = false, targetGamut = targetGamut)
        GLES30.glFinish()

        // Read pixels using Async PBO (zero-stall DMA transfer) with synchronous fallback
        val requiredBytes = width * height * 4
        val (pixelBuffer, flippedBuffer) = getWorkingBuffers(requiredBytes)

        val pbo = pboReader
        var pboSuccess = false
        if (pbo != null) {
            pbo.triggerAsyncRead(width, height)
            pboSuccess = pbo.readPixelsMapped(width, height, pixelBuffer)
        }
        if (!pboSuccess) {
            GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuffer)
        }

        // Cleanup temporary render target resources
        GLES30.glDeleteTextures(1, renderTex, 0)
        GLES30.glDeleteFramebuffers(1, fbo, 0)

        if (!wasSessionActive) {
            endSession()
        }

        // Convert byte buffer to Bitmap & flip vertical axis (GL bottom-up to Bitmap top-down)
        val outBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val rowSize = width * 4
        val row = ByteArray(rowSize)
        for (y in 0 until height) {
            pixelBuffer.position((height - 1 - y) * rowSize)
            pixelBuffer.get(row, 0, rowSize)
            flippedBuffer.put(row, 0, rowSize)
        }
        flippedBuffer.position(0)
        outBitmap.copyPixelsFromBuffer(flippedBuffer)

        return outBitmap
    }

    private fun initEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE
        )
        eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, configs[0], pbufferAttribs, 0)

        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun destroyEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }
}
