package com.example.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import com.example.config.BinaryMode
import com.example.config.CompanionStarType
import com.example.config.JetActivityMode
import com.example.config.LensBackgroundType
import com.example.config.QualityMode
import com.example.config.SimulationConfig
import com.example.config.SimulationPresetId
import com.example.config.TimeSpeedMode
import com.example.core.CosmicAudioEngine
import com.example.core.KidSafeCamera
import com.example.core.RenderTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AppScreen {
    HOME,
    SIMULATOR,
}

data class SimulatorUiState(
    val currentScreen: AppScreen = AppScreen.HOME,
    val activePreset: SimulationPresetId = SimulationPresetId.SGR_A_STAR,
    val jetActivityMode: JetActivityMode = JetActivityMode.ACTIVE,
    val companionStarType: CompanionStarType = CompanionStarType.BLUE_SUPERGIANT,
    val lensBackgroundType: LensBackgroundType = LensBackgroundType.SPIRAL_GALAXY,
    val binaryMode: BinaryMode = BinaryMode.MERGER,
    val isGwOverlayEnabled: Boolean = true,
    val timeSpeedMode: TimeSpeedMode = TimeSpeedMode.NORMAL,
    val isAudioEnabled: Boolean = false,
    val throwStarToken: Int = 0,
    val replayToken: Int = 0,
    val telemetry: RenderTelemetry = RenderTelemetry(),
    val qualityMode: QualityMode = QualityMode.AUTO,
    val isHudVisible: Boolean = true,
    val isDebugPanelVisible: Boolean = false,
    val isBlueberryMode: Boolean = false,
    val blueberryHintToken: Int = 0,
    val blueberryHintLevel: Float = 0f,
)

class SimulatorViewModel : ViewModel() {

    val camera: KidSafeCamera = KidSafeCamera(SimulationConfig.PRESET_SGR_A_STAR.cameraLimits)
    private val audioEngine = CosmicAudioEngine()
    private var isAppInForeground: Boolean = true

    private val _uiState = MutableStateFlow(SimulatorUiState())
    val uiState: StateFlow<SimulatorUiState> = _uiState.asStateFlow()

    // Triple-tap detector for the hidden parent/developer diagnostics panel (Section 5.2)
    private var debugTapCount = 0
    private var lastDebugTapMs = 0L

    fun onOpenPreset(presetId: SimulationPresetId) {
        val preset = SimulationConfig.presetFor(presetId)
        camera.snapToLimits(preset.cameraLimits)
        _uiState.update { state ->
            state.copy(
                currentScreen = AppScreen.SIMULATOR,
                activePreset = presetId,
                jetActivityMode = JetActivityMode.ACTIVE,
                binaryMode = BinaryMode.MERGER,
                timeSpeedMode = TimeSpeedMode.NORMAL,
                replayToken = state.replayToken + 1,
                isHudVisible = true,
                isDebugPanelVisible = false,
                isBlueberryMode = false,
                blueberryHintLevel = 0f,
            )
        }
        syncAudioState()
    }

    fun onNavigateHome() {
        _uiState.update { state ->
            state.copy(
                currentScreen = AppScreen.HOME,
                isDebugPanelVisible = false,
                isBlueberryMode = false,
                blueberryHintLevel = 0f,
            )
        }
        syncAudioState()
    }

    fun onToggleJetActivityMode() {
        _uiState.update { state ->
            state.copy(
                jetActivityMode = if (state.jetActivityMode == JetActivityMode.ACTIVE) {
                    JetActivityMode.QUIET
                } else {
                    JetActivityMode.ACTIVE
                },
            )
        }
    }

    fun onToggleCompanionStarType() {
        _uiState.update { state ->
            state.copy(
                companionStarType = if (state.companionStarType == CompanionStarType.BLUE_SUPERGIANT) {
                    CompanionStarType.RED_GIANT
                } else {
                    CompanionStarType.BLUE_SUPERGIANT
                },
            )
        }
    }

    fun onToggleLensBackground() {
        _uiState.update { state ->
            state.copy(
                lensBackgroundType = if (state.lensBackgroundType == LensBackgroundType.SPIRAL_GALAXY) {
                    LensBackgroundType.MILKY_WAY_CORE
                } else {
                    LensBackgroundType.SPIRAL_GALAXY
                },
            )
        }
    }

    fun onToggleGwOverlay() {
        _uiState.update { state ->
            state.copy(isGwOverlayEnabled = !state.isGwOverlayEnabled)
        }
    }

    fun onToggleBinaryMode() {
        val nextMode = if (_uiState.value.binaryMode == BinaryMode.MERGER) {
            BinaryMode.NASA_DANCE
        } else {
            BinaryMode.MERGER
        }
        val targetLimits = if (nextMode == BinaryMode.NASA_DANCE) {
            SimulationConfig.BINARY_DANCE_CAMERA_LIMITS
        } else {
            SimulationConfig.PRESET_BINARY_MERGER.cameraLimits
        }
        camera.transitionToLimits(targetLimits)
        _uiState.update { state ->
            state.copy(
                binaryMode = nextMode,
                replayToken = if (nextMode == BinaryMode.MERGER) state.replayToken + 1 else state.replayToken,
            )
        }
    }

    fun onThrowStar() {
        _uiState.update { state ->
            state.copy(throwStarToken = state.throwStarToken + 1)
        }
        audioEngine.triggerStarThrowCue()
    }

    fun onBlueberryHint(tapNumber: Int, hintLevel: Float) {
        _uiState.update { state ->
            state.copy(
                blueberryHintToken = state.blueberryHintToken + 1,
                blueberryHintLevel = hintLevel,
            )
        }
        audioEngine.triggerBlueberryHintCue(tapNumber)
    }

    fun onToggleBlueberryMode() {
        val nextActive = !_uiState.value.isBlueberryMode
        _uiState.update { state ->
            state.copy(
                isBlueberryMode = nextActive,
                blueberryHintLevel = 0f,
            )
        }
        audioEngine.triggerBlueberryToggleCue(activating = nextActive)
    }

    fun onToggleAudio() {
        val nextEnabled = !_uiState.value.isAudioEnabled
        _uiState.update { state ->
            state.copy(isAudioEnabled = nextEnabled)
        }
        audioEngine.setUserEnabled(nextEnabled)
        syncAudioState()
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        syncAudioState()
    }

    fun onReplaySequence() {
        _uiState.update { state ->
            state.copy(replayToken = state.replayToken + 1)
        }
    }

    fun onCycleTimeSpeed() {
        _uiState.update { state ->
            state.copy(timeSpeedMode = state.timeSpeedMode.next())
        }
    }

    fun onTelemetryUpdated(telemetry: RenderTelemetry) {
        _uiState.update { state -> state.copy(telemetry = telemetry) }
        val state = _uiState.value
        audioEngine.updateSceneContext(
            preset = state.activePreset,
            jetMode = state.jetActivityMode,
            binary = state.binaryMode,
            cameraDistance = telemetry.cameraDistance,
        )
    }

    private fun syncAudioState() {
        val state = _uiState.value
        audioEngine.updateSceneContext(
            preset = state.activePreset,
            jetMode = state.jetActivityMode,
            binary = state.binaryMode,
            cameraDistance = state.telemetry.cameraDistance,
        )
        audioEngine.setHostActive(isAppInForeground && state.currentScreen == AppScreen.SIMULATOR)
    }

    override fun onCleared() {
        audioEngine.release()
        super.onCleared()
    }

    fun onResetCamera() {
        camera.requestReset()
    }

    fun onToggleHudVisibility() {
        _uiState.update { state -> state.copy(isHudVisible = !state.isHudVisible) }
    }

    fun onSelectQualityMode(mode: QualityMode) {
        _uiState.update { state -> state.copy(qualityMode = mode) }
    }

    fun onCloseDebugPanel() {
        _uiState.update { state -> state.copy(isDebugPanelVisible = false) }
    }

    fun onDebugCornerTap() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDebugTapMs <= DEBUG_TRIPLE_TAP_WINDOW_MS) {
            debugTapCount++
        } else {
            debugTapCount = 1
        }
        lastDebugTapMs = now

        if (debugTapCount >= 3) {
            debugTapCount = 0
            _uiState.update { state -> state.copy(isDebugPanelVisible = !state.isDebugPanelVisible) }
        }
    }

    companion object {
        private const val DEBUG_TRIPLE_TAP_WINDOW_MS = 750L
    }
}
