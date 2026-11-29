package com.example

import com.example.config.SimulationConfig
import com.example.config.SimulationPresetId
import com.example.config.TimeSpeedMode
import com.example.core.BlueberryTapDetector
import com.example.core.BlueberryTapResult
import com.example.core.GlUtils
import com.example.core.KidSafeCamera
import com.example.core.ThrowStarSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class ExampleUnitTest {

    @Test
    fun glUtils_injectDefines_insertsImmediatelyAfterVersionLine() {
        val sample = "#version 300 es\nprecision highp float;\nvoid main() {}"
        val specialized = GlUtils.injectDefines(sample, "MODE_M87_JET")
        val lines = specialized.lines()
        assertEquals("#version 300 es", lines[0])
        assertEquals("#define MODE_M87_JET", lines[1])
        assertEquals("precision highp float;", lines[2])
    }

    @Test
    fun glUtils_computeBlackbodyRgb_mapsCoolToHotPhysically() {
        val (rCool, gCool, bCool) = GlUtils.computeBlackbodyRgb(1800f)
        val (rHot, gHot, bHot) = GlUtils.computeBlackbodyRgb(16500f)

        assertTrue("Cool blackbody should be red-dominant", rCool > gCool && gCool >= bCool)
        assertTrue("Hot O/B star blackbody should be blue-dominant", bHot > rHot)
        listOf(rCool, gCool, bCool, rHot, gHot, bHot).forEach { c ->
            assertTrue("Channel $c must be finite and within [0, 1]", c.isFinite() && c in 0f..1f)
        }
    }

    @Test
    fun kidSafeCamera_enforcesZoomBounds_reset_snap_andAutoOrbit() {
        val limits = SimulationConfig.PRESET_SGR_A_STAR.cameraLimits
        val camera = KidSafeCamera(limits)

        // Zoom aggressively inward and verify strict minimum bound
        repeat(50) { camera.onPinchZoom(1.5f) }
        val zoomedIn = camera.updateAndSnapshot(0.016f)
        assertTrue(zoomedIn.distance >= limits.minDistance - 1e-4f)

        // Zoom aggressively outward and verify strict maximum bound
        repeat(80) { camera.onPinchZoom(0.5f) }
        val zoomedOut = camera.updateAndSnapshot(0.016f)
        assertTrue(zoomedOut.distance <= limits.maxDistance + 1e-4f)

        // Verify smooth reset returns to hero framing
        camera.onOrbitDrag(300f, 180f, 1000f)
        camera.requestReset()
        repeat(60) { camera.updateAndSnapshot(0.02f) }
        val resetSnap = camera.updateAndSnapshot(0.02f)
        assertTrue(abs(resetSnap.distance - limits.defaultDistance) < 0.05f)

        // Verify instant snap when opening a new preset from Home
        val tdeLimits = SimulationConfig.PRESET_TIDAL_DISRUPTION.cameraLimits
        camera.snapToLimits(tdeLimits)
        val tdeSnap = camera.updateAndSnapshot(0.016f)
        assertTrue(abs(tdeSnap.distance - tdeLimits.defaultDistance) < 1e-3f)

        // Verify auto-orbit engages smoothly after 5 seconds idle
        repeat(320) { camera.updateAndSnapshot(0.02f) }
        val idleSnap = camera.updateAndSnapshot(0.02f)
        assertTrue("Auto-orbit should engage after 5s idle", idleSnap.isAutoOrbiting)
    }

    @Test
    fun simulationConfig_containsAllSixUniquePresets_andTimeSpeedCycles() {
        assertEquals(6, SimulationConfig.ALL_PRESETS.size)
        assertEquals(6, SimulationConfig.ALL_PRESETS.map { it.presetId }.toSet().size)
        assertEquals(6, SimulationConfig.ALL_PRESETS.map { it.sceneMode }.toSet().size)

        SimulationPresetId.entries.forEach { id ->
            val preset = SimulationConfig.presetFor(id)
            assertEquals(id, preset.presetId)
            assertTrue(preset.cameraLimits.minDistance < preset.cameraLimits.defaultDistance)
            assertTrue(preset.cameraLimits.defaultDistance < preset.cameraLimits.maxDistance)
        }

        assertTrue(SimulationConfig.BINARY_DANCE_CAMERA_LIMITS.minDistance < SimulationConfig.BINARY_DANCE_CAMERA_LIMITS.defaultDistance)
        assertTrue(SimulationConfig.BINARY_DANCE_CAMERA_LIMITS.defaultDistance < SimulationConfig.BINARY_DANCE_CAMERA_LIMITS.maxDistance)

        assertEquals(TimeSpeedMode.FAST, TimeSpeedMode.NORMAL.next())
        assertEquals(TimeSpeedMode.SLOW, TimeSpeedMode.FAST.next())
        assertEquals(TimeSpeedMode.NORMAL, TimeSpeedMode.SLOW.next())
    }

    @Test
    fun throwStarSystem_spiralsInward_stretches_andDissolvesCleanly() {
        val system = ThrowStarSystem()
        system.launchStar(cameraAzimuthRad = 0.22f)
        system.stepAndPack(0.016f)
        assertEquals(1, system.activeUniformCount)

        val rInitial = sqrt(
            system.posRadBuffer[0] * system.posRadBuffer[0] +
                system.posRadBuffer[1] * system.posRadBuffer[1] +
                system.posRadBuffer[2] * system.posRadBuffer[2],
        )
        assertTrue("Star should spawn near outer disk edge (got r=$rInitial)", rInitial in 10.5f..14.0f)

        var minRadiusReached = rInitial
        var maxStretchReached = 1f
        repeat(600) {
            system.stepAndPack(0.025f)
            if (system.activeUniformCount > 0) {
                val r = sqrt(
                    system.posRadBuffer[0] * system.posRadBuffer[0] +
                        system.posRadBuffer[1] * system.posRadBuffer[1] +
                        system.posRadBuffer[2] * system.posRadBuffer[2],
                )
                if (r < minRadiusReached) minRadiusReached = r
                val stretch = system.velStretchBuffer[3]
                if (stretch > maxStretchReached) maxStretchReached = stretch
            }
        }

        assertTrue("Star must spiral deep into accretion disk (reached r=$minRadiusReached)", minRadiusReached < 6.5f)
        assertTrue("Star must tidally stretch during inspiral (maxStretch=$maxStretchReached)", maxStretchReached > 1.8f)
        assertEquals("Star should dissolve cleanly after merging into disk", 0, system.activeUniformCount)
    }

    @Test
    fun blueberryTapDetector_triggersHintsAndToggle_andRejectsDragsOrOutOfBounds() {
        val detector = BlueberryTapDetector()
        val width = 1000
        val height = 2000
        val density = 2.0f // 24dp = 48px, center radius = 200px around (500, 1000)

        fun tap(x: Float, y: Float, downMs: Long, upMs: Long = downMs + 90L): BlueberryTapResult {
            detector.onDown(x, y, downMs)
            return detector.onUp(x, y, upMs, width, height, density)
        }

        // Taps 1..2: silent, Taps 3..5: rising hints, Tap 6: Toggle
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 1000L))
        assertEquals(BlueberryTapResult.None, tap(540f, 980f, 1500L))
        val h3 = tap(490f, 1020f, 2000L)
        val h4 = tap(510f, 1010f, 2600L)
        val h5 = tap(500f, 995f, 3200L)
        assertTrue(h3 is BlueberryTapResult.Hint && h3.tapNumber == 3)
        assertTrue(h4 is BlueberryTapResult.Hint && h4.tapNumber == 4 && h4.hintLevel > (h3 as BlueberryTapResult.Hint).hintLevel)
        assertTrue(h5 is BlueberryTapResult.Hint && h5.tapNumber == 5 && h5.hintLevel > (h4 as BlueberryTapResult.Hint).hintLevel)
        assertEquals(BlueberryTapResult.Toggle, tap(505f, 1000f, 3900L))

        // Interval > 900ms resets streak cleanly
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 5000L))
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 5400L))
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 6800L)) // > 900ms gap -> restarts at tap 1

        // Dragging beyond 24dp (48px) cancels streak
        detector.onDown(500f, 1000f, 7100L)
        detector.onMove(570f, 1000f, density)
        assertEquals(BlueberryTapResult.None, detector.onUp(570f, 1000f, 7180L, width, height, density))

        // Tapping outside 20% short-edge radius (200px) fails
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 8000L))
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 8300L))
        assertEquals(BlueberryTapResult.None, tap(820f, 1000f, 8600L))
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 8900L)) // restarted at 1

        // Press longer than 350ms or multi-touch cancels streak
        assertEquals(BlueberryTapResult.None, tap(500f, 1000f, 10000L, 10420L))
        detector.onDown(500f, 1000f, 11000L)
        detector.onMultiTouchOrCancel()
        assertEquals(BlueberryTapResult.None, detector.onUp(500f, 1000f, 11050L, width, height, density))
    }
}
