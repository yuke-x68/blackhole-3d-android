package com.example.core

import com.example.config.CameraLimits
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Kid-safe spherical orbit camera locked permanently to the Black Hole origin (0, 0, 0).
 *
 * Design guarantees for 3-year-old touch usability (Section 4.3):
 * - Panning is completely disabled; the black hole always stays centered.
 * - 1-finger drag rotates smoothly with exponential damping inertia.
 * - 2-finger pinch zooms smoothly within strict [minDistance, maxDistance] bounds.
 * - 3+ fingers or erratic palm touches are safely ignored without camera jumps.
 * - After 5 seconds of inactivity, gentle auto-orbit smoothly engages.
 * - Camera reset interpolates gracefully back to the ideal hero viewing angle.
 */
class KidSafeCamera(
    initialLimits: CameraLimits,
) {
    private val lock = Any()

    private var limits: CameraLimits = initialLimits
    private var currentFovDeg: Float = initialLimits.fovDegrees
    private var resetStartFovDeg: Float = initialLimits.fovDegrees

    // Current spherical coordinates around (0, 0, 0)
    private var azimuth: Float = initialLimits.defaultAzimuthRad
    private var elevation: Float = initialLimits.defaultElevationRad
    private var distance: Float = initialLimits.defaultDistance

    // Angular & zoom velocities for smooth inertia damping
    private var velAzimuth: Float = 0f
    private var velElevation: Float = 0f
    private var velDistance: Float = 0f

    // Idle tracking for gentle auto-orbit
    private var idleSeconds: Float = 0f
    private var autoOrbitBlend: Float = 0f
    private var autoPhase: Float = 0f
    private var isTouchActive: Boolean = false

    // Smooth camera reset animation state
    private var isResetting: Boolean = false
    private var resetProgress: Float = 0f
    private var resetStartAzimuth: Float = 0f
    private var resetStartElevation: Float = 0f
    private var resetStartDistance: Float = 0f

    // Reusable snapshot data for the GL thread
    data class CameraSnapshot(
        val posX: Float,
        val posY: Float,
        val posZ: Float,
        val fwdX: Float,
        val fwdY: Float,
        val fwdZ: Float,
        val rightX: Float,
        val rightY: Float,
        val rightZ: Float,
        val upX: Float,
        val upY: Float,
        val upZ: Float,
        val tanHalfFov: Float,
        val distance: Float,
        val azimuthDeg: Float,
        val elevationDeg: Float,
        val isAutoOrbiting: Boolean,
        val isResetting: Boolean,
    )

    companion object {
        private const val IDLE_DELAY_SECONDS = 5.0f
        private const val AUTO_ORBIT_SPEED_RAD_PER_SEC = 0.085f
        private const val AUTO_SWAY_AMPLITUDE_RAD = 0.055f
        private const val AUTO_SWAY_FREQ = 0.24f
        private const val DAMPING_RATE = 6.2f
        private const val RESET_DURATION_SECONDS = 0.95f
        private const val MAX_DRAG_STEP_RAD = 0.14f
        private const val MAX_ZOOM_FACTOR_STEP = 0.12f
    }

    /** Called when touch interaction starts or ends. */
    fun setTouchActive(active: Boolean) {
        synchronized(lock) {
            isTouchActive = active
            if (active) {
                idleSeconds = 0f
                isResetting = false
            }
        }
    }

    /**
     * Applies a 1-finger drag delta in pixels (normalized by viewport min dimension).
     * Includes swipe-spike guard so sudden toddler slaps never spin the camera violently.
     */
    fun onOrbitDrag(dxPixels: Float, dyPixels: Float, viewportMinDim: Float) {
        if (viewportMinDim <= 1f) return
        val sensitivity = 3.1f / viewportMinDim
        val deltaAz = (-dxPixels * sensitivity).coerceIn(-MAX_DRAG_STEP_RAD, MAX_DRAG_STEP_RAD)
        val deltaEl = (dyPixels * sensitivity).coerceIn(-MAX_DRAG_STEP_RAD, MAX_DRAG_STEP_RAD)

        synchronized(lock) {
            idleSeconds = 0f
            autoOrbitBlend = 0f
            isResetting = false

            azimuth = wrapAngle(azimuth + deltaAz)
            elevation = (elevation + deltaEl).coerceIn(limits.minElevationRad, limits.maxElevationRad)

            // Blend velocity for silky release inertia
            velAzimuth = velAzimuth * 0.45f + (deltaAz * 46f) * 0.55f
            velElevation = velElevation * 0.45f + (deltaEl * 46f) * 0.55f
        }
    }

    /**
     * Applies a 2-finger pinch scale ratio (>1 zooms in, <1 zooms out).
     * Strictly enforces minDistance and maxDistance bounds.
     */
    fun onPinchZoom(scaleFactor: Float) {
        if (scaleFactor <= 0.01f || scaleFactor.isNaN() || scaleFactor.isInfinite()) return
        val clampedDelta = (1.0f - scaleFactor).coerceIn(-MAX_ZOOM_FACTOR_STEP, MAX_ZOOM_FACTOR_STEP)

        synchronized(lock) {
            idleSeconds = 0f
            autoOrbitBlend = 0f
            isResetting = false

            val targetDist = (distance * (1.0f + clampedDelta))
                .coerceIn(limits.minDistance, limits.maxDistance)
            val diff = targetDist - distance
            distance = targetDist
            velDistance = velDistance * 0.5f + (diff * 20f) * 0.5f
        }
    }

    /**
     * Called when 3+ fingers or an erratic multi-touch gesture occurs:
     * gently dampens velocities without jumping camera orientation.
     */
    fun onMultiTouchGuard() {
        synchronized(lock) {
            velAzimuth *= 0.35f
            velElevation *= 0.35f
            velDistance *= 0.35f
            idleSeconds = 0f
        }
    }

    /** Immediately snaps camera to a newly entered preset's exact hero view (used on Home -> Simulator transition). */
    fun snapToLimits(newLimits: CameraLimits) {
        synchronized(lock) {
            limits = newLimits
            azimuth = newLimits.defaultAzimuthRad
            elevation = newLimits.defaultElevationRad
            distance = newLimits.defaultDistance
            currentFovDeg = newLimits.fovDegrees
            velAzimuth = 0f
            velElevation = 0f
            velDistance = 0f
            isResetting = false
            resetProgress = 0f
            idleSeconds = 0f
            autoOrbitBlend = 0f
            autoPhase = 0f
            isTouchActive = false
        }
    }

    /** Updates camera bounds for a newly selected preset and smoothly interpolates to its ideal hero angle. */
    fun transitionToLimits(newLimits: CameraLimits) {
        synchronized(lock) {
            limits = newLimits
            isResetting = true
            resetProgress = 0f
            resetStartAzimuth = azimuth
            resetStartElevation = elevation
            resetStartDistance = distance
            resetStartFovDeg = currentFovDeg
            velAzimuth = 0f
            velElevation = 0f
            velDistance = 0f
            idleSeconds = 0f
            autoOrbitBlend = 0f
        }
    }

    /** Triggers a smooth cubic ease-out interpolation back to the preset's hero view. */
    fun requestReset() {
        synchronized(lock) {
            isResetting = true
            resetProgress = 0f
            resetStartAzimuth = azimuth
            resetStartElevation = elevation
            resetStartDistance = distance
            resetStartFovDeg = currentFovDeg
            velAzimuth = 0f
            velElevation = 0f
            velDistance = 0f
            idleSeconds = 0f
            autoOrbitBlend = 0f
        }
    }

    /** Advances camera physics, damping, auto-orbit, and reset animation on each rendered frame. */
    fun updateAndSnapshot(rawDtSeconds: Float): CameraSnapshot {
        val dt = rawDtSeconds.coerceIn(0.0005f, 0.05f)

        synchronized(lock) {
            if (isResetting) {
                resetProgress = min(1f, resetProgress + dt / RESET_DURATION_SECONDS)
                // Smooth cubic ease-out
                val inv = 1f - resetProgress
                val ease = 1f - inv * inv * inv

                val shortestDeltaAz = shortestAngleDiff(resetStartAzimuth, limits.defaultAzimuthRad)
                azimuth = wrapAngle(resetStartAzimuth + shortestDeltaAz * ease)
                elevation = resetStartElevation + (limits.defaultElevationRad - resetStartElevation) * ease
                distance = resetStartDistance + (limits.defaultDistance - resetStartDistance) * ease
                currentFovDeg = resetStartFovDeg + (limits.fovDegrees - resetStartFovDeg) * ease

                if (resetProgress >= 1f) {
                    isResetting = false
                    azimuth = limits.defaultAzimuthRad
                    elevation = limits.defaultElevationRad
                    distance = limits.defaultDistance
                    currentFovDeg = limits.fovDegrees
                }
            } else {
                val damping = exp(-DAMPING_RATE * dt)

                if (!isTouchActive) {
                    azimuth = wrapAngle(azimuth + velAzimuth * dt)
                    elevation = (elevation + velElevation * dt)
                        .coerceIn(limits.minElevationRad, limits.maxElevationRad)
                    distance = (distance + velDistance * dt)
                        .coerceIn(limits.minDistance, limits.maxDistance)

                    velAzimuth *= damping
                    velElevation *= damping
                    velDistance *= damping

                    if (kotlin.math.abs(velAzimuth) < 0.0005f) velAzimuth = 0f
                    if (kotlin.math.abs(velElevation) < 0.0005f) velElevation = 0f
                    if (kotlin.math.abs(velDistance) < 0.0005f) velDistance = 0f

                    // Track idle time for gentle cinematic auto-orbit
                    idleSeconds += dt
                    if (idleSeconds >= IDLE_DELAY_SECONDS) {
                        autoOrbitBlend = min(1f, autoOrbitBlend + dt * 0.45f)
                        autoPhase += dt
                        azimuth = wrapAngle(azimuth + AUTO_ORBIT_SPEED_RAD_PER_SEC * autoOrbitBlend * dt)

                        // Gently drift elevation near an attractive inclination with subtle wave
                        val gentleTargetEl = limits.defaultElevationRad +
                            sin(autoPhase * AUTO_SWAY_FREQ) * AUTO_SWAY_AMPLITUDE_RAD
                        elevation += (gentleTargetEl - elevation) * (0.28f * autoOrbitBlend * dt)
                        elevation = elevation.coerceIn(limits.minElevationRad, limits.maxElevationRad)
                    } else {
                        autoOrbitBlend = max(0f, autoOrbitBlend - dt * 2.5f)
                    }
                } else {
                    // Decay residual velocities gently while fingers are held still
                    velAzimuth *= exp(-12f * dt)
                    velElevation *= exp(-12f * dt)
                    velDistance *= exp(-12f * dt)
                }
            }

            // Convert spherical (azimuth, elevation, distance) -> orthonormal camera basis looking at (0,0,0)
            val cosEl = cos(elevation)
            val sinEl = sin(elevation)
            val cosAz = cos(azimuth)
            val sinAz = sin(azimuth)

            val posX = distance * cosEl * sinAz
            val posY = distance * sinEl
            val posZ = distance * cosEl * cosAz

            // Forward points strictly toward origin (0, 0, 0)
            val invLen = 1f / max(sqrt(posX * posX + posY * posY + posZ * posZ), 1e-5f)
            val fwdX = -posX * invLen
            val fwdY = -posY * invLen
            val fwdZ = -posZ * invLen

            // World up = (0, 1, 0), Right = normalize(cross(forward, worldUp))
            val rRawX = -fwdZ
            val rRawY = 0f
            val rRawZ = fwdX
            val rInvLen = 1f / max(sqrt(rRawX * rRawX + rRawZ * rRawZ), 1e-5f)
            val rightX = rRawX * rInvLen
            val rightY = rRawY
            val rightZ = rRawZ * rInvLen

            // Camera Up = cross(right, forward)
            val upX = rightY * fwdZ - rightZ * fwdY
            val upY = rightZ * fwdX - rightX * fwdZ
            val upZ = rightX * fwdY - rightY * fwdX

            val halfFovRad = (currentFovDeg * 0.5f) * (PI.toFloat() / 180f)
            val tanHalfFov = tan(halfFovRad)

            return CameraSnapshot(
                posX = posX,
                posY = posY,
                posZ = posZ,
                fwdX = fwdX,
                fwdY = fwdY,
                fwdZ = fwdZ,
                rightX = rightX,
                rightY = rightY,
                rightZ = rightZ,
                upX = upX,
                upY = upY,
                upZ = upZ,
                tanHalfFov = tanHalfFov,
                distance = distance,
                azimuthDeg = azimuth * (180f / PI.toFloat()),
                elevationDeg = elevation * (180f / PI.toFloat()),
                isAutoOrbiting = autoOrbitBlend > 0.05f,
                isResetting = isResetting,
            )
        }
    }

    private fun wrapAngle(rad: Float): Float {
        val twoPi = (2.0 * PI).toFloat()
        var a = (rad + PI.toFloat()) % twoPi
        if (a < 0f) a += twoPi
        return a - PI.toFloat()
    }

    private fun shortestAngleDiff(from: Float, to: Float): Float {
        return wrapAngle(to - from)
    }
}
