#version 300 es
precision highp float;

// Stage 9: Geometry Transform, Crop, Expand Checkerboard & Color Management (lin2srgb.fsh)

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uInputTexture;
uniform int uTargetGamut;          // 0 = sRGB (default), 1 = Display P3
uniform int uAltClippingMode;      // 0 = Normal, 1 = Whites/Exposure, 2 = Blacks, 3 = Sharpen Masking
uniform float uSharpenMasking;     // 0.0 to 1.0

// Geometry & Crop uniforms (Top-down normalized coordinate space)
uniform vec2 uViewportSize;        // (viewportWidth, viewportHeight) in pixels
uniform vec4 uDisplayRect;         // (left, top, width, height) in pixels
uniform vec4 uCropRect;            // (left, top, right, bottom) normalized
uniform int uIsCropActive;         // 1 = live Crop/Geometry edit view, 0 = committed cropped view
uniform int uIsExpandEnabled;      // 1 = render checkerboard outside image bounds
uniform vec2 uFlip;                // (+1/-1, +1/-1)
uniform int uRotationSteps;        // 0, 1 (90° CW), 2 (180°), 3 (270° CW)
uniform float uTotalAngleRad;      // radians(straightenAngle + geometryRotate)
uniform vec2 uPerspective;         // (verticalPerspective/100, horizontalPerspective/100)
uniform float uDistortion;         // distortion/100
uniform float uGeoAspect;          // geometryAspect/100
uniform float uGeoScale;           // (geometryScale/100) * constrainedScale
uniform vec2 uGeoOffset;           // (geometryXOffset/100, geometryYOffset/100)
uniform float uImageAspect;        // effectiveWidth / effectiveHeight after 90°/270° rotation
uniform float uBlurAmount;         // 0.0..1.0 Lens Blur / Adaptive Blur Background
uniform float uBlurBoost;          // 0.0..1.0 Bokeh highlights boost
uniform int uIsHdrEnabled;         // 1 = HDR pipeline active
uniform float uHdrLimitEv;         // +1.0..+4.0 EV HDR headroom limit
uniform int uVisualizeHdr;         // 1 = False-color HDR EV stop map
uniform int uPreviewSdr;           // 1 = Preview for SDR display tone-mapping
uniform float uSdrHighlights;      // -100..+100 SDR preview highlight roll-off
uniform float uSdrContrast;        // -100..+100 SDR preview contrast

// Matrix: ProPhoto RGB Linear to sRGB Linear (exact inverse of stage1_linearize.frag)
const mat3 M_proPhoto2sRGB = mat3(
    vec3( 2.03424359, -0.22894530, -0.00846076),
    vec3(-0.72730151,  1.23174897, -0.15334874),
    vec3(-0.30694208, -0.00280367,  1.16180950)
);

// Matrix: Melissa RGB (ProPhoto linear) to Display P3 Linear (white -> [1, 1, 1])
const mat3 M_proPhoto2DisplayP3 = mat3(
    vec3( 1.63244160, -0.15382077,  0.01047164),
    vec3(-0.37949564,  1.16672004, -0.06287593),
    vec3(-0.25294596, -0.01289927,  1.05240429)
);

// Matrix: ProPhoto RGB Linear to Adobe RGB (1998) Linear (white -> [1, 1, 1])
const mat3 M_proPhoto2AdobeRGB = mat3(
    vec3( 1.38956631, -0.22894530, -0.01753723),
    vec3(-0.16925912,  1.23174897, -0.09632981),
    vec3(-0.22030719, -0.00280367,  1.11386704)
);

vec3 lin2srgb(vec3 cl) {
    cl = clamp(cl, 0.0, 1.0);
    return mix(
        12.92 * cl,
        1.055 * pow(cl, vec3(0.41666667)) - 0.055,
        step(0.0031308, cl)
    );
}

vec3 checkerboardColor(vec2 screenPx) {
    vec2 cell = floor(screenPx / 16.0);
    float odd = mod(cell.x + cell.y, 2.0);
    return mix(vec3(0.11, 0.11, 0.12), vec3(0.165, 0.165, 0.18), odd);
}

void main() {
    vec2 screenPx = vec2(vTexCoord.x * uViewportSize.x, (1.0 - vTexCoord.y) * uViewportSize.y);

    // Map screen pixel into DisplayRect top-down UV [0..1]
    vec2 localP = vec2(
        (screenPx.x - uDisplayRect.x) / max(uDisplayRect.z, 1.0),
        (screenPx.y - uDisplayRect.y) / max(uDisplayRect.w, 1.0)
    );

    // When NOT in Crop editing mode, pixels outside the committed cropped DisplayRect are matte background
    if (uIsCropActive == 0) {
        if (localP.x < 0.0 || localP.x > 1.0 || localP.y < 0.0 || localP.y > 1.0) {
            fragColor = vec4(0.0, 0.0, 0.0, 1.0);
            return;
        }
        // Remap [0..1] into committed crop window
        localP = vec2(
            mix(uCropRect.x, uCropRect.z, localP.x),
            mix(uCropRect.y, uCropRect.w, localP.y)
        );
    }

    // Center around (0, 0)
    vec2 c = localP - vec2(0.5, 0.5);

    // 1. Offset X / Y
    c -= uGeoOffset * 0.5;

    // 2. Uniform Scale (manual Scale * Constrain Crop auto-scale)
    float safeScale = max(uGeoScale, 0.1);
    c /= safeScale;

    // 3. Aspect stretch (-100..+100)
    float stretchX = pow(2.0, uGeoAspect * 0.5);
    c.x *= stretchX;
    c.y /= stretchX;

    // 4. Vertical & Horizontal Perspective Keystone (Projective Homography)
    float vPersp = uPerspective.x * 0.45;
    float hPersp = uPerspective.y * 0.45;
    float denom = 1.0 + vPersp * c.y + hPersp * c.x;
    if (denom <= 0.08) {
        vec3 bg = (uIsExpandEnabled == 1) ? checkerboardColor(screenPx) : vec3(0.0, 0.0, 0.0);
        fragColor = vec4(bg, 1.0);
        return;
    }
    c /= denom;

    // 5. Continuous Rotation (Straighten + Geometry Rotate) in aspect-corrected Euclidean space
    if (abs(uTotalAngleRad) > 0.00001) {
        float cosA = cos(uTotalAngleRad);
        float sinA = sin(uTotalAngleRad);
        vec2 aspectC = vec2(c.x * uImageAspect, c.y);
        vec2 rotC = vec2(
            aspectC.x * cosA + aspectC.y * sinA,
            -aspectC.x * sinA + aspectC.y * cosA
        );
        c = vec2(rotC.x / max(uImageAspect, 0.05), rotC.y);
    }

    // 6. Radial Lens Distortion (Barrel / Pincushion)
    if (abs(uDistortion) > 0.0001) {
        vec2 d = vec2(c.x * uImageAspect, c.y);
        float r2 = dot(d, d);
        float factor = 1.0 + uDistortion * 0.35 * r2;
        c *= factor;
    }

    // 7. Flip Horizontal & Vertical
    c *= uFlip;

    // 8. Discrete 90-degree Clockwise Rotation Steps (0, 90, 180, 270)
    if (uRotationSteps == 1) {
        c = vec2(c.y, -c.x);
    } else if (uRotationSteps == 2) {
        c = vec2(-c.x, -c.y);
    } else if (uRotationSteps == 3) {
        c = vec2(-c.y, c.x);
    }

    vec2 srcTopDown = c + vec2(0.5, 0.5);

    // Out-of-bounds check (rotated corners, perspective wedges, or Expand canvas area)
    if (srcTopDown.x < 0.0 || srcTopDown.x > 1.0 || srcTopDown.y < 0.0 || srcTopDown.y > 1.0) {
        vec3 bg = (uIsExpandEnabled == 1) ? checkerboardColor(screenPx) : vec3(0.0, 0.0, 0.0);
        fragColor = vec4(bg, 1.0);
        return;
    }

    // Convert top-down UV back to OpenGL FBO texture UV (y=1 top, y=0 bottom)
    vec2 sampleUV = vec2(srcTopDown.x, 1.0 - srcTopDown.y);
    vec3 proPhotoLinear = texture(uInputTexture, sampleUV).rgb;

    // Real-Time Subject-Preserving Radial Bokeh Blur (Adaptive: Blur Background & Lens Blur)
    if (uBlurAmount > 0.005) {
        vec2 depthVec = vec2((srcTopDown.x - 0.5) * uImageAspect, srcTopDown.y - 0.45);
        float dist = length(depthVec);
        float blurMask = smoothstep(0.20, 0.58, dist);
        float radius = uBlurAmount * blurMask * 0.018;
        if (radius > 0.0004) {
            vec3 acc = proPhotoLinear;
            float wSum = 1.0;
            const vec2 taps[12] = vec2[12](
                vec2( 1.0,  0.0), vec2(-1.0,  0.0), vec2( 0.0,  1.0), vec2( 0.0, -1.0),
                vec2( 0.707,  0.707), vec2(-0.707,  0.707), vec2( 0.707, -0.707), vec2(-0.707, -0.707),
                vec2( 0.5,  0.288), vec2(-0.5,  0.288), vec2( 0.5, -0.288), vec2(-0.5, -0.288)
            );
            vec2 texScale = vec2(radius / max(uImageAspect, 0.25), radius);
            for (int i = 0; i < 12; i++) {
                vec2 uvTap = clamp(sampleUV + taps[i] * texScale, vec2(0.001), vec2(0.999));
                vec3 s = texture(uInputTexture, uvTap).rgb;
                // Bokeh highlight boost emphasizes bright specular circles
                float lumaS = max(s.r, max(s.g, s.b));
                float w = 1.0 + uBlurBoost * smoothstep(0.65, 1.2, lumaS) * 1.5;
                acc += s * w;
                wSum += w;
            }
            proPhotoLinear = acc / wSum;
        }
    }

    // Color Management: ProPhoto Linear -> Target Display Gamut (0=sRGB, 1=Display P3, 2=Adobe RGB) -> EOTF
    vec3 displayLinear = (uTargetGamut == 1)
        ? (M_proPhoto2DisplayP3 * proPhotoLinear)
        : (uTargetGamut == 2)
            ? (M_proPhoto2AdobeRGB * proPhotoLinear)
            : (M_proPhoto2sRGB * proPhotoLinear);
    // HDR Headroom Handling, Visualize HDR Heatmap, and Extended Shoulder Tone-Mapping
    if (uIsHdrEnabled == 1) {
        float maxComp = max(displayLinear.r, max(displayLinear.g, displayLinear.b));
        float hdrStop = log2(max(maxComp, 0.0001));
        if (uVisualizeHdr == 1) {
            float luma = dot(max(displayLinear, vec3(0.0)), vec3(0.2126, 0.7152, 0.0722));
            vec3 sdrGray = lin2srgb(vec3(luma)) * 0.72;
            vec3 heat = sdrGray;
            if (hdrStop > 0.02) {
                if (hdrStop < 0.75) {
                    heat = mix(vec3(0.0, 0.83, 1.0), vec3(0.16, 0.47, 1.0), hdrStop / 0.75);
                } else if (hdrStop < 1.55) {
                    heat = mix(vec3(0.16, 0.47, 1.0), vec3(1.0, 0.84, 0.0), (hdrStop - 0.75) / 0.80);
                } else {
                    heat = mix(vec3(1.0, 0.84, 0.0), vec3(1.0, 0.12, 0.28), clamp((hdrStop - 1.55) / 1.45, 0.0, 1.0));
                }
            }
            fragColor = vec4(heat, 1.0);
            return;
        }
        // Soft photographic shoulder mapping so highlights >1.0 retain sparkle & detail without flat hard clipping
        float headroomScale = exp2(clamp(uHdrLimitEv - 1.0, 0.0, 3.0) * 0.5);
        if (uPreviewSdr == 1) {
            // Preview SDR display applies customizable SDR highlight recovery & contrast roll-off
            float sdrHi = clamp(1.0 - (uSdrHighlights / 100.0) * 0.35, 0.65, 1.45);
            displayLinear = displayLinear / (1.0 + max(displayLinear - vec3(0.55), vec3(0.0)) * (1.25 / sdrHi));
            float sdrC = 1.0 + (uSdrContrast / 100.0) * 0.35;
            displayLinear = clamp((displayLinear - vec3(0.18)) * sdrC + vec3(0.18), vec3(0.0), vec3(1.0));
        } else {
            // Preserve crisp HDR brilliance: compress only extreme > 0.65 radiance into [0.65..1.0]
            float wSq = max(headroomScale * headroomScale * 2.2, 1.5);
            vec3 softComp = (displayLinear * (1.0 + displayLinear / wSq)) / (1.0 + displayLinear * 0.55);
            float blendHi = smoothstep(0.55, 1.35, maxComp);
            displayLinear = mix(displayLinear, softComp, blendHi);
        }
    } else if (uAltClippingMode == 0) {
        // AgX-inspired smooth highlight chroma roll-off in SDR: prevents harsh channel-skew clipping
        float peak = max(displayLinear.r, max(displayLinear.g, displayLinear.b));
        if (peak > 0.92) {
            float luma = dot(max(displayLinear, vec3(0.0)), vec3(0.2126, 0.7152, 0.0722));
            float desat = smoothstep(0.92, 1.85, peak) * 0.55;
            vec3 rolled = mix(displayLinear, vec3(luma), desat);
            float compPeak = 0.92 + (peak - 0.92) / (1.0 + (peak - 0.92) * 1.45);
            displayLinear = rolled * (compPeak / max(peak, 0.0001));
        }
    }

    vec3 finalDisplayColor = (uTargetGamut == 2)
        ? pow(clamp(displayLinear, 0.0, 1.0), vec3(1.0 / 2.19921875))
        : lin2srgb(displayLinear);

    // Alt-Clipping Overlay Preview Mode
    if (uAltClippingMode == 1) {
        bool clipR = displayLinear.r >= 1.0 || finalDisplayColor.r >= 1.0;
        bool clipG = displayLinear.g >= 1.0 || finalDisplayColor.g >= 1.0;
        bool clipB = displayLinear.b >= 1.0 || finalDisplayColor.b >= 1.0;
        if (clipR && clipG && clipB) {
            fragColor = vec4(1.0, 1.0, 1.0, 1.0);
        } else if (clipR || clipG || clipB) {
            fragColor = vec4(float(clipR), float(clipG), float(clipB), 1.0);
        } else {
            fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        }
        return;
    } else if (uAltClippingMode == 2) {
        bool crush = (displayLinear.r <= 0.001 || displayLinear.g <= 0.001 || displayLinear.b <= 0.001);
        fragColor = crush ? vec4(0.0, 0.33, 1.0, 1.0) : vec4(1.0, 1.0, 1.0, 1.0);
        return;
    } else if (uAltClippingMode == 3) {
        float luma = 0.2126 * finalDisplayColor.r + 0.7152 * finalDisplayColor.g + 0.0722 * finalDisplayColor.b;
        float edge = length(vec2(dFdx(luma), dFdy(luma))) * 15.0;
        float maskVal = step(max(uSharpenMasking * 0.25, 0.005), edge);
        fragColor = vec4(vec3(maskVal), 1.0);
        return;
    }

    // Triangular PDF Interleaved Gradient Noise (IGN) dithering (+/-0.5 LSB) to eliminate 8-bit sky/skin banding
    float ign1 = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float ign2 = fract(52.9829189 * fract(dot(gl_FragCoord.xy + vec2(17.0, 31.0), vec2(0.06711056, 0.00583715))));
    float tpdfDither = (ign1 + ign2 - 1.0) / 255.0;
    fragColor = vec4(clamp(finalDisplayColor + vec3(tpdfDither), 0.0, 1.0), 1.0);
}
