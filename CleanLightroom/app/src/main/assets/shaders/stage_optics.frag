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

    // Manual Purple / Green Fringe Suppression near high-contrast edges
    if (uDefringePurple > 0.001 || uDefringeGreen > 0.001) {
        float avg = (col.r + col.g + col.b) / 3.0;
        // Purple/magenta fringe has R & B > G
        if (uDefringePurple > 0.001 && col.r > col.g && col.b > col.g) {
            float magentaExcess = min(col.r - col.g, col.b - col.g);
            float weight = smoothstep(0.03, 0.25, magentaExcess) * uDefringePurple;
            col = mix(col, vec3(avg), weight * 0.85);
        }
        // Green fringe has G > max(R, B)
        if (uDefringeGreen > 0.001 && col.g > max(col.r, col.b)) {
            float greenExcess = col.g - max(col.r, col.b);
            float weight = smoothstep(0.03, 0.25, greenExcess) * uDefringeGreen;
            col = mix(col, vec3(avg), weight * 0.85);
        }
    }

    fragColor = vec4(max(col, vec3(0.0)), 1.0);
}
