package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.config.SimulationConfig
import com.example.core.KidSafeCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Japanese simulator title`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ブラックホール3D", appName)
    }

    @Test
    fun `raw GLSL ES 300 shaders load with precision highp float`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shaderIds = listOf(
            R.raw.fullscreen_quad,
            R.raw.blackhole_raymarch,
            R.raw.bloom_blur,
            R.raw.composite,
        )
        shaderIds.forEach { resId ->
            val src = context.resources.openRawResource(resId).bufferedReader().use { it.readText() }
            assertTrue("Shader must start with #version 300 es", src.startsWith("#version 300 es"))
            assertTrue("Shader must specify precision highp float", src.contains("precision highp float;"))
        }
    }

    @Test
    fun `kid safe camera enforces distance limits, auto-orbit, and reset`() {
        val limits = SimulationConfig.PHASE1_SGR_A_PRESET.cameraLimits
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

        // Verify auto-orbit engages smoothly after 5 seconds idle
        repeat(320) { camera.updateAndSnapshot(0.02f) }
        val idleSnap = camera.updateAndSnapshot(0.02f)
        assertTrue("Auto-orbit should engage after 5s idle", idleSnap.isAutoOrbiting)
    }
}
