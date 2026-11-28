package com.cleanlr.engine.stage

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import com.cleanlr.engine.PingPongFbo
import com.cleanlr.engine.ShaderHelper
import com.cleanlr.model.ColorGrading
import com.cleanlr.model.HslAdjustments
import com.cleanlr.model.HslChannel
import com.cleanlr.model.PointColorAdjustments
import kotlin.math.abs

/**
 * Stage 6: Color Science & Color Mixer
 * - 8-Channel HSL Mixer (Gaussian Bell Curves on Red, Orange, Yellow, Green, Aqua, Blue, Purple, Magenta)
 * - 3-Way Color Grading Wheels (Shadows, Midtones, Highlights)
 * - Smart Vibrance with Skin Protection (preserves skin tones within +-5% while boosting unsaturated sky up to +40%)
 * - Skip-disabled-stages rule: Skipped when no color adjustments are active to preserve 120 FPS.
 */
class Stage6ColorScience(private val context: Context) {

    companion object {
        private const val TAG = "Stage6ColorScience"
        private const val EPSILON = 0.01f
    }

    private var programId = 0
    private var locImageTexture = -1
    private var locGradeShadows = -1
    private var locGradeMidtones = -1
    private var locGradeHighlights = -1
    private var locGradeGlobal = -1
    private var locGradeBlending = -1
    private var locGradeBalance = -1
    private var locHslRed = -1
    private var locHslOrange = -1
    private var locHslYellow = -1
    private var locHslGreen = -1
    private var locHslAqua = -1
    private var locHslBlue = -1
    private var locHslPurple = -1
    private var locHslMagenta = -1
    private var locVibrance = -1
    private var locSaturation = -1
    private var locIsBlackAndWhite = -1
    private var locPointColorCount = -1
    private var locPointColorVisualize = -1
    private var locLocalHueShift = -1
    private var locProfileColorMat = -1
    private var locProfileOffset = -1
    private var locProfileAmount = -1
    private var locProfileMono = -1
    private val locPointColorSrc = IntArray(4) { -1 }
    private val locPointColorShift = IntArray(4) { -1 }

    var isInitialized = false
        private set

    fun initGL() {
        if (isInitialized) return

        programId = ShaderHelper.createProgram(
            context,
            "shaders/blit.vert",
            "shaders/stage6_color_science.frag"
        )

        if (programId == 0) {
            Log.e(TAG, "Failed to compile Stage 6 Color Science shader")
            return
        }

        locImageTexture = GLES30.glGetUniformLocation(programId, "uImageTexture")
        locGradeShadows = GLES30.glGetUniformLocation(programId, "uGradeShadows")
        locGradeMidtones = GLES30.glGetUniformLocation(programId, "uGradeMidtones")
        locGradeHighlights = GLES30.glGetUniformLocation(programId, "uGradeHighlights")
        locGradeGlobal = GLES30.glGetUniformLocation(programId, "uGradeGlobal")
        locGradeBlending = GLES30.glGetUniformLocation(programId, "uGradeBlending")
        locGradeBalance = GLES30.glGetUniformLocation(programId, "uGradeBalance")

        locHslRed = GLES30.glGetUniformLocation(programId, "uHslRed")
        locHslOrange = GLES30.glGetUniformLocation(programId, "uHslOrange")
        locHslYellow = GLES30.glGetUniformLocation(programId, "uHslYellow")
        locHslGreen = GLES30.glGetUniformLocation(programId, "uHslGreen")
        locHslAqua = GLES30.glGetUniformLocation(programId, "uHslAqua")
        locHslBlue = GLES30.glGetUniformLocation(programId, "uHslBlue")
        locHslPurple = GLES30.glGetUniformLocation(programId, "uHslPurple")
        locHslMagenta = GLES30.glGetUniformLocation(programId, "uHslMagenta")

        locVibrance = GLES30.glGetUniformLocation(programId, "uVibrance")
        locSaturation = GLES30.glGetUniformLocation(programId, "uSaturation")
        locIsBlackAndWhite = GLES30.glGetUniformLocation(programId, "uIsBlackAndWhite")
        locPointColorCount = GLES30.glGetUniformLocation(programId, "uPointColorCount")
        locPointColorVisualize = GLES30.glGetUniformLocation(programId, "uPointColorVisualize")
        locLocalHueShift = GLES30.glGetUniformLocation(programId, "uLocalHueShift")
        locProfileColorMat = GLES30.glGetUniformLocation(programId, "uProfileColorMat")
        locProfileOffset = GLES30.glGetUniformLocation(programId, "uProfileOffset")
        locProfileAmount = GLES30.glGetUniformLocation(programId, "uProfileAmount")
        locProfileMono = GLES30.glGetUniformLocation(programId, "uProfileMono")
        for (i in 0 until 4) {
            locPointColorSrc[i] = GLES30.glGetUniformLocation(programId, "uPointColorSrc[$i]")
            locPointColorShift[i] = GLES30.glGetUniformLocation(programId, "uPointColorShift[$i]")
        }

        isInitialized = true
        Log.i(TAG, "Stage 6 Color Science initialized successfully")
    }

    /**
     * Determines whether Stage 6 can be safely bypassed (Skip-disabled-stages rule).
     */
    fun shouldSkip(
        hsl: HslAdjustments,
        grading: ColorGrading,
        vibrance: Float,
        saturation: Float,
        isBlackAndWhite: Boolean = false,
        pointColor: PointColorAdjustments = PointColorAdjustments.default(),
        localHueShiftDeg: Float = 0f,
        profileName: String = "Adobe Color",
        profileAmount: Float = 100f
    ): Boolean {
        if (isBlackAndWhite) return false
        if (abs(localHueShiftDeg) > EPSILON) return false
        val profileSpec = com.cleanlr.profile.ProfileManager.computeProfileMatrixSpec(profileName)
        if (!profileSpec.isIdentity && profileAmount > EPSILON) return false
        if (pointColor.swatches.any { abs(it.hueShift) > EPSILON || abs(it.saturationShift) > EPSILON || abs(it.luminanceShift) > EPSILON }) return false
        if (abs(vibrance) > EPSILON || abs(saturation) > EPSILON) return false

        if (grading.shadows.saturation > EPSILON ||
            grading.midtones.saturation > EPSILON ||
            grading.highlights.saturation > EPSILON ||
            grading.global.saturation > EPSILON ||
            abs(grading.shadows.luminance) > EPSILON ||
            abs(grading.midtones.luminance) > EPSILON ||
            abs(grading.highlights.luminance) > EPSILON ||
            abs(grading.global.luminance) > EPSILON
        ) return false

        return isChannelZero(hsl.red) &&
               isChannelZero(hsl.orange) &&
               isChannelZero(hsl.yellow) &&
               isChannelZero(hsl.green) &&
               isChannelZero(hsl.aqua) &&
               isChannelZero(hsl.blue) &&
               isChannelZero(hsl.purple) &&
               isChannelZero(hsl.magenta)
    }

    private fun isChannelZero(ch: HslChannel): Boolean {
        return abs(ch.hue) < EPSILON && abs(ch.saturation) < EPSILON && abs(ch.luminance) < EPSILON
    }

    /**
     * Executes Stage 6 color processing into the Ping-Pong FBO.
     * Returns true if rendered, or false if skipped.
     */
    fun process(
        hsl: HslAdjustments,
        grading: ColorGrading,
        vibrance: Float,
        saturation: Float,
        pingPong: PingPongFbo,
        vaoId: Int,
        isBlackAndWhite: Boolean = false,
        grayMixer: HslAdjustments = HslAdjustments.default(),
        pointColor: PointColorAdjustments = PointColorAdjustments.default(),
        pointColorVisualize: Boolean = false,
        localHueShiftDeg: Float = 0f,
        profileName: String = "Adobe Color",
        profileAmount: Float = 100f
    ): Boolean {
        if (!isInitialized) return false

        val effectiveHsl = if (isBlackAndWhite) grayMixer else hsl
        if (shouldSkip(effectiveHsl, grading, vibrance, saturation, isBlackAndWhite, pointColor, localHueShiftDeg, profileName, profileAmount)) {
            // Skipped to maintain 120 FPS!
            return false
        }

        val inputTexture = pingPong.currentRead?.textureId ?: return false

        pingPong.bindWrite()

        GLES30.glUseProgram(programId)

        // Texture Unit 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTexture)
        GLES30.glUniform1i(locImageTexture, 0)

        // Color Grading Wheels (Normalized: hue [0..1], sat [0..1], lum [-1..1], blend [0..1], balance [-1..1])
        GLES30.glUniform3f(
            locGradeShadows,
            (grading.shadows.hue / 360.0f) % 1.0f,
            grading.shadows.saturation / 100.0f,
            grading.shadows.luminance / 100.0f
        )
        GLES30.glUniform3f(
            locGradeMidtones,
            (grading.midtones.hue / 360.0f) % 1.0f,
            grading.midtones.saturation / 100.0f,
            grading.midtones.luminance / 100.0f
        )
        GLES30.glUniform3f(
            locGradeHighlights,
            (grading.highlights.hue / 360.0f) % 1.0f,
            grading.highlights.saturation / 100.0f,
            grading.highlights.luminance / 100.0f
        )
        GLES30.glUniform3f(
            locGradeGlobal,
            (grading.global.hue / 360.0f) % 1.0f,
            grading.global.saturation / 100.0f,
            grading.global.luminance / 100.0f
        )
        GLES30.glUniform1f(locGradeBlending, (grading.blending / 100.0f).coerceIn(0f, 1f))
        GLES30.glUniform1f(locGradeBalance, (grading.balance / 100.0f).coerceIn(-1f, 1f))

        // 8 HSL or B&W GrayMixer Channels
        setChannelUniform(locHslRed, effectiveHsl.red)
        setChannelUniform(locHslOrange, effectiveHsl.orange)
        setChannelUniform(locHslYellow, effectiveHsl.yellow)
        setChannelUniform(locHslGreen, effectiveHsl.green)
        setChannelUniform(locHslAqua, effectiveHsl.aqua)
        setChannelUniform(locHslBlue, effectiveHsl.blue)
        setChannelUniform(locHslPurple, effectiveHsl.purple)
        setChannelUniform(locHslMagenta, effectiveHsl.magenta)

        // Vibrance & Saturation & B&W + Point Color + Local Hue
        GLES30.glUniform1f(locVibrance, vibrance)
        GLES30.glUniform1f(locSaturation, saturation)
        if (locIsBlackAndWhite != -1) GLES30.glUniform1i(locIsBlackAndWhite, if (isBlackAndWhite) 1 else 0)
        val swatches = pointColor.swatches.take(4)
        if (locPointColorCount != -1) GLES30.glUniform1i(locPointColorCount, swatches.size)
        if (locPointColorVisualize != -1) GLES30.glUniform1i(locPointColorVisualize, if (pointColorVisualize) 1 else 0)
        if (locLocalHueShift != -1) GLES30.glUniform1f(locLocalHueShift, localHueShiftDeg)
        val pSpec = com.cleanlr.profile.ProfileManager.computeProfileMatrixSpec(profileName)
        val effectiveProfAmt = if (pSpec.isIdentity) 0f else (profileAmount / 100f).coerceIn(0f, 2f)
        if (locProfileAmount != -1) GLES30.glUniform1f(locProfileAmount, effectiveProfAmt)
        if (locProfileMono != -1) GLES30.glUniform1i(locProfileMono, if (pSpec.isMonochrome) 1 else 0)
        if (locProfileOffset != -1) {
            val m = pSpec.matrix4x5
            GLES30.glUniform3f(locProfileOffset, m[4] / 255f, m[9] / 255f, m[14] / 255f)
        }
        if (locProfileColorMat != -1) {
            val m = pSpec.matrix4x5
            // GLSL mat3 is column-major
            val colMajor = floatArrayOf(
                m[0], m[5], m[10],
                m[1], m[6], m[11],
                m[2], m[7], m[12]
            )
            GLES30.glUniformMatrix3fv(locProfileColorMat, 1, false, colMajor, 0)
        }
        for (i in swatches.indices) {
            val s = swatches[i]
            if (locPointColorSrc[i] != -1) {
                GLES30.glUniform4f(locPointColorSrc[i], (s.sourceHue / 360f) % 1f, s.sourceSaturation.coerceIn(0f, 1f), s.sourceLuminance.coerceIn(0f, 1f), (s.range / 100f).coerceIn(0f, 1f))
            }
            if (locPointColorShift[i] != -1) {
                GLES30.glUniform3f(locPointColorShift[i], s.hueShift, s.saturationShift, s.luminanceShift)
            }
        }

        // Draw Quad
        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)

        // Swap ping-pong FBO targets
        pingPong.swap()
        pingPong.unbind()

        return true
    }

    private fun setChannelUniform(location: Int, ch: HslChannel) {
        if (location != -1) {
            GLES30.glUniform3f(location, ch.hue, ch.saturation, ch.luminance)
        }
    }

    fun release() {
        if (programId != 0) {
            GLES30.glDeleteProgram(programId)
            programId = 0
        }
        isInitialized = false
    }
}
