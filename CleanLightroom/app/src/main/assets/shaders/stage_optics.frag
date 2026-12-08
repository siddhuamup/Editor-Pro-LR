#version 300 es
precision highp float;

// Stage 1.5: Optics Stage — Lens Distortion Correction, Optical Vignetting,
// Lateral Chromatic Aberration Removal & Manual Purple/Green Defringe

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uInputTexture;
uniform int uEnableLensCorrections;
uniform int uRemoveChromaticAberration;
uniform float uOpticsDistortion;     // 0.0..2.0 (1.0 = neutral profile) or normalized -1..+1
uniform float uOpticsVignette;       // 0.0..2.0 (1.0 = neutral profile) or normalized -1..+1
uniform float uDefringePurple;       // 0.0..1.0
uniform float uDefringeGreen;        // 0.0..1.0
uniform float uImageAspect;
uniform float uProfileK1;            // EXIF Lens Profile Brown-Conrady k1
uniform float uProfileK2;            // EXIF Lens Profile Brown-Conrady k2
uniform float uProfileK3;            // EXIF Lens Profile Brown-Conrady k3
uniform vec2 uPurpleHueRange;        // [0..1, 0..1] purple hue selectivity
uniform vec2 uGreenHueRange;         // [0..1, 0..1] green hue selectivity

vec2 distortUv(vec2 uv, float k1, float k2, float k3) {
    vec2 c = uv - vec2(0.5);
    c.x *= uImageAspect;
    float r2 = dot(c, c);
    float r4 = r2 * r2;
    float r6 = r4 * r2;
    vec2 dc = c * (1.0 + k1 * r2 + k2 * r4 + k3 * r6);
    dc.x /= max(uImageAspect, 0.1);
    return clamp(dc + vec2(0.5), vec2(0.0), vec2(1.0));
}

void main() {
    float k1 = 0.0;
    float k2 = 0.0;
    float k3 = 0.0;
    if (uEnableLensCorrections == 1) {
        // Brown-Conrady EXIF Lens Profile polynomial + manual distortion offset around 100% neutral
        k1 += uProfileK1 + (uOpticsDistortion - 1.0) * 0.25;
        k2 += uProfileK2;
        k3 += uProfileK3;
    } else if (abs(uOpticsDistortion) > 0.001) {
        k1 += uOpticsDistortion * 0.18;
    }

    vec2 baseUv = (abs(k1) > 0.0001 || abs(k2) > 0.0001 || abs(k3) > 0.0001)
        ? distortUv(vTexCoord, k1, k2, k3)
        : vTexCoord;

    vec3 col;
    if (uRemoveChromaticAberration == 1) {
        // Align radial lateral R/B magnification mismatch at wide-angle corners
        vec2 c = baseUv - vec2(0.5);
        c.x *= uImageAspect;
        float r2 = dot(c, c);
        vec2 uvR = distortUv(vTexCoord, k1 - 0.0045 * (0.3 + r2), k2, k3);
        vec2 uvB = distortUv(vTexCoord, k1 + 0.0045 * (0.3 + r2), k2, k3);
        col.r = texture(uInputTexture, uvR).r;
        col.g = texture(uInputTexture, baseUv).g;
        col.b = texture(uInputTexture, uvB).b;
    } else {
        col = texture(uInputTexture, baseUv).rgb;
    }

    // Optical vignette flat-field falloff compensation (cos^4 lens falloff restore)
    float vigComp = 0.0;
    if (uEnableLensCorrections == 1) {
        vigComp = 0.28 * uOpticsVignette;
    } else if (abs(uOpticsVignette) > 0.001) {
        vigComp = uOpticsVignette * 0.25;
    }
    if (abs(vigComp) > 0.001) {
        vec2 d = (vTexCoord - vec2(0.5)) * vec2(uImageAspect, 1.0);
        float r2 = dot(d, d);
        col *= clamp(1.0 + vigComp * smoothstep(0.08, 0.75, r2), 0.4, 2.2);
    }

    // Manual Purple / Green Fringe Suppression near high-contrast edges with hue-range gating
    if (uDefringePurple > 0.001 || uDefringeGreen > 0.001) {
        float avg = (col.r + col.g + col.b) / 3.0;
        // Purple/magenta fringe has R & B > G; bias ratio measures blue vs red purple hue balance [0..1]
        if (uDefringePurple > 0.001 && col.r > col.g && col.b > col.g) {
            float magentaExcess = min(col.r - col.g, col.b - col.g);
            float pBias = clamp((col.b - col.r) / max(col.b + col.r - 2.0 * col.g, 0.001) * 0.5 + 0.5, 0.0, 1.0);
            float pMin = min(uPurpleHueRange.x, uPurpleHueRange.y);
            float pMax = max(uPurpleHueRange.x, uPurpleHueRange.y);
            float hueGate = smoothstep(pMin - 0.12, pMin + 0.05, pBias) * (1.0 - smoothstep(pMax - 0.05, pMax + 0.12, pBias));
            float weight = smoothstep(0.025, 0.24, magentaExcess) * uDefringePurple * hueGate;
            col = mix(col, vec3(avg), weight * 0.88);
        }
        // Green fringe has G > max(R, B); bias ratio measures yellow-green vs cyan-green hue balance [0..1]
        if (uDefringeGreen > 0.001 && col.g > max(col.r, col.b)) {
            float greenExcess = col.g - max(col.r, col.b);
            float gBias = clamp((col.b - col.r) / max(2.0 * col.g - col.r - col.b, 0.001) * 0.5 + 0.5, 0.0, 1.0);
            float gMin = min(uGreenHueRange.x, uGreenHueRange.y);
            float gMax = max(uGreenHueRange.x, uGreenHueRange.y);
            float hueGate = smoothstep(gMin - 0.12, gMin + 0.05, gBias) * (1.0 - smoothstep(gMax - 0.05, gMax + 0.12, gBias));
            float weight = smoothstep(0.025, 0.24, greenExcess) * uDefringeGreen * hueGate;
            col = mix(col, vec3(avg), weight * 0.88);
        }
    }

    fragColor = vec4(max(col, vec3(0.0)), 1.0);
}
