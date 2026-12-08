#version 300 es
precision highp float;

// =============================================================================
// CleanLR GPU Fast Guided Filter Shader (4-Pass Separable O(R) He et al.)
// Guide: Full-Resolution RGB Luminance from active pipeline texture
// Input: Coarse AI Sky / Semantic Mask M(x,y)
// Eliminates sky haloing around tree branches, leaves, wires, and rooflines.
//
// Pass 0: Compute guide luma I and coarse mask P -> Horizontal box mean(I, P, I*I, I*P)
// Pass 1: Vertical box mean -> linear model coefficients (a, b) in RG16F
// Pass 2: Horizontal box mean of (a, b)
// Pass 3: Vertical box mean of (a, b) -> evaluate q = clamp(meanA * I + meanB, 0.0, 1.0)
// =============================================================================

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uGuideTex;      // Full-res RGB guide texture
uniform sampler2D uRawMaskTex;    // Coarse mask texture (single-channel in R)
uniform sampler2D uTempStatsTex;  // Intermediate separable statistics / coefficients texture

uniform int uPassMode;            // 0 = Horiz stats, 1 = Vert stats + solve (a,b), 2 = Horiz (a,b), 3 = Vert (a,b) + eval
uniform vec2 uTexelSize;          // 1.0 / vec2(width, height)
uniform int uRadius;              // Box filter radius in pixels (clamped 1..8)
uniform float uEps;               // Regularization epsilon (e.g. 0.0025)
uniform int uFlipMaskY;           // 1 if guide & raw mask need Y alignment, 0 if matched

const int MAX_RADIUS = 8;

float guideLuma(vec2 uv) {
    vec3 c = max(texture(uGuideTex, uv).rgb, vec3(0.0));
    // Compress HDR linear light slightly so edges remain sharp in both shadows & bright skies
    vec3 mapped = c / (vec3(1.0) + c * 0.35);
    return clamp(dot(mapped, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
}

float rawMask(vec2 uv) {
    vec2 mUv = (uFlipMaskY == 1) ? vec2(uv.x, 1.0 - uv.y) : uv;
    return clamp(texture(uRawMaskTex, mUv).r, 0.0, 1.0);
}

void main() {
    int r = clamp(uRadius, 1, MAX_RADIUS);

    if (uPassMode == 0) {
        vec4 sum = vec4(0.0);
        float cnt = 0.0;
        for (int dx = -MAX_RADIUS; dx <= MAX_RADIUS; dx++) {
            if (dx < -r || dx > r) continue;
            vec2 uv = clamp(vTexCoord + vec2(float(dx) * uTexelSize.x, 0.0), vec2(0.0005), vec2(0.9995));
            float I = guideLuma(uv);
            float P = rawMask(uv);
            sum += vec4(I, P, I * I, I * P);
            cnt += 1.0;
        }
        fragColor = sum / max(cnt, 1.0);
        return;
    }

    if (uPassMode == 1) {
        vec4 sum = vec4(0.0);
        float cnt = 0.0;
        for (int dy = -MAX_RADIUS; dy <= MAX_RADIUS; dy++) {
            if (dy < -r || dy > r) continue;
            vec2 uv = clamp(vTexCoord + vec2(0.0, float(dy) * uTexelSize.y), vec2(0.0005), vec2(0.9995));
            sum += texture(uTempStatsTex, uv);
            cnt += 1.0;
        }
        vec4 stats = sum / max(cnt, 1.0);
        float meanI = stats.x;
        float meanP = stats.y;
        float meanII = stats.z;
        float meanIP = stats.w;

        float varI = max(meanII - meanI * meanI, 0.0);
        float covIP = meanIP - meanI * meanP;
        float a = covIP / (varI + max(uEps, 0.0002));
        float b = meanP - a * meanI;
        fragColor = vec4(a, b, 0.0, 1.0);
        return;
    }

    if (uPassMode == 2) {
        vec2 sum = vec2(0.0);
        float cnt = 0.0;
        for (int dx = -MAX_RADIUS; dx <= MAX_RADIUS; dx++) {
            if (dx < -r || dx > r) continue;
            vec2 uv = clamp(vTexCoord + vec2(float(dx) * uTexelSize.x, 0.0), vec2(0.0005), vec2(0.9995));
            sum += texture(uTempStatsTex, uv).rg;
            cnt += 1.0;
        }
        vec2 ab = sum / max(cnt, 1.0);
        fragColor = vec4(ab.x, ab.y, 0.0, 1.0);
        return;
    }

    // Pass 3: Vertical mean of (a, b) and evaluate crisp full-resolution guided mask q = meanA * I + meanB
    vec2 sumAB = vec2(0.0);
    float cnt = 0.0;
    for (int dy = -MAX_RADIUS; dy <= MAX_RADIUS; dy++) {
        if (dy < -r || dy > r) continue;
        vec2 uv = clamp(vTexCoord + vec2(0.0, float(dy) * uTexelSize.y), vec2(0.0005), vec2(0.9995));
        sumAB += texture(uTempStatsTex, uv).rg;
        cnt += 1.0;
    }
    vec2 meanAB = sumAB / max(cnt, 1.0);
    float fullI = guideLuma(vTexCoord);
    float refined = clamp(meanAB.x * fullI + meanAB.y, 0.0, 1.0);
    fragColor = vec4(refined, refined, refined, 1.0);
}

