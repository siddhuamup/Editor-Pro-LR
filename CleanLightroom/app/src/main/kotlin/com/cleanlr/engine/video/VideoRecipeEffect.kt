package com.cleanlr.engine.video

import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.cleanlr.model.EditRecipe
import kotlin.math.pow

/**
 * Clean-Room Media3 GlEffect applying non-destructive [EditRecipe] color & tone grading
 * in real time during ExoPlayer playback and during hardware Transformer video export.
 */
@OptIn(UnstableApi::class)
class VideoRecipeEffect(
    private val recipeProvider: () -> EditRecipe
) : GlEffect {
    override fun toGlShaderProgram(context: android.content.Context, useHdr: Boolean): GlShaderProgram {
        return VideoRecipeShaderProgram(useHdr, recipeProvider)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

@OptIn(UnstableApi::class)
private class VideoRecipeShaderProgram(
    useHdr: Boolean,
    private val recipeProvider: () -> EditRecipe
) : BaseGlShaderProgram(useHdr, 1) {

    private val glProgram: GlProgram
    private var widthPx = 1
    private var heightPx = 1

    init {
        glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        glProgram.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        widthPx = inputWidth.coerceAtLeast(1)
        heightPx = inputHeight.coerceAtLeast(1)
        return Size(widthPx, heightPx)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val recipe = recipeProvider()
        val b = recipe.basic
        val fx = recipe.effects

        val exposureMul = 2.0f.pow(b.exposure.coerceIn(-4f, 4f))
        val contrastScale = 1.0f + (b.contrast / 100f) * 0.65f
        val tempShift = ((b.temperature - 5500f) / 4500f).coerceIn(-1f, 1f) * 0.22f
        val tintShift = (b.tint / 150f).coerceIn(-1f, 1f) * 0.18f
        val satScale = (1.0f + b.saturation / 100f).coerceIn(0f, 2f)
        val vibAmt = (b.vibrance / 100f).coerceIn(-1f, 1f) * 0.7f
        val highlightsAdj = (b.highlights / 100f) * 0.35f
        val shadowsAdj = (b.shadows / 100f) * 0.35f
        val whitesAdj = (b.whites / 100f) * 0.25f
        val blacksAdj = (b.blacks / 100f) * 0.25f
        val vignetteAmt = (fx.vignetteAmount / 100f).coerceIn(-1f, 1f)
        val isBw = if (recipe.isBlackAndWhite) 1.0f else 0.0f

        val profileBoost = (recipe.profileAmount / 100f).coerceIn(0f, 2f)

        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setFloatUniform("uExposureMul", exposureMul)
        glProgram.setFloatUniform("uContrast", contrastScale)
        glProgram.setFloatUniform("uTempShift", tempShift)
        glProgram.setFloatUniform("uTintShift", tintShift)
        glProgram.setFloatUniform("uSaturation", satScale)
        glProgram.setFloatUniform("uVibrance", vibAmt)
        glProgram.setFloatUniform("uHighlights", highlightsAdj)
        glProgram.setFloatUniform("uShadows", shadowsAdj)
        glProgram.setFloatUniform("uWhites", whitesAdj)
        glProgram.setFloatUniform("uBlacks", blacksAdj)
        glProgram.setFloatUniform("uVignette", vignetteAmt)
        glProgram.setFloatUniform("uIsBw", isBw)
        glProgram.setFloatUniform("uProfileAmt", profileBoost)

        val shHue = Math.toRadians(recipe.colorGrading.shadows.hue.toDouble())
        val shSat = (recipe.colorGrading.shadows.saturation / 100f).coerceIn(0f, 1f) * 0.25f
        val midHue = Math.toRadians(recipe.colorGrading.midtones.hue.toDouble())
        val midSat = (recipe.colorGrading.midtones.saturation / 100f).coerceIn(0f, 1f) * 0.18f
        val hiHue = Math.toRadians(recipe.colorGrading.highlights.hue.toDouble())
        val hiSat = (recipe.colorGrading.highlights.saturation / 100f).coerceIn(0f, 1f) * 0.25f
        val dehazeAmt = (fx.dehaze / 100f).coerceIn(-1f, 1f) * 0.28f

        // Exact 120-degree spaced RGB color wheel vectors (fixes prior cos/sin phase skew)
        glProgram.setFloatsUniform(
            "uShadowTint",
            floatArrayOf(
                (kotlin.math.cos(shHue) * shSat).toFloat(),
                (kotlin.math.cos(shHue - 2.0943951) * shSat).toFloat(),
                (kotlin.math.cos(shHue + 2.0943951) * shSat).toFloat()
            )
        )
        glProgram.setFloatsUniform(
            "uMidtoneTint",
            floatArrayOf(
                (kotlin.math.cos(midHue) * midSat).toFloat(),
                (kotlin.math.cos(midHue - 2.0943951) * midSat).toFloat(),
                (kotlin.math.cos(midHue + 2.0943951) * midSat).toFloat()
            )
        )
        glProgram.setFloatsUniform(
            "uHighlightTint",
            floatArrayOf(
                (kotlin.math.cos(hiHue) * hiSat).toFloat(),
                (kotlin.math.cos(hiHue - 2.0943951) * hiSat).toFloat(),
                (kotlin.math.cos(hiHue + 2.0943951) * hiSat).toFloat()
            )
        )
        glProgram.setFloatUniform("uDehaze", dehazeAmt)

        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        glProgram.delete()
    }

    companion object {
        private const val VERTEX_SHADER = """
            #version 100
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexSamplingCoord = (aFramePosition.xy + 1.0) * 0.5;
            }
        """

        private const val FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uExposureMul;
            uniform float uContrast;
            uniform float uTempShift;
            uniform float uTintShift;
            uniform float uSaturation;
            uniform float uVibrance;
            uniform float uHighlights;
            uniform float uShadows;
            uniform float uWhites;
            uniform float uBlacks;
            uniform float uVignette;
            uniform float uIsBw;
            uniform float uProfileAmt;
            uniform float uDehaze;
            uniform vec3 uShadowTint;
            uniform vec3 uMidtoneTint;
            uniform vec3 uHighlightTint;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec4 src = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 rgb = src.rgb * uExposureMul;

                // White balance Temp / Tint
                rgb.r += uTempShift;
                rgb.b -= uTempShift;
                rgb.g -= uTintShift * 0.6;
                rgb.r += uTintShift * 0.3;
                rgb.b += uTintShift * 0.3;

                rgb = max(rgb, vec3(0.0));
                float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));

                // Whites / Blacks / Highlights / Shadows
                float shadowMask = clamp(1.0 - smoothstep(0.0, 0.55, luma), 0.0, 1.0);
                float highMask = smoothstep(0.45, 1.0, luma);
                float midMask = clamp(1.0 - shadowMask - highMask, 0.0, 1.0);
                float blackMask = clamp(1.0 - smoothstep(0.0, 0.25, luma), 0.0, 1.0);
                float whiteMask = smoothstep(0.75, 1.0, luma);

                rgb += shadowMask * uShadows + highMask * uHighlights + blackMask * uBlacks + whiteMask * uWhites;

                // Dehaze (local black-point & atmospheric clarity)
                if (abs(uDehaze) > 0.002) {
                    rgb = (rgb - vec3(uDehaze * 0.14)) / max(1.0 - uDehaze * 0.22, 0.55);
                }

                rgb = (rgb - 0.5) * uContrast + 0.5;
                rgb = max(rgb, vec3(0.0));

                // 3-Way Color Grading (Shadows / Midtones / Highlights)
                rgb += shadowMask * uShadowTint + midMask * uMidtoneTint + highMask * uHighlightTint;
                rgb = max(rgb, vec3(0.0));

                // Shadow-guarded Vibrance & Saturation & B&W
                float lum2 = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                float maxC = max(rgb.r, max(rgb.g, rgb.b));
                float minC = min(rgb.r, min(rgb.g, rgb.b));
                float curSat = maxC - minC;
                float shadowNoiseGuard = smoothstep(0.02, 0.12, lum2);
                float vibFactor = (uVibrance >= 0.0)
                    ? (1.0 + uVibrance * (1.0 - curSat) * shadowNoiseGuard)
                    : (1.0 + uVibrance * (1.0 - curSat));
                rgb = mix(vec3(lum2), rgb, clamp(uSaturation * vibFactor * uProfileAmt, 0.0, 2.5));
                if (uIsBw > 0.5) {
                    float bwLum = dot(rgb, vec3(0.299, 0.587, 0.114));
                    rgb = vec3(bwLum);
                }

                // AgX-inspired smooth highlight chroma roll-off for video
                float peak = max(rgb.r, max(rgb.g, rgb.b));
                if (peak > 0.90) {
                    float lumHi = dot(max(rgb, vec3(0.0)), vec3(0.2126, 0.7152, 0.0722));
                    float desat = smoothstep(0.90, 1.65, peak) * 0.50;
                    vec3 rolled = mix(rgb, vec3(lumHi), desat);
                    float compPeak = 0.90 + (peak - 0.90) / (1.0 + (peak - 0.90) * 1.45);
                    rgb = rolled * (compPeak / max(peak, 0.0001));
                }

                // Vignette
                if (abs(uVignette) > 0.005) {
                    vec2 d = vTexSamplingCoord - vec2(0.5);
                    float dist = length(d) * 1.414;
                    float vig = smoothstep(0.42, 1.0, dist);
                    rgb *= clamp(1.0 + vig * uVignette, 0.0, 1.6);
                }

                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), src.a);
            }
        """
    }
}
