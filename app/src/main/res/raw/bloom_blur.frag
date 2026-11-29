#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uSourceTex;
uniform vec2 uTexelDirection; // (1/w, 0) for horizontal pass, (0, 1/h) for vertical pass
uniform int uExtractBright;   // 1 on first pass (threshold + H-blur), 0 on second pass (V-blur)
uniform float uThreshold;     // High threshold (~1.06-1.15) so only photon ring, ISCO & jet core bloom
uniform float uSoftKnee;

vec3 extractHighlights(vec3 col) {
    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    float knee = uThreshold * uSoftKnee + 1e-4;
    float soft = clamp(luma - uThreshold + knee, 0.0, 2.0 * knee);
    soft = (soft * soft) / (4.0 * knee);
    float contrib = max(soft, luma - uThreshold) / max(luma, 1e-4);
    // Clamp extreme single-pixel spikes for stable physical bloom
    return min(col * max(contrib, 0.0), vec3(7.5));
}

vec3 sampleInput(vec2 uv) {
    vec3 c = texture(uSourceTex, clamp(uv, vec2(0.001), vec2(0.999))).rgb;
    return (uExtractBright == 1) ? extractHighlights(c) : c;
}

void main() {
    // Dual-spread 9-tap separable physical bloom kernel:
    // blends a tight sharp halo (photon ring & jet core) with a softer wide scatter
    const float w0 = 0.2100;
    const float w1 = 0.1850;
    const float w2 = 0.1180;
    const float w3 = 0.0620;
    const float w4 = 0.0300;

    vec3 result = sampleInput(vUv) * w0;
    result += (sampleInput(vUv + uTexelDirection * 1.15) + sampleInput(vUv - uTexelDirection * 1.15)) * w1;
    result += (sampleInput(vUv + uTexelDirection * 2.55) + sampleInput(vUv - uTexelDirection * 2.55)) * w2;
    result += (sampleInput(vUv + uTexelDirection * 4.40) + sampleInput(vUv - uTexelDirection * 4.40)) * w3;
    result += (sampleInput(vUv + uTexelDirection * 6.80) + sampleInput(vUv - uTexelDirection * 6.80)) * w4;

    fragColor = vec4(result, 1.0);
}
