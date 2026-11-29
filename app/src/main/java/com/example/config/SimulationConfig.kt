package com.example.config

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R

/**
 * Centralized physical, visual, and camera configuration for all 6 Black Hole 3D Simulator presets.
 * Normalized to Schwarzschild radius RS = 1.0.
 */
object SimulationConfig {

    const val SCHWARZSCHILD_RADIUS: Float = 1.0f

    /** Preset 1: Sagittarius A* inspired Schwarzschild black hole + standard relativistic accretion disk. */
    val PRESET_SGR_A_STAR = BlackHoleParams(
        presetId = SimulationPresetId.SGR_A_STAR,
        sceneMode = 0,
        codeName = "SGR A*",
        titleRes = R.string.preset_sgr_a_title,
        subtitleRes = R.string.preset_sgr_a_subtitle,
        thumbnailRes = R.drawable.ic_blackhole_foreground_1795872573677,
        diskInnerRadius = 3.0f,
        diskOuterRadius = 13.8f,
        diskBaseTempKelvin = 8600f,
        diskRotationSpeed = 0.66f,
        beamingPower = 2.95f,
        diskBrightness = 1.24f,
        diskDustAbsorption = 0.36f,
        exposure = 1.06f,
        bloomThreshold = 1.12f,
        bloomSoftKnee = 0.42f,
        bloomStrength = 0.42f,
        jetEnabled = false,
        jetBaseRadius = 0.62f,
        jetCollimationCoeff = 0.28f,
        jetLength = 26.0f,
        jetHelixTwist = 0.85f,
        jetFlowSpeed = 2.8f,
        jetActiveIntensity = 0.0f,
        jetQuietIntensity = 0.0f,
        cameraLimits = CameraLimits(
            defaultAzimuthRad = 0.22f,
            defaultElevationRad = 0.235f,
            defaultDistance = 18.5f,
            minDistance = 8.2f,
            maxDistance = 34.0f,
            minElevationRad = -1.42f,
            maxElevationRad = 1.42f,
            fovDegrees = 52f,
        ),
    )

    /** Preset 2: M87* / Quasar Active Galactic Nucleus with helical relativistic bipolar plasma jets. */
    val PRESET_M87_JET = BlackHoleParams(
        presetId = SimulationPresetId.M87_JET,
        sceneMode = 1,
        codeName = "M87* AGN",
        titleRes = R.string.preset_m87_title,
        subtitleRes = R.string.preset_m87_subtitle,
        thumbnailRes = R.drawable.img_preset_m87_1795874911928,
        diskInnerRadius = 2.85f,
        diskOuterRadius = 11.6f,
        diskBaseTempKelvin = 9500f,
        diskRotationSpeed = 0.82f,
        beamingPower = 2.75f,
        diskBrightness = 1.16f,
        diskDustAbsorption = 0.28f,
        exposure = 1.04f,
        bloomThreshold = 1.06f,
        bloomSoftKnee = 0.45f,
        bloomStrength = 0.47f,
        jetEnabled = true,
        jetBaseRadius = 0.54f,
        jetCollimationCoeff = 0.27f,
        jetLength = 27.5f,
        jetHelixTwist = 0.92f,
        jetFlowSpeed = 3.15f,
        jetActiveIntensity = 1.0f,
        jetQuietIntensity = 0.28f,
        cameraLimits = CameraLimits(
            defaultAzimuthRad = 0.30f,
            defaultElevationRad = 0.19f,
            defaultDistance = 23.0f,
            minDistance = 9.2f,
            maxDistance = 38.0f,
            minElevationRad = -1.42f,
            maxElevationRad = 1.42f,
            fovDegrees = 54f,
        ),
    )

    /** Preset 3: X-Ray Binary (Cygnus X-1 style) — Companion Supergiant/Red Giant + Roche Stream + Hot Spot. */
    val PRESET_XRAY_BINARY = BlackHoleParams(
        presetId = SimulationPresetId.XRAY_BINARY,
        sceneMode = 2,
        codeName = "CYGNUS X-1",
        titleRes = R.string.preset_xray_title,
        subtitleRes = R.string.preset_xray_subtitle,
        thumbnailRes = R.drawable.img_preset_xray_1795874912284,
        diskInnerRadius = 2.8f,
        diskOuterRadius = 8.4f,
        diskBaseTempKelvin = 9200f,
        diskRotationSpeed = 0.92f,
        beamingPower = 2.65f,
        diskBrightness = 1.18f,
        diskDustAbsorption = 0.22f,
        exposure = 1.02f,
        bloomThreshold = 1.10f,
        bloomSoftKnee = 0.42f,
        bloomStrength = 0.44f,
        jetEnabled = false,
        jetBaseRadius = 0.5f,
        jetCollimationCoeff = 0.25f,
        jetLength = 20.0f,
        jetHelixTwist = 0.8f,
        jetFlowSpeed = 2.5f,
        jetActiveIntensity = 0.0f,
        jetQuietIntensity = 0.0f,
        cameraLimits = CameraLimits(
            defaultAzimuthRad = 0.42f,
            defaultElevationRad = 0.40f,
            defaultDistance = 28.5f,
            minDistance = 11.5f,
            maxDistance = 44.0f,
            minElevationRad = -1.42f,
            maxElevationRad = 1.42f,
            fovDegrees = 54f,
        ),
    )

    /** Preset 4: Binary Black Hole Merger & Quadrupole Gravitational Waves (LIGO / SXS style). */
    val PRESET_BINARY_MERGER = BlackHoleParams(
        presetId = SimulationPresetId.BINARY_MERGER,
        sceneMode = 3,
        codeName = "BBH MERGER",
        titleRes = R.string.preset_binary_title,
        subtitleRes = R.string.preset_binary_subtitle,
        thumbnailRes = R.drawable.img_preset_binary_1795874914414,
        diskInnerRadius = 3.0f,
        diskOuterRadius = 12.0f,
        diskBaseTempKelvin = 6200f,
        diskRotationSpeed = 0.70f,
        beamingPower = 2.5f,
        diskBrightness = 1.0f,
        diskDustAbsorption = 0.2f,
        exposure = 1.12f,
        bloomThreshold = 1.12f,
        bloomSoftKnee = 0.40f,
        bloomStrength = 0.38f,
        jetEnabled = false,
        jetBaseRadius = 0.5f,
        jetCollimationCoeff = 0.25f,
        jetLength = 20.0f,
        jetHelixTwist = 0.8f,
        jetFlowSpeed = 2.5f,
        jetActiveIntensity = 0.0f,
        jetQuietIntensity = 0.0f,
        cameraLimits = CameraLimits(
            defaultAzimuthRad = 0.14f,
            defaultElevationRad = 0.56f,
            defaultDistance = 23.5f,
            minDistance = 10.5f,
            maxDistance = 40.0f,
            minElevationRad = -1.42f,
            maxElevationRad = 1.42f,
            fovDegrees = 52f,
        ),
    )

    /** Low-inclination camera framing for NASA Goddard Binary Black Hole Dance (dramatic mutual eclipses). */
    val BINARY_DANCE_CAMERA_LIMITS = CameraLimits(
        defaultAzimuthRad = 0.10f,
        defaultElevationRad = 0.145f,
        defaultDistance = 20.5f,
        minDistance = 9.8f,
        maxDistance = 38.0f,
        minElevationRad = -1.42f,
        maxElevationRad = 1.42f,
        fovDegrees = 52f,
    )

    /** Preset 5: Isolated Non-Accreting Schwarzschild BH — Pure Gravitational Lensing & Einstein Ring. */
    val PRESET_GRAVITATIONAL_LENS = BlackHoleParams(
        presetId = SimulationPresetId.GRAVITATIONAL_LENS,
        sceneMode = 4,
        codeName = "EINSTEIN LENS",
        titleRes = R.string.preset_lens_title,
        subtitleRes = R.string.preset_lens_subtitle,
        thumbnailRes = R.drawable.img_preset_lens_1795874915190,
        diskInnerRadius = 3.0f,
        diskOuterRadius = 10.0f,
        diskBaseTempKelvin = 6500f,
        diskRotationSpeed = 0.0f,
        beamingPower = 2.5f,
        diskBrightness = 0.0f,
        diskDustAbsorption = 0.0f,
        exposure = 1.15f,
        bloomThreshold = 1.15f,
        bloomSoftKnee = 0.40f,
        bloomStrength = 0.36f,
        jetEnabled = false,
        jetBaseRadius = 0.5f,
        jetCollimationCoeff = 0.25f,
        jetLength = 20.0f,
        jetHelixTwist = 0.8f,
        jetFlowSpeed = 2.5f,
        jetActiveIntensity = 0.0f,
        jetQuietIntensity = 0.0f,
        cameraLimits = CameraLimits(
            defaultAzimuthRad = 0.075f,
            defaultElevationRad = -0.042f, // Aligned cleanly with background spiral galaxy for full Einstein Ring!
            defaultDistance = 16.5f,
            minDistance = 7.5f,
            maxDistance = 30.0f,
            minElevationRad = -1.42f,
            maxElevationRad = 1.42f,
            fovDegrees = 48f,
        ),
    )

    /** Preset 6: Tidal Disruption Event (TDE) — Star Spaghettification, Tidal Tail & Disk Circularization. */
    val PRESET_TIDAL_DISRUPTION = BlackHoleParams(
        presetId = SimulationPresetId.TIDAL_DISRUPTION,
        sceneMode = 5,
        codeName = "TDE SPAGHETTI",
        titleRes = R.string.preset_tde_title,
        subtitleRes = R.string.preset_tde_subtitle,
        thumbnailRes = R.drawable.img_preset_tde_1795874917322,
        diskInnerRadius = 2.95f,
        diskOuterRadius = 11.4f,
        diskBaseTempKelvin = 8200f,
        diskRotationSpeed = 0.78f,
        beamingPower = 2.75f,
        diskBrightness = 1.16f,
        diskDustAbsorption = 0.25f,
        exposure = 1.05f,
        bloomThreshold = 1.08f,
        bloomSoftKnee = 0.44f,
        bloomStrength = 0.45f,
        jetEnabled = false,
        jetBaseRadius = 0.5f,
        jetCollimationCoeff = 0.25f,
        jetLength = 20.0f,
        jetHelixTwist = 0.8f,
        jetFlowSpeed = 2.5f,
        jetActiveIntensity = 0.0f,
        jetQuietIntensity = 0.0f,
        cameraLimits = CameraLimits(
            defaultAzimuthRad = 0.20f,
            defaultElevationRad = 0.54f,
            defaultDistance = 25.0f,
            minDistance = 10.0f,
            maxDistance = 42.0f,
            minElevationRad = -1.42f,
            maxElevationRad = 1.42f,
            fovDegrees = 54f,
        ),
    )

    val ALL_PRESETS: List<BlackHoleParams> = listOf(
        PRESET_SGR_A_STAR,
        PRESET_M87_JET,
        PRESET_XRAY_BINARY,
        PRESET_BINARY_MERGER,
        PRESET_GRAVITATIONAL_LENS,
        PRESET_TIDAL_DISRUPTION,
    )

    fun presetFor(id: SimulationPresetId): BlackHoleParams = when (id) {
        SimulationPresetId.SGR_A_STAR -> PRESET_SGR_A_STAR
        SimulationPresetId.M87_JET -> PRESET_M87_JET
        SimulationPresetId.XRAY_BINARY -> PRESET_XRAY_BINARY
        SimulationPresetId.BINARY_MERGER -> PRESET_BINARY_MERGER
        SimulationPresetId.GRAVITATIONAL_LENS -> PRESET_GRAVITATIONAL_LENS
        SimulationPresetId.TIDAL_DISRUPTION -> PRESET_TIDAL_DISRUPTION
    }

    /** Preserved alias for compatibility. */
    val PHASE1_SGR_A_PRESET: BlackHoleParams = PRESET_SGR_A_STAR

    /** Adaptive quality tiers calibrated for real Android GPUs (High ~30fps, Med ~60fps, Low single-pass fast). */
    val QUALITY_TIERS: List<QualityTier> = listOf(
        QualityTier(label = "LOW", renderScale = 0.46f, maxSteps = 84),
        QualityTier(label = "MED", renderScale = 0.72f, maxSteps = 124),
        QualityTier(label = "HIGH", renderScale = 0.92f, maxSteps = 152),
    )

    const val ADAPTIVE_DOWNGRADE_FPS = 28.5f
    const val ADAPTIVE_UPGRADE_FPS = 51.0f
    const val ADAPTIVE_DOWNGRADE_WINDOW_SEC = 1.4f
    const val ADAPTIVE_UPGRADE_WINDOW_SEC = 4.2f
    const val MAX_EFFECTIVE_DPR = 1.75f
}

enum class SimulationPresetId {
    SGR_A_STAR,
    M87_JET,
    XRAY_BINARY,
    BINARY_MERGER,
    GRAVITATIONAL_LENS,
    TIDAL_DISRUPTION,
}

enum class JetActivityMode {
    ACTIVE,
    QUIET,
}

enum class CompanionStarType {
    BLUE_SUPERGIANT,
    RED_GIANT,
}

enum class LensBackgroundType {
    SPIRAL_GALAXY,
    MILKY_WAY_CORE,
}

enum class BinaryMode {
    MERGER,
    NASA_DANCE,
}

enum class TimeSpeedMode(val multiplier: Float) {
    SLOW(0.35f),
    NORMAL(1.0f),
    FAST(2.2f);

    fun next(): TimeSpeedMode = when (this) {
        SLOW -> NORMAL
        NORMAL -> FAST
        FAST -> SLOW
    }
}

data class BlackHoleParams(
    val presetId: SimulationPresetId,
    val sceneMode: Int,
    val codeName: String,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    @DrawableRes val thumbnailRes: Int,
    val diskInnerRadius: Float,
    val diskOuterRadius: Float,
    val diskBaseTempKelvin: Float,
    val diskRotationSpeed: Float,
    val beamingPower: Float,
    val diskBrightness: Float,
    val diskDustAbsorption: Float,
    val exposure: Float,
    val bloomThreshold: Float,
    val bloomSoftKnee: Float,
    val bloomStrength: Float,
    val jetEnabled: Boolean,
    val jetBaseRadius: Float,
    val jetCollimationCoeff: Float,
    val jetLength: Float,
    val jetHelixTwist: Float,
    val jetFlowSpeed: Float,
    val jetActiveIntensity: Float,
    val jetQuietIntensity: Float,
    val cameraLimits: CameraLimits,
)

data class CameraLimits(
    val defaultAzimuthRad: Float,
    val defaultElevationRad: Float,
    val defaultDistance: Float,
    val minDistance: Float,
    val maxDistance: Float,
    val minElevationRad: Float,
    val maxElevationRad: Float,
    val fovDegrees: Float,
)

enum class QualityMode {
    AUTO,
    HIGH,
    MEDIUM,
    LOW,
}

data class QualityTier(
    val label: String,
    val renderScale: Float,
    val maxSteps: Int,
)
