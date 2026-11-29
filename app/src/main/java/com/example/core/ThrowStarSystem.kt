package com.example.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time 3D relativistic orbital system for Preset 1's "Throw a Star" (ほしを なげる) interaction.
 *
 * Launches up to 3 simultaneous small stars / glowing gas clumps from outer space along sweeping
 * curved Paczyński–Wiita pseudo-Schwarzschild trajectories. As each star plunges inward:
 * - It accelerates and stretches tidally along its velocity vector,
 * - Trails a curved luminous incandescent plasma wake (quadratic Bezier history),
 * - Heats up, flares upon grazing the accretion disk, and dissolves seamlessly into the swirling disk.
 *
 * All output arrays are pre-allocated for zero per-frame GC allocation on the GL render thread.
 */
class ThrowStarSystem {

    data class StarState(
        var active: Boolean = false,
        var ageSec: Float = 0f,
        var posX: Float = 0f,
        var posY: Float = 0f,
        var posZ: Float = 0f,
        var velX: Float = 0f,
        var velY: Float = 0f,
        var velZ: Float = 0f,
        var midTailX: Float = 0f,
        var midTailY: Float = 0f,
        var midTailZ: Float = 0f,
        var endTailX: Float = 0f,
        var endTailY: Float = 0f,
        var endTailZ: Float = 0f,
        var baseRadius: Float = 0.56f,
        var baseTempKelvin: Float = 5600f,
        var fadeOutProgress: Float = 0f,
    )

    private val lock = Any()
    private val stars: Array<StarState> = Array(MAX_STARS) { StarState() }
    private var launchCounter: Int = 0

    // Pre-allocated flat uniform buffers (MAX_STARS * 4 floats each) for GL thread
    val posRadBuffer = FloatArray(MAX_STARS * 4)
    val velStretchBuffer = FloatArray(MAX_STARS * 4)
    val midTailTempBuffer = FloatArray(MAX_STARS * 4)
    val endTailAlphaBuffer = FloatArray(MAX_STARS * 4)
    val globalBoundBuffer = FloatArray(4) // xyz = enclosing sphere center, w = radius^2
    var activeUniformCount: Int = 0
        private set

    /**
     * Spawns a new star/gas clump entering from the visible outer periphery relative to the camera's
     * current azimuth so the user immediately sees the incoming star sweep into orbit.
     */
    fun launchStar(cameraAzimuthRad: Float) {
        synchronized(lock) {
            val slotIndex = findAvailableSlot()
            val s = stars[slotIndex]
            val variant = launchCounter++

            // Spawn right inside the visible viewport near the outer rim of the accretion disk
            // so the star appears immediately on tap (both portrait and landscape) and sweeps inward.
            val angleOffset = when (variant % 3) {
                0 -> 0.52f
                1 -> -0.50f
                else -> 0.24f
            }
            val spawnAngle = cameraAzimuthRad + angleOffset
            val spawnRadius = when (variant % 3) {
                0 -> 11.8f
                1 -> 12.4f
                else -> 11.2f
            }
            val spawnY = when (variant % 3) {
                0 -> 2.5f
                1 -> -2.1f
                else -> 3.6f
            }

            val px = spawnRadius * sin(spawnAngle)
            val pz = spawnRadius * cos(spawnAngle)
            val py = spawnY

            // Unit radial inward and prograde tangential vectors (matching disk rotation direction)
            val invR = 1f / max(sqrt(px * px + pz * pz), 1e-4f)
            val radX = px * invR
            val radZ = pz * invR
            // Prograde disk tangent: (z, 0, -x) / r
            val tanX = radZ
            val tanZ = -radX

            // Calibrated for immediate sweeping Paczyński–Wiita inspiral from disk rim (~11.8 RS) to ISCO
            val vTangential = when (variant % 3) {
                0 -> 1.65f
                1 -> 1.50f
                else -> 1.76f
            }
            val vInward = when (variant % 3) {
                0 -> 1.28f
                1 -> 1.42f
                else -> 1.15f
            }

            s.active = true
            s.ageSec = 0f
            s.posX = px
            s.posY = py
            s.posZ = pz
            s.velX = tanX * vTangential - radX * vInward
            s.velY = -py * 0.22f
            s.velZ = tanZ * vTangential - radZ * vInward

            // Initialize curved plasma wake right at spawn
            s.midTailX = px
            s.midTailY = py
            s.midTailZ = pz
            s.endTailX = px
            s.endTailY = py
            s.endTailZ = pz

            // Authentic astrophysical stellar types (solar golden, blue-white dwarf, warm red-orange giant)
            s.baseRadius = when (variant % 3) {
                0 -> 0.58f
                1 -> 0.52f
                else -> 0.64f
            }
            s.baseTempKelvin = when (variant % 3) {
                0 -> 5800f
                1 -> 11800f
                else -> 3850f
            }
            s.fadeOutProgress = 0f
        }
    }

    /** Clears all active thrown stars (e.g., when switching presets or resetting scene). */
    fun clear() {
        synchronized(lock) {
            for (s in stars) {
                s.active = false
            }
            activeUniformCount = 0
        }
    }

    /**
     * Advances orbital physics (Paczyński–Wiita relativistic potential + disk-grazing tidal drag)
     * and packs active star states into pre-allocated GL uniform buffers.
     */
    fun stepAndPack(simDt: Float) {
        synchronized(lock) {
            val dtTotal = simDt.coerceIn(0f, 0.12f)
            val subSteps = 2
            val subDt = dtTotal / subSteps

            var packedCount = 0
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var minZ = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            var maxZ = Float.NEGATIVE_INFINITY

            for (s in stars) {
                if (!s.active) continue

                s.ageSec += dtTotal
                if (s.ageSec >= MAX_LIFETIME_SEC) {
                    s.active = false
                    continue
                }

                // Integrate orbital trajectory with sub-stepped semi-implicit Euler / Verlet
                for (step in 0 until subSteps) {
                    val r2 = s.posX * s.posX + s.posY * s.posY + s.posZ * s.posZ
                    val r = sqrt(r2).coerceAtLeast(1.1f)
                    val invR = 1f / r

                    // Paczyński–Wiita pseudo-Schwarzschild gravity: a = -GM / (r - RS)^2
                    val denom = max(r - RS, 0.45f)
                    val aMag = GRAVITY_MU / (denom * denom)

                    var ax = -aMag * (s.posX * invR)
                    var ay = -aMag * (s.posY * invR)
                    var az = -aMag * (s.posZ * invR)

                    // Accretion-disk tidal drag & vertical settling once star enters outer disk zone
                    if (r < 13.5f) {
                        val diskZone = ((13.5f - r) / 10.5f).coerceIn(0f, 1f)
                        val planeProximity = exp(-abs(s.posY) * 0.55f)
                        val dragCoeff = (0.045f + 0.16f * diskZone * diskZone) * (0.35f + 0.65f * planeProximity)
                        ax -= s.velX * dragCoeff
                        ay -= s.velY * (dragCoeff * 1.45f) + s.posY * (0.28f * diskZone)
                        az -= s.velZ * dragCoeff
                    }

                    s.velX += ax * subDt
                    s.velY += ay * subDt
                    s.velZ += az * subDt

                    // Soft relativistic speed cap for numerical stability near horizon
                    val speed = sqrt(s.velX * s.velX + s.velY * s.velY + s.velZ * s.velZ)
                    if (speed > 14.5f) {
                        val scale = 14.5f / speed
                        s.velX *= scale
                        s.velY *= scale
                        s.velZ *= scale
                    }

                    s.posX += s.velX * subDt
                    s.posY += s.velY * subDt
                    s.posZ += s.velZ * subDt

                    // Exponentially lagging quadratic Bezier plasma wake anchors
                    val midFollow = 1f - exp(-2.9f * subDt)
                    val endFollow = 1f - exp(-1.15f * subDt)
                    s.midTailX += (s.posX - s.midTailX) * midFollow
                    s.midTailY += (s.posY - s.midTailY) * midFollow
                    s.midTailZ += (s.posZ - s.midTailZ) * midFollow

                    s.endTailX += (s.midTailX - s.endTailX) * endFollow
                    s.endTailY += (s.midTailY - s.endTailY) * endFollow
                    s.endTailZ += (s.midTailZ - s.endTailZ) * endFollow
                }

                val rNow = sqrt(s.posX * s.posX + s.posY * s.posY + s.posZ * s.posZ)

                // Begin melting into the accretion disk once plunging into inner disk / ISCO
                if (rNow < 4.6f || s.ageSec > 9.0f) {
                    val meltRate = if (rNow < 3.1f) 1.6f else 0.42f
                    s.fadeOutProgress = min(1f, s.fadeOutProgress + dtTotal * meltRate)
                }

                if (rNow <= 1.25f || s.fadeOutProgress >= 0.995f) {
                    s.active = false
                    continue
                }

                // Compute tidal spaghettification stretch & dynamic heating as star approaches ISCO
                val tidalProximity = ((13.0f - rNow) / 9.8f).coerceIn(0f, 1f)
                val stretch = 1.0f + 3.4f * tidalProximity * tidalProximity
                val currentRadius = s.baseRadius * (1.0f - 0.38f * tidalProximity) * (1.0f - 0.35f * s.fadeOutProgress)
                val currentTemp = (s.baseTempKelvin + 4600f * tidalProximity).coerceIn(2800f, 18000f)

                val fadeIn = (s.ageSec / 0.18f).coerceIn(0f, 1f)
                val fadeOut = (1f - s.fadeOutProgress).coerceIn(0f, 1f)
                val alpha = fadeIn * fadeOut

                val vLen = max(sqrt(s.velX * s.velX + s.velY * s.velY + s.velZ * s.velZ), 1e-4f)
                val baseIdx = packedCount * 4

                posRadBuffer[baseIdx] = s.posX
                posRadBuffer[baseIdx + 1] = s.posY
                posRadBuffer[baseIdx + 2] = s.posZ
                posRadBuffer[baseIdx + 3] = currentRadius

                velStretchBuffer[baseIdx] = s.velX / vLen
                velStretchBuffer[baseIdx + 1] = s.velY / vLen
                velStretchBuffer[baseIdx + 2] = s.velZ / vLen
                velStretchBuffer[baseIdx + 3] = stretch

                midTailTempBuffer[baseIdx] = s.midTailX
                midTailTempBuffer[baseIdx + 1] = s.midTailY
                midTailTempBuffer[baseIdx + 2] = s.midTailZ
                midTailTempBuffer[baseIdx + 3] = currentTemp

                endTailAlphaBuffer[baseIdx] = s.endTailX
                endTailAlphaBuffer[baseIdx + 1] = s.endTailY
                endTailAlphaBuffer[baseIdx + 2] = s.endTailZ
                endTailAlphaBuffer[baseIdx + 3] = alpha

                val pad = currentRadius * max(stretch * 2.2f, 2.2f)
                minX = min(minX, min(s.posX, min(s.midTailX, s.endTailX)) - pad)
                minY = min(minY, min(s.posY, min(s.midTailY, s.endTailY)) - pad)
                minZ = min(minZ, min(s.posZ, min(s.midTailZ, s.endTailZ)) - pad)
                maxX = max(maxX, max(s.posX, max(s.midTailX, s.endTailX)) + pad)
                maxY = max(maxY, max(s.posY, max(s.midTailY, s.endTailY)) + pad)
                maxZ = max(maxZ, max(s.posZ, max(s.midTailZ, s.endTailZ)) + pad)

                packedCount++
            }

            if (packedCount > 0) {
                val cx = 0.5f * (minX + maxX)
                val cy = 0.5f * (minY + maxY)
                val cz = 0.5f * (minZ + maxZ)
                val hx = 0.5f * (maxX - minX)
                val hy = 0.5f * (maxY - minY)
                val hz = 0.5f * (maxZ - minZ)
                globalBoundBuffer[0] = cx
                globalBoundBuffer[1] = cy
                globalBoundBuffer[2] = cz
                globalBoundBuffer[3] = hx * hx + hy * hy + hz * hz
            } else {
                globalBoundBuffer[0] = 0f
                globalBoundBuffer[1] = 0f
                globalBoundBuffer[2] = 0f
                globalBoundBuffer[3] = 0f
            }

            activeUniformCount = packedCount
        }
    }

    private fun findAvailableSlot(): Int {
        for (i in stars.indices) {
            if (!stars[i].active) return i
        }
        // Recycle the oldest star smoothly if all 3 slots are active
        var oldestIdx = 0
        var maxAge = -1f
        for (i in stars.indices) {
            if (stars[i].ageSec > maxAge) {
                maxAge = stars[i].ageSec
                oldestIdx = i
            }
        }
        return oldestIdx
    }

    companion object {
        const val MAX_STARS: Int = 3
        private const val RS: Float = 1.0f
        private const val GRAVITY_MU: Float = 72.0f
        private const val MAX_LIFETIME_SEC: Float = 13.5f
    }
}
