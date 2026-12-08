package com.cleanlr.engine.stage

import android.content.Context
import android.opengl.GLES30
import com.cleanlr.engine.PingPongFbo
import com.cleanlr.engine.ShaderHelper
import com.cleanlr.model.OpticsAdjustments
import kotlin.math.abs

/**
 * Stage 1.5: Optics Engine (Lens Corrections, Radial Distortion, Optical Vignetting,
 * Lateral Chromatic Aberration Suppression, and Purple/Green Defringe).
 */
class StageOptics(private val context: Context) {

    private var programId = 0
    private var locInputTexture = -1
    private var locEnableLensCorrections = -1
    private var locRemoveCA = -1
    private var locDistortion = -1
    private var locVignette = -1
    private var locDefringePurple = -1
    private var locDefringeGreen = -1
    private var locImageAspect = -1
    private var locProfileK1 = -1
    private var locProfileK2 = -1
    private var locProfileK3 = -1
    private var locPurpleHueRange = -1
    private var locGreenHueRange = -1

    var isInitialized = false
        private set

    fun initGL() {
        if (isInitialized) return
        programId = ShaderHelper.createProgram(context, "shaders/blit.vert", "shaders/stage_optics.frag")
        if (programId == 0) return

        locInputTexture = GLES30.glGetUniformLocation(programId, "uInputTexture")
        locEnableLensCorrections = GLES30.glGetUniformLocation(programId, "uEnableLensCorrections")
        locRemoveCA = GLES30.glGetUniformLocation(programId, "uRemoveChromaticAberration")
        locDistortion = GLES30.glGetUniformLocation(programId, "uOpticsDistortion")
        locVignette = GLES30.glGetUniformLocation(programId, "uOpticsVignette")
        locDefringePurple = GLES30.glGetUniformLocation(programId, "uDefringePurple")
        locDefringeGreen = GLES30.glGetUniformLocation(programId, "uDefringeGreen")
        locImageAspect = GLES30.glGetUniformLocation(programId, "uImageAspect")
        locProfileK1 = GLES30.glGetUniformLocation(programId, "uProfileK1")
        locProfileK2 = GLES30.glGetUniformLocation(programId, "uProfileK2")
        locProfileK3 = GLES30.glGetUniformLocation(programId, "uProfileK3")
        locPurpleHueRange = GLES30.glGetUniformLocation(programId, "uPurpleHueRange")
        locGreenHueRange = GLES30.glGetUniformLocation(programId, "uGreenHueRange")
        isInitialized = true
    }

    fun shouldSkip(optics: OpticsAdjustments): Boolean {
        return !optics.enableLensCorrections &&
            !optics.removeChromaticAberration &&
            abs(optics.distortion) < 0.001f &&
            abs(optics.vignetteAmount) < 0.001f &&
            optics.defringePurpleAmount < 0.001f &&
            optics.defringeGreenAmount < 0.001f
    }

    fun process(
        optics: OpticsAdjustments,
        pingPong: PingPongFbo,
        vaoId: Int,
        imageAspect: Float
    ): Boolean {
        if (!isInitialized || shouldSkip(optics)) return false
        val inputTex = pingPong.currentRead?.textureId ?: return false

        pingPong.bindWrite()
        GLES30.glUseProgram(programId)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
        GLES30.glUniform1i(locInputTexture, 0)

        GLES30.glUniform1i(locEnableLensCorrections, if (optics.enableLensCorrections) 1 else 0)
        GLES30.glUniform1i(locRemoveCA, if (optics.removeChromaticAberration) 1 else 0)
        val matchedProfile = com.cleanlr.engine.OpticsProfileDatabase.matchProfile(
            lensMake = optics.lensMake,
            lensModel = optics.lensModel
        )
        val distNorm = if (optics.enableLensCorrections) (if (optics.distortion == 0f) 1.0f else optics.distortion / 100f) else (optics.distortion / 100f)
        val profileVigFactor = (matchedProfile.vignetteCorrection / 20f).coerceIn(0.4f, 1.8f)
        val vigNorm = if (optics.enableLensCorrections) {
            if (optics.vignetteAmount == 0f) profileVigFactor else optics.vignetteAmount / 100f
        } else (optics.vignetteAmount / 100f)
        GLES30.glUniform1f(locDistortion, distNorm)
        GLES30.glUniform1f(locVignette, vigNorm)
        GLES30.glUniform1f(locDefringePurple, (optics.defringePurpleAmount / 20f).coerceIn(0f, 1f))
        GLES30.glUniform1f(locDefringeGreen, (optics.defringeGreenAmount / 20f).coerceIn(0f, 1f))
        GLES30.glUniform1f(locImageAspect, imageAspect.coerceAtLeast(0.1f))
        if (locProfileK1 >= 0) GLES30.glUniform1f(locProfileK1, if (optics.enableLensCorrections) matchedProfile.k1 else 0f)
        if (locProfileK2 >= 0) GLES30.glUniform1f(locProfileK2, if (optics.enableLensCorrections) matchedProfile.k2 else 0f)
        if (locProfileK3 >= 0) GLES30.glUniform1f(locProfileK3, if (optics.enableLensCorrections) matchedProfile.k3 else 0f)
        if (locPurpleHueRange >= 0) {
            val lo = minOf(optics.purpleHueMin, optics.purpleHueMax).coerceIn(0f, 100f) / 100f
            val hi = maxOf(optics.purpleHueMin, optics.purpleHueMax).coerceIn(0f, 100f) / 100f
            GLES30.glUniform2f(locPurpleHueRange, lo, hi)
        }
        if (locGreenHueRange >= 0) {
            val lo = minOf(optics.greenHueMin, optics.greenHueMax).coerceIn(0f, 100f) / 100f
            val hi = maxOf(optics.greenHueMin, optics.greenHueMax).coerceIn(0f, 100f) / 100f
            GLES30.glUniform2f(locGreenHueRange, lo, hi)
        }

        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)

        pingPong.swap()
        pingPong.unbind()
        return true
    }

    fun release() {
        if (programId != 0) {
            GLES30.glDeleteProgram(programId)
            programId = 0
        }
        isInitialized = false
    }
}
