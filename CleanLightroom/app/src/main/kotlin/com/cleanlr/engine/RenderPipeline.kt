package com.cleanlr.engine

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import com.cleanlr.engine.stage.*
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.HslChannel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Master Rendering Orchestrator
 * Implements the authentic 9-Stage Lightroom Core Pipeline Specification:
 * - Ping-Pong FBO pair with GL_RGBA16F half-float precision
 * - Stage 1: Ingestion & Linearization (srgb2lin & ProPhoto Matrix)
 * - Stage 2: Camera Calibration & White Balance (CAT Kelvin/Tint)
 * - Stage 3: Exposure & Dynamic Range Mapping (2^EV, greylog2, Knee Highlights/Shadows)
 * - Stage 4: Presence & Multi-Scale Filtering (Local Laplacian Clarity, Texture, Dehaze)
 * - Stage 5: Masking & Delta Composite (deltamask.fsh)
 * - Stage 6: Color Science & Color Mixer (8-Channel HSL, 3-Way Wheels, Smart Vibrance)
 * - Stage 7: Curves & Creative 3D LUTs (Monotone Cubic Splines)
 * - Stage 8: Details & Effects (Unsharp Mask, Vignette Falloff, Film Grain)
 * - Stage 9: Color Management & Output Display (lin2srgb.fsh EOTF & Blit)
 *
 * Skip-disabled-stages rule is enforced to maintain 120 FPS latency (4-8ms).
 * Preserves legacy monolithic pipeline.frag as fallback.
 */
class RenderPipeline(private val context: Context) {

    companion object {
        private const val TAG = "RenderPipeline"

        // Tip 82: UPLOAD_FLIP_VERTICES for initial Android Bitmap upload (Stage 1)
        private val UPLOAD_FLIP_VERTICES = floatArrayOf(
            // x, y, u, v
            -1.0f, -1.0f, 0.0f, 1.0f,
             1.0f, -1.0f, 1.0f, 1.0f,
            -1.0f,  1.0f, 0.0f, 0.0f,
             1.0f,  1.0f, 1.0f, 0.0f
        )

        // Tip 82: STANDARD_FBO_VERTICES for intermediate FBO-to-FBO passes & Stage 9 screen render
        private val STANDARD_FBO_VERTICES = floatArrayOf(
            // x, y, u, v
            -1.0f, -1.0f, 0.0f, 0.0f,
             1.0f, -1.0f, 1.0f, 0.0f,
            -1.0f,  1.0f, 0.0f, 1.0f,
             1.0f,  1.0f, 1.0f, 1.0f
        )

        /**
         * Authentic 12-Stage Lightroom Core Pipeline Sequence (Section 2.1 Order of Operations)
         */
        enum class PipelineStage(val stageNumber: Int, val title: String) {
            STAGE_1_RAW_DEMOSAIC_LENS(1, "RAW De-Bayering & Lens Distortion/Vignette Correction"),
            STAGE_2_WHITE_BALANCE(2, "White Balance Matrix (Bradford CAT: Kelvin & Tint)"),
            STAGE_3_MELISSA_CONVERSION(3, "Color Matrix Conversion to Melissa RGB (Linear ProPhoto)"),
            STAGE_4_EXPOSURE_RECONSTRUCTION(4, "Exposure Gain (col * 2^EV) & Highlight Reconstruction Knee"),
            STAGE_5_DYNAMIC_RANGE(5, "Dynamic Range Mapping (Highlights, Shadows, Whites, Blacks in Log2)"),
            STAGE_6_SPATIAL_FILTERING(6, "Spatial Filtering: Texture (High-freq), Clarity (Mid-freq), Dehaze"),
            STAGE_7_LOCAL_MASKING(7, "Local Masking Compositing (Brush/Gradient/AI Delta Blending)"),
            STAGE_8_TONE_CURVES(8, "Tone Curves (Parametric & Point Splines)"),
            STAGE_9_COLOR_SCIENCE(9, "HSL 8-Channel Mixer, Vibrance & 3-Way Color Grading Wheels"),
            STAGE_10_DETAILS(10, "Details: Unsharp Mask Sharpening & Noise Reduction"),
            STAGE_11_GEOMETRY(11, "Geometry Transform & Crop"),
            STAGE_12_COLOR_MANAGEMENT(12, "Output Conversion to Display P3 / sRGB (Gamma 2.2 / lin2srgb.fsh)")
        }

        fun getNormativeStages(): List<PipelineStage> = PipelineStage.entries
    }

    var useNineStagePipeline: Boolean = true
    var activeFilm3dLut: com.cleanlr.engine.stage.Film3dLut = com.cleanlr.engine.stage.Film3dLut.NONE
    var film3dLutIntensity: Float = 1.0f

    // OpenGL Geometry & Textures (Tip 82: Dual VAO for Y-flip safety across arbitrary stage bypasses)
    private var vaoUploadId = 0
    private var vboUploadId = 0
    private var vaoFboId = 0
    private var vboFboId = 0
    val vaoId: Int get() = vaoFboId
    private var imageTextureId = 0
    private var lutTextureId = 0
    private var maskTextureId = 0
    private val layerMaskTextures = mutableMapOf<String, Int>()
    private var activeTargetGamut = Stage9ColorManagement.GAMUT_SRGB

    // Ping-Pong FBO chain
    private val pingPong = PingPongFbo()
    private val localPingPong = PingPongFbo()

    // 9-Stage Pipeline instances
    private val stage1Linearize = Stage1Linearize(context)
    private val stageOptics = StageOptics(context)
    private val stage2WhiteBalance = Stage2WhiteBalance(context)
    private val stage3ExposureTone = Stage3ExposureTone(context)
    private val stage4Presence = Stage4Presence(context)
    private val stage5DeltaMask = Stage5DeltaMask(context)
    private val stageFastGuidedFilter = StageFastGuidedFilter(context)
    private val stage6ColorScience = Stage6ColorScience(context)
    private val stage7CurvesLut = Stage7CurvesLut(context)
    private val stage8Details = Stage8Details(context)
    private val stageOpticalLensBlur = StageOpticalLensBlur(context)
    private val stage9ColorManagement = Stage9ColorManagement(context)

    // GPU 256-Bin Histogram Pass (reductionsum.fsh / moments.fsh)
    val gpuHistogramPass = GpuHistogramPass(context)

    // Legacy Fallback Program (pipeline.frag)
    private var legacyProgramId = 0
    private var locLegacyImageTexture = -1
    private var locLegacyToneCurveLut = -1
    private var locLegacyExposure = -1
    private var locLegacyContrast = -1
    private var locLegacyHighlights = -1
    private var locLegacyShadows = -1
    private var locLegacyWhites = -1
    private var locLegacyBlacks = -1
    private var locLegacyWhiteBalanceGain = -1
    private var locLegacyClarity = -1
    private var locLegacyTexture = -1
    private var locLegacyDehaze = -1
    private var locLegacyVibrance = -1
    private var locLegacySaturation = -1
    private var locLegacyGradeShadows = -1
    private var locLegacyGradeMidtones = -1
    private var locLegacyGradeHighlights = -1
    private var locLegacyGradeBlending = -1
    private var locLegacyGradeBalance = -1
    private var locLegacyHslRed = -1
    private var locLegacyHslOrange = -1
    private var locLegacyHslYellow = -1
    private var locLegacyHslGreen = -1
    private var locLegacyHslAqua = -1
    private var locLegacyHslBlue = -1
    private var locLegacyHslPurple = -1
    private var locLegacyHslMagenta = -1
    private var locLegacyAltClippingMode = -1
    private var locLegacyEnableCurve = -1

    var imageWidth = 0
        private set
    var imageHeight = 0
        private set

    var surfaceWidth = 0
        private set
    var surfaceHeight = 0
        private set

    fun setSurfaceSize(width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
    }

    private var isInitialized = false

    fun initGL() {
        if (isInitialized) return

        setupQuadGeometry()
        setupLutTexture()

        // 1. Initialize all 9 authentic Lightroom stages
        stage1Linearize.initGL()
        stageOptics.initGL()
        stage2WhiteBalance.initGL()
        stage3ExposureTone.initGL()
        stage4Presence.initGL()
        stage5DeltaMask.initGL()
        stageFastGuidedFilter.initGL()
        stage6ColorScience.initGL()
        stage7CurvesLut.initGL()
        stage8Details.initGL()
        stageOpticalLensBlur.initGL()
        stage9ColorManagement.initGL()

        // 2. Initialize GPU Histogram Pass (reductionsum.fsh)
        gpuHistogramPass.initGL()

        // 3. Initialize fallback monolithic program (pipeline.frag)
        initLegacyFallback()

        isInitialized = true
        Log.i(TAG, "RenderPipeline 9-Stage Orchestrator initialized successfully")
    }

    /**
     * Extracts 256-bin histogram directly from the active GPU pipeline buffer in ~1ms.
     */
    fun extractHistogram(): HistogramData {
        val finalTex = pingPong.currentRead?.textureId ?: imageTextureId
        return gpuHistogramPass.compute(finalTex, vaoFboId)
    }

    /**
     * Tip 107: Nearest-Neighbor Pixel Grid at 400%+ Zoom
     */
    fun setZoomFilter(isNearest: Boolean) {
        if (imageTextureId != 0) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, imageTextureId)
            val filter = if (isNearest) GLES30.GL_NEAREST else GLES30.GL_LINEAR
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }
    }

    private fun setupQuadGeometry() {
        // Tip 82: Dual VAO allocation (Upload Flip vs Standard FBO)
        val vaos = IntArray(2)
        val vbos = IntArray(2)
        GLES30.glGenVertexArrays(2, vaos, 0)
        GLES30.glGenBuffers(2, vbos, 0)

        vaoUploadId = vaos[0]
        vboUploadId = vbos[0]
        vaoFboId = vaos[1]
        vboFboId = vbos[1]

        // 1. Setup Upload VAO (Stage 1 Bitmap upload flip)
        GLES30.glBindVertexArray(vaoUploadId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboUploadId)
        val uploadBuffer: FloatBuffer = ByteBuffer.allocateDirect(UPLOAD_FLIP_VERTICES.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(UPLOAD_FLIP_VERTICES)
                position(0)
            }
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, UPLOAD_FLIP_VERTICES.size * 4, uploadBuffer, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 4 * 4, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 4 * 4, 2 * 4)

        // 2. Setup Standard FBO VAO (for intermediate passes & Stage 9)
        GLES30.glBindVertexArray(vaoFboId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboFboId)
        val fboBuffer: FloatBuffer = ByteBuffer.allocateDirect(STANDARD_FBO_VERTICES.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(STANDARD_FBO_VERTICES)
                position(0)
            }
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, STANDARD_FBO_VERTICES.size * 4, fboBuffer, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 4 * 4, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 4 * 4, 2 * 4)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun setupLutTexture() {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        lutTextureId = textures[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTextureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        // Initial identity LUT
        val identity = ByteArray(256) { it.toByte() }
        val lutBuffer = ByteBuffer.allocateDirect(256).apply {
            put(identity)
            position(0)
        }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, 256, 1, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, lutBuffer
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun initLegacyFallback() {
        try {
            val vertShaderSource = readAsset("shaders/blit.vert")
            val fragShaderSource = readAsset("shaders/pipeline.frag")

            legacyProgramId = createProgram(vertShaderSource, fragShaderSource)
            if (legacyProgramId != 0) {
                locLegacyImageTexture = GLES30.glGetUniformLocation(legacyProgramId, "uImageTexture")
                locLegacyToneCurveLut = GLES30.glGetUniformLocation(legacyProgramId, "uToneCurveLut")
                locLegacyExposure = GLES30.glGetUniformLocation(legacyProgramId, "uExposure")
                locLegacyContrast = GLES30.glGetUniformLocation(legacyProgramId, "uContrast")
                locLegacyHighlights = GLES30.glGetUniformLocation(legacyProgramId, "uHighlights")
                locLegacyShadows = GLES30.glGetUniformLocation(legacyProgramId, "uShadows")
                locLegacyWhites = GLES30.glGetUniformLocation(legacyProgramId, "uWhites")
                locLegacyBlacks = GLES30.glGetUniformLocation(legacyProgramId, "uBlacks")
                locLegacyWhiteBalanceGain = GLES30.glGetUniformLocation(legacyProgramId, "uWhiteBalanceGain")
                locLegacyClarity = GLES30.glGetUniformLocation(legacyProgramId, "uClarity")
                locLegacyTexture = GLES30.glGetUniformLocation(legacyProgramId, "uTexture")
                locLegacyDehaze = GLES30.glGetUniformLocation(legacyProgramId, "uDehaze")
                locLegacyVibrance = GLES30.glGetUniformLocation(legacyProgramId, "uVibrance")
                locLegacySaturation = GLES30.glGetUniformLocation(legacyProgramId, "uSaturation")
                locLegacyGradeShadows = GLES30.glGetUniformLocation(legacyProgramId, "uGradeShadows")
                locLegacyGradeMidtones = GLES30.glGetUniformLocation(legacyProgramId, "uGradeMidtones")
                locLegacyGradeHighlights = GLES30.glGetUniformLocation(legacyProgramId, "uGradeHighlights")
                locLegacyGradeBlending = GLES30.glGetUniformLocation(legacyProgramId, "uGradeBlending")
                locLegacyGradeBalance = GLES30.glGetUniformLocation(legacyProgramId, "uGradeBalance")
                locLegacyHslRed = GLES30.glGetUniformLocation(legacyProgramId, "uHslRed")
                locLegacyHslOrange = GLES30.glGetUniformLocation(legacyProgramId, "uHslOrange")
                locLegacyHslYellow = GLES30.glGetUniformLocation(legacyProgramId, "uHslYellow")
                locLegacyHslGreen = GLES30.glGetUniformLocation(legacyProgramId, "uHslGreen")
                locLegacyHslAqua = GLES30.glGetUniformLocation(legacyProgramId, "uHslAqua")
                locLegacyHslBlue = GLES30.glGetUniformLocation(legacyProgramId, "uHslBlue")
                locLegacyHslPurple = GLES30.glGetUniformLocation(legacyProgramId, "uHslPurple")
                locLegacyHslMagenta = GLES30.glGetUniformLocation(legacyProgramId, "uHslMagenta")
                locLegacyAltClippingMode = GLES30.glGetUniformLocation(legacyProgramId, "uAltClippingMode")
                locLegacyEnableCurve = GLES30.glGetUniformLocation(legacyProgramId, "uEnableCurve")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Legacy fallback pipeline.frag not initialized: ${e.message}")
        }
    }

    fun loadBitmap(bitmap: Bitmap) {
        if (imageTextureId != 0) {
            val textures = intArrayOf(imageTextureId)
            GLES30.glDeleteTextures(1, textures, 0)
            imageTextureId = 0
        }

        imageWidth = bitmap.width
        imageHeight = bitmap.height

        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        imageTextureId = textures[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, imageTextureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        // Pre-allocate Half-Float FBO pool for zero-allocation rendering
        pingPong.ensureCapacity(imageWidth, imageHeight, preferHalfFloat = true)

        Log.i(TAG, "Uploaded bitmap: ${bitmap.width}x${bitmap.height} into texture $imageTextureId")
    }

    fun updateToneCurve(lutData: ByteArray) {
        if (lutTextureId == 0) return
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTextureId)
        val lutBuffer = ByteBuffer.allocateDirect(256).apply {
            put(lutData)
            position(0)
        }
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0, 256, 1,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, lutBuffer
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    /**
     * Renders the current frame.
     * Uses the 9-stage Lightroom pipeline when useNineStagePipeline is true,
     * otherwise falls back to the legacy monolithic pipeline.
     */
    fun render(
        recipe: EditRecipe,
        altClippingMode: Int = 0,
        showOriginal: Boolean = false,
        splitPosition: Float? = null,
        isSplitHorizontal: Boolean = false,
        isCropActive: Boolean = false,
        targetGamut: Int = Stage9ColorManagement.GAMUT_SRGB
    ) {
        if (!isInitialized || imageTextureId == 0) return

        if (splitPosition != null && splitPosition in 0.01f..0.99f) {
            renderSplit(recipe, altClippingMode, splitPosition, isSplitHorizontal, isCropActive, targetGamut)
        } else if (useNineStagePipeline) {
            renderNineStage(recipe, altClippingMode, showOriginal, isCropActive, targetGamut)
        } else {
            renderLegacy(recipe, altClippingMode, showOriginal)
        }
    }

    /**
     * Tips 201 & 202: Sets active 3D Film LUT and intensity (0.0 to 1.0)
     */
    fun setFilm3dLut(lut: com.cleanlr.engine.stage.Film3dLut, intensity: Float = 1.0f) {
        activeFilm3dLut = lut
        film3dLutIntensity = intensity.coerceIn(0f, 1f)
    }

    /**
     * Tips 92–95: High-performance OpenGL Split View (Before/After Wipe) via glScissor
     */
    private fun renderSplit(
        recipe: EditRecipe,
        altClippingMode: Int,
        splitPosition: Float,
        isSplitHorizontal: Boolean,
        isCropActive: Boolean = false,
        targetGamut: Int = Stage9ColorManagement.GAMUT_SRGB
    ) {
        val currentViewport = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, currentViewport, 0)
        val vpWidth = if (surfaceWidth > 0) surfaceWidth else if (currentViewport[2] > 0) currentViewport[2] else imageWidth
        val vpHeight = if (surfaceHeight > 0) surfaceHeight else if (currentViewport[3] > 0) currentViewport[3] else imageHeight

        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)

        if (!isSplitHorizontal) {
            // Tip 93: Vertical Split: Left = Before (original), Right = After (edited)
            val splitPx = (vpWidth * splitPosition).toInt().coerceIn(1, vpWidth - 1)

            // Pass 1: Before (original) on left
            GLES30.glScissor(0, 0, splitPx, vpHeight)
            renderNineStage(recipe, altClippingMode, showOriginal = true, isCropActive = isCropActive, targetGamut = targetGamut)

            // Pass 2: After (edited) on right
            GLES30.glScissor(splitPx, 0, vpWidth - splitPx, vpHeight)
            renderNineStage(recipe, altClippingMode, showOriginal = false, isCropActive = isCropActive, targetGamut = targetGamut)
        } else {
            // Tip 95: Horizontal Split: Top = Before, Bottom = After
            val splitPy = (vpHeight * (1f - splitPosition)).toInt().coerceIn(1, vpHeight - 1)

            // Pass 1: After on bottom
            GLES30.glScissor(0, 0, vpWidth, splitPy)
            renderNineStage(recipe, altClippingMode, showOriginal = false, isCropActive = isCropActive, targetGamut = targetGamut)

            // Pass 2: Before on top
            GLES30.glScissor(0, splitPy, vpWidth, vpHeight - splitPy)
            renderNineStage(recipe, altClippingMode, showOriginal = true, isCropActive = isCropActive, targetGamut = targetGamut)
        }

        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    /**
     * Authentic 9-Stage Lightroom Core Pipeline Execution
     */
    private fun renderNineStage(
        recipe: EditRecipe,
        altClippingMode: Int,
        showOriginal: Boolean,
        isCropActive: Boolean = false,
        targetGamut: Int = Stage9ColorManagement.GAMUT_SRGB
    ) {
        // 1. Capture target destination framebuffer and viewport
        val currentFbo = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, currentFbo, 0)
        val targetFramebuffer = currentFbo[0]

        val currentViewport = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, currentViewport, 0)
        val viewportWidth = if (surfaceWidth > 0) surfaceWidth else if (currentViewport[2] > 0) currentViewport[2] else imageWidth
        val viewportHeight = if (surfaceHeight > 0) surfaceHeight else if (currentViewport[3] > 0) currentViewport[3] else imageHeight

        // Ensure Ping-Pong FBO capacity (Half-Float RGBA16F)
        pingPong.ensureCapacity(imageWidth, imageHeight, preferHalfFloat = true)

        val activeRecipe = if (showOriginal) EditRecipe() else recipe

        // ---------------------------------------------------------------------
        // STAGE 1: Ingestion & Linearization (srgb2lin.fsh & ProPhoto Matrix)
        // Tip 82: Uses vaoUploadId to handle Android Bitmap vertical orientation
        // ---------------------------------------------------------------------
        stage1Linearize.process(
            inputTextureId = imageTextureId,
            pingPong = pingPong,
            vaoId = vaoUploadId,
            isLinearInput = false,
            enableUndoCurve = false
        )

        if (!showOriginal) {
            // -----------------------------------------------------------------
            // STAGE 1.5: Optical Lens Corrections, Distortion, Vignette & Defringe
            // -----------------------------------------------------------------
            stageOptics.process(
                optics = activeRecipe.optics,
                pingPong = pingPong,
                vaoId = vaoFboId,
                imageAspect = imageWidth.coerceAtLeast(1).toFloat() / imageHeight.coerceAtLeast(1).toFloat()
            )

            // -----------------------------------------------------------------
            // STAGE 2: Camera Calibration & White Balance (CAT Kelvin/Tint)
            // Tip 82: Uses vaoFboId for standard FBO-to-FBO coordinate mapping
            // -----------------------------------------------------------------
            stage2WhiteBalance.process(
                temperature = activeRecipe.basic.temperature,
                tint = activeRecipe.basic.tint,
                pingPong = pingPong,
                vaoId = vaoFboId
            )

            // -----------------------------------------------------------------
            // STAGE 3: Exposure & Dynamic Range Mapping (2^EV & greylog2 Knee)
            // -----------------------------------------------------------------
            stage3ExposureTone.process(
                exposure = activeRecipe.basic.exposure,
                contrast = activeRecipe.basic.contrast,
                highlights = activeRecipe.basic.highlights,
                shadows = activeRecipe.basic.shadows,
                whites = activeRecipe.basic.whites,
                blacks = activeRecipe.basic.blacks,
                pingPong = pingPong,
                vaoId = vaoFboId,
                isHdrEnabled = activeRecipe.isHdrEnabled,
                hdrLimitEv = activeRecipe.hdrLimitEv
            )

            // -----------------------------------------------------------------
            // STAGE 4: Presence & Multi-Scale Filtering (Local Laplacian Clarity)
            // -----------------------------------------------------------------
            val effClarity = if (activeRecipe.presence.clarity != 0f) activeRecipe.presence.clarity else activeRecipe.effects.clarity
            val effTexture = if (activeRecipe.presence.texture != 0f) activeRecipe.presence.texture else activeRecipe.effects.texture
            val effDehaze = if (activeRecipe.presence.dehaze != 0f) activeRecipe.presence.dehaze else activeRecipe.effects.dehaze
            stage4Presence.process(
                clarity = effClarity,
                texture = effTexture,
                dehaze = effDehaze,
                pingPong = pingPong,
                vaoId = vaoFboId
            )

            // -----------------------------------------------------------------
            // STAGE 5: Masking & Delta Composite (deltamask.fsh)
            // (Section 2.1 Order of Operations: Step 7 Local Masking)
            // Tip 336: Bypassed cleanly when no local masks are active (120 FPS rule)
            // -----------------------------------------------------------------
            // STAGE 5: Sequential Multi-Layer Local Mask Delta Adjustments
            // Each enabled MaskLayer renders its local tone/WB/presence/color/detail
            // delta into an isolated localPingPong FBO, then composites via Stage 5.
            // -----------------------------------------------------------------
            val activeMaskLayers = activeRecipe.masks.filter { it.enabled && it.subMasks.isNotEmpty() }
            if (activeMaskLayers.isNotEmpty()) {
                for ((idx, layer) in activeMaskLayers.withIndex()) {
                    val layerMaskTexId = layerMaskTextures[layer.id]
                        ?: if (idx == 0 && maskTextureId != 0) maskTextureId else 0
                    if (layerMaskTexId != 0) {
                        renderSingleLocalMaskLayer(
                            layer = layer,
                            layerMaskTexId = layerMaskTexId,
                            fboW = pingPong.width.coerceAtLeast(1),
                            fboH = pingPong.height.coerceAtLeast(1)
                        )
                    }
                }
            }

            // -----------------------------------------------------------------
            // STAGE 7: Curves & Creative 3D LUTs (Monotone Cubic Splines)
            // (Section 2.1 Order of Operations: Step 8 Tone Curves)
            // Tips 162 & 202: 4-Channel Point Curve & Procedural 3D LUTs
            // -----------------------------------------------------------------
            val lut3dTex = stage7CurvesLut.getFilm3dLutTexture(activeFilm3dLut)
            stage7CurvesLut.process(
                curves = activeRecipe.curves,
                customPointCurveTexId = 0, // Uses internal RGBA 4-channel texture with Composite+R/G/B
                custom3dLutTexId = lut3dTex,
                lut3dIntensity = if (activeFilm3dLut != com.cleanlr.engine.stage.Film3dLut.NONE) film3dLutIntensity else 0.0f,
                pingPong = pingPong,
                vaoId = vaoFboId
            )

            // -----------------------------------------------------------------
            // STAGE 6: Color Science & Color Mixer (8 HSL channels & Wheels)
            // (Section 2.1 Order of Operations: Step 9 HSL & Color Grading)
            // -----------------------------------------------------------------
            val effectiveHsl = if (activeRecipe.isBlackAndWhite) activeRecipe.grayMixer else activeRecipe.hsl
            val effVibrance = if (activeRecipe.presence.vibrance != 0f) activeRecipe.presence.vibrance else activeRecipe.basic.vibrance
            val effSaturation = if (activeRecipe.presence.saturation != 0f) activeRecipe.presence.saturation else activeRecipe.basic.saturation
            stage6ColorScience.process(
                hsl = effectiveHsl,
                grading = activeRecipe.colorGrading,
                vibrance = effVibrance,
                saturation = effSaturation,
                pingPong = pingPong,
                vaoId = vaoFboId,
                isBlackAndWhite = activeRecipe.isBlackAndWhite,
                grayMixer = activeRecipe.grayMixer,
                pointColor = activeRecipe.pointColor,
                pointColorVisualize = isPointColorVisualizeActive,
                profileName = activeRecipe.profile,
                profileAmount = activeRecipe.profileAmount
            )

            // -----------------------------------------------------------------
            // STAGE 8: Details & Effects (Sharpening, Vignette, Film Grain)
            // (Section 2.1 Order of Operations: Step 10 Details)
            // Tip 293: Sync effects and detail so vignette and grain work whether set in effects or detail
            // -----------------------------------------------------------------
            val effectiveDetail = activeRecipe.detail.copy(
                vignetteAmount = if (activeRecipe.effects.vignetteAmount != 0f) activeRecipe.effects.vignetteAmount else activeRecipe.detail.vignetteAmount,
                vignetteMidpoint = if (activeRecipe.effects.vignetteMidpoint != 50f) activeRecipe.effects.vignetteMidpoint else activeRecipe.detail.vignetteMidpoint,
                vignetteFeather = if (activeRecipe.effects.vignetteFeather != 50f) activeRecipe.effects.vignetteFeather else activeRecipe.detail.vignetteFeather,
                vignetteRoundness = if (activeRecipe.effects.vignetteRoundness != 0f) activeRecipe.effects.vignetteRoundness else activeRecipe.detail.vignetteRoundness,
                vignetteHighlights = if (activeRecipe.effects.vignetteHighlights != 0f) activeRecipe.effects.vignetteHighlights else activeRecipe.detail.vignetteHighlights,
                vignetteStyle = if (activeRecipe.effects.vignetteStyle != "Highlight Priority") activeRecipe.effects.vignetteStyle else activeRecipe.detail.vignetteStyle,
                grainAmount = if (activeRecipe.effects.grainAmount != 0f) activeRecipe.effects.grainAmount else activeRecipe.detail.grainAmount,
                grainSize = if (activeRecipe.effects.grainSize != 25f) activeRecipe.effects.grainSize else activeRecipe.detail.grainSize,
                grainRoughness = if (activeRecipe.effects.grainRoughness != 50f) activeRecipe.effects.grainRoughness else activeRecipe.detail.grainRoughness
            )
            stage8Details.process(
                detail = effectiveDetail,
                pingPong = pingPong,
                vaoId = vaoFboId,
                altClippingMode = altClippingMode
            )

            // -----------------------------------------------------------------
            // STAGE 8.5: 5-Stage Optical Lens Blur (Clean-Plate + 16-bit Depth CoC
            // + Linear HDR Specular Bokeh + Partial Occlusion + Sensor Grain)
            // Bypassed cleanly at 0ms when blur.amount <= 0.5f and not visualizing depth.
            // -----------------------------------------------------------------
            if (activeRecipe.blur.amount > 0.5f || isLensBlurVisualizeDepth) {
                stageOpticalLensBlur.process(
                    blur = activeRecipe.blur,
                    pingPong = pingPong,
                    vaoId = vaoFboId,
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                    visualizeDepth = isLensBlurVisualizeDepth
                )
            }
        }

        // ---------------------------------------------------------------------
        // STAGE 9: Color Management & Output Display (lin2srgb.fsh EOTF & Blit)
        // ---------------------------------------------------------------------
        val finalInputTexture = pingPong.currentRead?.textureId ?: imageTextureId
        stage9ColorManagement.renderToScreen(
            inputTextureId = finalInputTexture,
            targetFbo = targetFramebuffer,
            targetGamut = targetGamut,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            vaoId = vaoFboId,
            altClippingMode = if (showOriginal) 0 else altClippingMode,
            sharpenMasking = activeRecipe.detail.masking / 100f,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            crop = activeRecipe.crop,
            isCropActive = isCropActive,
            blurAmount = 0f, // Handled with full 5-Stage Optical Lens Blur pass above
            blurBoost = 0f,
            isHdrEnabled = activeRecipe.isHdrEnabled,
            hdrLimitEv = activeRecipe.hdrLimitEv,
            visualizeHdr = !showOriginal && activeRecipe.isHdrEnabled && activeRecipe.visualizeHdr,
            previewSdr = !showOriginal && activeRecipe.isHdrEnabled && activeRecipe.previewSdrDisplay,
            sdrHighlights = activeRecipe.sdrHighlights,
            sdrContrast = activeRecipe.sdrContrast
        )
    }

    /**
     * Fallback Legacy Monolithic Execution (pipeline.frag)
     */
    private fun renderLegacy(
        recipe: EditRecipe,
        altClippingMode: Int,
        showOriginal: Boolean
    ) {
        if (legacyProgramId == 0) return

        GLES30.glUseProgram(legacyProgramId)

        // Bind source image to texture unit 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, imageTextureId)
        GLES30.glUniform1i(locLegacyImageTexture, 0)

        // Bind LUT to texture unit 1
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTextureId)
        GLES30.glUniform1i(locLegacyToneCurveLut, 1)

        val activeRecipe = if (showOriginal) EditRecipe() else recipe

        // 1. Basic Exposure & Tone
        GLES30.glUniform1f(locLegacyExposure, activeRecipe.basic.exposure)
        GLES30.glUniform1f(locLegacyContrast, activeRecipe.basic.contrast)
        GLES30.glUniform1f(locLegacyHighlights, activeRecipe.basic.highlights)
        GLES30.glUniform1f(locLegacyShadows, activeRecipe.basic.shadows)
        GLES30.glUniform1f(locLegacyWhites, activeRecipe.basic.whites)
        GLES30.glUniform1f(locLegacyBlacks, activeRecipe.basic.blacks)

        // 2. White Balance
        val wbGains = ColorScience.kelvinTintToRgbGain(
            activeRecipe.basic.temperature,
            activeRecipe.basic.tint
        )
        GLES30.glUniform3f(locLegacyWhiteBalanceGain, wbGains[0], wbGains[1], wbGains[2])

        // 3. Presence
        GLES30.glUniform1f(locLegacyClarity, activeRecipe.presence.clarity)
        GLES30.glUniform1f(locLegacyTexture, activeRecipe.presence.texture)
        GLES30.glUniform1f(locLegacyDehaze, activeRecipe.presence.dehaze)
        GLES30.glUniform1f(locLegacyVibrance, activeRecipe.presence.vibrance)
        GLES30.glUniform1f(locLegacySaturation, activeRecipe.presence.saturation)

        // 4. Color Grading
        val gShadow = activeRecipe.colorGrading.shadows
        val gMid = activeRecipe.colorGrading.midtones
        val gHigh = activeRecipe.colorGrading.highlights
        GLES30.glUniform3f(locLegacyGradeShadows, gShadow.hue, gShadow.saturation, gShadow.luminance)
        GLES30.glUniform3f(locLegacyGradeMidtones, gMid.hue, gMid.saturation, gMid.luminance)
        GLES30.glUniform3f(locLegacyGradeHighlights, gHigh.hue, gHigh.saturation, gHigh.luminance)
        GLES30.glUniform1f(locLegacyGradeBlending, activeRecipe.colorGrading.blending / 100.0f)
        GLES30.glUniform1f(locLegacyGradeBalance, activeRecipe.colorGrading.balance / 100.0f)

        // 5. 8-Channel HSL Offsets
        setLegacyHslUniform(locLegacyHslRed, activeRecipe.hsl.red)
        setLegacyHslUniform(locLegacyHslOrange, activeRecipe.hsl.orange)
        setLegacyHslUniform(locLegacyHslYellow, activeRecipe.hsl.yellow)
        setLegacyHslUniform(locLegacyHslGreen, activeRecipe.hsl.green)
        setLegacyHslUniform(locLegacyHslAqua, activeRecipe.hsl.aqua)
        setLegacyHslUniform(locLegacyHslBlue, activeRecipe.hsl.blue)
        setLegacyHslUniform(locLegacyHslPurple, activeRecipe.hsl.purple)
        setLegacyHslUniform(locLegacyHslMagenta, activeRecipe.hsl.magenta)

        // 6. Tone Curve & Clipping
        val hasCurveAdjustments = !stage7CurvesLut.shouldSkip(activeRecipe.curves, hasCustom3dLut = false, lut3dIntensity = 0f)
        GLES30.glUniform1i(locLegacyEnableCurve, if (hasCurveAdjustments && !showOriginal) 1 else 0)
        GLES30.glUniform1i(locLegacyAltClippingMode, if (showOriginal) 0 else altClippingMode)

        // Render Quad
        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    private fun setLegacyHslUniform(location: Int, channel: HslChannel) {
        if (location != -1) {
            GLES30.glUniform3f(location, channel.hue, channel.saturation, channel.luminance)
        }
    }

    fun release() {
        stage1Linearize.release()
        stageOptics.release()
        stage2WhiteBalance.release()
        stage3ExposureTone.release()
        stage4Presence.release()
        stage5DeltaMask.release()
        stageFastGuidedFilter.release()
        stage6ColorScience.release()
        stage7CurvesLut.release()
        stage8Details.release()
        stageOpticalLensBlur.release()
        stage9ColorManagement.release()

        pingPong.release()
        localPingPong.release()
        clearLayerMaskTextures()

        if (vaoUploadId != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vaoUploadId), 0)
            vaoUploadId = 0
        }
        if (vboUploadId != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(vboUploadId), 0)
            vboUploadId = 0
        }
        if (vaoFboId != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vaoFboId), 0)
            vaoFboId = 0
        }
        if (vboFboId != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(vboFboId), 0)
            vboFboId = 0
        }
        if (imageTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(imageTextureId), 0)
            imageTextureId = 0
        }
        if (lutTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(lutTextureId), 0)
            lutTextureId = 0
        }
        if (maskTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(maskTextureId), 0)
            maskTextureId = 0
        }
        if (legacyProgramId != 0) {
            GLES30.glDeleteProgram(legacyProgramId)
            legacyProgramId = 0
        }
        gpuHistogramPass.release()
        isInitialized = false
    }

    var isLensBlurVisualizeDepth: Boolean = false
    var isPointColorVisualizeActive: Boolean = false

    private fun renderSingleLocalMaskLayer(
        layer: com.cleanlr.model.MaskLayer,
        layerMaskTexId: Int,
        fboW: Int,
        fboH: Int
    ) {
        val adj = layer.localAdjustments
        val eff = layer.effectsAdjustments
        val det = layer.detailAdjustments
        val localMoire = if (layer.moire > 0.001f) layer.moire else det.moire
        val localDefringe = if (layer.defringe > 0.001f) layer.defringe else det.defringe
        val effectiveDet = if (localMoire != det.moire) det.copy(moire = localMoire) else det
        val hasDefringe = localDefringe > 0.001f
        val hasWb = kotlin.math.abs(adj.temperature - 5500f) > 1f || kotlin.math.abs(adj.tint) > 0.1f
        val hasTone = kotlin.math.abs(adj.exposure) > 0.001f || kotlin.math.abs(adj.contrast) > 0.01f ||
            kotlin.math.abs(adj.highlights) > 0.01f || kotlin.math.abs(adj.shadows) > 0.01f ||
            kotlin.math.abs(adj.whites) > 0.01f || kotlin.math.abs(adj.blacks) > 0.01f
        val hasPresence = kotlin.math.abs(eff.clarity) > 0.01f || kotlin.math.abs(eff.texture) > 0.01f || kotlin.math.abs(eff.dehaze) > 0.01f
        val hasColor = !stage6ColorScience.shouldSkip(
            hsl = layer.hslAdjustments,
            grading = layer.colorGrading,
            vibrance = adj.vibrance,
            saturation = adj.saturation,
            pointColor = layer.pointColorAdjustments,
            localHueShiftDeg = layer.localHue
        )
        val hasCurves = !stage7CurvesLut.shouldSkip(layer.curves, hasCustom3dLut = false, lut3dIntensity = 0f)
        val hasDetail = !stage8Details.shouldSkip(effectiveDet)
        if (!hasDefringe && !hasWb && !hasTone && !hasPresence && !hasColor && !hasCurves && !hasDetail) return

        val baseFbo = pingPong.currentRead?.framebufferId ?: return
        if (baseFbo == 0) return
        localPingPong.ensureCapacity(fboW, fboH, preferHalfFloat = true)
        val dstFbo = localPingPong.currentWrite?.framebufferId ?: return

        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, baseFbo)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, dstFbo)
        GLES30.glBlitFramebuffer(0, 0, fboW, fboH, 0, 0, fboW, fboH, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
        localPingPong.swap()

        if (hasDefringe) {
            stageOptics.process(
                optics = com.cleanlr.model.OpticsAdjustments(
                    defringePurpleAmount = localDefringe,
                    defringeGreenAmount = localDefringe * 0.7f
                ),
                pingPong = localPingPong,
                vaoId = vaoFboId,
                imageAspect = fboW.coerceAtLeast(1).toFloat() / fboH.coerceAtLeast(1).toFloat()
            )
        }
        if (hasWb) {
            stage2WhiteBalance.process(adj.temperature, adj.tint, localPingPong, vaoFboId)
        }
        if (hasTone) {
            stage3ExposureTone.process(
                exposure = adj.exposure,
                contrast = adj.contrast,
                highlights = adj.highlights,
                shadows = adj.shadows,
                whites = adj.whites,
                blacks = adj.blacks,
                pingPong = localPingPong,
                vaoId = vaoFboId
            )
        }
        if (hasPresence) {
            stage4Presence.process(eff.clarity, eff.texture, eff.dehaze, localPingPong, vaoFboId)
        }
        if (hasColor) {
            stage6ColorScience.process(
                hsl = layer.hslAdjustments,
                grading = layer.colorGrading,
                vibrance = adj.vibrance,
                saturation = adj.saturation,
                pingPong = localPingPong,
                vaoId = vaoFboId,
                pointColor = layer.pointColorAdjustments,
                localHueShiftDeg = layer.localHue
            )
        }
        if (hasCurves) {
            stage7CurvesLut.process(
                curves = layer.curves,
                pingPong = localPingPong,
                vaoId = vaoFboId
            )
        }
        if (hasDetail) {
            stage8Details.process(effectiveDet, localPingPong, vaoFboId)
        }

        val adjustedTexId = localPingPong.currentRead?.textureId ?: return
        val needsGuidedRefine = layer.subMasks.any {
            it is com.cleanlr.model.SubMask.AISky ||
                it is com.cleanlr.model.SubMask.Objects ||
                it is com.cleanlr.model.SubMask.DepthRange
        }
        val guideTexId = pingPong.currentRead?.textureId ?: 0
        val effectiveMaskTexId = if (needsGuidedRefine && stageFastGuidedFilter.isInitialized && guideTexId != 0) {
            val isSky = layer.subMasks.any { it is com.cleanlr.model.SubMask.AISky }
            stageFastGuidedFilter.refineMask(
                guideTextureId = guideTexId,
                rawMaskTextureId = layerMaskTexId,
                vaoId = vaoFboId,
                width = fboW,
                height = fboH,
                radius = if (isSky) 5 else 3,
                eps = if (isSky) 0.0022f else 0.0032f,
                flipMaskY = false
            )
        } else {
            layerMaskTexId
        }
        stage5DeltaMask.process(
            hasActiveMask = true,
            adjustedTextureId = adjustedTexId,
            maskTextureId = effectiveMaskTexId,
            maskIntensity = layer.opacity,
            pingPong = pingPong,
            vaoId = vaoFboId
        )
    }

    /**
     * Uploads a single-channel 8-bit alpha mask into GPU texture for Stage 5 Delta Masking.
     */
    fun uploadMaskAlpha(width: Int, height: Int, alphaData: ByteArray) {
        if (maskTextureId == 0) {
            val textures = IntArray(1)
            GLES30.glGenTextures(1, textures, 0)
            maskTextureId = textures[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTextureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTextureId)
        }
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val buffer = java.nio.ByteBuffer.allocateDirect(alphaData.size).apply {
            put(alphaData)
            position(0)
        }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, width, height, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, buffer
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    /**
     * Uploads an ARGB_8888 mask bitmap (flipping vertically so Android top-down y=0 matches GL FBO top y=1).
     */
    fun uploadMaskBitmap(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val alphaData = ByteArray(w * h)
        for (y in 0 until h) {
            val srcRow = (h - 1 - y) * w
            val dstRow = y * w
            for (x in 0 until w) {
                alphaData[dstRow + x] = android.graphics.Color.alpha(pixels[srcRow + x]).toByte()
            }
        }
        uploadMaskAlpha(w, h, alphaData)
    }

    /**
     * Uploads distinct 8-bit GPU mask textures keyed by MaskLayer.id for multi-layer Stage 5 rendering.
     */
    fun uploadLayerMaskBitmaps(bitmaps: Map<String, Bitmap>) {
        val staleIds = layerMaskTextures.keys.filter { it !in bitmaps.keys }
        staleIds.forEach { staleId ->
            layerMaskTextures.remove(staleId)?.let { tex ->
                if (tex != 0) GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
            }
        }
        for ((layerId, bitmap) in bitmaps) {
            if (bitmap.isRecycled) continue
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val alphaData = ByteArray(w * h)
            for (y in 0 until h) {
                val srcRow = (h - 1 - y) * w
                val dstRow = y * w
                for (x in 0 until w) {
                    alphaData[dstRow + x] = android.graphics.Color.alpha(pixels[srcRow + x]).toByte()
                }
            }
            var texId = layerMaskTextures[layerId] ?: 0
            if (texId == 0) {
                val textures = IntArray(1)
                GLES30.glGenTextures(1, textures, 0)
                texId = textures[0]
                layerMaskTextures[layerId] = texId
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            } else {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            }
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            val buffer = java.nio.ByteBuffer.allocateDirect(alphaData.size).apply {
                put(alphaData)
                position(0)
            }
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, w, h, 0,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, buffer
            )
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }
    }

    private fun clearLayerMaskTextures() {
        if (layerMaskTextures.isNotEmpty()) {
            val ids = layerMaskTextures.values.filter { it != 0 }.toIntArray()
            if (ids.isNotEmpty()) GLES30.glDeleteTextures(ids.size, ids, 0)
            layerMaskTextures.clear()
        }
    }

    fun clearMaskTexture() {
        if (maskTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(maskTextureId), 0)
            maskTextureId = 0
        }
        clearLayerMaskTextures()
    }

    /**
     * Uploads BiRefNet AlphaMatte, 16-bit DepthAnythingV2 DepthMap, and LaMa Clean Background Plate
     * to the 5-Stage Optical Lens Blur GLSL shader.
     */
    fun uploadOpticalBlurPack(pack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack) {
        stageOpticalLensBlur.uploadOpticalPack(pack)
    }

    fun clearOpticalBlurPack() {
        stageOpticalLensBlur.clearOpticalPack()
    }

    private fun readAsset(path: String): String {
        return context.assets.open(path).bufferedReader().use { it.readText() }
    }

    private fun createProgram(vertSrc: String, fragSrc: String): Int {
        val vertShader = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fragShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        if (vertShader == 0 || fragShader == 0) return 0

        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertShader)
        GLES30.glAttachShader(program, fragShader)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "Link error: " + GLES30.glGetProgramInfoLog(program))
            GLES30.glDeleteProgram(program)
            return 0
        }
        GLES30.glDeleteShader(vertShader)
        GLES30.glDeleteShader(fragShader)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)

        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compilation error: " + GLES30.glGetShaderInfoLog(shader))
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
