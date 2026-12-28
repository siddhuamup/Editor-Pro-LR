#version 300 es
precision highp float;

in vec2 vTexCoord;

uniform sampler2D uImageTexture;

// 4-Way Color Grading Wheels (hue [0..1], sat [0..1], lum [-1..1])
// Tip 252 & 284: Added uGradeGlobal for 4th Global wheel
uniform vec3 uGradeShadows;
uniform vec3 uGradeMidtones;
uniform vec3 uGradeHighlights;
uniform vec3 uGradeGlobal;
uniform float uGradeBlending; // [0.0 .. 1.0]
uniform float uGradeBalance;  // [-1.0 .. 1.0]

// 8-Channel HSL Offsets (hue [-100..100], sat [-100..100], lum [-100..100])
uniform vec3 uHslRed;
uniform vec3 uHslOrange;
uniform vec3 uHslYellow;
uniform vec3 uHslGreen;
uniform vec3 uHslAqua;
uniform vec3 uHslBlue;
uniform vec3 uHslPurple;
uniform vec3 uHslMagenta;

// Smart Vibrance & Global Saturation & B&W / Point Color
uniform float uVibrance;   // [-100.0 .. +100.0]
uniform float uSaturation; // [-100.0 .. +100.0]
uniform int uIsBlackAndWhite;
uniform int uPointColorCount;
uniform vec4 uPointColorSrc[4];   // (hue [0..1], sat [0..1], lum [0..1], range [0..1])
uniform vec3 uPointColorShift[4]; // (dHue [-100..100], dSat [-100..100], dLum [-100..100])
uniform int uPointColorVisualize;
uniform float uLocalHueShift;     // Local Hue shift in degrees (-180..+180 / 0..360)
uniform mat3 uProfileColorMat;    // Creative Profile 3x3 sRGB matrix
uniform vec3 uProfileOffset;      // Creative Profile additive offset in [0..1] sRGB
uniform float uProfileAmount;     // Creative Profile intensity (0.0 .. 2.0, default 1.0)
uniform int uProfileMono;         // 1 if active creative profile is Monochrome/B&W

out vec4 fragColor;

// Exact ROMM / ProPhoto RGB luminance weights (matches stage3_exposure_tone.frag)
const vec3 PROPHOTO_LUMA = vec3(0.28804, 0.71187, 0.00009);
const float PI = 3.14159265359;

// Exact D65-adapted Melissa/ProPhoto <-> Linear sRGB matrices (matches stage1_linearize.frag)
const mat3 M_proPhoto2sRGB = mat3(
     2.03424359, -0.22894530, -0.00846076,
    -0.72730151,  1.23174897, -0.15334874,
    -0.30694208, -0.00280367,  1.16180950
);

const mat3 M_sRGB2proPhoto = mat3(
     0.52931371,  0.09842193,  0.01684551,
     0.33004878,  0.87346782,  0.11769370,
     0.14063751,  0.02811024,  0.86546079
);

vec3 lin2srgb(vec3 c) {
    vec3 a = 12.92 * c;
    vec3 b = 1.055 * pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) - 0.055;
    return mix(a, b, step(0.0031308, c));
}

vec3 srgb2lin(vec3 c) {
    vec3 a = c / 12.92;
    vec3 b = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(a, b, step(0.04045, c));
}

// RGB to HSL conversion
vec3 rgbToHsl(vec3 c) {
    float maxC = max(max(c.r, c.g), c.b);
    float minC = min(min(c.r, c.g), c.b);
    float delta = maxC - minC;

    float l = (maxC + minC) * 0.5;
    float s = 0.0;
    float h = 0.0;

    if (delta > 0.00001) {
        s = (l > 0.5) ? (delta / (2.0 - maxC - minC)) : (delta / (maxC + minC));

        if (maxC == c.r) {
            h = (c.g - c.b) / delta + (c.g < c.b ? 6.0 : 0.0);
        } else if (maxC == c.g) {
            h = (c.b - c.r) / delta + 2.0;
        } else {
            h = (c.r - c.g) / delta + 4.0;
        }
        h /= 6.0;
    }
    return vec3(h, clamp(s, 0.0, 1.0), clamp(l, 0.0, 1.0));
}

// Helper for HSL to RGB
float hueToRgb(float p, float q, float t) {
    if (t < 0.0) t += 1.0;
    if (t > 1.0) t -= 1.0;
    if (t < 1.0 / 6.0) return p + (q - p) * 6.0 * t;
    if (t < 1.0 / 2.0) return q;
    if (t < 2.0 / 3.0) return p + (q - p) * (2.0 / 3.0 - t) * 6.0;
    return p;
}

// HSL to RGB conversion
vec3 hslToRgb(vec3 hsl) {
    float h = fract(hsl.x);
    float s = clamp(hsl.y, 0.0, 1.0);
    float l = clamp(hsl.z, 0.0, 1.0);

    if (s < 0.00001) {
        return vec3(l);
    }

    float q = (l < 0.5) ? (l * (1.0 + s)) : (l + s - l * s);
    float p = 2.0 * l - q;

    return vec3(
        hueToRgb(p, q, h + 1.0 / 3.0),
        hueToRgb(p, q, h),
        hueToRgb(p, q, h - 1.0 / 3.0)
    );
}

// Circular angular distance between hues on [0.0, 1.0] circle
float hueDistance(float h1, float h2) {
    float d = abs(h1 - h2);
    return min(d, 1.0 - d);
}

// Gaussian Bell Curve for 8-channel HSL hue weight
float gaussianHueWeight(float h, float centerH, float sigma) {
    float d = hueDistance(h, centerH);
    return exp(-(d * d) / (2.0 * sigma * sigma));
}

// Converts Hue/Sat wheel tone into RGB tint offset
vec3 wheelToRgb(float hue, float sat) {
    if (sat <= 0.0001) return vec3(0.0);
    return (hslToRgb(vec3(hue, 1.0, 0.5)) - vec3(0.5)) * sat * 2.0;
}

void main() {
    vec4 src = texture(uImageTexture, vTexCoord);
    vec3 col = max(src.rgb, vec3(0.0));
    float lum = dot(col, PROPHOTO_LUMA);

    // Preserve HDR (>1.0) headroom across sRGB HSL/Profile evaluation instead of hard-clipping
    vec3 linSrgbRaw = max(M_proPhoto2sRGB * col, vec3(0.0));
    float hdrScale = max(1.0, max(linSrgbRaw.r, max(linSrgbRaw.g, linSrgbRaw.b)));
    vec3 srgbCol = lin2srgb(clamp(linSrgbRaw / hdrScale, 0.0, 1.0));
    vec3 hsl = rgbToHsl(srgbCol);
    float h = hsl.x;
    float s = hsl.y;
    float l = hsl.z;

    // 2. 8-Channel HSL Mixer (Gaussian Bell Curves around 8 Adobe centers)
    // Centers: Red=0.0, Orange=0.0833, Yellow=0.1667, Green=0.3333,
    //          Aqua=0.5000, Blue=0.6667, Purple=0.7778, Magenta=0.8889
    const float sigma = 0.065; // ~23 degree standard deviation for smooth overlap
    const float sigmaOrange = 0.050; // ~18 degree narrow standard deviation for skin tone protection (Tip 219)
    float wRed     = gaussianHueWeight(h, 0.0000, sigma);
    float wOrange  = gaussianHueWeight(h, 0.0833, sigmaOrange);
    float wYellow  = gaussianHueWeight(h, 0.1667, sigma);
    float wGreen   = gaussianHueWeight(h, 0.3333, sigma);
    float wAqua    = gaussianHueWeight(h, 0.5000, sigma);
    float wBlue    = gaussianHueWeight(h, 0.6667, sigma);
    float wPurple  = gaussianHueWeight(h, 0.7778, sigma);
    float wMagenta = gaussianHueWeight(h, 0.8889, sigma);

    float sumW = wRed + wOrange + wYellow + wGreen + wAqua + wBlue + wPurple + wMagenta;
    if (sumW > 0.001) {
        vec3 deltaHsl = (
            wRed     * uHslRed +
            wOrange  * uHslOrange +
            wYellow  * uHslYellow +
            wGreen   * uHslGreen +
            wAqua    * uHslAqua +
            wBlue    * uHslBlue +
            wPurple  * uHslPurple +
            wMagenta * uHslMagenta
        ) / sumW;

        if (uIsBlackAndWhite == 1) {
            // Genuine Lightroom B&W GrayMixer: color channel luminance weights applied cleanly
            float bwFilterShift = (deltaHsl.z / 100.0) * 0.45 * smoothstep(0.03, 0.25, s);
            l = clamp(l + bwFilterShift, 0.0, 1.0);
        } else {
            // Apply HSL Channel Offsets (Tip 227: Smooth Hue wrap-around)
            h = fract(h + (deltaHsl.x / 100.0) * (30.0 / 360.0));
            s = clamp(s * (1.0 + deltaHsl.y / 100.0), 0.0, 1.0);
            l = clamp(l * (1.0 + deltaHsl.z / 100.0), 0.0, 1.0);

            if (uSaturation <= -99.0) {
                float bwFilterShift = (deltaHsl.z / 100.0) * 0.40;
                l = clamp(l + bwFilterShift, 0.0, 1.0);
            }
        }
    }

    // 2.5 Point Color 3D H/S/L Swatch Shifts & Range Visualize (Lightroom v11+)
    float maxPcWeight = 0.0;
    if (uPointColorCount > 0 && uIsBlackAndWhite == 0) {
        for (int i = 0; i < 4; i++) {
            if (i >= uPointColorCount) break;
            vec4 pc = uPointColorSrc[i];
            vec3 sh = uPointColorShift[i];
            float span = mix(0.03, 0.28, clamp(pc.w, 0.0, 1.0));
            float dh = hueDistance(h, pc.x) / max(span, 0.01);
            float ds = abs(s - pc.y) / max(0.25 + pc.w * 0.5, 0.05);
            float dl = abs(l - pc.z) / max(0.35 + pc.w * 0.6, 0.05);
            float w = exp(-(dh * dh * 1.4 + ds * ds * 0.8 + dl * dl * 0.5));
            maxPcWeight = max(maxPcWeight, w);
            if (w > 0.02) {
                h = fract(h + (sh.x / 100.0) * (60.0 / 360.0) * w);
                s = clamp(s * (1.0 + (sh.y / 100.0) * w), 0.0, 1.0);
                l = clamp(l + (sh.z / 100.0) * 0.35 * w, 0.0, 1.0);
            }
        }
    }

    // 3. Smart Vibrance (Skin Protection Algorithm) & Global Saturation & B&W Desaturation
    if (uIsBlackAndWhite == 1) {
        s = 0.0;
    } else {
        if (abs(uVibrance) > 0.001) {
            float skinDegDist = hueDistance(h, 30.0 / 360.0) * 360.0;
            float skinDist = skinDegDist / 25.0;
            float skinWeight = clamp(1.0 - skinDist * skinDist, 0.0, 1.0);
            // Protect deep shadow floor from chroma noise amplification when boosting vibrance
            float shadowNoiseGuard = smoothstep(0.02, 0.12, l);
            float baseBoost = (uVibrance / 100.0) * (1.0 - s) * (uVibrance > 0.0 ? shadowNoiseGuard : 1.0);
            float boostFinal = baseBoost * (1.0 - 0.75 * skinWeight);

            s = clamp(s + boostFinal, 0.0, 1.0);
        }

        if (abs(uSaturation) > 0.001) {
            s = clamp(s * (1.0 + uSaturation / 100.0), 0.0, 1.0);
        }

        // Local Mask Hue Shift (degrees)
        if (abs(uLocalHueShift) > 0.001) {
            h = fract(h + (uLocalHueShift / 360.0));
        }
    }

    // Visualize Range overlay (grayscale unselected regions, colorize selected Point Color swatch)
    if (uPointColorVisualize == 1 && uPointColorCount > 0) {
        s = s * clamp(maxPcWeight * 1.35, 0.0, 1.0);
    }

    // Convert back from HSL to sRGB, then apply Creative Profile & Amount (0..200%) before Linear ProPhoto
    vec3 editedSrgb = hslToRgb(vec3(h, s, l));
    if (uProfileAmount > 0.001) {
        vec3 profiledSrgb = clamp(uProfileColorMat * editedSrgb + uProfileOffset, 0.0, 1.0);
        if (uProfileMono == 1 && uProfileAmount < 1.0) {
            editedSrgb = mix(editedSrgb, profiledSrgb, uProfileAmount);
        } else {
            editedSrgb = clamp(mix(editedSrgb, profiledSrgb, clamp(uProfileAmount, 0.0, 2.0)), 0.0, 1.0);
        }
    }
    col = max(M_sRGB2proPhoto * (srgb2lin(editedSrgb) * hdrScale), vec3(0.0));
    lum = dot(col, PROPHOTO_LUMA);

    // 4. Color Grading (4-Way Wheels: Shadows, Midtones, Highlights, Global)
    float balShift = uGradeBalance * 0.20; // [-1.0..1.0] -> [-0.20..+0.20]
    float sThreshold = clamp(0.33 - balShift, 0.10, 0.55);
    float hThreshold = clamp(0.66 - balShift, 0.45, 0.90);

    // Blending controls the transition half-width (0.05 tight -> 0.35 wide bleed)
    float blendWidth = 0.05 + clamp(uGradeBlending, 0.0, 1.0) * 0.30;

    // Shadows weight: Y < 0.33
    float wShadow = 1.0 - smoothstep(sThreshold - blendWidth, sThreshold + blendWidth, lum);

    // Highlights weight: Y > 0.66
    float wHigh = smoothstep(hThreshold - blendWidth, hThreshold + blendWidth, lum);

    // Midtones weight: 0.15 < Y < 0.85
    float midStart = clamp(0.15 - blendWidth * 0.5, 0.0, sThreshold);
    float midEnd = clamp(0.85 + blendWidth * 0.5, hThreshold, 1.0);
    float wMid = smoothstep(midStart, sThreshold, lum) * (1.0 - smoothstep(hThreshold, midEnd, lum));

    // Apply color grading tints
    vec3 tintShadow = wheelToRgb(uGradeShadows.x, uGradeShadows.y) * wShadow;
    vec3 tintMid    = wheelToRgb(uGradeMidtones.x, uGradeMidtones.y) * wMid;
    vec3 tintHigh   = wheelToRgb(uGradeHighlights.x, uGradeHighlights.y) * wHigh;
    vec3 tintGlobal = wheelToRgb(uGradeGlobal.x, uGradeGlobal.y);

    // Apply luminance offsets from the 4 wheels in HDR-safe perceptual tone scale
    float perceptualWeight = pow(clamp(lum, 0.0, 2.0), 0.72) * smoothstep(0.0, 0.04, lum);
    float lumOffset = (uGradeShadows.z * wShadow + uGradeMidtones.z * wMid + uGradeHighlights.z * wHigh + uGradeGlobal.z) * 0.22;
    vec3 gradeTint = (tintShadow + tintMid + tintHigh + tintGlobal) * perceptualWeight * 0.45;
    col = max(col + gradeTint + vec3(lumOffset * perceptualWeight), vec3(0.0));

    fragColor = vec4(col, src.a);
}
