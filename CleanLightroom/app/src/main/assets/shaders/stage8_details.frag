#version 300 es
precision highp float;

// Stage 8: Details & Effects (Sharpening, Noise Reduction, Vignette, Grain)
// Lightroom Core Rendering Pipeline Specification (Tips 291–335)

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uInputTexture;
uniform vec2 uTexelSize;          // 1.0 / vec2(width, height)

// Sharpening parameters
uniform float uSharpenAmount;     // 0.0 to 1.5 (mapped from 0 to 150)
uniform float uSharpenRadius;     // typically 1.0 (pixels)
uniform float uSharpenDetail;     // 0.0 to 1.0 (Tip 324)
uniform float uSharpenMasking;    // 0.0 to 1.0 (edge masking threshold)
uniform int uAltClippingMode;     // 3 = Sharpen Masking B&W edge overlay preview

// Noise Reduction parameters (Tip 294 & full 6 sub-sliders)
uniform float uLuminanceNoise;    // 0.0 to 1.0
uniform float uLuminanceDetail;   // 0.0 to 1.0 (default 0.5)
uniform float uLuminanceContrast; // 0.0 to 1.0 (default 0.0)
uniform float uColorNoise;        // 0.0 to 1.0
uniform float uColorDetail;       // 0.0 to 1.0 (default 0.5)
uniform float uColorSmoothness;   // 0.0 to 1.0 (default 0.5)
uniform float uMoireAmount;       // 0.0 to 1.0 (chroma moire spatial smoothing)

// Vignette parameters
uniform float uVignetteAmount;    // -1.0 to +1.0 (-100 to +100)
uniform float uVignetteMidpoint;  // 0.0 to 1.0 (default 0.5)
uniform float uVignetteFeather;   // 0.0 to 1.0 (default 0.5)
uniform float uVignetteRoundness; // -1.0 to +1.0 (default 0.0)
uniform float uVignetteHighlights;// 0.0 to 1.0 (default 0.0)
uniform int uVignetteStyle;       // 0 = Highlight Priority, 1 = Color Priority, 2 = Paint Overlay

// Film Grain parameters
uniform float uGrainAmount;       // 0.0 to 1.0 (0 to 100)
uniform float uGrainSize;         // 1.0 to 4.0
uniform float uGrainRoughness;    // 0.0 to 1.0 (Tip 307)
uniform float uTimeSeed;          // Seed for noise variability

// Standard ROMM / ProPhoto RGB luminance calculation (sum = 1.0)
float getProPhotoLuma(vec3 c) {
    return dot(c, vec3(0.28804, 0.71187, 0.00009));
}

// Pseudo-random high-quality 2D hash for film grain
float hash21(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    vec3 centerColor = texture(uInputTexture, vTexCoord).rgb;
    vec3 color = centerColor;

    // -------------------------------------------------------------------------
    // 0. Edge-Preserving Bilateral Filter for Noise Reduction (All 6 sub-sliders)
    // Runs before sharpening: separates luma & chroma channels cleanly.
    // -------------------------------------------------------------------------
    if (uLuminanceNoise > 0.001 || uColorNoise > 0.001) {
        float centerLuma = getProPhotoLuma(centerColor);
        vec3 centerChroma = centerColor - vec3(centerLuma);

        // Luminance Detail tightens photometric edge threshold & restores high-freq luma texture
        float lumaSigma = max(uLuminanceNoise * mix(0.32, 0.14, uLuminanceDetail), 0.001);
        // Color Detail & Smoothness govern chromatic kernel radius and bilateral spread
        float colorSigma = max(uColorNoise * mix(0.22, 0.45, 1.0 - uColorDetail * 0.65) * (0.75 + uColorSmoothness * 0.75), 0.001);
        float chromaRadius = 1.5 + uColorSmoothness * 2.0;

        float lumaAccum = centerLuma;
        float lumaWeightSum = 1.0;
        vec3 chromaAccum = centerChroma;
        float chromaWeightSum = 1.0;

        vec2 offsets[8] = vec2[8](
            vec2(-1.0, -1.0), vec2(0.0, -1.0), vec2(1.0, -1.0),
            vec2(-1.0,  0.0),                  vec2(1.0,  0.0),
            vec2(-1.0,  1.0), vec2(0.0,  1.0), vec2(1.0,  1.0)
        );

        for (int i = 0; i < 8; i++) {
            vec3 nbL = texture(uInputTexture, vTexCoord + offsets[i] * uTexelSize * 1.5).rgb;
            float neighborLuma = getProPhotoLuma(nbL);
            float dLuma = abs(neighborLuma - centerLuma);
            float wLuma = exp(-(dLuma * dLuma) / (2.0 * lumaSigma * lumaSigma)) * step(0.001, uLuminanceNoise);
            lumaAccum += neighborLuma * wLuma;
            lumaWeightSum += wLuma;

            vec3 nbC = texture(uInputTexture, vTexCoord + offsets[i] * uTexelSize * chromaRadius).rgb;
            float nbCLuma = getProPhotoLuma(nbC);
            vec3 nbChroma = nbC - vec3(nbCLuma);
            float dColor = distance(nbC, centerColor);
            float wColor = exp(-(dColor * dColor) / (2.0 * colorSigma * colorSigma)) * step(0.001, uColorNoise);
            chromaAccum += nbChroma * wColor;
            chromaWeightSum += wColor;
        }

        float denoisedLuma = mix(centerLuma, lumaAccum / lumaWeightSum, clamp(uLuminanceNoise * 1.2, 0.0, 1.0));
        // Restore luma detail & contrast
        denoisedLuma += (centerLuma - denoisedLuma) * uLuminanceDetail * 0.45;
        if (uLuminanceContrast > 0.001) {
            // Pivot around Linear ProPhoto mid-gray (0.18) instead of gamma-encoded 0.5
            float contrastCurve = (denoisedLuma - 0.18) * (1.0 + uLuminanceContrast * 0.35 * uLuminanceNoise) + 0.18;
            denoisedLuma = max(contrastCurve, 0.0);
        }
        vec3 denoisedChroma = chromaAccum / chromaWeightSum;
        color = max(vec3(denoisedLuma) + denoisedChroma, vec3(0.0));
    }

    // -------------------------------------------------------------------------
    // 0.5 Chroma Moire Spatial Smoothing (Preserves Luminance Structure)
    // -------------------------------------------------------------------------
    if (uMoireAmount > 0.001) {
        float mCenterLuma = getProPhotoLuma(color);
        vec3 mCenterChroma = color - vec3(mCenterLuma);
        vec3 mChromaAccum = mCenterChroma;
        float mWeightSum = 1.0;
        float mEdgeSigma = mix(0.20, 0.08, clamp(uMoireAmount, 0.0, 1.0));
        float mRadius = 1.5 + uMoireAmount * 2.5;

        vec2 mOffsets[8] = vec2[8](
            vec2(-1.0, -1.0), vec2(0.0, -1.0), vec2(1.0, -1.0),
            vec2(-1.0,  0.0),                  vec2(1.0,  0.0),
            vec2(-1.0,  1.0), vec2(0.0,  1.0), vec2(1.0,  1.0)
        );
        for (int i = 0; i < 8; i++) {
            vec3 nb1 = texture(uInputTexture, vTexCoord + mOffsets[i] * uTexelSize * mRadius).rgb;
            float nb1Luma = getProPhotoLuma(nb1);
            float dL1 = abs(nb1Luma - mCenterLuma);
            float w1 = exp(-(dL1 * dL1) / (2.0 * mEdgeSigma * mEdgeSigma));
            mChromaAccum += (nb1 - vec3(nb1Luma)) * w1;
            mWeightSum += w1;

            vec3 nb2 = texture(uInputTexture, vTexCoord + mOffsets[i] * uTexelSize * (mRadius * 1.85)).rgb;
            float nb2Luma = getProPhotoLuma(nb2);
            float dL2 = abs(nb2Luma - mCenterLuma);
            float w2 = 0.65 * exp(-(dL2 * dL2) / (2.0 * mEdgeSigma * mEdgeSigma));
            mChromaAccum += (nb2 - vec3(nb2Luma)) * w2;
            mWeightSum += w2;
        }
        vec3 smoothedChroma = mChromaAccum / max(mWeightSum, 0.0001);
        vec3 finalChroma = mix(mCenterChroma, smoothedChroma, clamp(uMoireAmount, 0.0, 1.0));
        color = max(vec3(mCenterLuma) + finalChroma, vec3(0.0));
    }

    // -------------------------------------------------------------------------
    // 1. Unsharp Mask Sharpening & 4-Mode Alt-Preview (works even at Amount == 0!)
    // -------------------------------------------------------------------------
    if (uSharpenAmount > 0.001 || (uAltClippingMode >= 3 && uAltClippingMode <= 6)) {
        vec2 r = uTexelSize * max(uSharpenRadius, 0.5);

        // 9-tap Gaussian blur approximation
        vec3 tapTL = texture(uInputTexture, vTexCoord + vec2(-r.x, -r.y)).rgb;
        vec3 tapTC = texture(uInputTexture, vTexCoord + vec2( 0.0, -r.y)).rgb;
        vec3 tapTR = texture(uInputTexture, vTexCoord + vec2( r.x, -r.y)).rgb;
        vec3 tapML = texture(uInputTexture, vTexCoord + vec2(-r.x,  0.0)).rgb;
        vec3 tapMR = texture(uInputTexture, vTexCoord + vec2( r.x,  0.0)).rgb;
        vec3 tapBL = texture(uInputTexture, vTexCoord + vec2(-r.x,  r.y)).rgb;
        vec3 tapBC = texture(uInputTexture, vTexCoord + vec2( 0.0,  r.y)).rgb;
        vec3 tapBR = texture(uInputTexture, vTexCoord + vec2( r.x,  r.y)).rgb;

        vec3 blurred = (tapTL * 0.0625 + tapTC * 0.125 + tapTR * 0.0625 +
                        tapML * 0.125  + color * 0.25     + tapMR * 0.125 +
                        tapBL * 0.0625 + tapBC * 0.125 + tapBR * 0.0625);

        vec3 highPass = color - blurred;
        float edgeStrength = length(highPass);

        // Edge Masking: Masking slider suppresses sharpening on smooth regions
        float edgeMask = 1.0;
        if (uSharpenMasking > 0.001) {
            float threshold = uSharpenMasking * 0.05;
            edgeMask = smoothstep(threshold * 0.5, threshold * 1.5, edgeStrength);
        }

        float detailGain = 1.0 + uSharpenDetail * 0.50;
        vec3 sharpened = color + highPass * (uSharpenAmount * edgeMask * detailGain);

        if (uAltClippingMode == 3) {
            // Black & White Edge Masking Preview (works even if uSharpenAmount == 0!)
            float previewMask = (uSharpenMasking <= 0.001) ? smoothstep(0.005, 0.04, edgeStrength) : edgeMask;
            fragColor = vec4(vec3(previewMask), 1.0);
            return;
        } else if (uAltClippingMode == 4) {
            // Amount Preview: Desaturated luminance sharpening visualization
            float gLuma = getProPhotoLuma(sharpened);
            fragColor = vec4(vec3(gLuma), 1.0);
            return;
        } else if (uAltClippingMode == 5) {
            // Radius Preview: 50% Neutral Gray Halo Relief
            float hpLuma = getProPhotoLuma(highPass) * 4.0 + 0.5;
            fragColor = vec4(vec3(clamp(hpLuma, 0.0, 1.0)), 1.0);
            return;
        } else if (uAltClippingMode == 6) {
            // Detail Preview: High-frequency micro-texture isolation
            float detLuma = clamp(0.5 + getProPhotoLuma(highPass) * (3.0 + uSharpenDetail * 4.0), 0.0, 1.0);
            fragColor = vec4(vec3(detLuma), 1.0);
            return;
        }

        if (uSharpenAmount > 0.001) {
            color = sharpened;
        }
    }

    // -------------------------------------------------------------------------
    // 2. Cosmetic Vignette Falloff with Roundness & Highlight Recovery (Tips 306)
    // -------------------------------------------------------------------------
    if (abs(uVignetteAmount) > 0.001) {
        vec2 centeredCoord = (vTexCoord - vec2(0.5, 0.5));
        // Roundness [-1..+1]: -1 -> square-ish rectangle (L4/L6), 0 -> squircle (2.4), +1 -> pure circle (L2)
        float exponent = mix(4.2, 2.0, clamp((uVignetteRoundness + 1.0) * 0.5, 0.0, 1.0));
        vec2 normP = max(abs(centeredCoord) * 2.0, vec2(1e-6));
        float r = pow(pow(normP.x, exponent) + pow(normP.y, exponent), 1.0 / exponent);

        float halfFeather = max(uVignetteFeather * 0.45, 0.05);
        float inner = clamp(uVignetteMidpoint - halfFeather, 0.0, 0.95);
        float outer = clamp(uVignetteMidpoint + halfFeather, inner + 0.05, 1.414);

        float falloff = smoothstep(inner, outer, r);
        float gain = 1.0 - uVignetteAmount * falloff;

        if (uVignetteStyle == 2) {
            // Style 2: Paint Overlay (alpha composite black/white overlay in perceptual gamma, no highlight preservation)
            float overlayAlpha = clamp(abs(uVignetteAmount) * falloff, 0.0, 1.0);
            vec3 targetColor = (uVignetteAmount >= 0.0) ? vec3(0.0) : vec3(1.0);
            vec3 cClamped = clamp(color, 0.0, 1.0);
            vec3 perc = pow(max(cClamped, vec3(1e-6)), vec3(1.0 / 2.2)) * step(vec3(1e-6), cClamped);
            perc = mix(perc, targetColor, overlayAlpha);
            color = pow(max(perc, vec3(1e-6)), vec3(2.2)) * step(vec3(1e-6), perc);
        } else if (uVignetteStyle == 1) {
            // Style 1: Color Priority (preserves corner chroma/saturation, minimal highlight protection)
            float luma = getProPhotoLuma(color);
            float hiWeight = clamp(uVignetteHighlights, 0.0, 1.0) * 0.30;
            float highlightPreservation = 1.0 - smoothstep(0.75, 1.15, luma) * hiWeight;
            float effGain = max(mix(1.0, gain, clamp(highlightPreservation, 0.0, 1.0)), 0.0);
            vec3 scaled = color * effGain;
            float scaledLuma = getProPhotoLuma(scaled);
            float chromaBoost = (effGain < 1.0)
                ? (1.0 + 0.35 * (1.0 - effGain))
                : (1.0 + 0.15 * clamp(effGain - 1.0, 0.0, 1.0));
            color = max(vec3(scaledLuma) + (scaled - vec3(scaledLuma)) * chromaBoost, vec3(0.0));
        } else {
            // Style 0: Highlight Priority (default) preserves specular highlights in darkened corners
            float luma = getProPhotoLuma(color);
            float hiWeight = 0.25 + clamp(uVignetteHighlights, 0.0, 1.0) * 0.75;
            float highlightPreservation = 1.0 - smoothstep(0.55, 1.0, luma) * hiWeight;
            color *= max(mix(1.0, gain, clamp(highlightPreservation, 0.0, 1.0)), 0.0);
        }
    }

    // -------------------------------------------------------------------------
    // 3. Procedural Multi-Octave Film Grain (Tip 307)
    // -------------------------------------------------------------------------
    if (uGrainAmount > 0.001) {
        float luma = getProPhotoLuma(color);
        float grainLumaMod = 1.0 - smoothstep(0.4, 1.2, luma);
        
        vec2 grainCoord = (vTexCoord / max(uTexelSize, vec2(0.0001))) / max(uGrainSize, 0.5);
        grainCoord += vec2(uTimeSeed * 17.13, uTimeSeed * 31.41);

        // Tip 307: Two octaves mixed by uGrainRoughness
        float noiseOctave1 = hash21(floor(grainCoord)) * 2.0 - 1.0;
        float noiseOctave2 = hash21(floor(grainCoord * 2.13)) * 2.0 - 1.0;
        float noise = mix(noiseOctave1, noiseOctave2, uGrainRoughness);

        vec3 grainOffset = vec3(noise * uGrainAmount * 0.15 * grainLumaMod);
        color += grainOffset;
    }

    fragColor = vec4(color, 1.0);
}
