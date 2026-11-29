#version 300 es
precision highp float;
precision highp int;
precision highp sampler3D;
precision highp samplerCube;

// Compile-time specialization: define BINARY_DANCE for NASA Goddard Binary Black Hole Dance,
// or omit for Binary BH Inspiral Merger & Quadrupole Gravitational Waves.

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
#if !defined(BINARY_DANCE)
uniform float uEventTime;
uniform float uGwOverlayBlend;
#endif

// Quality & pipeline uniforms
uniform int uMaxSteps;
uniform int uOutputToneMapped;
uniform float uExposure;

// Hidden photorealistic Blueberry easter-egg uniforms
uniform float uBlueberryMix;
uniform float uBlueberryHint;
uniform float uBlueberryBounce;

// Pre-baked GPU LUT & Skybox textures
uniform sampler3D uNoiseTex;
uniform sampler2D uBlackbodyLut;
uniform samplerCube uSkyCube;

const float PI = 3.14159265359;
const float MERGER_TIME = 11.2;
const float INV_NOISE_SIZE = 1.0 / 32.0;
const int MAX_STEPS = 160;

// -----------------------------------------------------------------------------
// Fast L2-Cached 3D Noise LUT, 1D Blackbody LUT & Pre-Baked Skybox Cubemap
// -----------------------------------------------------------------------------
float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}

float noise3DFast(vec3 p) {
    return textureLod(uNoiseTex, (p + 0.5) * INV_NOISE_SIZE, 0.0).r;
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

#if defined(BINARY_DANCE)
float fbm2Fast(vec3 p) {
    float val = 0.62 * noise3DFast(p);
    val += 0.38 * noise3DFast(p * 2.13 + vec3(7.4, -5.2, 11.8));
    return val;
}
#endif

vec3 blackbodyColor(float kelvin) {
    float u = clamp((kelvin - 900.0) * 0.0000473934, 0.00195, 0.99805);
    vec3 c = textureLod(uBlackbodyLut, vec2(u, 0.5), 0.0).rgb;
    return c * c;
}

vec3 sampleBinarySky(vec3 dir, float skyBoost) {
    vec3 s = textureLod(uSkyCube, dir, 0.0).rgb;
    return (s * s * 4.0) * skyBoost;
}

#if defined(BINARY_DANCE)
// -----------------------------------------------------------------------------
// NASA Goddard Binary Dance: Relativistic Mini-Accretion Disk Sampler
// -----------------------------------------------------------------------------
vec4 sampleBinaryMiniDisk(
    vec3 relPos,
    vec3 hitDir,
    vec3 bhOrbVel,
    float rs,
    float rIn,
    float rOut,
    float baseTemp,
    float rotSpeed,
    float brightness,
    vec3 spectralTint,
    float seedOffset
) {
    float r = length(relPos.xz);
    float rPlunge = rIn * 0.78;
    if (r < rPlunge || r > rOut) return vec4(0.0);

    float plungeEdge = smoothstep(rPlunge, rIn * 0.98, r);
    float iscoRise = smoothstep(rIn * 0.90, rIn * 1.18, r);
    float outerEdge = 1.0 - smoothstep(rOut * 0.56, rOut, r);
    float radialProfile = mix(plungeEdge * 0.32, 1.0, iscoRise) * pow(max(outerEdge, 1e-5), 1.38);

    float rNorm = max(r / rIn, 0.86);
    float ringWave = 0.80 + 0.20 * sin(rNorm * 6.8 - uTime * 0.85 + seedOffset);

    float omega = rotSpeed * pow(max(rIn / max(r, rIn * 0.75), 0.1), 1.42);
    float spiralTwist = 3.25 * log(max(rNorm, 0.2));
    float ang = omega * uTime + spiralTwist + seedOffset;
    float ca = cos(ang);
    float sa = sin(ang);
    vec2 pRot = vec2(ca * relPos.x - sa * relPos.z, sa * relPos.x + ca * relPos.z);

    float invScale = 2.6 / max(rIn, 0.5);
    float f1 = fbm3Low(vec3(pRot * (0.42 * invScale), rNorm * 0.85 + uTime * 0.05 + seedOffset));
    float f2 = fbm2Fast(vec3(pRot * (1.15 * invScale), rNorm * 1.75 - uTime * 0.09 - seedOffset));
    float filaments = smoothstep(0.18, 0.86, f1 * 0.60 + f2 * 0.40);
    float streakContrast = mix(0.28, 1.65, filaments) * ringWave;

    vec3 tangent = normalize(vec3(relPos.z, 0.0, -relPos.x + 1e-6));
    float betaDisk = clamp(sqrt(0.5 * rs / max(r - rs, 0.08)), 0.0, 0.62);
    vec3 totalVel = tangent * betaDisk + bhOrbVel;
    float betaTot = min(length(totalVel), 0.74);
    float gamma = inversesqrt(max(1.0 - betaTot * betaTot, 0.06));
    float doppler = 1.0 / max(gamma * (1.0 + dot(totalVel, hitDir)), 0.22);
    float gravRedshift = sqrt(max(1.0 - rs / max(r, rs * 1.04), 0.02));
    float gShift = clamp(doppler * gravRedshift, 0.25, 2.35);

    float tempEmit = baseTemp * pow(rNorm, -0.64) * mix(0.86, 1.18, filaments);
    float tempObs = tempEmit * mix(1.0, gShift, 0.42);
    vec3 col = blackbodyColor(tempObs) * spectralTint;

    float beaming = pow(gShift, 2.45);
    float thermalLum = pow(rNorm, -1.35) * 1.65;
    float alpha = clamp(radialProfile * (0.42 + 0.54 * filaments), 0.0, 0.94);

    return vec4(col * thermalLum * streakContrast * beaming * brightness * radialProfile, alpha);
}

void integrateBinaryMiniDiskVolume(
    vec3 relPos,
    vec3 rayDir,
    vec3 bhOrbVel,
    float rs,
    float rIn,
    float rOut,
    float baseTemp,
    float rotSpeed,
    float brightness,
    vec3 spectralTint,
    float seedOffset,
    float stepLen,
    inout vec3 accumLight,
    inout float transmittance
) {
    float r = length(relPos.xz);
    float rPlunge = rIn * 0.80;
    if (r < rPlunge || r > rOut) return;

    float radialEnv = smoothstep(rPlunge, rIn * 1.18, r) * (1.0 - smoothstep(rOut * 0.54, rOut, r));
    if (radialEnv <= 0.001) return;

    float hScale = (0.11 + 0.040 * r) * mix(0.48, 1.0, radialEnv);
    float absY = abs(relPos.y);
    if (absY > hScale * 2.35) return;

    float yNorm = absY / hScale;
    float vertDensity = exp(-yNorm * yNorm * 1.70) * smoothstep(2.35, 0.35, yNorm);

    float rNorm = max(r / rIn, 0.88);
    float ang = rotSpeed * pow(max(rIn / max(r, rIn * 0.78), 0.1), 1.38) * uTime + 2.8 * log(max(rNorm, 0.2)) + seedOffset;
    float ca = cos(ang);
    float sa = sin(ang);
    vec2 pRot = vec2(ca * relPos.x - sa * relPos.z, sa * relPos.x + ca * relPos.z);
    float turb = noise3DFast(vec3(pRot * (1.8 / max(rIn, 0.5)), relPos.y * 2.8 + rNorm * 0.9 + seedOffset));
    float filaments = smoothstep(0.16, 0.88, turb);

    vec3 tangent = normalize(vec3(relPos.z, 0.0, -relPos.x + 1e-6));
    float betaDisk = clamp(sqrt(0.5 * rs / max(r - rs, 0.08)), 0.0, 0.62);
    vec3 totalVel = tangent * betaDisk + bhOrbVel;
    float betaTot = min(length(totalVel), 0.74);
    float gamma = inversesqrt(max(1.0 - betaTot * betaTot, 0.06));
    float doppler = 1.0 / max(gamma * (1.0 + dot(totalVel, rayDir)), 0.22);
    float gravRedshift = sqrt(max(1.0 - rs / max(r, rs * 1.04), 0.02));
    float gShift = clamp(doppler * gravRedshift, 0.25, 2.35);

    float invSqrtR = inversesqrt(rNorm);
    float tempObs = baseTemp * invSqrtR * mix(0.86, 1.16, filaments) * mix(1.0, gShift, 0.42);
    vec3 col = blackbodyColor(tempObs) * spectralTint;

    float beaming = pow(gShift, 2.25);
    float sigma = 0.44 * radialEnv * vertDensity * (0.45 + 0.75 * filaments);
    float stepAlpha = 1.0 - exp(-sigma * stepLen);

    vec3 volEmit = col * (invSqrtR * invSqrtR) * 1.55 * mix(0.35, 1.50, filaments) * beaming * brightness;
    accumLight += transmittance * volEmit * stepAlpha * 1.12;
    transmittance *= (1.0 - stepAlpha * 0.88);
}
#endif

// -----------------------------------------------------------------------------
// Two-Body Schwarzschild Geodesic Superposition (fast SFU inversesqrt)
// -----------------------------------------------------------------------------
vec3 singleBhAccel(vec3 relPos, vec3 vel, float rs) {
    vec3 h = cross(relPos, vel);
    float h2 = dot(h, h);
    float r2 = dot(relPos, relPos);
    float invR = inversesqrt(max(r2, 1e-5));
    float invR2 = invR * invR;
    return -1.5 * rs * h2 * relPos * (invR2 * invR2 * invR);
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
// Photorealistic Procedural Blueberry Material (Binary Event Horizon Easter Egg)
// -----------------------------------------------------------------------------
float berrySurfaceHeight(vec3 lp, out float innerMask, out float stemMask) {
    float polarSin = length(lp.xz);
    float phi = atan(lp.z, lp.x + 1e-6);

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

    stemMask = smoothstep(-0.82, -0.95, lp.y) * smoothstep(0.20, 0.04, polarSin);
    float stemDimple = -0.055 * stemMask;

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
    const float cosTilt = 0.8829476;
    const float sinTilt = 0.4694716;
    const float cosRoll = 0.9902681;
    const float sinRoll = 0.1391731;

    float spinAng = timeVal * 0.28 + phaseOffset;
    float cSpin = cos(spinAng);
    float sSpin = sin(spinAng);

    vec3 r1 = vec3(N.x, cosTilt * N.y + sinTilt * N.z, -sinTilt * N.y + cosTilt * N.z);
    vec3 r2 = vec3(cosRoll * r1.x - sinRoll * r1.y, sinRoll * r1.x + cosRoll * r1.y, r1.z);
    vec3 lp = normalize(vec3(cSpin * r2.x - sSpin * r2.z, r2.y, sSpin * r2.x + cSpin * r2.z));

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

    float skinVar = noise3DFast(lp * 3.4 + vec3(-1.8, 2.7, 0.6));
    vec3 skinColor = mix(vec3(0.030, 0.038, 0.110), vec3(0.080, 0.092, 0.220), skinVar);
    vec3 calyxColor = mix(vec3(0.052, 0.026, 0.042), vec3(0.088, 0.052, 0.058), skinVar);
    skinColor = mix(skinColor, calyxColor, clamp(innerMask * 0.92 + stemMask * 0.65, 0.0, 1.0));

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

    float glossMask = clamp(1.0 - bloomPatch * 0.82, 0.12, 1.0) * (1.0 - 0.85 * innerMask);
    float specPower = mix(10.0, 66.0, glossMask * glossMask);
    float specStrength = mix(0.055, 0.40, glossMask);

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

    float velvet = pow(max(1.0 - ndv, 0.0), 2.8) * bloomPatch;
    litColor += bloomTint * velvet * (0.22 * quietBoost + 0.12 * diskLightLevel) * cavityAO;

    return litColor / (vec3(1.0) + litColor * 0.24);
}

vec3 shadeHorizonBlueberrySurface(
    vec3 prevP,
    vec3 hitP,
    vec3 hitVel,
    vec3 bhCenter,
    float bhHitR,
    float timeVal,
    float phaseOffset,
    float diskLightLevel,
    vec3 diskLightTint
) {
    vec3 bA = prevP - bhCenter;
    vec3 bB = hitP - bhCenter;
    float hitR2 = bhHitR * bhHitR;
    for (int bi = 0; bi < 3; bi++) {
        vec3 bMid = 0.5 * (bA + bB);
        if (dot(bMid, bMid) <= hitR2) {
            bB = bMid;
        } else {
            bA = bMid;
        }
    }
    vec3 localHit = 0.5 * (bA + bB);
    vec3 berryN = normalize(localHit + vec3(1e-6, 0.0, 0.0));
    vec3 berryV = normalize(-hitVel + vec3(1e-6, 0.0, 0.0));

    vec3 surfaceCol = vec3(0.0);
    if (uBlueberryHint > 0.001 && uBlueberryMix < 0.999) {
        float ndvHint = max(dot(berryN, berryV), 0.0);
        float hintFresnel = pow(max(1.0 - ndvHint, 0.0), 2.4);
        float hintRipple = 0.65 + 0.35 * sin(berryN.y * 9.0 - timeVal * 11.0);
        surfaceCol = vec3(0.16, 0.24, 0.62) * (0.20 + 0.80 * hintFresnel) * hintRipple * uBlueberryHint * 0.58;
    }
    if (uBlueberryMix > 0.001) {
        vec3 berryCol = shadePhotorealisticBlueberry(
            berryN,
            berryV,
            timeVal,
            phaseOffset,
            diskLightLevel,
            diskLightTint
        );
        surfaceCol = mix(surfaceCol, berryCol, uBlueberryMix);
    }
    return surfaceCol;
}

void main() {
    float minDim = max(min(uResolution.x, uResolution.y), 1.0);
    vec2 screen = ((gl_FragCoord.xy - 0.5 * uResolution) / (0.5 * minDim)) * uTanHalfFov;

    vec3 rayDir = normalize(uCamForward + screen.x * uCamRight + screen.y * uCamUp);
    vec3 pos = uCamPos;
    vec3 vel = rayDir;
    vec3 prevDir = rayDir;

#if defined(BINARY_DANCE)
    float orbPhase = uTime * 0.44;
    float cp = cos(orbPhase);
    float sp = sin(orbPhase);
    vec3 radUnit = vec3(cp, 0.0, sp);
    vec3 tanUnit = vec3(-sp, 0.0, cp);

    const float rs1 = 0.88;
    const float rs2 = 0.50;
    vec3 p1 = radUnit * 2.60;
    vec3 p2 = -radUnit * 5.20;
    vec3 orbVel1 = tanUnit * 0.085;
    vec3 orbVel2 = -tanUnit * 0.170;

    const float rIn1 = 2.08;
    const float rOut1 = 4.20;
    const float rIn2 = 1.18;
    const float rOut2 = 2.68;
    const float escapeR = 23.0;

    vec3 accumLight = vec3(0.0);
    float transmittance = 1.0;
    bool hitHorizon = false;
    int hitWhichBh = 0;
    float minR1 = 1e5;
    float minR2 = 1e5;
    float totalDeflection = 0.0;
    int diskCrossings = 0;

    float startJitter = hash13(vec3(gl_FragCoord.xy, 1.37)) - 0.5;
    pos += vel * (startJitter * 0.18);

    vec3 accel = singleBhAccel(pos - p1, vel, rs1) + singleBhAccel(pos - p2, vel, rs2);
    vec3 stepPrevPos = pos;
    vec3 horizonPrevPos = pos;
    vec3 horizonPos = pos;
    vec3 horizonVel = vel;
    float berryHitScale = 1.015 + max(uBlueberryBounce, 0.0) * 0.85 +
                          uBlueberryHint * 0.014 * (0.5 + 0.5 * sin(uTime * 24.0));

    for (int i = 0; i < MAX_STEPS; i++) {
        if (i >= uMaxSteps) break;

        float rCenter2 = dot(pos, pos);
        float rCenter = rCenter2 * inversesqrt(max(rCenter2, 1e-6));
        float d1 = length(pos - p1);
        float d2 = length(pos - p2);
        minR1 = min(minR1, d1);
        minR2 = min(minR2, d2);
        if (d1 <= rs1 * berryHitScale) {
            horizonPrevPos = stepPrevPos;
            horizonPos = pos;
            horizonVel = vel;
            hitHorizon = true;
            hitWhichBh = 1;
            break;
        }
        if (d2 <= rs2 * berryHitScale) {
            horizonPrevPos = stepPrevPos;
            horizonPos = pos;
            horizonVel = vel;
            hitHorizon = true;
            hitWhichBh = 2;
            break;
        }
        if (rCenter > escapeR && dot(pos, vel) > 0.0) {
            break;
        }

        float nearestDist = max(min(d1 - rs1, d2 - rs2), 0.032);
        float farBoost = smoothstep(9.0, 22.0, rCenter);
        float baseStep = clamp(mix(0.074, 0.115, farBoost) * nearestDist, 0.032, mix(1.50, 2.6, farBoost));
        if (rCenter < 12.0) {
            float radialBlend = smoothstep(12.0, 9.5, rCenter);
            float diskMinStep = clamp(0.060 * nearestDist + 0.14, 0.16, 0.44);
            float yClearance = max(abs(pos.y) - 0.90, 0.0);
            float diskStep = max(diskMinStep, 0.38 * yClearance / max(abs(vel.y), 0.28));
            baseStep = mix(baseStep, min(baseStep, diskStep), radialBlend);
        }

        float invSpeed = inversesqrt(max(dot(vel, vel), 0.25));
        float dt = baseStep * invSpeed;

        vec3 prevPos = pos;
        vec3 prevVel = vel;
        stepPrevPos = prevPos;

        pos = prevPos + prevVel * dt + 0.5 * accel * (dt * dt);
        vec3 nextAccel = singleBhAccel(pos - p1, vel, rs1) + singleBhAccel(pos - p2, vel, rs2);
        vel = prevVel + 0.5 * (accel + nextAccel) * dt;
        accel = nextAccel;

        if (nearestDist < 5.5) {
            vec3 curDir = vel * inversesqrt(max(dot(vel, vel), 1e-6));
            totalDeflection += length(cross(prevDir, curDir));
            prevDir = curDir;
        }

        if ((prevPos.y > 0.0 && pos.y <= 0.0) || (prevPos.y < 0.0 && pos.y >= 0.0)) {
            float denom = abs(prevPos.y) + abs(pos.y);
            float tCross = denom > 1e-6 ? abs(prevPos.y) / denom : 0.5;
            vec3 hitPos = mix(prevPos, pos, tCross);
            vec3 hitDir = normalize(mix(prevVel, vel, tCross));
            float planeWeight = smoothstep(0.025, 0.24, abs(hitDir.y));

            if (planeWeight > 0.001) {
                vec3 rel1 = hitPos - p1;
                float d1xz = length(rel1.xz);
                if (d1xz >= rIn1 * 0.78 && d1xz <= rOut1) {
                    vec4 disk1 = sampleBinaryMiniDisk(
                        rel1, hitDir, orbVel1,
                        rs1, rIn1, rOut1,
                        3750.0, 0.95, 1.38,
                        vec3(1.18, 0.88, 0.56),
                        0.0
                    );
                    if (disk1.a > 0.001) {
                        float wrapBoost = diskCrossings == 0 ? 1.0 : (diskCrossings == 1 ? 1.18 : 1.36);
                        accumLight += transmittance * disk1.rgb * wrapBoost * planeWeight;
                        transmittance *= (1.0 - disk1.a * 0.86 * planeWeight);
                        diskCrossings++;
                    }
                }

                if (transmittance > 0.015) {
                    vec3 rel2 = hitPos - p2;
                    float d2xz = length(rel2.xz);
                    if (d2xz >= rIn2 * 0.78 && d2xz <= rOut2) {
                        vec4 disk2 = sampleBinaryMiniDisk(
                            rel2, hitDir, orbVel2,
                            rs2, rIn2, rOut2,
                            15200.0, 1.48, 1.52,
                            vec3(0.58, 0.96, 1.38),
                            3.7
                        );
                        if (disk2.a > 0.001) {
                            float wrapBoost = diskCrossings == 0 ? 1.0 : (diskCrossings == 1 ? 1.18 : 1.36);
                            accumLight += transmittance * disk2.rgb * wrapBoost * planeWeight;
                            transmittance *= (1.0 - disk2.a * 0.86 * planeWeight);
                            diskCrossings++;
                        }
                    }
                }

                if (transmittance < 0.015) {
                    transmittance = 0.0;
                    break;
                }
            }
        }

        // 3D Volumetric thick mini-disks (full edge-on visibility & mutual eclipse occlusion)
        if (abs(pos.y) < 0.95 && rCenter < 10.5) {
            vec3 midP = 0.5 * (prevPos + pos);
            vec3 volRayDir = vel * inversesqrt(max(dot(vel, vel), 1e-6));
            integrateBinaryMiniDiskVolume(
                midP - p1, volRayDir, orbVel1,
                rs1, rIn1, rOut1,
                3750.0, 0.95, 1.38,
                vec3(1.18, 0.88, 0.56), 0.0,
                baseStep, accumLight, transmittance
            );
            if (transmittance > 0.015) {
                integrateBinaryMiniDiskVolume(
                    midP - p2, volRayDir, orbVel2,
                    rs2, rIn2, rOut2,
                    15200.0, 1.48, 1.52,
                    vec3(0.58, 0.96, 1.38), 3.7,
                    baseStep, accumLight, transmittance
                );
            }
            if (transmittance < 0.015) {
                transmittance = 0.0;
                break;
            }
        }
    }

    if (!hitHorizon) {
        vec3 to1 = pos - p1;
        vec3 to2 = pos - p2;
        if (dot(to1, to1) < (2.40 * rs1 * rs1) && dot(to1, vel) <= 0.0) {
            horizonPrevPos = stepPrevPos;
            horizonPos = pos;
            horizonVel = vel;
            hitHorizon = true;
            hitWhichBh = 1;
        } else if (dot(to2, to2) < (2.40 * rs2 * rs2) && dot(to2, vel) <= 0.0) {
            horizonPrevPos = stepPrevPos;
            horizonPos = pos;
            horizonVel = vel;
            hitHorizon = true;
            hitWhichBh = 2;
        }
    }

    if (!hitHorizon) {
        float pr1 = exp(-abs(minR1 - 1.50 * rs1) * 16.5) * smoothstep(1.15, 2.9, totalDeflection);
        float pr2 = exp(-abs(minR2 - 1.50 * rs2) * 24.0) * smoothstep(1.15, 2.9, totalDeflection);
        accumLight += transmittance * vec3(1.30, 0.76, 0.34) * pr1 * 0.85;
        accumLight += transmittance * vec3(0.54, 0.88, 1.42) * pr2 * 0.95;

        if (transmittance > 0.002) {
            accumLight += transmittance * sampleBinarySky(normalize(vel), 0.75);
        }
    } else {
        if (uBlueberryMix > 0.001 || uBlueberryHint > 0.001) {
            vec3 bhCenter = (hitWhichBh == 2) ? p2 : p1;
            float bhHitR = ((hitWhichBh == 2) ? rs2 : rs1) * berryHitScale;
            float phaseOff = (hitWhichBh == 2) ? 2.15 : 0.0;
            vec3 diskTint = (hitWhichBh == 2) ? vec3(0.56, 0.88, 1.28) : vec3(1.22, 0.68, 0.28);
            accumLight += transmittance * shadeHorizonBlueberrySurface(
                horizonPrevPos,
                horizonPos,
                horizonVel,
                bhCenter,
                bhHitR,
                uTime,
                phaseOff,
                0.92,
                diskTint
            );
        }
        float rimGlow = smoothstep(2.4, 4.8, totalDeflection) * 0.28 * (1.0 - 0.50 * uBlueberryMix);
        vec3 rimCol = (hitWhichBh == 2) ? vec3(0.42, 0.80, 1.35) : vec3(1.25, 0.66, 0.26);
        accumLight += transmittance * rimCol * rimGlow;
    }

#else
    // Binary BH Inspiral -> Coalescence -> Ringdown + Quadrupole Gravity Wave
    float tCycle = uEventTime;
    bool merged = (tCycle >= MERGER_TIME);

    float inspiralTau = clamp(tCycle / MERGER_TIME, 0.0, 1.0);
    float oneMinusTau = max(1.0 - inspiralTau, 1e-4);
    float sep = merged ? 0.0 : (4.35 * pow(oneMinusTau, 0.34));
    float orbPhase = 24.5 * (1.0 - pow(oneMinusTau, 0.52));
    vec3 p1 = vec3(cos(orbPhase), 0.0, sin(orbPhase)) * sep;
    vec3 p2 = -p1;

    const float rs1 = 0.58;
    const float rs2 = 0.58;
    const float rsMerged = 1.08;
    const float escapeR = 32.0;

    float postTime = max(tCycle - MERGER_TIME, 0.0);
    float waveRadius = postTime * 5.4;
    float mergerBurstAmp = merged ? exp(-postTime * 0.24) * smoothstep(0.0, 0.25, postTime) : 0.0;
    float inspiralWaveAmp = merged ? 0.0 : (0.18 + 0.65 * inspiralTau * inspiralTau);

    vec3 accumLight = vec3(0.0);
    float transmittance = 1.0;
    bool hitHorizon = false;
    int hitWhichBh = 0;
    float minR1 = 1e5;
    float minR2 = 1e5;
    float minRMerged = 1e5;
    float totalDeflection = 0.0;

    vec3 accel = merged
        ? singleBhAccel(pos, vel, rsMerged)
        : (singleBhAccel(pos - p1, vel, rs1) + singleBhAccel(pos - p2, vel, rs2));
    vec3 stepPrevPos = pos;
    vec3 horizonPrevPos = pos;
    vec3 horizonPos = pos;
    vec3 horizonVel = vel;
    float berryHitScale = 1.015 + max(uBlueberryBounce, 0.0) * 0.85 +
                          uBlueberryHint * 0.014 * (0.5 + 0.5 * sin(uTime * 24.0));

    for (int i = 0; i < MAX_STEPS; i++) {
        if (i >= uMaxSteps) break;

        float rCenter2 = dot(pos, pos);
        float rCenter = rCenter2 * inversesqrt(max(rCenter2, 1e-6));
        float nearestDist = rCenter;

        if (!merged) {
            float d1 = length(pos - p1);
            float d2 = length(pos - p2);
            minR1 = min(minR1, d1);
            minR2 = min(minR2, d2);
            if (d1 <= rs1 * berryHitScale) {
                horizonPrevPos = stepPrevPos;
                horizonPos = pos;
                horizonVel = vel;
                hitHorizon = true;
                hitWhichBh = 1;
                break;
            }
            if (d2 <= rs2 * berryHitScale) {
                horizonPrevPos = stepPrevPos;
                horizonPos = pos;
                horizonVel = vel;
                hitHorizon = true;
                hitWhichBh = 2;
                break;
            }
            nearestDist = min(d1 - rs1, d2 - rs2);
        } else {
            minRMerged = min(minRMerged, rCenter);
            if (rCenter <= rsMerged * berryHitScale) {
                horizonPrevPos = stepPrevPos;
                horizonPos = pos;
                horizonVel = vel;
                hitHorizon = true;
                hitWhichBh = 0;
                break;
            }
            nearestDist = rCenter - rsMerged;
        }

        if (rCenter > escapeR && dot(pos, vel) > 0.0) {
            break;
        }

        float farBoost = smoothstep(10.0, 26.0, rCenter);
        float baseStep = clamp(mix(0.072, 0.115, farBoost) * max(nearestDist, 0.032), 0.032, mix(1.55, 2.7, farBoost));
        if (rCenter < 17.5) {
            float radialBlend = smoothstep(17.5, 14.5, rCenter);
            float diskMinStep = clamp(0.058 * rCenter, 0.22, 0.54);
            float yClearance = max(abs(pos.y) - 0.55, 0.0);
            float diskStep = max(diskMinStep, 0.38 * yClearance / max(abs(vel.y), 0.28));
            baseStep = mix(baseStep, min(baseStep, diskStep), radialBlend);
        }

        float invSpeed = inversesqrt(max(dot(vel, vel), 0.25));
        float dt = baseStep * invSpeed;

        vec3 prevPos = pos;
        vec3 prevVel = vel;
        stepPrevPos = prevPos;

        pos = prevPos + prevVel * dt + 0.5 * accel * (dt * dt);
        vec3 nextAccel = merged
            ? singleBhAccel(pos, vel, rsMerged)
            : (singleBhAccel(pos - p1, vel, rs1) + singleBhAccel(pos - p2, vel, rs2));
        vel = prevVel + 0.5 * (accel + nextAccel) * dt;
        accel = nextAccel;

        if (nearestDist < 5.5) {
            vec3 curDir = vel * inversesqrt(max(dot(vel, vel), 1e-6));
            totalDeflection += length(cross(prevDir, curDir));
            prevDir = curDir;
        }

        if (merged && mergerBurstAmp > 0.01) {
            float rMid2 = dot(pos, pos);
            float rMid = rMid2 * inversesqrt(max(rMid2, 1e-6));
            if (abs(rMid - waveRadius) < 7.5 && rMid > 2.2) {
                float shellDist = rMid - waveRadius;
                float envelope = exp(-shellDist * shellDist * 0.14) * mergerBurstAmp;
                float az = atan(pos.z, pos.x + 1e-6);
                float ripple = sin(shellDist * 2.5 - 2.0 * az) * envelope;

                vec3 radDir = pos / max(rMid, 1e-4);
                vec3 tangDir = normalize(vec3(-radDir.z, 0.15 * radDir.y, radDir.x + 1e-5));
                vel += tangDir * (ripple * 0.036 * baseStep);
            }
        }

        if ((prevPos.y > 0.0 && pos.y <= 0.0) || (prevPos.y < 0.0 && pos.y >= 0.0)) {
            float denom = abs(prevPos.y) + abs(pos.y);
            float tCross = denom > 1e-6 ? abs(prevPos.y) / denom : 0.5;
            vec3 hitPos = mix(prevPos, pos, tCross);
            float rHit = length(hitPos.xz);
            float azHit = atan(hitPos.z, hitPos.x + 1e-6);

            if (rHit > 2.6 && rHit < 14.5) {
                float outerRing = smoothstep(3.8, 6.2, rHit) * (1.0 - smoothstep(8.2, 14.5, rHit));
                float spiralPhase = azHit * 2.0 - 2.0 * orbPhase + log(max(rHit, 1.0)) * 3.8;
                float cArm = 0.5 + 0.5 * cos(spiralPhase);
                float arms = 0.35 + 0.65 * (cArm * cArm);
                float turb = fbm3Low(vec3(hitPos.xz * 0.42, uTime * 0.06));
                float gasLum = outerRing * arms * smoothstep(0.28, 0.85, turb) * 0.38;
                vec3 gasCol = blackbodyColor(mix(4800.0, 2200.0, clamp((rHit - 4.0) / 10.0, 0.0, 1.0)));
                accumLight += transmittance * gasCol * gasLum;
                transmittance *= (1.0 - clamp(gasLum * 0.35, 0.0, 0.45));
            }

            if (uGwOverlayBlend > 0.01 && rHit > 2.4 && rHit < 30.0) {
                float waveVis = 0.0;
                if (!merged) {
                    float kWave = 1.05 + 0.9 * inspiralTau;
                    float spiralWave = cos(2.0 * (azHit - orbPhase) + rHit * kWave);
                    float sPos = max(spiralWave, 0.0);
                    float s2 = sPos * sPos;
                    float crest = s2 * s2 * sPos;
                    float rAtten = smoothstep(2.6, 5.2, rHit) * (1.0 - smoothstep(14.0, 29.0, rHit)) * (4.5 / max(rHit, 3.0));
                    waveVis = crest * rAtten * inspiralWaveAmp * 0.48;
                } else if (mergerBurstAmp > 0.01) {
                    float sd = rHit - waveRadius;
                    float env = exp(-sd * sd * 0.12) * mergerBurstAmp;
                    float cR = 0.5 + 0.5 * cos(sd * 2.6 - 2.0 * azHit);
                    float cR2 = cR * cR;
                    waveVis = (cR2 * cR2) * env * (7.0 / max(rHit, 3.5)) * 1.15;
                }
                accumLight += transmittance * vec3(0.36, 0.72, 1.25) * waveVis * uGwOverlayBlend;
            }
        }
    }

    if (!hitHorizon) {
        if (merged) {
            if (dot(pos, pos) < (2.40 * rsMerged * rsMerged) && dot(pos, vel) <= 0.0) {
                horizonPrevPos = stepPrevPos;
                horizonPos = pos;
                horizonVel = vel;
                hitHorizon = true;
                hitWhichBh = 0;
            }
        } else {
            vec3 to1 = pos - p1;
            vec3 to2 = pos - p2;
            if (dot(to1, to1) < (2.40 * rs1 * rs1) && dot(to1, vel) <= 0.0) {
                horizonPrevPos = stepPrevPos;
                horizonPos = pos;
                horizonVel = vel;
                hitHorizon = true;
                hitWhichBh = 1;
            } else if (dot(to2, to2) < (2.40 * rs2 * rs2) && dot(to2, vel) <= 0.0) {
                horizonPrevPos = stepPrevPos;
                horizonPos = pos;
                horizonVel = vel;
                hitHorizon = true;
                hitWhichBh = 2;
            }
        }
    }

    if (!hitHorizon) {
        if (!merged) {
            float pr1 = exp(-abs(minR1 - 1.52 * rs1) * 20.0);
            float pr2 = exp(-abs(minR2 - 1.52 * rs2) * 20.0);
            float ringFactor = (pr1 + pr2) * smoothstep(1.15, 2.8, totalDeflection);
            accumLight += transmittance * blackbodyColor(5600.0) * ringFactor * 0.68;
        } else {
            float ringBoost = 0.65 + 0.95 * exp(-postTime * 1.4);
            float prM = exp(-abs(minRMerged - 1.52 * rsMerged) * 14.5) * smoothstep(1.25, 3.0, totalDeflection);
            accumLight += transmittance * blackbodyColor(6400.0) * prM * ringBoost;
        }

        if (transmittance > 0.002) {
            accumLight += transmittance * sampleBinarySky(normalize(vel), 1.10);
        }
    } else {
        if (uBlueberryMix > 0.001 || uBlueberryHint > 0.001) {
            vec3 bhCenter = merged ? vec3(0.0) : ((hitWhichBh == 2) ? p2 : p1);
            float bhHitR = (merged ? rsMerged : ((hitWhichBh == 2) ? rs2 : rs1)) * berryHitScale;
            float phaseOff = merged ? 0.60 : ((hitWhichBh == 2) ? 2.40 : 0.0);
            accumLight += transmittance * shadeHorizonBlueberrySurface(
                horizonPrevPos,
                horizonPos,
                horizonVel,
                bhCenter,
                bhHitR,
                uTime,
                phaseOff,
                0.28,
                vec3(1.06, 0.64, 0.36)
            );
        }
        float rimGlow = smoothstep(2.4, 4.8, totalDeflection) * 0.25 * (1.0 - 0.50 * uBlueberryMix);
        accumLight += transmittance * blackbodyColor(5400.0) * rimGlow;
    }
#endif

    if (uOutputToneMapped == 1) {
        vec3 mapped = acesToneMap(max(accumLight, vec3(0.0)) * uExposure);
        mapped = pow(max(mapped, vec3(1e-6)), vec3(1.0 / 2.2));
        float dither = (hash13(vec3(gl_FragCoord.xy, fract(uTime) * 60.0)) - 0.5) / 255.0;
        fragColor = vec4(clamp(mapped + dither, 0.0, 1.0), 1.0);
    } else {
        fragColor = vec4(clamp(accumLight, vec3(0.0), vec3(32.0)), 1.0);
    }
}
