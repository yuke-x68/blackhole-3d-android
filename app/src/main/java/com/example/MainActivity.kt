package com.example

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppScreen
import com.example.ui.BlackHoleGLView
import com.example.ui.HomeScreen
import com.example.ui.HudOverlay
import com.example.ui.SimulatorUiState
import com.example.ui.SimulatorViewModel
import com.example.ui.theme.BlackHoleTheme

class MainActivity : ComponentActivity() {

    private val viewModel: SimulatorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Keep screen awake during passive auto-orbit observation
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val supportsGlEs3 = checkOpenGlEs3Support()

        setContent {
            BlackHoleTheme {
                if (supportsGlEs3) {
                    BlackHoleAppRoot(viewModel = viewModel)
                } else {
                    GlEsUnsupportedScreen()
                }
            }
        }

        window.decorView.post { configureImmersiveDisplay() }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppForegroundChanged(true)
    }

    override fun onPause() {
        viewModel.onAppForegroundChanged(false)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.post { configureImmersiveDisplay() }
        }
    }

    /**
     * Fullscreen sticky immersive mode prevents accidental status/nav bar exits by toddlers
     * while allowing parents to swipe transiently to reveal system controls.
     */
    private fun configureImmersiveDisplay() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun checkOpenGlEs3Support(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val configInfo = activityManager?.deviceConfigurationInfo ?: return true
        return configInfo.reqGlEsVersion >= 0x00030000
    }
}

@Composable
private fun BlackHoleAppRoot(
    viewModel: SimulatorViewModel,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler(enabled = uiState.currentScreen == AppScreen.SIMULATOR) {
        viewModel.onNavigateHome()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Crossfade(
            targetState = uiState.currentScreen,
            animationSpec = tween(durationMillis = 240),
            label = "screen_transition",
        ) { screen ->
            when (screen) {
                AppScreen.HOME -> {
                    HomeScreen(
                        onSelectPreset = viewModel::onOpenPreset,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                AppScreen.SIMULATOR -> {
                    SimulatorScreen(
                        viewModel = viewModel,
                        uiState = uiState,
                    )
                }
            }
        }
    }
}

@Composable
private fun SimulatorScreen(
    viewModel: SimulatorViewModel,
    uiState: SimulatorUiState,
) {
    val canvasDesc = stringResource(R.string.cd_blackhole_canvas)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        BlackHoleGLView(
            camera = viewModel.camera,
            uiState = uiState,
            canvasContentDescription = canvasDesc,
            onTelemetryUpdated = viewModel::onTelemetryUpdated,
            onBlueberryHint = viewModel::onBlueberryHint,
            onToggleBlueberryMode = viewModel::onToggleBlueberryMode,
            modifier = Modifier.fillMaxSize(),
        )

        HudOverlay(
            uiState = uiState,
            onNavigateHome = viewModel::onNavigateHome,
            onThrowStar = viewModel::onThrowStar,
            onToggleJetActivity = viewModel::onToggleJetActivityMode,
            onToggleCompanionStar = viewModel::onToggleCompanionStarType,
            onToggleLensBackground = viewModel::onToggleLensBackground,
            onToggleBinaryMode = viewModel::onToggleBinaryMode,
            onToggleGwOverlay = viewModel::onToggleGwOverlay,
            onReplaySequence = viewModel::onReplaySequence,
            onCycleTimeSpeed = viewModel::onCycleTimeSpeed,
            onToggleAudio = viewModel::onToggleAudio,
            onResetCamera = viewModel::onResetCamera,
            onToggleHudVisibility = viewModel::onToggleHudVisibility,
            onDebugCornerTap = viewModel::onDebugCornerTap,
            onSelectQualityMode = viewModel::onSelectQualityMode,
            onCloseDebugPanel = viewModel::onCloseDebugPanel,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun GlEsUnsupportedScreen() {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.gl_unsupported_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.gl_unsupported_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
