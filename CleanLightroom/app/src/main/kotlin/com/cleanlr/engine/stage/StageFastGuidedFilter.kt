package com.cleanlr.engine.stage

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import com.cleanlr.engine.PingPongFbo
import com.cleanlr.engine.ShaderHelper

/**
 * Custom GLSL GPU Fast Guided Filter (4-Pass Separable O(R) He et al.).
 *
 * Refines coarse semantic masks (e.g., SegFormer-B0 ADE20K sky mask or subject boundaries)
 * directly against the full-resolution GPU guide texture, eliminating bright halos along
 * tree branches, pine needles, foliage, and rooflines in real time.
 */
class StageFastGuidedFilter(private val context: Context) {

    companion object {
        private const val TAG = "StageFastGuidedFilter"
    }

    private var programId = 0
    private var locGuideTex = -1
    private var locRawMaskTex = -1
    private var locTempStatsTex = -1
    private var locPassMode = -1
    private var locTexelSize = -1
    private var locRadius = -1
    private var locEps = -1
    private var locFlipMaskY = -1

    private val workPingPong = PingPongFbo()
    private val outputPingPong = PingPongFbo()

    var isInitialized = false
        private set

    fun initGL() {
        if (isInitialized) return
        programId = ShaderHelper.createProgram(
            context,
            "shaders/blit.vert",
            "shaders/stage_fast_guided_filter.frag"
        )
        if (programId == 0) {
            Log.e(TAG, "Failed to compile StageFastGuidedFilter shader")
            return
        }

        locGuideTex = GLES30.glGetUniformLocation(programId, "uGuideTex")
        locRawMaskTex = GLES30.glGetUniformLocation(programId, "uRawMaskTex")
        locTempStatsTex = GLES30.glGetUniformLocation(programId, "uTempStatsTex")
        locPassMode = GLES30.glGetUniformLocation(programId, "uPassMode")
        locTexelSize = GLES30.glGetUniformLocation(programId, "uTexelSize")
        locRadius = GLES30.glGetUniformLocation(programId, "uRadius")
        locEps = GLES30.glGetUniformLocation(programId, "uEps")
        locFlipMaskY = GLES30.glGetUniformLocation(programId, "uFlipMaskY")

        isInitialized = true
        Log.i(TAG, "StageFastGuidedFilter GPU shader initialized successfully")
    }

    /**
     * Runs the 4-pass GPU Fast Guided Filter using [guideTextureId] (full-res image) and
     * [rawMaskTextureId] (coarse neural mask), returning a crisp refined GPU texture ID.
     */
    fun refineMask(
        guideTextureId: Int,
        rawMaskTextureId: Int,
        vaoId: Int,
        width: Int,
        height: Int,
        radius: Int = 5,
        eps: Float = 0.0025f,
        flipMaskY: Boolean = false
    ): Int {
        if (!isInitialized || guideTextureId == 0 || rawMaskTextureId == 0 || width <= 0 || height <= 0) {
            return rawMaskTextureId
        }

        workPingPong.ensureCapacity(width, height, preferHalfFloat = true)
        outputPingPong.ensureCapacity(width, height, preferHalfFloat = false)

        val texelW = 1.0f / width.coerceAtLeast(1)
        val texelH = 1.0f / height.coerceAtLeast(1)
        val r = radius.coerceIn(1, 8)

        GLES30.glUseProgram(programId)
        GLES30.glUniform2f(locTexelSize, texelW, texelH)
        GLES30.glUniform1i(locRadius, r)
        GLES30.glUniform1f(locEps, eps.coerceIn(0.0002f, 0.25f))
        GLES30.glUniform1i(locFlipMaskY, if (flipMaskY) 1 else 0)

        GLES30.glBindVertexArray(vaoId)

        // Pass 0: Horiz box mean(I, P, II, IP) -> workPingPong.currentWrite
        workPingPong.bindWrite()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, guideTextureId)
        GLES30.glUniform1i(locGuideTex, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawMaskTextureId)
        GLES30.glUniform1i(locRawMaskTex, 1)
        GLES30.glUniform1i(locPassMode, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        workPingPong.swap()

        // Pass 1: Vert box mean + solve (a, b) -> workPingPong.currentWrite
        workPingPong.bindWrite()
        val statsHorizTex = workPingPong.currentRead?.textureId ?: 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, statsHorizTex)
        GLES30.glUniform1i(locTempStatsTex, 2)
        GLES30.glUniform1i(locPassMode, 1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        workPingPong.swap()

        // Pass 2: Horiz box mean of (a, b) -> workPingPong.currentWrite
        workPingPong.bindWrite()
        val coeffsTex = workPingPong.currentRead?.textureId ?: 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, coeffsTex)
        GLES30.glUniform1i(locTempStatsTex, 2)
        GLES30.glUniform1i(locPassMode, 2)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        workPingPong.swap()

        // Pass 3: Vert box mean of (a, b) & evaluate q = meanA * I + meanB -> outputPingPong
        outputPingPong.bindWrite()
        val meanAbHorizTex = workPingPong.currentRead?.textureId ?: 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, guideTextureId)
        GLES30.glUniform1i(locGuideTex, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, meanAbHorizTex)
        GLES30.glUniform1i(locTempStatsTex, 2)
        GLES30.glUniform1i(locPassMode, 3)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        outputPingPong.swap()
        outputPingPong.unbind()

        GLES30.glBindVertexArray(0)
        return outputPingPong.currentRead?.textureId ?: rawMaskTextureId
    }

    fun release() {
        workPingPong.release()
        outputPingPong.release()
        if (programId != 0) {
            GLES30.glDeleteProgram(programId)
            programId = 0
        }
        isInitialized = false
    }
}

