#version 300 es
precision highp float;
precision highp int;

in vec2 vUv;
out vec4 fragColor;

uniform int uFaceIndex;   // 0:+X, 1:-X, 2:+Y, 3:-Y, 4:+Z, 5:-Z
uniform int uSkyVariant;  // 0: Standard Deep Space, 1: Milky Way Core (Lens Alt)

float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}

vec3 hash33(vec3 p3) {
    p3 = fract(p3 * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yxz + 33.33);
    return fract((p3.xxy + p3.yxx) * p3.zyx);
}

float noise3D(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);

    float n000 = hash13(i + vec3(0.0, 0.0, 0.0));
    float n100 = hash13(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash13(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash13(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash13(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash13(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash13(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash13(i + vec3(1.0, 1.0, 1.0));

    float nx00 = mix(n000, n100, f.x);
    float nx10 = mix(n010, n110, f.x);
    float nx01 = mix(n001, n101, f.x);
    float nx11 = mix(n011, n111, f.x);

    float nxy0 = mix(nx00, nx10, f.y);
    float nxy1 = mix(nx01, nx11, f.y);

    return mix(nxy0, nxy1, f.z);
}

float fbm3Low(vec3 p) {
    float val = 0.0;
    float amp = 0.55;
    for (int i = 0; i < 3; i++) {
        val += amp * noise3D(p);
        p = p * 2.07 + vec3(9.1, 4.7, -11.3);
        amp *= 0.48;
    }
    return val;
}

float fbm2Fast(vec3 p) {
    float val = 0.62 * noise3D(p);
    val += 0.38 * noise3D(p * 2.13 + vec3(7.4, -5.2, 11.8));
    return val;
}

vec3 blackbodyColor(float kelvin) {
    float t = clamp(kelvin, 900.0, 22000.0) / 100.0;
    float r = 1.0;
    float g = 1.0;
    float b = 1.0;
    if (t <= 66.0) {
        r = 1.0;
        g = clamp(0.390081578769 * log(max(t, 1.0)) - 0.631841443788, 0.0, 1.0);
        b = (t <= 19.0) ? 0.0 : clamp(0.543206789110 * log(max(t - 10.0, 1.0)) - 1.19625408914, 0.0, 1.0);
    } else {
        float tOff = max(t - 60.0, 0.1);
        r = clamp(1.292936186062 * pow(tOff, -0.1332047592), 0.0, 1.0);
        g = clamp(1.129890860895 * pow(tOff, -0.0755148492), 0.0, 1.0);
        b = 1.0;
    }
    vec3 linearRgb = pow(max(vec3(r, g, b), vec3(1e-5)), vec3(2.2));
    return linearRgb * mix(0.24, 1.0, smoothstep(850.0, 2150.0, kelvin));
}

vec3 starLayer(vec3 dir, float scale, float densityThreshold, float pixelAng) {
    vec3 p = dir * scale;
    vec3 cell = floor(p);
    vec3 local = fract(p);

    vec3 rnd = hash33(cell);
    if (rnd.x < densityThreshold) return vec3(0.0);

    vec3 diff = local - (0.18 + 0.64 * rnd);
    float dist = length(diff);

    float minRadius = clamp(pixelAng * scale * 0.92, 0.032, 0.22);
    float baseRadius = mix(0.036, 0.115, rnd.y * rnd.y * rnd.y);
    float radius = max(baseRadius, minRadius);

    float fluxComp = (baseRadius * baseRadius) / max(radius * radius, 1e-4);
    float core = 1.0 - smoothstep(radius * 0.15, radius, dist);
    float halo = exp(-dist * dist / max(radius * radius * 2.8, 1e-4)) * 0.26;

    float starTemp = mix(3400.0, 11800.0, pow(max(rnd.z, 1e-4), 1.6));
    float mag = pow(max(fract(rnd.x * 19.37), 1e-4), 2.35);
    return blackbodyColor(starTemp) * (core + halo) * (0.38 + 2.9 * mag) * clamp(fluxComp, 0.25, 1.30);
}

vec3 sampleSpiralGalaxy(vec3 dir, vec3 centerDir, float angularScale, float tiltY, float brightness) {
    float galDot = dot(dir, centerDir);
    if (galDot < 0.80) return vec3(0.0);

    vec3 toGal = dir - centerDir * galDot;
    vec3 refUp = abs(centerDir.y) < 0.92 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 gx = normalize(cross(refUp, centerDir));
    vec3 gy = cross(centerDir, gx);
    vec2 gp = vec2(dot(toGal, gx), dot(toGal, gy)) / max(angularScale, 0.01);

    vec2 rotGp = vec2(gp.x * 0.88 - gp.y * 0.47, gp.x * 0.47 + gp.y * 0.88);
    rotGp.y *= tiltY;
    float gr = length(rotGp);
    if (gr > 1.35) return vec3(0.0);

    float angle = atan(rotGp.y, rotGp.x + 1e-6);
    float logR = log(max(gr, 0.015));

    float armPhase = angle * 2.0 + logR * 4.4;
    float arm2 = 0.5 + 0.5 * cos(armPhase);
    float armDetail = fbm2Fast(vec3(rotGp * 4.8, logR * 2.2));
    float dustStreak = smoothstep(0.45, 0.78, 0.5 + 0.5 * cos(armPhase + 0.65)) * (0.4 + 0.6 * armDetail);

    float bulge = exp(-gr * 7.8) * 1.65 + exp(-gr * 2.8) * 0.45;
    float diskEnvelope = exp(-gr * 2.35) * smoothstep(1.35, 0.35, gr);
    float arms = diskEnvelope * (0.22 + 1.15 * arm2 * arm2) * (0.55 + 0.85 * armDetail);
    float arm3 = arm2 * arm2 * arm2;
    float hiiKnots = diskEnvelope * arm3 * smoothstep(0.62, 0.88, armDetail) * 1.4;

    vec3 col = vec3(1.18, 0.96, 0.68) * bulge +
               vec3(0.58, 0.78, 1.28) * arms * (1.0 - 0.55 * dustStreak) +
               vec3(1.10, 0.62, 0.78) * hiiKnots;
    return col * brightness;
}

vec3 cubeFaceDirection(int face, vec2 uv) {
    if (face == 0) return normalize(vec3( 1.0, -uv.y, -uv.x));
    if (face == 1) return normalize(vec3(-1.0, -uv.y,  uv.x));
    if (face == 2) return normalize(vec3( uv.x,  1.0,  uv.y));
    if (face == 3) return normalize(vec3( uv.x, -1.0, -uv.y));
    if (face == 4) return normalize(vec3( uv.x, -uv.y,  1.0));
    return normalize(vec3(-uv.x, -uv.y, -1.0));
}

void main() {
    vec2 uv = vUv * 2.0 - 1.0;
    vec3 dir = cubeFaceDirection(uFaceIndex, uv);

    // Effective texel solid angle at 512x512 cubemap face for crisp, flicker-free GL_LINEAR stars
    float pixelAng = 0.0034;

    mat3 galMat = (uSkyVariant == 1)
        ? mat3(
             0.965, -0.258,  0.000,
             0.258,  0.965,  0.000,
             0.000,  0.000,  1.000
          )
        : mat3(
             0.8480, -0.3420,  0.4050,
             0.4400,  0.8660, -0.2380,
            -0.2960,  0.3680,  0.8810
          );

    vec3 gDir = normalize(galMat * dir);
    float lat = abs(gDir.y);
    float bandWide = exp(-lat * lat * 11.0);
    float bandCore = exp(-lat * lat * 44.0);

    vec3 bulgeDir = (uSkyVariant == 1)
        ? normalize(vec3(0.05, 0.02, -0.998))
        : normalize(vec3(0.75, 0.04, -0.66));
    float bulgeDot = max(dot(gDir, bulgeDir), 0.0);
    float bulgeSq = bulgeDot * bulgeDot;
    float coreBulge = bulgeSq * bulgeSq;

    float cloudLarge = fbm3Low(gDir * 3.8 + vec3(1.4, -0.6, 2.2));
    float cloudFine = fbm2Fast(gDir * 11.0 + vec3(-3.2, 2.1, 0.8));
    float dustRift = fbm3Low(gDir * 6.5 + vec3(7.1, 1.2, -4.3));
    float dustMask = smoothstep(0.38, 0.68, dustRift) * exp(-lat * lat * 68.0);

    float mwIntensity = (uSkyVariant == 1) ? 1.35 : 0.56;
    float starBoost = (uSkyVariant == 1) ? 1.52 : 1.05;

    float mwStructure = (0.35 + 0.85 * cloudLarge) * (0.65 + 0.55 * cloudFine);
    vec3 milkyWay = (vec3(0.060, 0.080, 0.130) * bandWide + vec3(0.195, 0.152, 0.105) * bandCore * (0.45 + 1.35 * coreBulge)) * mwStructure;
    milkyWay *= (1.0 - 0.82 * dustMask);

    vec3 spaceColor = vec3(0.0007, 0.0010, 0.0018) + milkyWay * mwIntensity;

    float bandBoost = mix(0.0, 0.11, bandWide);
    spaceColor += starLayer(gDir, 62.0, 0.966 - bandBoost * 0.18, pixelAng) * 1.18 * starBoost;
    spaceColor += starLayer(gDir, 138.0, 0.938 - bandBoost * 0.48, pixelAng) * 0.65 * starBoost;
    spaceColor += starLayer(gDir, 260.0, 0.922 - bandBoost * 0.72, pixelAng) * (0.22 + 0.38 * bandWide) * starBoost;

    if (uSkyVariant == 0) {
        spaceColor += sampleSpiralGalaxy(dir, normalize(vec3(-0.32, 0.19, -0.928)), 0.11, 2.2, 0.42);
    }

    // Encode linear HDR [0.0 .. 4.0] via sqrt into GL_RGBA8 with 1-LSB dither to prevent lensing banding
    vec3 encoded = sqrt(clamp(max(spaceColor, vec3(0.0)) * 0.25, 0.0, 1.0));
    float dither = (hash13(vec3(gl_FragCoord.xy, float(uFaceIndex) * 7.13 + 1.0)) - 0.5) / 255.0;
    fragColor = vec4(clamp(encoded + dither, 0.0, 1.0), 1.0);
}
