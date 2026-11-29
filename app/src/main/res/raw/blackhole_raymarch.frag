#version 300 es
precision highp float;
precision highp int;
precision highp sampler3D;
precision highp samplerCube;

// Compile-time specialization: one of MODE_SGR_A, MODE_M87_JET, MODE_XRAY_BINARY, MODE_GRAV_LENS, MODE_TDE
// is injected immediately after #version so mobile GPUs compile lean, low-register shaders per scene.
#if !defined(MODE_SGR_A) && !defined(MODE_M87_JET) && !defined(MODE_XRAY_BINARY) && !defined(MODE_GRAV_LENS) && !defined(MODE_TDE)
#define MODE_SGR_A
#endif

in vec2 vUv;
out vec4 fragColor;

// Camera & viewport uniforms
uniform vec2 uResolution;
uniform vec3 uCamPos;
uniform vec3 uCamForward;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform float uTanHalfFov;
uniform float uTime;
#if defined(MODE_TDE)
uniform float uEventTime;
#endif

// Quality & pipeline uniforms
uniform int uMaxSteps;
uniform int uOutputToneMapped;    // 0 = linear HDR for Bloom/ACES, 1 = fast single-pass ACES
uniform float uExposure;

// Hidden photorealistic Blueberry easter-egg uniforms
uniform float uBlueberryMix;
uniform float uBlueberryHint;
uniform float uBlueberryBounce;

// Pre-baked GPU LUT & Skybox textures (replaces ~80+ hashes/pixel & log/pow blackbody ALU)
uniform sampler3D uNoiseTex;
#if !defined(MODE_GRAV_LENS)
uniform sampler2D uBlackbodyLut;
#endif
uniform samplerCube uSkyCube;
#if defined(MODE_GRAV_LENS)
uniform samplerCube uSkyCubeAlt;
#endif

#if !defined(MODE_GRAV_LENS)
// Accretion disk parameters (normalized to RS = 1.0)
uniform float uDiskInnerRadius;
uniform float uDiskOuterRadius;
uniform float uDiskBaseTemp;
uniform float uDiskRotationSpeed;
uniform float uBeamingPower;
uniform float uDiskBrightness;
uniform float uDiskDustAbsorption;
#endif

#if defined(MODE_M87_JET)
uniform float uJetPower;
uniform float uJetBaseRadius;
uniform float uJetCollimation;
uniform float uJetLength;
uniform float uJetHelixTwist;
uniform float uJetFlowSpeed;
#endif

#if defined(MODE_XRAY_BINARY)
uniform float uCompanionBlend;    // 0.0 = Blue Supergiant (16500K), 1.0 = Red Giant (3150K)
#endif

#if defined(MODE_GRAV_LENS)
uniform float uLensBgBlend;       // 0.0 = Distant Spiral Galaxy Einstein Ring, 1.0 = Milky Way Core
#endif

#if defined(MODE_SGR_A)
uniform int uThrownStarCount;
uniform vec4 uThrownStarPosRad[3];      // xyz = pos, w = radius
uniform vec4 uThrownStarVelStretch[3];  // xyz = norm vel dir, w = tidal stretch
uniform vec4 uThrownStarMidTail[3];     // xyz = Bezier mid tail, w = temp (K)
uniform vec4 uThrownStarEndTail[3];     // xyz = Bezier end tail, w = alpha
uniform vec4 uThrownStarGlobalBound;    // xyz = enclosing sphere center, w = radius^2
#endif

const float RS = 1.0;
const float PI = 3.14159265359;
const float INV_NOISE_SIZE = 1.0 / 32.0;
const int MAX_STEPS = 160;

// -----------------------------------------------------------------------------
// Hardware-Filtered 3D Noise LUT (64 KB L2-resident GL_RG8) & Dither Hash
// -----------------------------------------------------------------------------
float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}

// C1-smooth 3D value noise via 1 hardware trilinear fetch (explicit LOD 0 skips quad derivatives)
float noise3D(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return textureLod(uNoiseTex, (i + f + 0.5) * INV_NOISE_SIZE, 0.0).r;
}

// Ultra-fast direct hardware trilinear fetch for volumetric streams & secondary octaves
float noise3DFast(vec3 p) {
    return textureLod(uNoiseTex, (p + 0.5) * INV_NOISE_SIZE, 0.0).r;
}

#if !defined(MODE_GRAV_LENS)
float fbm3(vec3 p) {
    float val = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 4; i++) {
        val += amp * noise3D(p);
        p = p * 2.04 + vec3(13.7, -7.3, 5.1);
        amp *= 0.5;
    }
    return val;
}

float fbm3Low(vec3 p) {
    float val = 0.0;
    float amp = 0.55;
    for (int i = 0; i < 3; i++) {
        val += amp * noise3DFast(p);
        p = p * 2.07 + vec3(9.1, 4.7, -11.3);
        amp *= 0.48;
    }
    return val;
}
#endif

#if defined(MODE_GRAV_LENS) || defined(MODE_M87_JET) || defined(MODE_XRAY_BINARY) || defined(MODE_TDE) || defined(MODE_SGR_A)
float fbm2Fast(vec3 p) {
    float val = 0.62 * noise3DFast(p);
    val += 0.38 * noise3DFast(p * 2.13 + vec3(7.4, -5.2, 11.8));
    return val;
}
#endif

#if !defined(MODE_GRAV_LENS)
// -----------------------------------------------------------------------------
// Physical Blackbody Spectrum via 1D LUT (256x1 sqrt-encoded linear RGB)
// -----------------------------------------------------------------------------
vec3 blackbodyColor(float kelvin) {
    float u = clamp((kelvin - 900.0) * 0.0000473934, 0.00195, 0.99805);
    vec3 c = textureLod(uBlackbodyLut, vec2(u, 0.5), 0.0).rgb;
    return c * c;
}
#endif

#if defined(MODE_GRAV_LENS)
// Crisp procedural hero spiral galaxies evaluated ONLY inside narrow Einstein-ring cones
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
#endif

// -----------------------------------------------------------------------------
// Pre-Baked Deep-Space Cubemap Lookup (1 hardware fetch, zero flickering)
// -----------------------------------------------------------------------------
vec3 sampleDeepSpace(vec3 dir) {
#if defined(MODE_GRAV_LENS)
    vec3 spaceColor = vec3(0.0);
    if (uLensBgBlend < 0.99) {
        vec3 s0 = textureLod(uSkyCube, dir, 0.0).rgb;
        spaceColor += (s0 * s0 * 4.0) * (1.0 - uLensBgBlend);
    }
    if (uLensBgBlend > 0.01) {
        vec3 s1 = textureLod(uSkyCubeAlt, dir, 0.0).rgb;
        spaceColor += (s1 * s1 * 4.0) * uLensBgBlend;
    }
    float galVisibility = 1.0 - smoothstep(0.15, 0.88, uLensBgBlend);
    if (galVisibility > 0.01) {
        spaceColor += sampleSpiralGalaxy(dir, normalize(vec3(-0.075, 0.045, -0.996)), 0.21, 1.55, 1.45 * galVisibility);
        spaceColor += sampleSpiralGalaxy(dir, normalize(vec3(0.48, -0.14, -0.866)), 0.14, 1.95, 0.95 * galVisibility);
    }
    return spaceColor;
#else
    vec3 s = textureLod(uSkyCube, dir, 0.0).rgb;
    return s * s * 4.0;
#endif
}

#if !defined(MODE_GRAV_LENS)
// -----------------------------------------------------------------------------
// Accretion Disk Emission & Optical Depth (Equatorial Plane Crossing)
// -----------------------------------------------------------------------------
vec4 sampleAccretionDisk(vec3 hitPos, vec3 hitDir, float diskScale) {
    float r = length(hitPos.xz);
    float rInnerPlunge = uDiskInnerRadius * 0.75;
    if (r < rInnerPlunge || r > uDiskOuterRadius || diskScale <= 0.001) {
        return vec4(0.0);
    }

    float plungeEdge = smoothstep(rInnerPlunge, uDiskInnerRadius * 0.96, r);
    float iscoRise = smoothstep(uDiskInnerRadius * 0.88, uDiskInnerRadius * 1.15, r);
    float outerEdge = 1.0 - smoothstep(uDiskOuterRadius * 0.48, uDiskOuterRadius, r);
    float radialProfile = mix(plungeEdge * 0.28, 1.0, iscoRise) * pow(max(outerEdge, 1e-5), 1.32);

    float ringWave = 0.82 + 0.18 * sin(r * 2.55 - uTime * 0.48 + 0.5 * sin(r * 0.85));

    float rSafe = max(r, 1.55);
    float omega = uDiskRotationSpeed * pow(uDiskInnerRadius / rSafe, 1.48);
    float spiralTwist = 2.95 * log(rSafe);

    float rotAngle1 = omega * uTime + spiralTwist;
    float c1 = cos(rotAngle1);
    float s1 = sin(rotAngle1);
    vec2 pRot1 = vec2(c1 * hitPos.x - s1 * hitPos.z, s1 * hitPos.x + c1 * hitPos.z);

    float rotAngle2 = omega * 0.58 * uTime + spiralTwist * 1.55 + 1.3;
    float c2 = cos(rotAngle2);
    float s2 = sin(rotAngle2);
    vec2 pRot2 = vec2(c2 * hitPos.x - s2 * hitPos.z, s2 * hitPos.x + c2 * hitPos.z);

    float f1 = fbm3(vec3(pRot1 * 0.55, r * 0.46 + uTime * 0.032));
    float f2 = fbm3Low(vec3(pRot2 * 1.35, r * 0.95 - uTime * 0.058));
    float fineStreaks = noise3DFast(vec3(pRot1 * 2.4, r * 2.15 + uTime * 0.09));

    float combinedTurbulence = f1 * 0.54 + f2 * 0.34 + fineStreaks * 0.22;
    float filaments = smoothstep(0.20, 0.86, combinedTurbulence);

    float outerZone = smoothstep(uDiskInnerRadius * 1.85, uDiskOuterRadius * 0.78, r);
    float dustLanes = smoothstep(0.32, 0.62, f2) * outerZone * uDiskDustAbsorption;
    float streakContrast = mix(0.22, 1.58, filaments) * ringWave * (1.0 - 0.65 * dustLanes);

    float rNorm = max(r / uDiskInnerRadius, 0.88);
    float iscoTempTaper = smoothstep(rInnerPlunge, uDiskInnerRadius * 1.06, r);
    float tempEmit = uDiskBaseTemp * pow(rNorm, -0.78) * mix(0.55, 1.0, iscoTempTaper);

    float hotKnots = smoothstep(0.72, 0.96, combinedTurbulence);
    tempEmit *= mix(0.84, 1.24, filaments) * (1.0 + 0.16 * hotKnots);

    vec3 tangent = normalize(vec3(hitPos.z, 0.0, -hitPos.x + 1e-6));
    float beta = clamp(sqrt(0.5 * RS / max(r - RS, 0.06)), 0.0, 0.69);
    vec3 velGas = tangent * beta;

    float gamma = inversesqrt(max(1.0 - beta * beta, 0.05));
    float doppler = 1.0 / max(gamma * (1.0 + dot(velGas, hitDir)), 0.18);
    float gravRedshift = sqrt(max(1.0 - RS / max(r, RS * 1.02), 0.01));
    float gShift = clamp(doppler * gravRedshift, 0.18, 2.70);

    float tempObs = tempEmit * mix(1.0, gShift, 0.66);
    float beamingIntensity = pow(gShift, uBeamingPower);

    vec3 rgb = blackbodyColor(tempObs);
    float thermalLuminance = pow(rNorm, -1.68) * 1.52;
    float alpha = clamp(radialProfile * (0.38 + 0.56 * filaments + 0.25 * dustLanes) * diskScale, 0.0, 0.96);

    vec3 emission = rgb * thermalLuminance * streakContrast * beamingIntensity * uDiskBrightness * radialProfile * diskScale;
    return vec4(emission, alpha);
}

// -----------------------------------------------------------------------------
// Physically Thick 3D Volumetric Accretion Disk (Edge-On Visibility + Occlusion)
// -----------------------------------------------------------------------------
void integrateAccretionDiskVolume(
    vec3 pos,
    vec3 rayDir,
    float r,
    float stepLen,
    float diskScale,
    inout vec3 accumLight,
    inout float transmittance
) {
    float rInnerPlunge = uDiskInnerRadius * 0.78;
    if (r < rInnerPlunge || r > uDiskOuterRadius || diskScale <= 0.001) return;

    float radialEnv = smoothstep(rInnerPlunge, uDiskInnerRadius * 1.18, r) *
                      (1.0 - smoothstep(uDiskOuterRadius * 0.50, uDiskOuterRadius, r));
    if (radialEnv <= 0.001) return;

    // Flared physical scale height H(r) tapering smoothly at inner ISCO and outer rim
    float hScale = (0.14 + 0.034 * r) * mix(0.45, 1.0, radialEnv);
    float absY = abs(pos.y);
    if (absY > hScale * 2.35) return;

    float yNorm = absY / hScale;
    float vertDensity = exp(-yNorm * yNorm * 1.65) * smoothstep(2.35, 0.35, yNorm);

    float rSafe = max(r, 1.60);
    float ang = uDiskRotationSpeed * pow(uDiskInnerRadius / rSafe, 1.38) * uTime + 2.65 * log(rSafe);
    float ca = cos(ang);
    float sa = sin(ang);
    vec2 pRot = vec2(ca * pos.x - sa * pos.z, sa * pos.x + ca * pos.z);

    float turb = noise3DFast(vec3(pRot * 0.72, pos.y * 2.2 + r * 0.42 + uTime * 0.04));
    float filaments = smoothstep(0.16, 0.88, turb);

    float outerZone = smoothstep(uDiskInnerRadius * 1.85, uDiskOuterRadius * 0.80, r);
    float dustBelt = exp(-yNorm * yNorm * 5.0) * outerZone * uDiskDustAbsorption * (0.45 + 0.55 * turb);

    vec3 tangent = normalize(vec3(pos.z, 0.0, -pos.x + 1e-6));
    float beta = clamp(sqrt(0.5 * RS / max(r - RS, 0.08)), 0.0, 0.68);
    float gamma = inversesqrt(max(1.0 - beta * beta, 0.05));
    float doppler = 1.0 / max(gamma * (1.0 + dot(tangent * beta, rayDir)), 0.20);
    float gravRedshift = sqrt(max(1.0 - RS / max(r, RS * 1.02), 0.01));
    float gShift = clamp(doppler * gravRedshift, 0.20, 2.55);

    float rNorm = max(r / uDiskInnerRadius, 0.90);
    float invSqrtR = inversesqrt(rNorm);
    float rPow = invSqrtR * inversesqrt(max(rNorm * invSqrtR, 0.1));
    float tempEmit = uDiskBaseTemp * rPow * mix(0.84, 1.16, filaments) * mix(1.0, 0.72, dustBelt);
    float tempObs = tempEmit * mix(1.0, gShift, 0.64);
    vec3 rgb = blackbodyColor(tempObs);

    float beaming = pow(gShift, uBeamingPower * 0.88);
    float sigma = 0.27 * radialEnv * vertDensity * (0.45 + 0.75 * filaments + 0.85 * dustBelt) * diskScale;
    float stepAlpha = 1.0 - exp(-sigma * stepLen);

    vec3 volEmit = rgb * (rPow * rPow) * 1.48 * mix(0.32, 1.48, filaments) * (1.0 - 0.58 * dustBelt) * beaming * uDiskBrightness;
    accumLight += transmittance * volEmit * stepAlpha * 1.15;
    transmittance *= (1.0 - stepAlpha * 0.92);
}
#endif

#if defined(MODE_M87_JET)
// -----------------------------------------------------------------------------
// Mode 1: Relativistic Bipolar Synchrotron Jet — Continuous Collimated Ribbon
// -----------------------------------------------------------------------------
vec3 sampleRelativisticJet(vec3 pos, vec3 rayDir, float stepLen) {
    float ay = abs(pos.y);
    if (ay < 1.25 || ay > uJetLength) return vec3(0.0);

    float powerWidthScale = mix(0.68, 1.0, uJetPower);
    float rProfile = (uJetBaseRadius + uJetCollimation * pow(ay, 0.68)) * powerWidthScale;
    float rXZ2 = dot(pos.xz, pos.xz);
    float maxJetR = rProfile * 1.38;
    if (rXZ2 > maxJetR * maxJetR) return vec3(0.0);

    float rXZ = sqrt(rXZ2);
    float rNorm = rXZ / max(rProfile, 0.05);
    float launchFade = smoothstep(1.25, 2.35, ay);
    float farFade = 1.0 - smoothstep(uJetLength * 0.45, uJetLength, ay);
    float axialProfile = launchFade * farFade * (1.0 / (1.0 + 0.048 * ay));

    float poleSign = pos.y >= 0.0 ? 1.0 : -1.0;
    float flowAdvect = uJetFlowSpeed * uTime;

    // Smooth continuous double-helix magnetic field ribbons twisted tightly along the spine
    float helixAngle = uJetHelixTwist * ay * poleSign - flowAdvect * 0.75 * poleSign;
    float ch = cos(helixAngle);
    float sh = sin(helixAngle);
    vec2 rotXZ = vec2(ch * pos.x - sh * pos.z, sh * pos.x + ch * pos.z);

    vec2 invDir = rotXZ / max(rXZ, 0.08);
    float strandA = 0.5 + 0.5 * (2.0 * invDir.x * invDir.y);
    float strandB = 0.5 + 0.5 * (invDir.x * invDir.x - invDir.y * invDir.y);
    float ribbonBand = strandA * strandA * 0.68 + strandB * strandB * 0.32;
    float helicalRibbons = mix(0.62, 1.38, ribbonBand);

    // Strongly axially elongated plasma streaks (4.5x stretched along jet axis -> silky ribbons, zero puffs)
    vec3 noiseCoord = vec3(rotXZ / max(rProfile, 0.25) * 1.15, ay * 0.085 - flowAdvect * 0.34);
    float plasmaStream = noise3DFast(noiseCoord) * 0.65 +
                         noise3DFast(noiseCoord * vec3(1.85, 1.85, 1.35) + vec3(4.2, -3.1, -flowAdvect * 0.22)) * 0.35;
    float silkyStreaks = mix(0.74, 1.26, smoothstep(0.18, 0.84, plasmaStream));

    // Gentle continuous longitudinal synchrotron surge waves (no isolated particle balls)
    float wave1 = 0.5 + 0.5 * sin(ay * 0.46 - flowAdvect * 1.18);
    float wave2 = 0.5 + 0.5 * sin(ay * 0.82 - flowAdvect * 1.75 + 1.9);
    float streamSurge = mix(0.84, 1.24, (wave1 * 0.65 + wave2 * 0.35) * mix(0.35, 1.0, uJetPower));

    float rNorm2 = rNorm * rNorm;
    float edgeSoftener = smoothstep(1.38, 0.20, rNorm);
    // Bright unbroken collimated inner beam + glowing twisted magnetic ribbon + soft synchrotron sheath
    float coreBeam = exp(-rNorm2 * 7.2) * streamSurge;
    float ribbonLayer = exp(-rNorm2 * 2.15) * helicalRibbons * silkyStreaks * streamSurge;
    float sheathLayer = exp(-rNorm2 * 0.78) * edgeSoftener * mix(0.72, 1.18, plasmaStream);

    vec3 jetFlowDir = vec3(0.0, poleSign, 0.0);
    float jetCos = -dot(jetFlowDir, rayDir);
    float jetBeaming = clamp(1.0 + 0.22 * jetCos, 0.78, 1.26);
    float viewSoft = mix(0.74, 1.0, clamp(length(cross(rayDir, jetFlowDir)), 0.0, 1.0));

    vec3 jetRadiance =
        vec3(0.84, 0.94, 1.38) * coreBeam * 1.32 +
        vec3(0.36, 0.72, 1.32) * ribbonLayer * 0.86 +
        vec3(0.14, 0.38, 0.96) * sheathLayer * 0.36;

    float intensityScale = mix(0.20, 1.20, pow(max(uJetPower, 1e-4), 1.12));
    return jetRadiance * axialProfile * jetBeaming * viewSoft * intensityScale * stepLen * 0.23;
}
#endif

#if defined(MODE_XRAY_BINARY) || defined(MODE_TDE) || defined(MODE_SGR_A)
// -----------------------------------------------------------------------------
// Realistic Stellar Photosphere Shading (Granulation + Eddington Limb Darkening)
// -----------------------------------------------------------------------------
vec3 shadeStellarPhotosphere(vec3 normal, vec3 viewDir, float baseTemp, float spotStrength) {
    float mu = max(dot(normal, -viewDir), 0.0);
    float limb = mix(0.22, 1.0, pow(max(mu, 1e-4), 0.58));

    vec3 spinN = normal;
    float spinAng = uTime * 0.04;
    float cs = cos(spinAng);
    float sn = sin(spinAng);
    spinN.xz = vec2(cs * normal.x - sn * normal.z, sn * normal.x + cs * normal.z);

    float granLarge = fbm3Low(spinN * 4.4 + vec3(uTime * 0.035));
    float granFine = fbm2Fast(spinN * 13.5 - vec3(uTime * 0.08));
    float spots = smoothstep(0.62, 0.82, granLarge) * spotStrength;

    float cellPattern = mix(0.74, 1.24, granFine * 0.65 + granLarge * 0.35) * (1.0 - 0.58 * spots);
    float localTemp = baseTemp * mix(0.76, 1.06, pow(max(mu, 1e-4), 0.45)) * mix(0.86, 1.12, granFine) * (1.0 - 0.25 * spots);

    return blackbodyColor(localTemp) * limb * cellPattern * 2.25;
}
#endif

#if defined(MODE_XRAY_BINARY)
// -----------------------------------------------------------------------------
// Mode 2: X-Ray Binary — Fast Analytical-Segment Roche Stream & Impact Hot Spot
// -----------------------------------------------------------------------------
float dist2PointToSegment(vec3 p, vec3 a, vec3 b, out float segT) {
    vec3 ab = b - a;
    float ab2 = max(dot(ab, ab), 1e-5);
    segT = clamp(dot(p - a, ab) / ab2, 0.0, 1.0);
    vec3 d = p - (a + ab * segT);
    return dot(d, d);
}

vec3 sampleXRayBinaryStream(vec3 localPos, float starRadius, float stepLen) {
    if (abs(localPos.y) > 1.85 || localPos.x < -2.2 || localPos.x > 13.2 || localPos.z < -9.5 || localPos.z > 2.0) {
        return vec3(0.0);
    }

    vec3 k0 = vec3(15.2 - starRadius * 0.90, 0.0, 0.0);
    vec3 k1 = vec3(9.6, 0.0, -2.55);
    vec3 k2 = vec3(4.6, 0.0, -6.15);
    vec3 k3 = vec3(0.35, 0.0, -7.85);

    float t0, t1, t2;
    float d2_0 = dist2PointToSegment(localPos, k0, k1, t0);
    float d2_1 = dist2PointToSegment(localPos, k1, k2, t1);
    float d2_2 = dist2PointToSegment(localPos, k2, k3, t2);

    float minD2 = d2_0;
    float bestT = t0 * 0.3333;
    if (d2_1 < minD2) {
        minD2 = d2_1;
        bestT = 0.3333 + t1 * 0.3333;
    }
    if (d2_2 < minD2) {
        minD2 = d2_2;
        bestT = 0.6667 + t2 * 0.3333;
    }

    float tubeRadius = mix(1.38, 0.42, pow(max(bestT, 1e-4), 0.65));
    float maxR = tubeRadius * 1.45;
    vec3 accum = vec3(0.0);

    if (minD2 < maxR * maxR) {
        float dist = sqrt(minD2);
        float rNorm = dist / max(tubeRadius, 0.05);
        float radialFalloff = exp(-rNorm * rNorm * 2.4) * smoothstep(1.45, 0.25, rNorm);

        float flowCoord = bestT * 6.0 - uTime * 2.15;
        float turb = noise3DFast(vec3(flowCoord, localPos.y * 1.9, dist * 2.4));
        float streaks = smoothstep(0.18, 0.85, turb);

        float starTemp = mix(15500.0, 3200.0, uCompanionBlend);
        float streamTemp = mix(starTemp, 11500.0, bestT * bestT * 0.72);
        float endFade = smoothstep(0.0, 0.08, bestT) * (1.0 - smoothstep(0.94, 1.0, bestT));
        accum += blackbodyColor(streamTemp) * radialFalloff * mix(0.45, 1.55, streaks) * endFade * stepLen * 0.44;
    }

    vec3 hsDiff = localPos - k3;
    float hsDist2 = dot(hsDiff, hsDiff);
    if (hsDist2 < 4.2) {
        float hsFlicker = 0.82 + 0.36 * noise3DFast(localPos * 1.9 + vec3(uTime * 2.8));
        float hsCore = exp(-hsDist2 * 1.95);
        float hsHalo = exp(-hsDist2 * 0.55) * 0.35;
        accum += blackbodyColor(mix(16500.0, 12500.0, uCompanionBlend)) * (hsCore * 2.8 + hsHalo) * hsFlicker * stepLen * 0.55;
    }

    return accum;
}
#endif

#if defined(MODE_TDE)
// -----------------------------------------------------------------------------
// Mode 5: Tidal Disruption Event (TDE — Fast Pre-Hoisted Spaghettification)
// -----------------------------------------------------------------------------
vec3 tdeStarPosition(float t) {
    float tau = (t - 5.4) * 0.52;
    float rp = 4.15;
    float x = rp * (1.0 - tau * tau) * 0.92;
    float z = 2.0 * rp * tau * 0.92;
    float y = 0.38 * sin(tau * 1.1) * exp(-0.18 * tau * tau);
    return vec3(x * 0.78 - z * 0.62, y, x * 0.62 + z * 0.78);
}

vec3 sampleTdeSpaghettiStream(
    vec3 pos,
    float rXZ,
    float tEvent,
    float maxTurns,
    float diskCircFade,
    float tailProg,
    float maxTailLen,
    float tailFadeOut,
    float shockActive,
    float stepLen
) {
    vec3 accum = vec3(0.0);

    // Bound fallback spiral strictly bounded within rXZ in [2.2 .. 13.8] (skips atan/cos outside!)
    if (rXZ > 2.2 && rXZ < 13.8) {
        float phi = atan(pos.z, pos.x + 1e-6);
        float sBase = mod(phi + 1.85, 2.0 * PI);
        float y2 = pos.y * pos.y;

        for (int wrap = 0; wrap < 2; wrap++) {
            float s = sBase + float(wrap) * 2.0 * PI;
            float sNorm = s * 0.15915494;
            if (sNorm > maxTurns) break;

            float uNorm = clamp(sNorm * 0.5, 0.0, 1.0);
            float rRibbon = mix(10.6, 3.35, uNorm) + 1.25 * cos(s * 0.85 - 0.6) * (1.0 - uNorm);

            float dr = rXZ - rRibbon;
            float tubeW = mix(0.72, 1.25, uNorm);
            float tubeH = mix(0.42, 0.76, uNorm);
            float d2 = (dr * dr) / (tubeW * tubeW) + y2 / (tubeH * tubeH);

            if (d2 < 2.8) {
                float crossWeight = exp(-d2 * 1.45);
                float headFade = 1.0 - smoothstep(maxTurns - 0.25, maxTurns, sNorm);
                float tailFade = smoothstep(0.0, 0.14, sNorm);
                float turb = noise3DFast(vec3(s * 2.8 - tEvent * 2.6, dr * 1.6, pos.y * 2.2));
                float filaments = smoothstep(0.16, 0.86, turb);
                float temp = mix(5200.0, 9600.0, clamp(sNorm * 0.55, 0.0, 1.0)) * mix(0.85, 1.18, filaments);

                accum += blackbodyColor(temp) * crossWeight * headFade * tailFade * diskCircFade *
                         mix(0.45, 1.55, filaments) * stepLen * 0.50;
            }
        }
    }

    // Unbound ejected tidal tail (quadrant-culled to -X, -Z to skip 75% of rays immediately)
    if (tailProg > 0.01 && pos.x < 1.0 && pos.z < 1.0) {
        const vec2 tailDir = vec2(-0.7600, -0.6499);
        float proj = dot(pos.xz, tailDir);
        if (proj > 3.2 && proj < maxTailLen) {
            vec2 perpVec = pos.xz - tailDir * proj;
            float pOff = proj - 3.2;
            float dPerp = dot(perpVec, vec2(0.6499, -0.7600)) - 0.045 * pOff * pOff;
            float wTail = mix(0.55, 1.65, pOff * 0.0625);
            float td2 = (dPerp * dPerp + pos.y * pos.y * 2.2) / (wTail * wTail);
            if (td2 < 2.6) {
                float tailW = exp(-td2 * 1.55) * (1.0 - smoothstep(maxTailLen * 0.55, maxTailLen, proj)) *
                              smoothstep(3.2, 5.2, proj);
                float turbT = noise3DFast(vec3(proj * 0.65 - tEvent * 1.4, dPerp * 1.4, pos.y * 1.8));
                float tempT = mix(4600.0, 1900.0, clamp(pOff * 0.066, 0.0, 1.0));
                accum += blackbodyColor(tempT) * tailW * mix(0.38, 1.35, turbT) *
                         tailFadeOut * stepLen * 0.38;
            }
        }
    }

    if (shockActive > 0.01 && rXZ < 7.6) {
        vec3 sd = pos - vec3(-3.8, 0.0, 3.4);
        float sd2 = dot(sd, sd);
        if (sd2 < 5.5) {
            float pulse = 0.8 + 0.35 * noise3DFast(pos * 1.5 + vec3(uTime * 2.4));
            accum += blackbodyColor(11500.0) * exp(-sd2 * 0.95) * shockActive * pulse * stepLen * 0.55;
        }
    }

    return accum;
}
#endif

#if defined(MODE_SGR_A)
// -----------------------------------------------------------------------------
// Mode 0 Phase 4: Loop-Free Continuous 2-Segment Thrown Star Plasma Ribbon Wake
// -----------------------------------------------------------------------------
float dist2ToSegmentFast(vec3 p, vec3 a, vec3 b, out float segT) {
    vec3 ab = b - a;
    float ab2 = max(dot(ab, ab), 1e-5);
    segT = clamp(dot(p - a, ab) / ab2, 0.0, 1.0);
    vec3 d = p - (a + ab * segT);
    return dot(d, d);
}

vec3 sampleThrownStarWake(vec3 pos, vec3 p0, vec3 p1, vec3 p2, float radius, float tempK, float alpha, float stepLen) {
    float t0, t1;
    float d2_0 = dist2ToSegmentFast(pos, p0, p1, t0);
    float d2_1 = dist2ToSegmentFast(pos, p1, p2, t1);

    float minD2 = d2_0;
    float bestT = t0 * 0.5;
    if (d2_1 < minD2) {
        minD2 = d2_1;
        bestT = 0.5 + t1 * 0.5;
    }

    float tubeR = mix(radius * 1.05, radius * 0.25, bestT);
    float maxR = tubeR * 2.0;
    if (minD2 > maxR * maxR) return vec3(0.0);

    float rNorm2 = minD2 / max(tubeR * tubeR, 0.0025);
    float radial = exp(-rNorm2 * 2.15) * smoothstep(4.0, 0.15, rNorm2);
    float tailFade = smoothstep(0.01, 0.14, bestT) * (1.0 - smoothstep(0.55, 1.0, bestT));

    float turb = noise3DFast(pos * 1.55 - vec3(uTime * 1.4, 0.0, uTime * 1.1));
    float wakeTemp = mix(tempK * 0.96, 2100.0, bestT * 0.85);
    return blackbodyColor(wakeTemp) * radial * tailFade * mix(0.55, 1.45, turb) * alpha * stepLen * 0.78;
}
#endif

// -----------------------------------------------------------------------------
// Exact Schwarzschild Null Geodesic Acceleration (fast SFU inversesqrt)
// -----------------------------------------------------------------------------
vec3 geodesicAccel(vec3 pos, float h2) {
    float r2 = dot(pos, pos);
    float invR = inversesqrt(max(r2, 1e-6));
    float invR2 = invR * invR;
    return -1.5 * RS * h2 * pos * (invR2 * invR2 * invR);
}

vec3 acesToneMap(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

// -----------------------------------------------------------------------------
// Photorealistic Procedural Blueberry Material (Event Horizon Easter Egg)
// -----------------------------------------------------------------------------
float berrySurfaceHeight(vec3 lp, out float innerMask, out float stemMask) {
    float polarSin = length(lp.xz);
    float phi = atan(lp.z, lp.x + 1e-6);

    // Slightly organic 5-pointed star calyx crown at local north pole
    float star5 = cos(5.0 * phi + 0.32 * sin(2.0 * phi));
    float subLobe = 0.22 * cos(10.0 * phi - 0.75);
    float rimR = 0.29 + 0.068 * star5 + 0.015 * subLobe;
    float dRim = polarSin - rimR;

    float crownHemi = smoothstep(0.45, 0.72, lp.y);
    float crownLip = exp(-dRim * dRim * 360.0) * (0.048 + 0.020 * star5) * crownHemi;
    innerMask = smoothstep(rimR + 0.024, rimR - 0.052, polarSin) * crownHemi;
    float hollow = -0.155 * innerMask * (0.50 + 0.50 * smoothstep(rimR, 0.03, polarSin));
    float stamenPit = -0.045 * exp(-polarSin * polarSin * 110.0) * smoothstep(0.75, 0.94, lp.y);
    float shoulderFold = 0.012 * (0.5 + 0.5 * star5) * exp(-max(dRim, 0.0) * 9.5) *
                         smoothstep(-0.04, 0.025, dRim) * crownHemi;

    // Subtle stem attachment scar at south pole
    stemMask = smoothstep(-0.82, -0.95, lp.y) * smoothstep(0.20, 0.04, polarSin);
    float stemDimple = -0.055 * stemMask;

    // Low-frequency organic fruit asymmetry + fine cellular skin micro-bump
    float orgMacro = (noise3DFast(lp * 2.3 + vec3(1.3, -0.7, 2.1)) - 0.5) * 0.022;
    float orgMed = (noise3DFast(lp * 6.4 + vec3(-4.1, 2.3, 0.9)) - 0.5) * 0.0085;
    float orgFine = (noise3DFast(lp * 17.5 + vec3(7.2, -3.5, 5.4)) - 0.5) * 0.0032;

    return crownLip + hollow + stamenPit + shoulderFold + stemDimple + orgMacro + orgMed + orgFine;
}

vec3 shadePhotorealisticBlueberry(
    vec3 N,
    vec3 V,
    float timeVal,
    float phaseOffset,
    float diskLightLevel,
    vec3 diskLightTint
) {
    // 28-degree axial tilt toward camera (+ slight roll) + slow continuous axial rotation
    const float cosTilt = 0.8829476;
    const float sinTilt = 0.4694716;
    const float cosRoll = 0.9902681;
    const float sinRoll = 0.1391731;

    float spinAng = timeVal * 0.28 + phaseOffset;
    float cSpin = cos(spinAng);
    float sSpin = sin(spinAng);

    // Transform world normal into tilted, spinning berry local coordinates
    vec3 r1 = vec3(N.x, cosTilt * N.y + sinTilt * N.z, -sinTilt * N.y + cosTilt * N.z);
    vec3 r2 = vec3(cosRoll * r1.x - sinRoll * r1.y, sinRoll * r1.x + cosRoll * r1.y, r1.z);
    vec3 lp = normalize(vec3(cSpin * r2.x - sSpin * r2.z, r2.y, sSpin * r2.x + cSpin * r2.z));

    // World-space orthonormal tangent frame mapped into local berry space for crisp bump derivatives
    vec3 upRef = abs(N.y) < 0.92 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 T = normalize(cross(upRef, N));
    vec3 B = cross(N, T);

    vec3 tr1 = vec3(T.x, cosTilt * T.y + sinTilt * T.z, -sinTilt * T.y + cosTilt * T.z);
    vec3 tr2 = vec3(cosRoll * tr1.x - sinRoll * tr1.y, sinRoll * tr1.x + cosRoll * tr1.y, tr1.z);
    vec3 lT = vec3(cSpin * tr2.x - sSpin * tr2.z, tr2.y, sSpin * tr2.x + cSpin * tr2.z);

    vec3 br1 = vec3(B.x, cosTilt * B.y + sinTilt * B.z, -sinTilt * B.y + cosTilt * B.z);
    vec3 br2 = vec3(cosRoll * br1.x - sinRoll * br1.y, sinRoll * br1.x + cosRoll * br1.y, br1.z);
    vec3 lB = vec3(cSpin * br2.x - sSpin * br2.z, br2.y, sSpin * br2.x + cSpin * br2.z);

    float innerMask = 0.0;
    float stemMask = 0.0;
    float dummyA = 0.0;
    float dummyB = 0.0;
    const float eps = 0.0085;
    float h0 = berrySurfaceHeight(lp, innerMask, stemMask);
    float hT = berrySurfaceHeight(normalize(lp + eps * lT), dummyA, dummyB);
    float hB = berrySurfaceHeight(normalize(lp + eps * lB), dummyA, dummyB);

    float dHdT = (hT - h0) / eps;
    float dHdB = (hB - h0) / eps;
    vec3 N_bump = normalize(N - (dHdT * T + dHdB * B) * 0.72);

    float polarSin = length(lp.xz);
    float cavityAO = clamp(
        1.0 - 0.78 * innerMask - 0.18 * exp(-polarSin * polarSin * 85.0) * smoothstep(0.72, 0.92, lp.y) - 0.35 * stemMask,
        0.15,
        1.0
    );

    // Deep indigo-navy fresh skin color + slightly dried dark plum-umber inside calyx cavity
    float skinVar = noise3DFast(lp * 3.4 + vec3(-1.8, 2.7, 0.6));
    vec3 skinColor = mix(vec3(0.030, 0.038, 0.110), vec3(0.080, 0.092, 0.220), skinVar);
    vec3 calyxColor = mix(vec3(0.052, 0.026, 0.042), vec3(0.088, 0.052, 0.058), skinVar);
    skinColor = mix(skinColor, calyxColor, clamp(innerMask * 0.92 + stemMask * 0.65, 0.0, 1.0));

    // Powdery epicuticular wax bloom: FBM rub-off patchiness + view-dependent Fresnel scattering
    float bMacro = noise3DFast(lp * 2.8 + vec3(3.1, 1.7, -2.4));
    float bMed = noise3DFast(lp * 6.4 + vec3(-2.7, 4.9, 1.3));
    float bFine = noise3DFast(lp * 14.5 + vec3(5.3, -1.9, 6.2));
    float bloomFbm = bMacro * 0.56 + bMed * 0.30 + bFine * 0.14;
    float bloomPatch = smoothstep(0.24, 0.78, bloomFbm) * (1.0 - 0.80 * innerMask) * (1.0 - 0.40 * stemMask);

    float ndv = max(dot(N_bump, V), 0.0);
    float fresnelBloom = pow(max(1.0 - ndv, 0.0), 2.5);
    float bloomWeight = clamp((0.20 + 0.80 * fresnelBloom) * (0.28 + 0.72 * bloomPatch), 0.0, 0.90);
    vec3 bloomTint = vec3(0.42, 0.50, 0.68);
    vec3 albedo = mix(skinColor, bloomTint, bloomWeight * 0.64);

    // Roughness contrast: matte where powdery bloom is thick, moist soft gloss where skin is rubbed bare
    float glossMask = clamp(1.0 - bloomPatch * 0.82, 0.12, 1.0) * (1.0 - 0.85 * innerMask);
    float specPower = mix(10.0, 66.0, glossMask * glossMask);
    float specStrength = mix(0.055, 0.40, glossMask);

    // 1) Cosmic key light + Milky Way cool sky fill (boosted subtly on diskless quiet BH)
    float quietBoost = mix(1.0, 1.55, 1.0 - clamp(diskLightLevel, 0.0, 1.0));
    vec3 keyDir = normalize(vec3(0.52, 0.74, 0.43));
    float keyDiff = max(dot(N_bump, keyDir), 0.0);
    vec3 hKey = normalize(keyDir + V);
    float keySpec = pow(max(dot(N_bump, hKey), 0.0), specPower) * specStrength;

    vec3 fillDir = normalize(vec3(-0.62, -0.32, -0.72));
    float fillDiff = max(dot(N_bump, fillDir), 0.0);

    vec3 skyAmb = mix(vec3(0.055, 0.068, 0.118), vec3(0.115, 0.145, 0.235), 0.5 + 0.5 * N_bump.y);
    vec3 litColor = albedo * skyAmb * (0.85 * quietBoost) * cavityAO;
    litColor += albedo * vec3(0.82, 0.88, 1.05) * keyDiff * (0.62 * quietBoost) * cavityAO;
    litColor += vec3(0.88, 0.93, 1.05) * keySpec * (0.48 * quietBoost) * cavityAO;
    litColor += albedo * vec3(0.36, 0.46, 0.72) * fillDiff * (0.28 * quietBoost) * cavityAO;

    // 2) Accretion disk equatorial warm bounce / pseudo-area rim lighting (y = 0 belt)
    if (diskLightLevel > 0.005) {
        float eqBand = exp(-N_bump.y * N_bump.y * 2.2) * 0.72 + 0.28;
        vec3 eqDirA = normalize(vec3(-0.80, 0.14, 0.58));
        vec3 eqDirB = normalize(vec3(0.76, -0.10, 0.64));
        float eqDiffA = clamp(dot(N_bump, eqDirA) * 0.55 + 0.45, 0.0, 1.0) * eqBand;
        float eqDiffB = clamp(dot(N_bump, eqDirB) * 0.50 + 0.50, 0.0, 1.0) * eqBand;

        vec3 hEq = normalize(eqDirA + V);
        float eqSpec = pow(max(dot(N_bump, hEq), 0.0), specPower) * specStrength;
        float eqRim = pow(max(1.0 - ndv, 0.0), 2.2) * (0.42 + 0.58 * eqBand);

        vec3 eqContrib = albedo * diskLightTint * (eqDiffA * 0.74 + eqDiffB * 0.34);
        eqContrib += diskLightTint * (eqSpec * 0.55 + eqRim * (0.20 + 0.14 * bloomPatch));
        litColor += eqContrib * diskLightLevel * cavityAO;
    }

    // 3) Soft powdery velvet edge scatter from wax bloom crystals
    float velvet = pow(max(1.0 - ndv, 0.0), 2.8) * bloomPatch;
    litColor += bloomTint * velvet * (0.22 * quietBoost + 0.12 * diskLightLevel) * cavityAO;

    // Gentle ACES-friendly radiance compression so berry stays tactile & never over-blooms
    return litColor / (vec3(1.0) + litColor * 0.24);
}

void main() {
    float minDim = max(min(uResolution.x, uResolution.y), 1.0);
    vec2 screen = ((gl_FragCoord.xy - 0.5 * uResolution) / (0.5 * minDim)) * uTanHalfFov;

    vec3 rayDir = normalize(uCamForward + screen.x * uCamRight + screen.y * uCamUp);
    vec3 pos = uCamPos;
    vec3 vel = rayDir;

    vec3 hVec = cross(pos, vel);
    float h2 = dot(hVec, hVec);

    vec3 accumLight = vec3(0.0);
    float transmittance = 1.0;
    bool hitOpaqueBody = false;
    bool hitHorizon = false;
    float minRadius = length(pos);
    float totalDeflection = 0.0;
    int diskCrossings = 0;

#if defined(MODE_TDE)
    float diskFormScale = smoothstep(8.8, 16.5, uEventTime);
    bool hasDisk = (diskFormScale > 0.005);
    float tdeCoreAlive = 1.0 - smoothstep(6.2, 9.8, uEventTime);
    vec3 tdeStarPos = tdeStarPosition(uEventTime);
    vec3 tdeStarVelDir = normalize(tdeStarPosition(uEventTime + 0.06) - tdeStarPos + vec3(1e-5, 0.0, 0.0));
    float tdeStretch = mix(1.0, 4.8, smoothstep(2.0, 8.2, uEventTime));
    float tdeCoreRadius = 1.55 * mix(1.0, 0.48, smoothstep(4.5, 9.4, uEventTime));
    float tdeCoreBound = tdeCoreRadius * tdeStretch * 1.65;
    float tdeCoreBound2 = tdeCoreBound * tdeCoreBound;
    float tdePerpScale = mix(1.0, 1.55, smoothstep(2.5, 8.0, uEventTime));
    float tdeStarTemp = mix(5400.0, 9200.0, smoothstep(3.0, 8.0, uEventTime));

    // Pre-hoist all TDE stream time invariants once per ray (not per raymarch step!)
    float tdeStretchProg = smoothstep(2.4, 13.5, uEventTime);
    bool tdeStreamActive = (uEventTime >= 2.3 && tdeStretchProg > 0.002);
    float tdeMaxTurns = mix(0.25, 2.05, tdeStretchProg);
    float tdeDiskCircFade = 1.0 - smoothstep(13.5, 20.5, uEventTime) * 0.55;
    float tdeTailProg = smoothstep(4.2, 14.0, uEventTime);
    float tdeMaxTailLen = mix(3.5, 19.0, tdeTailProg);
    float tdeTailFadeOut = 1.0 - smoothstep(15.5, 22.0, uEventTime) * 0.72;
    float tdeShockActive = smoothstep(8.2, 11.2, uEventTime) * (1.0 - smoothstep(15.0, 20.0, uEventTime) * 0.65);
    float sceneEscapeR = mix(16.5, 23.0, tdeTailProg);
#elif defined(MODE_SGR_A)
    const float diskFormScale = 1.0;
    const bool hasDisk = true;
    bool hasThrownStars = (uThrownStarCount > 0);
    float sceneEscapeR = max(uDiskOuterRadius + 8.0, 24.0);
#elif defined(MODE_M87_JET)
    const float diskFormScale = 1.0;
    const bool hasDisk = true;
    bool jetActive = (uJetPower > 0.005);
    float sceneEscapeR = max(uJetLength + 1.5, 29.0);
#elif defined(MODE_XRAY_BINARY)
    const float diskFormScale = 1.0;
    const bool hasDisk = true;
    float binAngle = uTime * 0.055;
    float cosBin = cos(binAngle);
    float sinBin = sin(binAngle);
    vec3 companionPos = vec3(cosBin, 0.0, sinBin) * 15.2;
    float companionRadius = mix(4.35, 5.25, uCompanionBlend);
    float companionTemp = mix(16500.0, 3150.0, uCompanionBlend);
    const float sceneEscapeR = 26.0;
#elif defined(MODE_GRAV_LENS)
    const float sceneEscapeR = 26.0;
#endif

    // Angular-momentum-invariant static sub-step jitter: cross(pos + s*vel, vel) == cross(pos, vel),
    // breaking up coherent volumetric raymarch slicing bands without temporal shimmer.
    float startJitter = hash13(vec3(gl_FragCoord.xy, 1.37)) - 0.5;
    float initStep = clamp(0.074 * max(minRadius - RS, 0.036), 0.036, 0.42);
    pos += vel * (startJitter * initStep * 0.68);
    minRadius = length(pos);

    vec3 accel = geodesicAccel(pos, h2);
    vec3 prevDir = vel;
    vec3 stepPrevPos = pos;
    vec3 horizonPrevPos = pos;
    vec3 horizonPos = pos;
    vec3 horizonVel = vel;
    float horizonHitR = RS * (1.008 + max(uBlueberryBounce, 0.0) * 0.85 +
                              uBlueberryHint * 0.014 * (0.5 + 0.5 * sin(uTime * 24.0)));

    // Velocity Verlet null geodesic raymarching with C1-smooth step scheduling & early-out
    for (int i = 0; i < MAX_STEPS; i++) {
        if (i >= uMaxSteps) break;

        float r2 = dot(pos, pos);
        float invR = inversesqrt(max(r2, 1e-6));
        float r = r2 * invR;
        minRadius = min(minRadius, r);

        if (r <= horizonHitR) {
            horizonPrevPos = stepPrevPos;
            horizonPos = pos;
            horizonVel = vel;
            hitHorizon = true;
            hitOpaqueBody = true;
            break;
        }

        // Tight per-preset early-out once ray leaves all active scene structures heading outward
        if (r > sceneEscapeR && dot(pos, vel) > 0.0) {
            break;
        }

        // C1-smooth geodesic step size calibrated so even edge-on grazing rays never exhaust uMaxSteps
        float distFromHorizon = max(r - RS, 0.036);
        float farBoost = smoothstep(10.0, 26.0, r);
        float baseStep = clamp(mix(0.076, 0.115, farBoost) * distFromHorizon, 0.036, mix(1.55, 2.7, farBoost));

#if !defined(MODE_GRAV_LENS)
        if (hasDisk && r > uDiskInnerRadius * 0.78 && r < uDiskOuterRadius + 2.5) {
            // Smoothly refine steps only inside the active flared disk band so edge-on rays traverse
            // the full front disk, photon sphere, and back disk well within the step budget.
            float radialBlend = smoothstep(uDiskOuterRadius + 2.5, uDiskOuterRadius * 0.92, r) *
                                smoothstep(uDiskInnerRadius * 0.78, uDiskInnerRadius * 1.05, r);
            float diskMinStep = clamp(0.062 * r, 0.24, 0.56);
            float yClearance = max(abs(pos.y) - 1.35, 0.0);
            float diskStep = max(diskMinStep, 0.38 * yClearance / max(abs(vel.y), 0.28));
            baseStep = mix(baseStep, min(baseStep, diskStep), radialBlend);
        }
#endif

#if defined(MODE_M87_JET)
        float ay = abs(pos.y);
        // Tight conical bound hugs the collimated jet instead of a wide cylinder (faster + finer ribbon sampling)
        float jetConeBound = uJetBaseRadius + uJetCollimation * sqrt(max(ay, 1.0)) * 1.65;
        bool inJetBound = jetActive && ay > 1.22 && ay < uJetLength && dot(pos.xz, pos.xz) < (jetConeBound * jetConeBound * 2.05);
        if (inJetBound) {
            baseStep = min(baseStep, clamp(0.14 + 0.020 * ay, 0.14, 0.44));
        }
#endif

#if defined(MODE_XRAY_BINARY)
        vec3 toStarStep = pos - companionPos;
        float dStarStep2 = dot(toStarStep, toStarStep);
        float starZoneR = companionRadius + 3.2;
        if (dStarStep2 < starZoneR * starZoneR) {
            float dStarStep = sqrt(dStarStep2) - companionRadius;
            baseStep = min(baseStep, clamp(dStarStep * 0.35 + 0.05, 0.05, 0.55));
        }
        if (abs(pos.y) < 1.85 && r < 15.5) {
            baseStep = min(baseStep, 0.48);
        }
#endif

#if defined(MODE_TDE)
        if (tdeCoreAlive > 0.01) {
            vec3 dTdeV = pos - tdeStarPos;
            if (dot(dTdeV, dTdeV) < tdeCoreBound2) {
                baseStep = min(baseStep, 0.24);
            }
        }
        if (tdeStreamActive && abs(pos.y) < 1.32) {
            if (r < 13.8) {
                baseStep = min(baseStep, 0.52);
            } else if (tdeTailProg > 0.01 && r < 19.5 && pos.x < 1.0 && pos.z < 1.0) {
                baseStep = min(baseStep, 0.72);
            }
        }
#endif

#if defined(MODE_SGR_A)
        bool inThrownStarZone = false;
        if (hasThrownStars) {
            vec3 gStarDiff = pos - uThrownStarGlobalBound.xyz;
            inThrownStarZone = (dot(gStarDiff, gStarDiff) < uThrownStarGlobalBound.w);
            if (inThrownStarZone) {
                baseStep = min(baseStep, 0.28);
            }
        }
#endif

        float invSpeed = inversesqrt(max(dot(vel, vel), 0.25));
        float dt = baseStep * invSpeed;

        vec3 prevPos = pos;
        vec3 prevVel = vel;
        stepPrevPos = prevPos;

        pos = prevPos + prevVel * dt + 0.5 * accel * (dt * dt);
        vec3 nextAccel = geodesicAccel(pos, h2);
        vel = prevVel + 0.5 * (accel + nextAccel) * dt;
        accel = nextAccel;

        // Only accumulate strong-field deflection near the photon sphere (skips normalize+cross+sqrt on ~80% of steps)
#if !defined(MODE_GRAV_LENS)
        if (r < 6.5) {
            vec3 curDir = vel * inversesqrt(max(dot(vel, vel), 1e-6));
            totalDeflection += length(cross(prevDir, curDir));
            prevDir = curDir;
        }
#endif

#if defined(MODE_M87_JET)
        if (inJetBound) {
            vec3 midPos = 0.5 * (prevPos + pos);
            vec3 jetRayDir = vel * inversesqrt(max(dot(vel, vel), 1e-6));
            accumLight += transmittance * sampleRelativisticJet(midPos, jetRayDir, baseStep);
        }
#endif

#if defined(MODE_XRAY_BINARY)
        vec3 toStar = pos - companionPos;
        float distStar2 = dot(toStar, toStar);
        float coronaR = companionRadius * 1.38;
        if (distStar2 <= coronaR * coronaR) {
            float distStar = sqrt(distStar2);
            if (distStar <= companionRadius) {
                float prevDist = length(prevPos - companionPos);
                float tHit = clamp((prevDist - companionRadius) / max(prevDist - distStar, 1e-5), 0.0, 1.0);
                vec3 hitPos = mix(prevPos, pos, tHit);
                vec3 starNormal = normalize(hitPos - companionPos);
                vec3 hitRayDir = normalize(vel);
                vec3 starCol = shadeStellarPhotosphere(starNormal, hitRayDir, companionTemp, mix(0.25, 0.72, uCompanionBlend));
                accumLight += transmittance * starCol;
                transmittance = 0.0;
                hitOpaqueBody = true;
                break;
            } else {
                float cNorm = (distStar - companionRadius) / (companionRadius * 0.38);
                float corona = exp(-cNorm * 4.5) * baseStep * 0.16;
                accumLight += transmittance * blackbodyColor(companionTemp * 1.12) * corona;
            }
        }

        if (abs(pos.y) < 1.9 && r < 16.0) {
            vec3 midP = 0.5 * (prevPos + pos);
            vec3 localP = vec3(
                 cosBin * midP.x + sinBin * midP.z,
                 midP.y,
                -sinBin * midP.x + cosBin * midP.z
            );
            accumLight += transmittance * sampleXRayBinaryStream(localP, companionRadius, baseStep);
        }
#endif

#if defined(MODE_TDE)
        if (tdeCoreAlive > 0.01) {
            vec3 rel = pos - tdeStarPos;
            if (dot(rel, rel) < tdeCoreBound2) {
                float along = dot(rel, tdeStarVelDir);
                vec3 perp = rel - tdeStarVelDir * along;
                vec3 scaledRel = perp * tdePerpScale + tdeStarVelDir * (along / max(tdeStretch, 1.0));
                float ellipDist = length(scaledRel);
                if (ellipDist <= tdeCoreRadius) {
                    vec3 ellipN = normalize(scaledRel + vec3(1e-5, 0.0, 0.0));
                    vec3 starCol = shadeStellarPhotosphere(ellipN, normalize(vel), tdeStarTemp, 0.35);
                    accumLight += transmittance * starCol * tdeCoreAlive;
                    transmittance *= (1.0 - tdeCoreAlive * 0.92);
                    if (transmittance < 0.04) {
                        hitOpaqueBody = true;
                        break;
                    }
                } else if (ellipDist < tdeCoreRadius * 1.80) {
                    float haloW = exp(-((ellipDist - tdeCoreRadius) / max(tdeCoreRadius, 0.1)) * 3.8);
                    accumLight += transmittance * blackbodyColor(6200.0) * haloW * tdeCoreAlive * baseStep * 0.25;
                }
            }
        }

        if (tdeStreamActive && abs(pos.y) < 1.32 && r < 20.5) {
            vec3 midP = 0.5 * (prevPos + pos);
            float midRXZ = length(midP.xz);
            accumLight += transmittance * sampleTdeSpaghettiStream(
                midP, midRXZ, uEventTime,
                tdeMaxTurns, tdeDiskCircFade, tdeTailProg, tdeMaxTailLen, tdeTailFadeOut, tdeShockActive,
                baseStep
            );
        }
#endif

#if defined(MODE_SGR_A)
        if (inThrownStarZone) {
            vec3 midP = 0.5 * (prevPos + pos);
            for (int s = 0; s < 3; s++) {
                if (s >= uThrownStarCount) break;
                vec3 sPos = uThrownStarPosRad[s].xyz;
                float sRad = uThrownStarPosRad[s].w;
                vec3 sVelDir = uThrownStarVelStretch[s].xyz;
                float sStretch = uThrownStarVelStretch[s].w;
                vec3 sMid = uThrownStarMidTail[s].xyz;
                float sTemp = uThrownStarMidTail[s].w;
                vec3 sEnd = uThrownStarEndTail[s].xyz;
                float sAlpha = uThrownStarEndTail[s].w;

                vec3 rel = pos - sPos;
                float coreSpan = sRad * sStretch * 2.4;
                if (dot(rel, rel) < coreSpan * coreSpan) {
                    float along = dot(rel, sVelDir);
                    vec3 perp = rel - sVelDir * along;
                    vec3 scaledRel = perp * mix(1.0, 1.35, clamp((sStretch - 1.0) * 0.28, 0.0, 1.0)) +
                                     sVelDir * (along / max(sStretch, 1.0));
                    float ellipDist = length(scaledRel);

                    if (ellipDist <= sRad) {
                        vec3 ellipN = normalize(scaledRel + vec3(1e-5, 0.0, 0.0));
                        vec3 starCol = shadeStellarPhotosphere(ellipN, normalize(vel), sTemp, 0.28);
                        accumLight += transmittance * starCol * sAlpha * 1.15;
                        transmittance *= (1.0 - sAlpha * 0.90);
                        if (transmittance < 0.03) {
                            hitOpaqueBody = true;
                            break;
                        }
                    } else if (ellipDist < sRad * 2.3) {
                        float cNorm = (ellipDist - sRad) / max(sRad * 1.3, 0.08);
                        float corona = exp(-cNorm * 3.6) * sAlpha * baseStep * 0.65;
                        accumLight += transmittance * blackbodyColor(sTemp * 1.08) * corona;
                    }
                }

                accumLight += transmittance * sampleThrownStarWake(midP, sPos, sMid, sEnd, sRad, sTemp, sAlpha, baseStep);
            }
            if (hitOpaqueBody) break;
        }
#endif

#if !defined(MODE_GRAV_LENS)
        // Equatorial plane crossing (crisp multi-octave detail at inclined angles; faded at 0 deg
        // edge-on so the 3D volumetric disk band renders cleanly without a 1px razor seam)
        if (hasDisk && ((prevPos.y > 0.0 && pos.y <= 0.0) || (prevPos.y < 0.0 && pos.y >= 0.0))) {
            float denom = abs(prevPos.y) + abs(pos.y);
            float tCross = denom > 1e-6 ? abs(prevPos.y) / denom : 0.5;
            vec3 hitPos = mix(prevPos, pos, tCross);
            vec3 hitDir = normalize(mix(prevVel, vel, tCross));
            float planeWeight = smoothstep(0.025, 0.24, abs(hitDir.y));

            if (planeWeight > 0.001) {
                vec4 diskSample = sampleAccretionDisk(hitPos, hitDir, diskFormScale);
                if (diskSample.a > 0.001) {
                    float wrapBoost = diskCrossings == 0 ? 1.0 : (diskCrossings == 1 ? 1.16 : 1.38);
                    accumLight += transmittance * diskSample.rgb * wrapBoost * planeWeight;
                    transmittance *= (1.0 - diskSample.a * 0.88 * planeWeight);
                    diskCrossings++;
                    if (transmittance < 0.015) {
                        transmittance = 0.0;
                        break;
                    }
                }
            }
        }

        // 3D Volumetric thick accretion disk slab (gives true vertical thickness & edge-on visibility)
        if (hasDisk && abs(pos.y) < 1.55 && r < uDiskOuterRadius) {
            vec3 midDiskPos = 0.5 * (prevPos + pos);
            float midR = length(midDiskPos.xz);
            vec3 volRayDir = vel * inversesqrt(max(dot(vel, vel), 1e-6));
            integrateAccretionDiskVolume(midDiskPos, volRayDir, midR, baseStep, diskFormScale, accumLight, transmittance);
            if (transmittance < 0.015) {
                transmittance = 0.0;
                break;
            }
        }
#endif
    }

    // Any photon still plunging inside the photon sphere when uMaxSteps ends is physically captured
    if (!hitOpaqueBody && dot(pos, pos) < (2.40 * RS * RS) && dot(pos, vel) <= 0.0) {
        horizonPrevPos = stepPrevPos;
        horizonPos = pos;
        horizonVel = vel;
        hitHorizon = true;
        hitOpaqueBody = true;
    }

    if (!hitOpaqueBody) {
#if !defined(MODE_GRAV_LENS)
        float ringStrength =
#if defined(MODE_TDE)
            mix(0.25, 0.88, diskFormScale);
#else
            0.88;
#endif
        float photonRingFactor = exp(-abs(minRadius - 1.50 * RS) * 15.0) * smoothstep(1.35, 3.2, totalDeflection);
        accumLight += transmittance * blackbodyColor(6600.0) * photonRingFactor * ringStrength * uDiskBrightness;
#endif

        if (transmittance > 0.002) {
            accumLight += transmittance * sampleDeepSpace(normalize(vel));
        }
    } else if (hitHorizon) {
        if (uBlueberryMix > 0.001 || uBlueberryHint > 0.001) {
            // 3-step binary search refines exact spherical horizon intersection (zero slicing noise)
            vec3 bA = horizonPrevPos;
            vec3 bB = horizonPos;
            float hitR2 = horizonHitR * horizonHitR;
            for (int bi = 0; bi < 3; bi++) {
                vec3 bMid = 0.5 * (bA + bB);
                if (dot(bMid, bMid) <= hitR2) {
                    bB = bMid;
                } else {
                    bA = bMid;
                }
            }
            vec3 berryHitPos = 0.5 * (bA + bB);
            vec3 berryN = normalize(berryHitPos + vec3(1e-6, 0.0, 0.0));
            vec3 berryV = normalize(-horizonVel + vec3(1e-6, 0.0, 0.0));

            vec3 surfaceCol = vec3(0.0);
            if (uBlueberryHint > 0.001 && uBlueberryMix < 0.999) {
                float ndvHint = max(dot(berryN, berryV), 0.0);
                float hintFresnel = pow(max(1.0 - ndvHint, 0.0), 2.4);
                float hintRipple = 0.65 + 0.35 * sin(berryN.y * 9.0 - uTime * 11.0);
                surfaceCol = vec3(0.16, 0.24, 0.62) * (0.20 + 0.80 * hintFresnel) * hintRipple * uBlueberryHint * 0.58;
            }
            if (uBlueberryMix > 0.001) {
                float berryDiskLight =
#if defined(MODE_GRAV_LENS)
                    0.0;
#elif defined(MODE_TDE)
                    mix(0.18, 1.0, diskFormScale);
#else
                    1.0;
#endif
                vec3 berryCol = shadePhotorealisticBlueberry(
                    berryN,
                    berryV,
                    uTime,
                    0.0,
                    berryDiskLight,
                    vec3(1.18, 0.68, 0.32)
                );
                surfaceCol = mix(surfaceCol, berryCol, uBlueberryMix);
            }
            accumLight += transmittance * surfaceCol;
        }

#if !defined(MODE_GRAV_LENS)
        float rimStrength =
#if defined(MODE_TDE)
            mix(0.12, 0.36, diskFormScale);
#else
            0.36;
#endif
        float rimGlow = smoothstep(2.4, 4.8, totalDeflection) * rimStrength * (1.0 - 0.50 * uBlueberryMix);
        accumLight += transmittance * blackbodyColor(6000.0) * rimGlow * uDiskBrightness;
#endif
    }

    if (uOutputToneMapped == 1) {
        vec3 mapped = acesToneMap(max(accumLight, vec3(0.0)) * uExposure);
        mapped = pow(max(mapped, vec3(1e-6)), vec3(1.0 / 2.2));
        float dither = (hash13(vec3(gl_FragCoord.xy, fract(uTime) * 60.0)) - 0.5) / 255.0;
        fragColor = vec4(clamp(mapped + dither, 0.0, 1.0), 1.0);
    } else {
        fragColor = vec4(clamp(accumLight, vec3(0.0), vec3(32.0)), 1.0);
    }
}
