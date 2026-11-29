package com.example.core

import kotlin.math.hypot
import kotlin.math.min

sealed interface BlueberryTapResult {
    data object None : BlueberryTapResult
    data class Hint(val tapNumber: Int, val hintLevel: Float) : BlueberryTapResult
    data object Toggle : BlueberryTapResult
}

/**
 * Toddler-friendly hidden center-tap detector for the photorealistic Blueberry easter egg.
 *
 * Enforces strict single-finger tap criteria so it never conflicts with 1-finger orbit drags,
 * 2-finger pinch zooms, or 3-finger palm guards:
 * - Travel from ACTION_DOWN to ACTION_UP must stay within [MAX_TAP_TRAVEL_DP] (24dp)
 * - Press duration must stay within [MAX_TAP_DURATION_MS] (350ms)
 * - Tap position must fall within [CENTER_RADIUS_RATIO] (20%) of the screen's short edge from center
 * - Consecutive taps must occur within [MAX_TAP_INTERVAL_MS] (900ms)
 * - Any drag, multi-touch, out-of-center tap, or cancel immediately resets the streak
 */
class BlueberryTapDetector {

    private var trackingSingleTap: Boolean = false
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var downTimeMs: Long = 0L

    private var consecutiveTaps: Int = 0
    private var lastValidTapMs: Long = 0L

    fun onDown(xPx: Float, yPx: Float, timestampMs: Long) {
        trackingSingleTap = true
        downX = xPx
        downY = yPx
        downTimeMs = timestampMs
    }

    fun onMove(xPx: Float, yPx: Float, density: Float) {
        if (!trackingSingleTap) return
        val maxTravelPx = MAX_TAP_TRAVEL_DP * density.coerceAtLeast(1f)
        val travel = hypot((xPx - downX).toDouble(), (yPx - downY).toDouble()).toFloat()
        if (travel > maxTravelPx) {
            trackingSingleTap = false
            consecutiveTaps = 0
        }
    }

    fun onMultiTouchOrCancel() {
        trackingSingleTap = false
        consecutiveTaps = 0
    }

    fun onUp(
        xPx: Float,
        yPx: Float,
        timestampMs: Long,
        viewWidthPx: Int,
        viewHeightPx: Int,
        density: Float,
    ): BlueberryTapResult {
        if (!trackingSingleTap) {
            return BlueberryTapResult.None
        }
        trackingSingleTap = false

        val durationMs = timestampMs - downTimeMs
        if (durationMs < 0L || durationMs > MAX_TAP_DURATION_MS) {
            consecutiveTaps = 0
            return BlueberryTapResult.None
        }

        val maxTravelPx = MAX_TAP_TRAVEL_DP * density.coerceAtLeast(1f)
        val travel = hypot((xPx - downX).toDouble(), (yPx - downY).toDouble()).toFloat()
        if (travel > maxTravelPx) {
            consecutiveTaps = 0
            return BlueberryTapResult.None
        }

        val shortEdge = min(viewWidthPx, viewHeightPx).toFloat()
        if (shortEdge <= 0f) {
            consecutiveTaps = 0
            return BlueberryTapResult.None
        }

        val centerX = viewWidthPx * 0.5f
        val centerY = viewHeightPx * 0.5f
        val maxCenterRadius = shortEdge * CENTER_RADIUS_RATIO

        val downDistFromCenter = hypot((downX - centerX).toDouble(), (downY - centerY).toDouble()).toFloat()
        val upDistFromCenter = hypot((xPx - centerX).toDouble(), (yPx - centerY).toDouble()).toFloat()
        if (downDistFromCenter > maxCenterRadius || upDistFromCenter > maxCenterRadius) {
            consecutiveTaps = 0
            return BlueberryTapResult.None
        }

        if (consecutiveTaps > 0 && (timestampMs - lastValidTapMs) in 0L..MAX_TAP_INTERVAL_MS) {
            consecutiveTaps++
        } else {
            consecutiveTaps = 1
        }
        lastValidTapMs = timestampMs

        return when {
            consecutiveTaps >= BLUEBERRY_TAP_COUNT -> {
                consecutiveTaps = 0
                BlueberryTapResult.Toggle
            }

            consecutiveTaps >= HINT_START_TAP -> {
                val hintRange = (BLUEBERRY_TAP_COUNT - HINT_START_TAP).coerceAtLeast(1)
                val stepIndex = consecutiveTaps - HINT_START_TAP
                val hintLevel = (0.40f + 0.56f * (stepIndex.toFloat() / hintRange.toFloat())).coerceIn(0.35f, 1.0f)
                BlueberryTapResult.Hint(tapNumber = consecutiveTaps, hintLevel = hintLevel)
            }

            else -> BlueberryTapResult.None
        }
    }

    fun reset() {
        trackingSingleTap = false
        consecutiveTaps = 0
        lastValidTapMs = 0L
    }

    companion object {
        /** Easily tunable between 5..7 taps for toddler usability. */
        const val BLUEBERRY_TAP_COUNT: Int = 6
        const val HINT_START_TAP: Int = 3
        const val MAX_TAP_TRAVEL_DP: Float = 24f
        const val MAX_TAP_DURATION_MS: Long = 350L
        const val MAX_TAP_INTERVAL_MS: Long = 900L
        const val CENTER_RADIUS_RATIO: Float = 0.20f
    }
}
