package com.example.core

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.SystemClock
import com.example.R
import com.example.config.BinaryMode
import com.example.config.BlackHoleParams
import com.example.config.CompanionStarType
import com.example.config.JetActivityMode
import com.example.config.LensBackgroundType
import com.example.config.QualityMode
import com.example.config.SimulationConfig
import com.example.config.SimulationPresetId
import com.example.config.TimeSpeedMode
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Snapshot of live renderer performance, mode state, and camera metrics surfaced to the hidden debug panel.
 */
data class RenderTelemetry(
    val fps: Float = 60f,
    val frameTimeMs: Float = 16.6f,
    val renderWidth: Int = 0,
    val renderHeight: Int = 0,
    val renderScale: Float = 0.72f,
    val maxSteps: Int = 108,
    val isHdrFloatActive: Boolean = false,
    val qualityMode: QualityMode = QualityMode.AUTO,
    val activeTierLabel: String = "MED",
    val cameraDistance: Float = 18.5f,
    val azimuthDeg: Float = 0f,
    val elevationDeg: Float = 13.5f,
    val isAutoOrbiting: Boolean = false,
    val activePresetCodeName: String = "SGR A*",
    val timeSpeedMultiplier: Float = 1.0f,
)

private enum class ShaderVariant {
    SGR_A,
    M87_JET,
    XRAY_BINARY,
    GRAV_LENS,
    TDE,
    BINARY_MERGER,
    BINARY_DANCE,
}

private data class SceneProgramHandle(
    val programId: Int,
    val uResolution: Int,
    val uCamPos: Int,
    val uCamForward: Int,
    val uCamRight: Int,
    val uCamUp: Int,
    val uTanHalfFov: Int,
    val uTime: Int,
    val uEventTime: Int,
    val uMaxSteps: Int,
    val uOutputToneMapped: Int,
    val uExposure: Int,
    val uDiskInner: Int,
    val uDiskOuter: Int,
    val uDiskBaseTemp: Int,
    val uDiskRotSpeed: Int,
    val uBeamingPower: Int,
    val uDiskBrightness: Int,
    val uDiskDustAbsorption: Int,
    val uJetPower: Int,
    val uJetBaseRadius: Int,
    val uJetCollimation: Int,
    val uJetLength: Int,
    val uJetHelixTwist: Int,
    val uJetFlowSpeed: Int,
    val uCompanionBlend: Int,
    val uLensBgBlend: Int,
    val uGwOverlayBlend: Int,
    val uThrownStarCount: Int,
    val uThrownStarPosRad: Int,
    val uThrownStarVelStretch: Int,
    val uThrownStarMidTail: Int,
    val uThrownStarEndTail: Int,
    val uThrownStarGlobalBound: Int,
    val uNoiseTex: Int,
    val uBlackbodyLut: Int,
    val uSkyCube: Int,
    val uSkyCubeAlt: Int,
    val uBlueberryMix: Int,
    val uBlueberryHint: Int,
    val uBlueberryBounce: Int,
)

/**
 * OpenGL ES 3.0 Multi-Pass HDR Raymarching Renderer with Compile-Time Shader Specialization.
 *
 * Performance Architecture:
 * - Compiles lean, dedicated per-preset GLSL ES 3.00 shaders on demand (eliminating mobile GPU
 *   register spilling and restoring high warp occupancy across Adreno / Mali GPUs).
 * - Full RGBA16F HDR + Separable Bright-Pass Bloom + ACES Filmic on MED / HIGH tiers.
 * - Ultra-fast single-pass direct ACES tone mapping on LOW tier (skipping 3 fullscreen bloom passes).
 * - Clean GPU resource disposal on surface teardown for zero leaks across Home <-> Simulator navigation.
 */
class BlackHoleRenderer(
    private val context: Context,
    private val camera: KidSafeCamera,
    initialPreset: BlackHoleParams = SimulationConfig.PRESET_SGR_A_STAR,
    private val onTelemetryUpdate: (RenderTelemetry) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile
    private var requestedQualityMode: QualityMode = QualityMode.AUTO

    @Volatile
    private var targetParams: BlackHoleParams = initialPreset

    @Volatile
    private var requestedJetActivity: JetActivityMode = JetActivityMode.ACTIVE

    @Volatile
    private var requestedCompanionType: CompanionStarType = CompanionStarType.BLUE_SUPERGIANT

    @Volatile
    private var requestedLensBg: LensBackgroundType = LensBackgroundType.SPIRAL_GALAXY

    @Volatile
    private var requestedGwOverlay: Boolean = true

    @Volatile
    private var requestedBinaryMode: BinaryMode = BinaryMode.MERGER

    @Volatile
    private var requestedTimeSpeed: TimeSpeedMode = TimeSpeedMode.NORMAL

    @Volatile
    private var requestedReplayToken: Int = 0

    @Volatile
    private var requestedBlueberryMode: Boolean = false

    @Volatile
    private var pendingBlueberryHintLevel: Float = 0f

    @Volatile
    private var pendingBlueberryHintSeq: Int = 0

    private val throwStarSystem = ThrowStarSystem()
    private var lastCameraAzimuthRad: Float = initialPreset.cameraLimits.defaultAzimuthRad

    // Smoothly interpolated live uniforms (GL thread only)
    private var lastAppliedPresetId: SimulationPresetId = initialPreset.presetId
    private var lastAppliedReplayToken: Int = 0
    private var curJetPower: Float = if (initialPreset.jetEnabled) initialPreset.jetActiveIntensity else 0f
    private var curCompanionBlend: Float = 0f
    private var curLensBgBlend: Float = 0f
    private var curGwOverlayBlend: Float = 1f

    // Blueberry easter-egg smooth 0.5s easing, elastic bounce & 0.4s hint decay (GL thread only)
    private var lastAppliedBlueberryMode: Boolean = false
    private var lastConsumedBlueberryHintSeq: Int = 0
    private var blueberryStartMix: Float = 0f
    private var blueberryTargetMix: Float = 0f
    private var blueberryTransitionElapsedSec: Float = 1f
    private var blueberryBounceElapsedSec: Float = 10f
    private var blueberryBounceSign: Float = 1f
    private var curBlueberryMix: Float = 0f
    private var curBlueberryHint: Float = 0f
    private var curBlueberryBounce: Float = 0f

    private var surfaceWidth: Int = 1
    private var surfaceHeight: Int = 1
    private val dprCapScale: Float = run {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        min(1f, SimulationConfig.MAX_EFFECTIVE_DPR / density)
    }

    // Raw shader source cache (loaded once from res/raw)
    private var quadVertSource: String? = null
    private var raymarchFragSource: String? = null
    private var binaryFragSource: String? = null

    // GL Programs, LUT/Skybox Textures & Empty VAO (GL thread only)
    private var emptyVaoId: Int = 0
    private val scenePrograms = HashMap<ShaderVariant, SceneProgramHandle>()
    private var bloomProgram: Int = 0
    private var compositeProgram: Int = 0
    private var skyBakeProgram: Int = 0
    private var noise3dTexId: Int = 0
    private var blackbodyLutTexId: Int = 0
    private var skyCubeStandardId: Int = 0
    private var skyCubeMilkyWayId: Int = 0
    private var baseResourcesReady: Boolean = false

    // Cached uniform locations: Bloom & Composite
    private var uBloomSourceTex = -1
    private var uBloomTexelDir = -1
    private var uBloomExtractBright = -1
    private var uBloomThreshold = -1
    private var uBloomSoftKnee = -1
    private var uCompSceneTex = -1
    private var uCompBloomTex = -1
    private var uCompExposure = -1
    private var uCompBloomStrength = -1
    private var uCompTime = -1

    // Offscreen FBOs
    private var sceneFbo: GlUtils.FramebufferTarget? = null
    private var bloomFboA: GlUtils.FramebufferTarget? = null
    private var bloomFboB: GlUtils.FramebufferTarget? = null
    private var hdrFloatSupported: Boolean = false

    // Adaptive quality state (0=LOW, 1=MED, 2=HIGH)
    private var currentTierIndex: Int = 1
    private var allocatedScale: Float = -1f
    private var allocatedWantHdr: Boolean = true
    private var lowFpsAccumSec: Float = 0f
    private var highFpsAccumSec: Float = 0f

    // Deferred initialization flags so Frame 0 commits immediately
    private var framebuffersDirty: Boolean = true
    private var warmupFramesRendered: Int = 0

    // Timing & telemetry
    private var lastFrameNanos: Long = 0L
    private var simTimeSec: Float = 0f
    private var eventTimeSec: Float = 0f
    private var smoothedFrameMs: Float = 16.6f
    private var lastTelemetryReportMs: Long = 0L

    fun setQualityMode(mode: QualityMode) {
        requestedQualityMode = mode
    }

    fun setPreset(presetId: SimulationPresetId) {
        targetParams = SimulationConfig.presetFor(presetId)
    }

    fun setJetActivityMode(mode: JetActivityMode) {
        requestedJetActivity = mode
    }

    fun setCompanionStarType(type: CompanionStarType) {
        requestedCompanionType = type
    }

    fun setLensBackgroundType(type: LensBackgroundType) {
        requestedLensBg = type
    }

    fun setGwOverlayEnabled(enabled: Boolean) {
        requestedGwOverlay = enabled
    }

    fun setBinaryMode(mode: BinaryMode) {
        requestedBinaryMode = mode
    }

    fun setTimeSpeedMode(mode: TimeSpeedMode) {
        requestedTimeSpeed = mode
    }

    fun setReplayToken(token: Int) {
        requestedReplayToken = token
    }

    fun launchThrownStar() {
        throwStarSystem.launchStar(lastCameraAzimuthRad)
    }

    fun setBlueberryMode(enabled: Boolean) {
        requestedBlueberryMode = enabled
    }

    fun triggerBlueberryHint(hintLevel: Float) {
        pendingBlueberryHintLevel = hintLevel.coerceIn(0f, 1f)
        pendingBlueberryHintSeq++
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.008f, 0.012f, 0.024f, 1.0f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)

        emptyVaoId = 0
        scenePrograms.clear()
        bloomProgram = 0
        compositeProgram = 0
        skyBakeProgram = 0
        noise3dTexId = 0
        blackbodyLutTexId = 0
        skyCubeStandardId = 0
        skyCubeMilkyWayId = 0
        sceneFbo = null
        bloomFboA = null
        bloomFboB = null
        allocatedScale = -1f
        allocatedWantHdr = true
        baseResourcesReady = false
        framebuffersDirty = true
        warmupFramesRendered = 0
        lastFrameNanos = SystemClock.elapsedRealtimeNanos()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        framebuffersDirty = true
        if (!baseResourcesReady) {
            warmupFramesRendered = 0
        }
    }

    /** Releases all GL programs, VAO, and FBOs cleanly on EGL teardown (zero GPU leaks). */
    fun onSurfaceDestroyed() {
        GlUtils.deleteFramebuffer(sceneFbo)
        GlUtils.deleteFramebuffer(bloomFboA)
        GlUtils.deleteFramebuffer(bloomFboB)
        sceneFbo = null
        bloomFboA = null
        bloomFboB = null
        for (handle in scenePrograms.values) {
            if (handle.programId != 0) {
                GLES30.glDeleteProgram(handle.programId)
            }
        }
        scenePrograms.clear()
        if (bloomProgram != 0) {
            GLES30.glDeleteProgram(bloomProgram)
            bloomProgram = 0
        }
        if (compositeProgram != 0) {
            GLES30.glDeleteProgram(compositeProgram)
            compositeProgram = 0
        }
        if (skyBakeProgram != 0) {
            GLES30.glDeleteProgram(skyBakeProgram)
            skyBakeProgram = 0
        }
        GlUtils.deleteTexture(noise3dTexId)
        GlUtils.deleteTexture(blackbodyLutTexId)
        GlUtils.deleteTexture(skyCubeStandardId)
        GlUtils.deleteTexture(skyCubeMilkyWayId)
        noise3dTexId = 0
        blackbodyLutTexId = 0
        skyCubeStandardId = 0
        skyCubeMilkyWayId = 0
        if (emptyVaoId != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(emptyVaoId), 0)
            emptyVaoId = 0
        }
        baseResourcesReady = false
        framebuffersDirty = true
        allocatedScale = -1f
        allocatedWantHdr = true
    }

    private fun ensureBaseResourcesInitialized() {
        if (baseResourcesReady) return

        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        emptyVaoId = vaoIds[0]

        val qv = quadVertSource ?: GlUtils.loadRawShader(context, R.raw.fullscreen_quad).also { quadVertSource = it }
        if (raymarchFragSource == null) {
            raymarchFragSource = GlUtils.loadRawShader(context, R.raw.blackhole_raymarch)
        }
        if (binaryFragSource == null) {
            binaryFragSource = GlUtils.loadRawShader(context, R.raw.binary_merger)
        }

        val bloomFrag = GlUtils.loadRawShader(context, R.raw.bloom_blur)
        val compositeFrag = GlUtils.loadRawShader(context, R.raw.composite)
        val skyBakeFrag = GlUtils.loadRawShader(context, R.raw.sky_bake)

        bloomProgram = GlUtils.buildProgram(qv, bloomFrag)
        compositeProgram = GlUtils.buildProgram(qv, compositeFrag)
        skyBakeProgram = GlUtils.buildProgram(qv, skyBakeFrag)

        // Generate L2-cached 3D noise texture, 1D blackbody LUT, and pre-baked deep-space cubemap
        noise3dTexId = GlUtils.createNoise3DTexture(32)
        blackbodyLutTexId = GlUtils.createBlackbodyLutTexture(256)
        skyCubeStandardId = GlUtils.bakeSkyCubemap(skyBakeProgram, emptyVaoId, faceSize = 512, skyVariant = 0)

        if (bloomProgram != 0) {
            uBloomSourceTex = GLES30.glGetUniformLocation(bloomProgram, "uSourceTex")
            uBloomTexelDir = GLES30.glGetUniformLocation(bloomProgram, "uTexelDirection")
            uBloomExtractBright = GLES30.glGetUniformLocation(bloomProgram, "uExtractBright")
            uBloomThreshold = GLES30.glGetUniformLocation(bloomProgram, "uThreshold")
            uBloomSoftKnee = GLES30.glGetUniformLocation(bloomProgram, "uSoftKnee")
        }
        if (compositeProgram != 0) {
            uCompSceneTex = GLES30.glGetUniformLocation(compositeProgram, "uSceneTex")
            uCompBloomTex = GLES30.glGetUniformLocation(compositeProgram, "uBloomTex")
            uCompExposure = GLES30.glGetUniformLocation(compositeProgram, "uExposure")
            uCompBloomStrength = GLES30.glGetUniformLocation(compositeProgram, "uBloomStrength")
            uCompTime = GLES30.glGetUniformLocation(compositeProgram, "uTime")
        }

        baseResourcesReady = true
        framebuffersDirty = true
        lastFrameNanos = SystemClock.elapsedRealtimeNanos()
    }

    private fun getOrCompileSceneProgram(variant: ShaderVariant): SceneProgramHandle? {
        scenePrograms[variant]?.let { return it }

        val qv = quadVertSource ?: return null
        val fragSource = when (variant) {
            ShaderVariant.SGR_A -> GlUtils.injectDefines(raymarchFragSource ?: return null, "MODE_SGR_A")
            ShaderVariant.M87_JET -> GlUtils.injectDefines(raymarchFragSource ?: return null, "MODE_M87_JET")
            ShaderVariant.XRAY_BINARY -> GlUtils.injectDefines(raymarchFragSource ?: return null, "MODE_XRAY_BINARY")
            ShaderVariant.GRAV_LENS -> GlUtils.injectDefines(raymarchFragSource ?: return null, "MODE_GRAV_LENS")
            ShaderVariant.TDE -> GlUtils.injectDefines(raymarchFragSource ?: return null, "MODE_TDE")
            ShaderVariant.BINARY_MERGER -> binaryFragSource ?: return null
            ShaderVariant.BINARY_DANCE -> GlUtils.injectDefines(binaryFragSource ?: return null, "BINARY_DANCE")
        }

        val pid = GlUtils.buildProgram(qv, fragSource)
        if (pid == 0) return null

        val handle = SceneProgramHandle(
            programId = pid,
            uResolution = GLES30.glGetUniformLocation(pid, "uResolution"),
            uCamPos = GLES30.glGetUniformLocation(pid, "uCamPos"),
            uCamForward = GLES30.glGetUniformLocation(pid, "uCamForward"),
            uCamRight = GLES30.glGetUniformLocation(pid, "uCamRight"),
            uCamUp = GLES30.glGetUniformLocation(pid, "uCamUp"),
            uTanHalfFov = GLES30.glGetUniformLocation(pid, "uTanHalfFov"),
            uTime = GLES30.glGetUniformLocation(pid, "uTime"),
            uEventTime = GLES30.glGetUniformLocation(pid, "uEventTime"),
            uMaxSteps = GLES30.glGetUniformLocation(pid, "uMaxSteps"),
            uOutputToneMapped = GLES30.glGetUniformLocation(pid, "uOutputToneMapped"),
            uExposure = GLES30.glGetUniformLocation(pid, "uExposure"),
            uDiskInner = GLES30.glGetUniformLocation(pid, "uDiskInnerRadius"),
            uDiskOuter = GLES30.glGetUniformLocation(pid, "uDiskOuterRadius"),
            uDiskBaseTemp = GLES30.glGetUniformLocation(pid, "uDiskBaseTemp"),
            uDiskRotSpeed = GLES30.glGetUniformLocation(pid, "uDiskRotationSpeed"),
            uBeamingPower = GLES30.glGetUniformLocation(pid, "uBeamingPower"),
            uDiskBrightness = GLES30.glGetUniformLocation(pid, "uDiskBrightness"),
            uDiskDustAbsorption = GLES30.glGetUniformLocation(pid, "uDiskDustAbsorption"),
            uJetPower = GLES30.glGetUniformLocation(pid, "uJetPower"),
            uJetBaseRadius = GLES30.glGetUniformLocation(pid, "uJetBaseRadius"),
            uJetCollimation = GLES30.glGetUniformLocation(pid, "uJetCollimation"),
            uJetLength = GLES30.glGetUniformLocation(pid, "uJetLength"),
            uJetHelixTwist = GLES30.glGetUniformLocation(pid, "uJetHelixTwist"),
            uJetFlowSpeed = GLES30.glGetUniformLocation(pid, "uJetFlowSpeed"),
            uCompanionBlend = GLES30.glGetUniformLocation(pid, "uCompanionBlend"),
            uLensBgBlend = GLES30.glGetUniformLocation(pid, "uLensBgBlend"),
            uGwOverlayBlend = GLES30.glGetUniformLocation(pid, "uGwOverlayBlend"),
            uThrownStarCount = GLES30.glGetUniformLocation(pid, "uThrownStarCount"),
            uThrownStarPosRad = GLES30.glGetUniformLocation(pid, "uThrownStarPosRad"),
            uThrownStarVelStretch = GLES30.glGetUniformLocation(pid, "uThrownStarVelStretch"),
            uThrownStarMidTail = GLES30.glGetUniformLocation(pid, "uThrownStarMidTail"),
            uThrownStarEndTail = GLES30.glGetUniformLocation(pid, "uThrownStarEndTail"),
            uThrownStarGlobalBound = GLES30.glGetUniformLocation(pid, "uThrownStarGlobalBound"),
            uNoiseTex = GLES30.glGetUniformLocation(pid, "uNoiseTex"),
            uBlackbodyLut = GLES30.glGetUniformLocation(pid, "uBlackbodyLut"),
            uSkyCube = GLES30.glGetUniformLocation(pid, "uSkyCube"),
            uSkyCubeAlt = GLES30.glGetUniformLocation(pid, "uSkyCubeAlt"),
            uBlueberryMix = GLES30.glGetUniformLocation(pid, "uBlueberryMix"),
            uBlueberryHint = GLES30.glGetUniformLocation(pid, "uBlueberryHint"),
            uBlueberryBounce = GLES30.glGetUniformLocation(pid, "uBlueberryBounce"),
        )
        scenePrograms[variant] = handle
        // Reset frame timestamp so shader compilation pause does not skew adaptive FPS tier
        lastFrameNanos = SystemClock.elapsedRealtimeNanos()
        return handle
    }

    override fun onDrawFrame(gl: GL10?) {
        if (warmupFramesRendered == 0) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            warmupFramesRendered = 1
            return
        }

        if (!baseResourcesReady) {
            ensureBaseResourcesInitialized()
        }

        val nowNanos = SystemClock.elapsedRealtimeNanos()
        val rawDt = if (lastFrameNanos == 0L) 1f / 60f else (nowNanos - lastFrameNanos) * 1e-9f
        lastFrameNanos = nowNanos

        val realDt = rawDt.coerceIn(0.001f, 0.1f)
        val speedMul = requestedTimeSpeed.multiplier
        val simDt = realDt * speedMul
        simTimeSec += simDt

        val params = targetParams
        if (params.presetId != lastAppliedPresetId || requestedReplayToken != lastAppliedReplayToken) {
            if (params.presetId != lastAppliedPresetId) {
                throwStarSystem.clear()
                requestedBlueberryMode = false
                lastAppliedBlueberryMode = false
                blueberryStartMix = 0f
                blueberryTargetMix = 0f
                blueberryTransitionElapsedSec = 1f
                blueberryBounceElapsedSec = 10f
                curBlueberryMix = 0f
                curBlueberryHint = 0f
                curBlueberryBounce = 0f
            }
            lastAppliedPresetId = params.presetId
            lastAppliedReplayToken = requestedReplayToken
            eventTimeSec = 0f
            curJetPower = if (params.jetEnabled) {
                if (requestedJetActivity == JetActivityMode.ACTIVE) params.jetActiveIntensity else params.jetQuietIntensity
            } else {
                0f
            }
        } else {
            eventTimeSec += simDt
            if (params.presetId == SimulationPresetId.BINARY_MERGER && eventTimeSec > BINARY_LOOP_SEC) {
                eventTimeSec = 0f
            } else if (params.presetId == SimulationPresetId.TIDAL_DISRUPTION && eventTimeSec > TDE_LOOP_SEC) {
                eventTimeSec = 0f
            }
        }

        if (warmupFramesRendered > 1) {
            val frameMs = (rawDt * 1000f).coerceIn(2f, 250f)
            smoothedFrameMs = smoothedFrameMs * 0.90f + frameMs * 0.10f
        } else {
            warmupFramesRendered = 2
        }
        val currentFps = 1000f / max(smoothedFrameMs, 1f)

        val uiBlend = 1f - exp(-2.8f * realDt)
        val targetJet = if (!params.jetEnabled) {
            0f
        } else if (requestedJetActivity == JetActivityMode.ACTIVE) {
            params.jetActiveIntensity
        } else {
            params.jetQuietIntensity
        }
        curJetPower += (targetJet - curJetPower) * uiBlend

        val targetComp = if (requestedCompanionType == CompanionStarType.RED_GIANT) 1f else 0f
        curCompanionBlend += (targetComp - curCompanionBlend) * uiBlend

        val targetLensBg = if (requestedLensBg == LensBackgroundType.MILKY_WAY_CORE) 1f else 0f
        curLensBgBlend += (targetLensBg - curLensBgBlend) * uiBlend

        val targetGw = if (requestedGwOverlay) 1f else 0f
        curGwOverlayBlend += (targetGw - curGwOverlayBlend) * uiBlend

        // Blueberry easter-egg smooth 0.5s eased mix, gentle post-transform bounce & 0.4s hint decay
        val wantBlueberry = requestedBlueberryMode
        if (wantBlueberry != lastAppliedBlueberryMode) {
            lastAppliedBlueberryMode = wantBlueberry
            blueberryStartMix = curBlueberryMix
            blueberryTargetMix = if (wantBlueberry) 1f else 0f
            blueberryTransitionElapsedSec = 0f
            blueberryBounceElapsedSec = 0f
            blueberryBounceSign = if (wantBlueberry) 1f else -0.60f
            curBlueberryHint = 0f
        }
        if (blueberryTransitionElapsedSec < BLUEBERRY_TRANSITION_SEC) {
            blueberryTransitionElapsedSec = min(blueberryTransitionElapsedSec + realDt, BLUEBERRY_TRANSITION_SEC)
            val t = (blueberryTransitionElapsedSec / BLUEBERRY_TRANSITION_SEC).coerceIn(0f, 1f)
            val eased = t * t * (3f - 2f * t)
            curBlueberryMix = blueberryStartMix + (blueberryTargetMix - blueberryStartMix) * eased
        } else {
            curBlueberryMix = blueberryTargetMix
        }
        if (blueberryBounceElapsedSec < BLUEBERRY_BOUNCE_WINDOW_SEC) {
            blueberryBounceElapsedSec += realDt
            val rampT = ((blueberryBounceElapsedSec - 0.14f) / 0.14f).coerceIn(0f, 1f)
            val ramp = rampT * rampT * (3f - 2f * rampT)
            val bPhase = (blueberryBounceElapsedSec - 0.16f).coerceAtLeast(0f)
            curBlueberryBounce = sin(bPhase * 15.5f) * exp(-bPhase * 6.0f) * ramp * blueberryBounceSign * 0.046f
        } else {
            curBlueberryBounce = 0f
        }

        val hintSeq = pendingBlueberryHintSeq
        if (hintSeq != lastConsumedBlueberryHintSeq) {
            lastConsumedBlueberryHintSeq = hintSeq
            curBlueberryHint = max(curBlueberryHint, pendingBlueberryHintLevel)
        }
        if (curBlueberryHint > 0.001f) {
            curBlueberryHint *= exp(-5.8f * realDt)
            if (curBlueberryHint < 0.002f) curBlueberryHint = 0f
        }

        updateQualityTier(realDt, currentFps)

        val targetScale = effectiveRenderScale()
        val wantHdr = currentTierIndex > 0
        if (framebuffersDirty ||
            sceneFbo == null ||
            wantHdr != allocatedWantHdr ||
            kotlin.math.abs(targetScale - allocatedScale) > 0.01f
        ) {
            rebuildFramebuffers(targetScale, wantHdr)
            framebuffersDirty = false
        }

        val cam = camera.updateAndSnapshot(realDt)
        lastCameraAzimuthRad = cam.azimuthDeg * (kotlin.math.PI.toFloat() / 180f)
        if (params.presetId == SimulationPresetId.SGR_A_STAR) {
            throwStarSystem.stepAndPack(simDt)
        }
        val tier = activeQualityTier()

        val activeVariant = when (params.presetId) {
            SimulationPresetId.SGR_A_STAR -> ShaderVariant.SGR_A
            SimulationPresetId.M87_JET -> ShaderVariant.M87_JET
            SimulationPresetId.XRAY_BINARY -> ShaderVariant.XRAY_BINARY
            SimulationPresetId.GRAVITATIONAL_LENS -> ShaderVariant.GRAV_LENS
            SimulationPresetId.TIDAL_DISRUPTION -> ShaderVariant.TDE
            SimulationPresetId.BINARY_MERGER -> if (requestedBinaryMode == BinaryMode.NASA_DANCE) {
                ShaderVariant.BINARY_DANCE
            } else {
                ShaderVariant.BINARY_MERGER
            }
        }

        val prog = getOrCompileSceneProgram(activeVariant)
        val activeSceneFbo = sceneFbo
        if (prog == null || activeSceneFbo == null) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            return
        }

        // Lazily bake Milky Way Core cubemap only when Preset 5 (Gravitational Lens) is opened
        if (activeVariant == ShaderVariant.GRAV_LENS && skyCubeMilkyWayId == 0 && skyBakeProgram != 0) {
            skyCubeMilkyWayId = GlUtils.bakeSkyCubemap(skyBakeProgram, emptyVaoId, faceSize = 512, skyVariant = 1)
            lastFrameNanos = SystemClock.elapsedRealtimeNanos()
        }

        GLES30.glBindVertexArray(emptyVaoId)

        // LOW tier bypasses the 3 extra HDR Bloom FBO passes for maximum FPS on budget GPUs & emulators
        val useMultiPassHdr = hdrFloatSupported &&
            currentTierIndex > 0 &&
            bloomProgram != 0 &&
            compositeProgram != 0 &&
            bloomFboA != null &&
            bloomFboB != null

        val isBinaryDance = (activeVariant == ShaderVariant.BINARY_DANCE)
        val activeExposure = if (isBinaryDance) 1.03f else params.exposure
        val activeBloomStrength = if (isBinaryDance) 0.44f else params.bloomStrength

        // ---------------------------------------------------------------------
        // PASS 1: Specialized Geodesic Raymarching Shader
        // ---------------------------------------------------------------------
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, activeSceneFbo.fboId)
        GLES30.glViewport(0, 0, activeSceneFbo.width, activeSceneFbo.height)
        GLES30.glUseProgram(prog.programId)

        // Bind pre-baked LUT & Skybox textures on dedicated single-target texture units (2..5)
        if (prog.uNoiseTex >= 0 && noise3dTexId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noise3dTexId)
            GLES30.glUniform1i(prog.uNoiseTex, 2)
        }
        if (prog.uBlackbodyLut >= 0 && blackbodyLutTexId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blackbodyLutTexId)
            GLES30.glUniform1i(prog.uBlackbodyLut, 3)
        }
        if (prog.uSkyCube >= 0 && skyCubeStandardId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, skyCubeStandardId)
            GLES30.glUniform1i(prog.uSkyCube, 4)
        }
        if (prog.uSkyCubeAlt >= 0 && skyCubeMilkyWayId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, skyCubeMilkyWayId)
            GLES30.glUniform1i(prog.uSkyCubeAlt, 5)
        }

        GLES30.glUniform2f(prog.uResolution, activeSceneFbo.width.toFloat(), activeSceneFbo.height.toFloat())
        GLES30.glUniform3f(prog.uCamPos, cam.posX, cam.posY, cam.posZ)
        GLES30.glUniform3f(prog.uCamForward, cam.fwdX, cam.fwdY, cam.fwdZ)
        GLES30.glUniform3f(prog.uCamRight, cam.rightX, cam.rightY, cam.rightZ)
        GLES30.glUniform3f(prog.uCamUp, cam.upX, cam.upY, cam.upZ)
        GLES30.glUniform1f(prog.uTanHalfFov, cam.tanHalfFov)
        GLES30.glUniform1f(prog.uTime, simTimeSec)
        if (prog.uEventTime >= 0) GLES30.glUniform1f(prog.uEventTime, eventTimeSec)
        GLES30.glUniform1i(prog.uMaxSteps, tier.maxSteps)
        GLES30.glUniform1i(prog.uOutputToneMapped, if (useMultiPassHdr) 0 else 1)
        if (prog.uExposure >= 0) GLES30.glUniform1f(prog.uExposure, activeExposure)

        if (prog.uDiskInner >= 0) GLES30.glUniform1f(prog.uDiskInner, params.diskInnerRadius)
        if (prog.uDiskOuter >= 0) GLES30.glUniform1f(prog.uDiskOuter, params.diskOuterRadius)
        if (prog.uDiskBaseTemp >= 0) GLES30.glUniform1f(prog.uDiskBaseTemp, params.diskBaseTempKelvin)
        if (prog.uDiskRotSpeed >= 0) GLES30.glUniform1f(prog.uDiskRotSpeed, params.diskRotationSpeed)
        if (prog.uBeamingPower >= 0) GLES30.glUniform1f(prog.uBeamingPower, params.beamingPower)
        if (prog.uDiskBrightness >= 0) GLES30.glUniform1f(prog.uDiskBrightness, params.diskBrightness)
        if (prog.uDiskDustAbsorption >= 0) GLES30.glUniform1f(prog.uDiskDustAbsorption, params.diskDustAbsorption)

        if (prog.uJetPower >= 0) GLES30.glUniform1f(prog.uJetPower, curJetPower)
        if (prog.uJetBaseRadius >= 0) GLES30.glUniform1f(prog.uJetBaseRadius, params.jetBaseRadius)
        if (prog.uJetCollimation >= 0) GLES30.glUniform1f(prog.uJetCollimation, params.jetCollimationCoeff)
        if (prog.uJetLength >= 0) GLES30.glUniform1f(prog.uJetLength, params.jetLength)
        if (prog.uJetHelixTwist >= 0) GLES30.glUniform1f(prog.uJetHelixTwist, params.jetHelixTwist)
        if (prog.uJetFlowSpeed >= 0) GLES30.glUniform1f(prog.uJetFlowSpeed, params.jetFlowSpeed)

        if (prog.uCompanionBlend >= 0) GLES30.glUniform1f(prog.uCompanionBlend, curCompanionBlend)
        if (prog.uLensBgBlend >= 0) GLES30.glUniform1f(prog.uLensBgBlend, curLensBgBlend)
        if (prog.uGwOverlayBlend >= 0) GLES30.glUniform1f(prog.uGwOverlayBlend, curGwOverlayBlend)
        if (prog.uBlueberryMix >= 0) GLES30.glUniform1f(prog.uBlueberryMix, curBlueberryMix)
        if (prog.uBlueberryHint >= 0) GLES30.glUniform1f(prog.uBlueberryHint, curBlueberryHint)
        if (prog.uBlueberryBounce >= 0) GLES30.glUniform1f(prog.uBlueberryBounce, curBlueberryBounce)

        if (prog.uThrownStarCount >= 0) {
            val starCount = throwStarSystem.activeUniformCount
            GLES30.glUniform1i(prog.uThrownStarCount, starCount)
            if (starCount > 0) {
                GLES30.glUniform4fv(prog.uThrownStarPosRad, ThrowStarSystem.MAX_STARS, throwStarSystem.posRadBuffer, 0)
                GLES30.glUniform4fv(prog.uThrownStarVelStretch, ThrowStarSystem.MAX_STARS, throwStarSystem.velStretchBuffer, 0)
                GLES30.glUniform4fv(prog.uThrownStarMidTail, ThrowStarSystem.MAX_STARS, throwStarSystem.midTailTempBuffer, 0)
                GLES30.glUniform4fv(prog.uThrownStarEndTail, ThrowStarSystem.MAX_STARS, throwStarSystem.endTailAlphaBuffer, 0)
                if (prog.uThrownStarGlobalBound >= 0) {
                    GLES30.glUniform4fv(prog.uThrownStarGlobalBound, 1, throwStarSystem.globalBoundBuffer, 0)
                }
            }
        }

        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        if (useMultiPassHdr) {
            val fboA = bloomFboA!!
            val fboB = bloomFboB!!

            // PASS 2: High-Threshold Bright Extract + Horizontal Blur
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA.fboId)
            GLES30.glViewport(0, 0, fboA.width, fboA.height)
            GLES30.glUseProgram(bloomProgram)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSceneFbo.textureId)
            GLES30.glUniform1i(uBloomSourceTex, 0)
            GLES30.glUniform2f(uBloomTexelDir, 1.0f / fboA.width, 0.0f)
            GLES30.glUniform1i(uBloomExtractBright, 1)
            GLES30.glUniform1f(uBloomThreshold, params.bloomThreshold)
            GLES30.glUniform1f(uBloomSoftKnee, params.bloomSoftKnee)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

            // PASS 3: Vertical Blur
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboB.fboId)
            GLES30.glViewport(0, 0, fboB.width, fboB.height)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboA.textureId)
            GLES30.glUniform1i(uBloomSourceTex, 0)
            GLES30.glUniform2f(uBloomTexelDir, 0.0f, 1.0f / fboB.height)
            GLES30.glUniform1i(uBloomExtractBright, 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

            // PASS 4: Native-Res Composite (HDR + Physical Bloom + ACES Filmic)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES30.glUseProgram(compositeProgram)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSceneFbo.textureId)
            GLES30.glUniform1i(uCompSceneTex, 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboB.textureId)
            GLES30.glUniform1i(uCompBloomTex, 1)

            GLES30.glUniform1f(uCompExposure, activeExposure)
            GLES30.glUniform1f(uCompBloomStrength, activeBloomStrength)
            GLES30.glUniform1f(uCompTime, simTimeSec)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        } else {
            // Single-pass direct ACES blit (saves 3 fullscreen passes on LOW tier / fallback GPUs)
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, activeSceneFbo.fboId)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
            GLES30.glBlitFramebuffer(
                0, 0, activeSceneFbo.width, activeSceneFbo.height,
                0, 0, surfaceWidth, surfaceHeight,
                GLES30.GL_COLOR_BUFFER_BIT,
                GLES30.GL_LINEAR,
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }

        GLES30.glBindVertexArray(0)

        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastTelemetryReportMs >= 350L) {
            lastTelemetryReportMs = nowMs
            onTelemetryUpdate(
                RenderTelemetry(
                    fps = currentFps,
                    frameTimeMs = smoothedFrameMs,
                    renderWidth = activeSceneFbo.width,
                    renderHeight = activeSceneFbo.height,
                    renderScale = targetScale,
                    maxSteps = tier.maxSteps,
                    isHdrFloatActive = useMultiPassHdr,
                    qualityMode = requestedQualityMode,
                    activeTierLabel = tier.label,
                    cameraDistance = cam.distance,
                    azimuthDeg = cam.azimuthDeg,
                    elevationDeg = cam.elevationDeg,
                    isAutoOrbiting = cam.isAutoOrbiting,
                    activePresetCodeName = if (isBinaryDance) "BBH NASA DANCE" else params.codeName,
                    timeSpeedMultiplier = speedMul,
                ),
            )
        }
    }

    private fun updateQualityTier(dt: Float, fps: Float) {
        when (requestedQualityMode) {
            QualityMode.HIGH -> {
                currentTierIndex = 2
                lowFpsAccumSec = 0f
                highFpsAccumSec = 0f
            }
            QualityMode.MEDIUM -> {
                currentTierIndex = 1
                lowFpsAccumSec = 0f
                highFpsAccumSec = 0f
            }
            QualityMode.LOW -> {
                currentTierIndex = 0
                lowFpsAccumSec = 0f
                highFpsAccumSec = 0f
            }
            QualityMode.AUTO -> {
                if (fps < SimulationConfig.ADAPTIVE_DOWNGRADE_FPS) {
                    lowFpsAccumSec += dt
                    highFpsAccumSec = 0f
                    if (lowFpsAccumSec >= SimulationConfig.ADAPTIVE_DOWNGRADE_WINDOW_SEC &&
                        currentTierIndex > 0
                    ) {
                        currentTierIndex--
                        lowFpsAccumSec = 0f
                    }
                } else if (fps > SimulationConfig.ADAPTIVE_UPGRADE_FPS) {
                    highFpsAccumSec += dt
                    lowFpsAccumSec = 0f
                    if (highFpsAccumSec >= SimulationConfig.ADAPTIVE_UPGRADE_WINDOW_SEC &&
                        currentTierIndex < SimulationConfig.QUALITY_TIERS.lastIndex
                    ) {
                        currentTierIndex++
                        highFpsAccumSec = 0f
                    }
                } else {
                    lowFpsAccumSec = max(0f, lowFpsAccumSec - dt * 0.5f)
                    highFpsAccumSec = max(0f, highFpsAccumSec - dt * 0.5f)
                }
            }
        }
    }

    private fun activeQualityTier() =
        SimulationConfig.QUALITY_TIERS[currentTierIndex.coerceIn(0, SimulationConfig.QUALITY_TIERS.lastIndex)]

    private fun effectiveRenderScale(): Float {
        return (activeQualityTier().renderScale * dprCapScale).coerceIn(0.35f, 1.0f)
    }

    private fun rebuildFramebuffers(scale: Float, wantHdr: Boolean) {
        GlUtils.deleteFramebuffer(sceneFbo)
        GlUtils.deleteFramebuffer(bloomFboA)
        GlUtils.deleteFramebuffer(bloomFboB)
        sceneFbo = null
        bloomFboA = null
        bloomFboB = null

        val renderW = (surfaceWidth * scale).roundToInt().coerceAtLeast(160)
        val renderH = (surfaceHeight * scale).roundToInt().coerceAtLeast(160)

        // LOW tier allocates GL_RGBA8 so glBlitFramebuffer -> default RGBA8 surface is always spec-valid
        // and uses half the framebuffer memory bandwidth; MED/HIGH allocate GL_RGBA16F for HDR + Bloom.
        val newScene = GlUtils.createFramebuffer(renderW, renderH, preferHalfFloat = wantHdr)
        sceneFbo = newScene
        hdrFloatSupported = wantHdr && (newScene?.isHalfFloat == true)

        if (hdrFloatSupported) {
            val bloomW = (renderW / 2).coerceAtLeast(80)
            val bloomH = (renderH / 2).coerceAtLeast(80)
            bloomFboA = GlUtils.createFramebuffer(bloomW, bloomH, preferHalfFloat = true)
            bloomFboB = GlUtils.createFramebuffer(bloomW, bloomH, preferHalfFloat = true)
            if (bloomFboA?.isHalfFloat != true || bloomFboB?.isHalfFloat != true) {
                hdrFloatSupported = false
                GlUtils.deleteFramebuffer(bloomFboA)
                GlUtils.deleteFramebuffer(bloomFboB)
                bloomFboA = null
                bloomFboB = null
                // Fall back sceneFbo to RGBA8 so single-pass glBlitFramebuffer never blits RGBA16F -> RGBA8
                if (sceneFbo?.isHalfFloat == true) {
                    GlUtils.deleteFramebuffer(sceneFbo)
                    sceneFbo = GlUtils.createFramebuffer(renderW, renderH, preferHalfFloat = false)
                }
            }
        }

        allocatedScale = scale
        allocatedWantHdr = wantHdr
    }

    companion object {
        private const val BINARY_LOOP_SEC = 21.0f
        private const val TDE_LOOP_SEC = 25.0f
        private const val BLUEBERRY_TRANSITION_SEC = 0.50f
        private const val BLUEBERRY_BOUNCE_WINDOW_SEC = 0.78f
    }
}
