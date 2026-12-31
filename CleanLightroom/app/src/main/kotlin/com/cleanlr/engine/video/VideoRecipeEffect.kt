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
import kotlin.math.cos
import kotlin.math.pow

/**
 * Clean-Room Media3 GlEffect applying full-precision (highp) non-destructive [EditRecipe]
 * color, tone, 8-channel HSL, Texture/Clarity/Dehaze, Sharpening, Parametric Curve,
 * 4-way Color Grading, Vignette & Film Grain in real time during ExoPlayer playback
 * and hardware Transformer MP4 export.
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
        val det = recipe.detail
        val hsl = recipe.hsl
        val cg = recipe.colorGrading
        val curves = recipe.curves

        val exposureMul = 2.0f.pow(b.exposure.coerceIn(-4f, 4f))
        val contrastScale = 1.0f + (b.contrast / 100f) * 0.65f
        val tempShift = ((b.temperature - 5500f) / 4500f).coerceIn(-1f, 1f) * 0.22f
        val tintShift = (b.tint / 150f).coerceIn(-1f, 1f) * 0.18f
        val satScale = (1.0f + b.saturation / 100f).coerceIn(0f, 2f)
        val vibAmt = (b.vibrance / 100f).coerceIn(-1f, 1f) * 0.7f
        val highlightsAdj = (b.highlights / 100f) * 0.35f + (curves.parametricHighlights / 100f) * 0.18f
        val shadowsAdj = (b.shadows / 100f) * 0.35f + (curves.parametricShadows / 100f) * 0.18f
        val whitesAdj = (b.whites / 100f) * 0.25f + (curves.parametricLights / 100f) * 0.12f
        val blacksAdj = (b.blacks / 100f) * 0.25f + (curves.parametricDarks / 100f) * 0.12f
        val vignetteAmt = (fx.vignetteAmount / 100f).coerceIn(-1f, 1f)
        val dehazeAmt = (fx.dehaze / 100f).coerceIn(-1f, 1f) * 0.28f
        val textureAmt = (fx.texture / 100f).coerceIn(-1f, 1f) * 0.45f
        val clarityAmt = (fx.clarity / 100f).coerceIn(-1f, 1f) * 0.38f
        val sharpenAmt = (det.sharpening / 150f).coerceIn(0f, 1f) * 0.85f
        val grainAmt = (fx.grainAmount / 100f).coerceIn(0f, 1f) * 0.14f
        val isBw = if (recipe.isBlackAndWhite) 1.0f else 0.0f
        val profileBoost = (recipe.profileAmount / 100f).coerceIn(0f, 2f)
        val timeSeed = ((presentationTimeUs / 33333L) % 1000L).toFloat() * 0.137f

        val hslHue0 = floatArrayOf(hsl.red.hue, hsl.orange.hue, hsl.yellow.hue, hsl.green.hue)
        val hslHue1 = floatArrayOf(hsl.aqua.hue, hsl.blue.hue, hsl.purple.hue, hsl.magenta.hue)
        val hslSat0 = floatArrayOf(hsl.red.saturation, hsl.orange.saturation, hsl.yellow.saturation, hsl.green.saturation)
        val hslSat1 = floatArrayOf(hsl.aqua.saturation, hsl.blue.saturation, hsl.purple.saturation, hsl.magenta.saturation)
        val hslLum0 = floatArrayOf(hsl.red.luminance, hsl.orange.luminance, hsl.yellow.luminance, hsl.green.luminance)
        val hslLum1 = floatArrayOf(hsl.aqua.luminance, hsl.blue.luminance, hsl.purple.luminance, hsl.magenta.luminance)
        var hasHsl = 0.0f
        for (i in 0 until 4) {
            if (kotlin.math.abs(hslHue0[i]) > 0.05f || kotlin.math.abs(hslHue1[i]) > 0.05f ||
                kotlin.math.abs(hslSat0[i]) > 0.05f || kotlin.math.abs(hslSat1[i]) > 0.05f ||
                kotlin.math.abs(hslLum0[i]) > 0.05f || kotlin.math.abs(hslLum1[i]) > 0.05f
            ) {
                hasHsl = 1.0f
                break
            }
        }

        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / widthPx.toFloat(), 1.0f / heightPx.toFloat()))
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
        glProgram.setFloatUniform("uDehaze", dehazeAmt)
        glProgram.setFloatUniform("uTexture", textureAmt)
        glProgram.setFloatUniform("uClarity", clarityAmt)
        glProgram.setFloatUniform("uSharpen", sharpenAmt)
        glProgram.setFloatUniform("uGrain", grainAmt)
        glProgram.setFloatUniform("uTimeSeed", timeSeed)
        glProgram.setFloatUniform("uHasHsl", hasHsl)
        glProgram.setFloatsUniform("uHslHue0", hslHue0)
        glProgram.setFloatsUniform("uHslHue1", hslHue1)
        glProgram.setFloatsUniform("uHslSat0", hslSat0)
        glProgram.setFloatsUniform("uHslSat1", hslSat1)
        glProgram.setFloatsUniform("uHslLum0", hslLum0)
        glProgram.setFloatsUniform("uHslLum1", hslLum1)

        fun wheelToRgb(hueDeg: Float, satPct: Float, scale: Float): FloatArray {
            val rad = Math.toRadians(hueDeg.toDouble())
            val s = (satPct / 100f).coerceIn(0f, 1f) * scale
            return floatArrayOf(
                (cos(rad) * s).toFloat(),
                (cos(rad - 2.0943951) * s).toFloat(),
                (cos(rad + 2.0943951) * s).toFloat()
            )
        }

        glProgram.setFloatsUniform("uShadowTint", wheelToRgb(cg.shadows.hue, cg.shadows.saturation, 0.25f))
        glProgram.setFloatsUniform("uMidtoneTint", wheelToRgb(cg.midtones.hue, cg.midtones.saturation, 0.18f))
        glProgram.setFloatsUniform("uHighlightTint", wheelToRgb(cg.highlights.hue, cg.highlights.saturation, 0.25f))
        glProgram.setFloatsUniform("uGlobalTint", wheelToRgb(cg.global.hue, cg.global.saturation, 0.20f))
        glProgram.setFloatsUniform(
            "uGradeLuma",
            floatArrayOf(
                (cg.shadows.luminance / 100f) * 0.18f,
                (cg.midtones.luminance / 100f) * 0.18f,
                (cg.highlights.luminance / 100f) * 0.18f,
                (cg.global.luminance / 100f) * 0.18f
            )
        )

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
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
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
            uniform float uTexture;
            uniform float uClarity;
            uniform float uSharpen;
            uniform float uGrain;
            uniform float uTimeSeed;
            uniform float uHasHsl;
            uniform vec4 uHslHue0;
            uniform vec4 uHslHue1;
            uniform vec4 uHslSat0;
            uniform vec4 uHslSat1;
            uniform vec4 uHslLum0;
            uniform vec4 uHslLum1;
            uniform vec3 uShadowTint;
            uniform vec3 uMidtoneTint;
            uniform vec3 uHighlightTint;
            uniform vec3 uGlobalTint;
            uniform vec4 uGradeLuma;
            varying vec2 vTexSamplingCoord;

            vec3 rgb2hsv(vec3 c) {
                vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
                vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
                vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
                float d = q.x - min(q.w, q.y);
                float e = 1.0e-6;
                return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
            }

            vec3 hsv2rgb(vec3 c) {
                vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
                vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
                return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
            }

            float hueWeight(float hDeg, float centerDeg, float widthDeg) {
                float d = abs(hDeg - centerDeg);
                d = min(d, 360.0 - d);
                return clamp(1.0 - d / widthDeg, 0.0, 1.0);
            }

            float hash12(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            void main() {
                vec4 src = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 rgb = src.rgb;

                // Spatial Texture / Clarity / Sharpening pass (skipped when all 0)
                if (abs(uTexture) > 0.002 || abs(uClarity) > 0.002 || uSharpen > 0.002) {
                    vec3 cN = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexelSize.y)).rgb;
                    vec3 cS = texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexelSize.y)).rgb;
                    vec3 cE = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexelSize.x, 0.0)).rgb;
                    vec3 cW = texture2D(uTexSampler, vTexSamplingCoord - vec2(uTexelSize.x, 0.0)).rgb;
                    vec3 blur1 = (cN + cS + cE + cW) * 0.25;
                    vec3 highPass = rgb - blur1;

                    if (uSharpen > 0.002) {
                        rgb += highPass * uSharpen;
                    }
                    if (abs(uTexture) > 0.002) {
                        rgb += highPass * uTexture;
                    }
                    if (abs(uClarity) > 0.002) {
                        vec3 cNE = texture2D(uTexSampler, vTexSamplingCoord + uTexelSize * 2.5).rgb;
                        vec3 cSW = texture2D(uTexSampler, vTexSamplingCoord - uTexelSize * 2.5).rgb;
                        vec3 cNW = texture2D(uTexSampler, vTexSamplingCoord + vec2(-uTexelSize.x, uTexelSize.y) * 2.5).rgb;
                        vec3 cSE = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexelSize.x, -uTexelSize.y) * 2.5).rgb;
                        vec3 blurWide = (cNE + cSW + cNW + cSE) * 0.25;
                        float lMid = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                        float midWeight = 4.0 * lMid * (1.0 - lMid);
                        rgb += (rgb - blurWide) * uClarity * (0.35 + 0.65 * midWeight);
                    }
                }

                rgb = max(rgb, vec3(0.0)) * uExposureMul;

                // White balance Temp / Tint
                rgb.r += uTempShift;
                rgb.b -= uTempShift;
                rgb.g -= uTintShift * 0.6;
                rgb.r += uTintShift * 0.3;
                rgb.b += uTintShift * 0.3;

                rgb = max(rgb, vec3(0.0));
                float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));

                // Whites / Blacks / Highlights / Shadows + Parametric Curve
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

                // 4-Way Color Grading (Shadows / Midtones / Highlights / Global + Luminance)
                rgb += shadowMask * (uShadowTint + vec3(uGradeLuma.x))
                     + midMask * (uMidtoneTint + vec3(uGradeLuma.y))
                     + highMask * (uHighlightTint + vec3(uGradeLuma.z))
                     + (uGlobalTint + vec3(uGradeLuma.w));
                rgb = max(rgb, vec3(0.0));

                // 8-Channel HSL Color Mixer
                if (uHasHsl > 0.5) {
                    vec3 clampedRgb = clamp(rgb, 0.0, 1.0);
                    vec3 hsv = rgb2hsv(clampedRgb);
                    float hDeg = hsv.x * 360.0;
                    float w0 = hueWeight(hDeg, 0.0, 35.0);
                    float w1 = hueWeight(hDeg, 30.0, 30.0);
                    float w2 = hueWeight(hDeg, 60.0, 35.0);
                    float w3 = hueWeight(hDeg, 120.0, 50.0);
                    float w4 = hueWeight(hDeg, 180.0, 45.0);
                    float w5 = hueWeight(hDeg, 240.0, 50.0);
                    float w6 = hueWeight(hDeg, 285.0, 40.0);
                    float w7 = hueWeight(hDeg, 325.0, 40.0);

                    vec4 wA = vec4(w0, w1, w2, w3);
                    vec4 wB = vec4(w4, w5, w6, w7);
                    float dHue = (dot(wA, uHslHue0) + dot(wB, uHslHue1)) * (30.0 / 100.0) / 360.0;
                    float dSat = (dot(wA, uHslSat0) + dot(wB, uHslSat1)) / 100.0;
                    float dLum = (dot(wA, uHslLum0) + dot(wB, uHslLum1)) / 100.0;

                    hsv.x = fract(hsv.x + dHue + 1.0);
                    hsv.y = clamp(hsv.y * (1.0 + dSat), 0.0, 1.0);
                    hsv.z = clamp(hsv.z * (1.0 + dLum * 0.5 * hsv.y), 0.0, 1.0);
                    vec3 hslRgb = hsv2rgb(hsv);
                    rgb = mix(rgb, hslRgb, smoothstep(0.02, 0.12, hsv.y));
                }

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

                // Organic Film Grain
                if (uGrain > 0.002) {
                    float g = hash12(vTexSamplingCoord * 512.0 + vec2(uTimeSeed, uTimeSeed * 1.7)) - 0.5;
                    float midGrainMask = 0.45 + 0.55 * (1.0 - abs(lum2 * 2.0 - 1.0));
                    rgb += vec3(g * uGrain * midGrainMask);
                }

                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), src.a);
            }
        """
    }
}
