#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uSceneTex;
uniform sampler2D uBloomTex;
uniform float uExposure;
uniform float uBloomStrength;
uniform float uTime;

// ACES Filmic Tone Mapping (Krzysztof Narkowicz analytical fit)
vec3 acesFilmic(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    vec3 hdrScene = texture(uSceneTex, vUv).rgb;
    vec3 hdrBloom = texture(uBloomTex, vUv).rgb;

    // Restrained physical bloom blend in linear HDR space
    vec3 linearColor = hdrScene + hdrBloom * uBloomStrength;

    // Exposure & ACES Filmic tone mapping
    vec3 mapped = acesFilmic(max(linearColor, vec3(0.0)) * uExposure);

    // Linear to sRGB gamma encoding
    mapped = pow(max(mapped, vec3(1e-6)), vec3(1.0 / 2.2));

    // Fine 1-LSB dithering to eliminate dark cosmic background banding
    float dither = (hash12(gl_FragCoord.xy + fract(uTime) * 37.0) - 0.5) / 255.0;
    fragColor = vec4(clamp(mapped + dither, 0.0, 1.0), 1.0);
}
