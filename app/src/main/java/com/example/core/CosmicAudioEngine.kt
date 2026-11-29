package com.example.core

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.config.BinaryMode
import com.example.config.JetActivityMode
import com.example.config.SimulationPresetId
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 100% offline, zero-asset procedural deep-space ambient audio synthesizer using Android AudioTrack.
 *
 * Toddler-safe acoustic design (Section 4.2):
 * - Muted by default on launch so it never startles the user.
 * - Ultra-gentle volume ceiling with smooth 1.2s fade-in/fade-out and soft tanh peak limiting.
 * - Warm sub-harmonic cosmic hum (inspired by NASA Chandra/LIGO sonification) + low-pass filtered
 *   solar-wind/plasma shimmer tailored subtly to the active black hole preset and camera proximity.
 * - Zero loud alarms, harsh high frequencies, or game-like sound effects.
 */
class CosmicAudioEngine {

    @Volatile
    private var userEnabled: Boolean = false

    @Volatile
    private var hostActive: Boolean = false

    @Volatile
    private var activePreset: SimulationPresetId = SimulationPresetId.SGR_A_STAR

    @Volatile
    private var jetActivityMode: JetActivityMode = JetActivityMode.ACTIVE

    @Volatile
    private var binaryMode: BinaryMode = BinaryMode.MERGER

    @Volatile
    private var cameraDistanceNormalized: Float = 0.5f // 0 = zoomed in close, 1 = far out

    @Volatile
    private var starThrowCueEnergy: Float = 0f

    @Volatile
    private var blueberryHintCueEnergy: Float = 0f

    @Volatile
    private var blueberryHintCueFreqHz: Float = 329.63f

    @Volatile
    private var blueberryToggleCueEnergy: Float = 0f

    @Volatile
    private var blueberryToggleActivating: Boolean = true

    @Volatile
    private var isReleased: Boolean = false

    private val threadLock = Any()
    private var audioThread: Thread? = null

    fun setUserEnabled(enabled: Boolean) {
        userEnabled = enabled
        updatePlaybackThreadState()
    }

    fun setHostActive(active: Boolean) {
        hostActive = active
        updatePlaybackThreadState()
    }

    fun updateSceneContext(
        preset: SimulationPresetId,
        jetMode: JetActivityMode,
        binary: BinaryMode,
        cameraDistance: Float,
    ) {
        activePreset = preset
        jetActivityMode = jetMode
        binaryMode = binary
        // Normalize typical camera orbit radius [8..38] -> [0..1]
        cameraDistanceNormalized = ((cameraDistance - 8f) / 30f).coerceIn(0f, 1f)
    }

    /** Triggers a soft, warm crystalline harmonic swell when the user throws a star into Sgr A*. */
    fun triggerStarThrowCue() {
        if (userEnabled && hostActive) {
            starThrowCueEnergy = 1.0f
        }
    }

    /** Triggers a gentle rising harmonic tap cue on easter-egg precursor taps (3..5) when audio is enabled. */
    fun triggerBlueberryHintCue(tapNumber: Int) {
        if (userEnabled && hostActive) {
            blueberryHintCueFreqHz = when (tapNumber) {
                3 -> 293.66f // D4
                4 -> 329.63f // E4
                else -> 392.00f // G4
            }
            blueberryHintCueEnergy = 1.0f
        }
    }

    /** Triggers a soft bubbly two-note chime when toggling Blueberry mode ON/OFF (audio-ON only). */
    fun triggerBlueberryToggleCue(activating: Boolean) {
        if (userEnabled && hostActive) {
            blueberryToggleActivating = activating
            blueberryToggleCueEnergy = 1.0f
        }
    }

    fun release() {
        isReleased = true
        userEnabled = false
        hostActive = false
        stopAudioThread()
    }

    private fun updatePlaybackThreadState() {
        if (isReleased) return
        val shouldRun = userEnabled && hostActive
        synchronized(threadLock) {
            if (shouldRun && audioThread == null) {
                val thread = Thread(::runSynthLoop, "CosmicAudioThread")
                thread.priority = Thread.MIN_PRIORITY + 2
                audioThread = thread
                thread.start()
            } else if (!shouldRun && audioThread != null) {
                // Loop observes (userEnabled && hostActive) and fades smoothly to zero before exiting
            }
        }
    }

    private fun stopAudioThread() {
        val t: Thread?
        synchronized(threadLock) {
            t = audioThread
            audioThread = null
        }
        try {
            t?.join(350L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun runSynthLoop() {
        val sampleRate = SAMPLE_RATE
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufBytes <= 0) {
            clearThreadRef()
            return
        }

        val track: AudioTrack = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBufBytes * 2, CHUNK_SAMPLES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack unavailable on this device: ${t.message}")
            clearThreadRef()
            return
        }

        val pcmBuffer = ShortArray(CHUNK_SAMPLES)
        var phaseBase = 0.0
        var phaseFifth = 0.0
        var phaseOct = 0.0
        var phaseLfo = 0.0
        var phaseCue = 0.0
        var phaseCueHarm = 0.0
        var phaseBerryHint = 0.0
        var phaseBerryToggle = 0.0
        var phaseBerryToggleHarm = 0.0
        var noiseState = 0x517CC1B7
        var lpNoise1 = 0.0
        var lpNoise2 = 0.0
        var masterGain = 0.0
        var smoothedCue = 0.0
        var smoothedBerryHint = 0.0
        var activeBerryHintFreq = 329.63
        var smoothedBerryToggle = 0.0
        var berryToggleElapsed = 1.0
        var activeBerryActivating = true
        var smoothedShimmer = 0.25

        try {
            track.play()

            val dt = 1.0 / sampleRate
            val twoPi = 2.0 * PI

            while (!isReleased) {
                val wantSound = userEnabled && hostActive
                if (!wantSound && masterGain < 0.0008) {
                    break
                }

                val targetGain = if (wantSound) MAX_MASTER_GAIN else 0.0
                val preset = activePreset
                val jetActive = (jetActivityMode == JetActivityMode.ACTIVE)
                val isDance = (binaryMode == BinaryMode.NASA_DANCE)
                val proximity = 1.0 - cameraDistanceNormalized.toDouble()

                // Pick calm, warm harmonic tuning tailored subtly to each astrophysical scene
                val baseFreq = when (preset) {
                    SimulationPresetId.SGR_A_STAR -> 55.0
                    SimulationPresetId.M87_JET -> if (jetActive) 61.74 else 55.0
                    SimulationPresetId.XRAY_BINARY -> 58.27
                    SimulationPresetId.BINARY_MERGER -> if (isDance) 65.41 else 51.91
                    SimulationPresetId.GRAVITATIONAL_LENS -> 49.0
                    SimulationPresetId.TIDAL_DISRUPTION -> 61.74
                }
                val targetShimmer = when (preset) {
                    SimulationPresetId.SGR_A_STAR -> 0.22 + 0.24 * proximity
                    SimulationPresetId.M87_JET -> if (jetActive) 0.36 + 0.22 * proximity else 0.14
                    SimulationPresetId.XRAY_BINARY -> 0.26 + 0.20 * proximity
                    SimulationPresetId.BINARY_MERGER -> if (isDance) 0.20 + 0.18 * proximity else 0.28
                    SimulationPresetId.GRAVITATIONAL_LENS -> 0.07
                    SimulationPresetId.TIDAL_DISRUPTION -> 0.28 + 0.18 * proximity
                }

                if (starThrowCueEnergy > 0.01f) {
                    smoothedCue = maxOf(smoothedCue, starThrowCueEnergy.toDouble())
                    starThrowCueEnergy = 0f
                }
                if (blueberryHintCueEnergy > 0.01f) {
                    smoothedBerryHint = maxOf(smoothedBerryHint, blueberryHintCueEnergy.toDouble())
                    activeBerryHintFreq = blueberryHintCueFreqHz.toDouble()
                    blueberryHintCueEnergy = 0f
                }
                if (blueberryToggleCueEnergy > 0.01f) {
                    smoothedBerryToggle = maxOf(smoothedBerryToggle, blueberryToggleCueEnergy.toDouble())
                    activeBerryActivating = blueberryToggleActivating
                    berryToggleElapsed = 0.0
                    blueberryToggleCueEnergy = 0f
                }

                // Exponential smoothing coefficients per sample
                val gainRate = if (wantSound) 1.0 - exp(-2.2 * dt) else 1.0 - exp(-7.5 * dt)
                val shimmerRate = 1.0 - exp(-2.0 * dt)
                val cueDecay = exp(-1.15 * dt)
                val berryHintDecay = exp(-7.2 * dt)
                val berryToggleDecay = exp(-3.6 * dt)

                for (i in 0 until CHUNK_SAMPLES) {
                    masterGain += (targetGain - masterGain) * gainRate
                    smoothedShimmer += (targetShimmer - smoothedShimmer) * shimmerRate
                    smoothedCue *= cueDecay
                    smoothedBerryHint *= berryHintDecay
                    smoothedBerryToggle *= berryToggleDecay

                    // Slow cosmic breathing LFO (~0.09 Hz)
                    phaseLfo += twoPi * 0.09 * dt
                    if (phaseLfo > twoPi) phaseLfo -= twoPi
                    val lfo = sin(phaseLfo)

                    // Subtle fundamental + perfect fifth + gentle octave cosmic drone
                    val pitchDrift = 1.0 + 0.008 * lfo
                    phaseBase += twoPi * (baseFreq * pitchDrift) * dt
                    phaseFifth += twoPi * (baseFreq * 1.498 * (1.0 - 0.005 * lfo)) * dt
                    phaseOct += twoPi * (baseFreq * 2.003) * dt
                    if (phaseBase > twoPi) phaseBase -= twoPi
                    if (phaseFifth > twoPi) phaseFifth -= twoPi
                    if (phaseOct > twoPi) phaseOct -= twoPi

                    val drone = 0.52 * sin(phaseBase) +
                        0.28 * sin(phaseFifth) +
                        0.12 * sin(phaseOct) * (0.55 + 0.45 * lfo)

                    // Fast xorshift32 white noise -> 2-stage low-pass for silky cosmic solar wind
                    noiseState = noiseState xor (noiseState shl 13)
                    noiseState = noiseState xor (noiseState ushr 17)
                    noiseState = noiseState xor (noiseState shl 5)
                    val white = (noiseState.toDouble() / Int.MAX_VALUE.toDouble())

                    val cutoff = 0.018 + 0.022 * smoothedShimmer + 0.008 * (0.5 + 0.5 * lfo)
                    lpNoise1 += (white - lpNoise1) * cutoff
                    lpNoise2 += (lpNoise1 - lpNoise2) * (cutoff * 0.85)
                    val plasmaWind = lpNoise2 * (1.35 * smoothedShimmer)

                    // Soft crystalline harmonic swell for "Throw a Star" (never sharp or loud)
                    var cueSample = 0.0
                    if (smoothedCue > 0.002) {
                        phaseCue += twoPi * 220.0 * dt
                        phaseCueHarm += twoPi * 329.63 * dt
                        if (phaseCue > twoPi) phaseCue -= twoPi
                        if (phaseCueHarm > twoPi) phaseCueHarm -= twoPi
                        cueSample += (0.65 * sin(phaseCue) + 0.35 * sin(phaseCueHarm)) * smoothedCue * 0.24
                    }

                    // Gentle rising marimba-like tap cue for Blueberry precursor taps 3..5
                    if (smoothedBerryHint > 0.002) {
                        phaseBerryHint += twoPi * activeBerryHintFreq * dt
                        if (phaseBerryHint > twoPi) phaseBerryHint -= twoPi
                        cueSample += (0.78 * sin(phaseBerryHint) + 0.22 * sin(phaseBerryHint * 2.0)) *
                            smoothedBerryHint * 0.22
                    }

                    // Soft bubbly two-note harmonic pop on Blueberry ON/OFF transformation
                    if (smoothedBerryToggle > 0.002) {
                        berryToggleElapsed += dt
                        val glide = (berryToggleElapsed / 0.14).coerceIn(0.0, 1.0)
                        val smoothGlide = glide * glide * (3.0 - 2.0 * glide)
                        val freqNow = if (activeBerryActivating) {
                            392.0 + (523.25 - 392.0) * smoothGlide
                        } else {
                            440.0 + (293.66 - 440.0) * smoothGlide
                        }
                        phaseBerryToggle += twoPi * freqNow * dt
                        phaseBerryToggleHarm += twoPi * (freqNow * 1.5) * dt
                        if (phaseBerryToggle > twoPi) phaseBerryToggle -= twoPi
                        if (phaseBerryToggleHarm > twoPi) phaseBerryToggleHarm -= twoPi
                        cueSample += (0.70 * sin(phaseBerryToggle) + 0.30 * sin(phaseBerryToggleHarm)) *
                            smoothedBerryToggle * 0.28
                    }

                    // Soft tanh safety limiter ensures gentle, zero-clipping output
                    val rawSample = (drone + plasmaWind + cueSample) * masterGain
                    val safeSample = tanh(rawSample)
                    pcmBuffer[i] = (safeSample * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                }

                val written = track.write(pcmBuffer, 0, CHUNK_SAMPLES)
                if (written < 0) break
            }
        } catch (t: Throwable) {
            Log.w(TAG, "CosmicAudioEngine stopped cleanly: ${t.message}")
        } finally {
            try {
                track.pause()
                track.flush()
                track.release()
            } catch (_: Throwable) {
                // Ignore teardown errors
            }
            clearThreadRef()
        }
    }

    private fun clearThreadRef() {
        synchronized(threadLock) {
            if (audioThread == Thread.currentThread()) {
                audioThread = null
            }
        }
    }

    companion object {
        private const val TAG = "CosmicAudioEngine"
        private const val SAMPLE_RATE = 22050
        private const val CHUNK_SAMPLES = 512
        // Deliberately gentle maximum gain for toddler ears
        private const val MAX_MASTER_GAIN = 0.20
    }
}
