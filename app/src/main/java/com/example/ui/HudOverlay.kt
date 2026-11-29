package com.example.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.config.BinaryMode
import com.example.config.CompanionStarType
import com.example.config.JetActivityMode
import com.example.config.LensBackgroundType
import com.example.config.QualityMode
import com.example.config.SimulationConfig
import com.example.config.SimulationPresetId
import com.example.config.TimeSpeedMode
import com.example.core.RenderTelemetry
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Minimal space-observation monitor HUD for Phase 3 (all 6 presets).
 *
 * - Top-left: Kid-safe Back button (0.6s press-and-hold ring OR 2 quick taps) + active preset badge
 * - Top-right: Invisible 3-tap diagnostics hotspot + HUD hide/show toggle (鑑賞モード)
 * - Bottom-right: Scene-specific actions (row 1) + 3-step Time Speed + Camera Reset 「リセット」 (row 2)
 */
@Composable
fun HudOverlay(
    uiState: SimulatorUiState,
    onNavigateHome: () -> Unit,
    onThrowStar: () -> Unit,
    onToggleJetActivity: () -> Unit,
    onToggleCompanionStar: () -> Unit,
    onToggleLensBackground: () -> Unit,
    onToggleBinaryMode: () -> Unit,
    onToggleGwOverlay: () -> Unit,
    onReplaySequence: () -> Unit,
    onCycleTimeSpeed: () -> Unit,
    onToggleAudio: () -> Unit,
    onResetCamera: () -> Unit,
    onToggleHudVisibility: () -> Unit,
    onDebugCornerTap: () -> Unit,
    onSelectQualityMode: (QualityMode) -> Unit,
    onCloseDebugPanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val activeParams = SimulationConfig.presetFor(uiState.activePreset)

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        // Top-left: Kid-safe Back button + restrained active target indicator
        AnimatedVisibility(
            visible = uiState.isHudVisible,
            enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut(spring(stiffness = Spring.StiffnessMediumLow)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(end = 60.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KidSafeBackButton(onNavigateHome = onNavigateHome)
                val badgeSubtitle = if (
                    activeParams.presetId == SimulationPresetId.BINARY_MERGER &&
                    uiState.binaryMode == BinaryMode.NASA_DANCE
                ) {
                    stringResource(R.string.preset_binary_dance_subtitle)
                } else {
                    stringResource(activeParams.subtitleRes)
                }
                ActivePresetBadge(
                    title = stringResource(activeParams.titleRes),
                    subtitle = badgeSubtitle,
                    accentColor = when (activeParams.presetId) {
                        SimulationPresetId.M87_JET,
                        SimulationPresetId.XRAY_BINARY,
                        SimulationPresetId.BINARY_MERGER,
                        -> colorScheme.secondary
                        else -> colorScheme.primary
                    },
                )
            }
        }

        // Top-right: invisible 3-tap diagnostics hotspot stacked cleanly above HUD visibility toggle
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.align(Alignment.TopEnd),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .testTag("debug_corner_hotspot")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDebugCornerTap,
                    ),
            )

            val toggleDesc = stringResource(
                if (uiState.isHudVisible) R.string.cd_toggle_hud_hide else R.string.cd_toggle_hud_show,
            )
            Surface(
                onClick = onToggleHudVisibility,
                shape = CircleShape,
                color = colorScheme.surface.copy(alpha = if (uiState.isHudVisible) 0.62f else 0.32f),
                border = BorderStroke(
                    width = 1.dp,
                    color = colorScheme.outline.copy(alpha = if (uiState.isHudVisible) 0.22f else 0.12f),
                ),
                modifier = Modifier
                    .size(48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("hud_visibility_toggle")
                    .semantics { contentDescription = toggleDesc },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (uiState.isHudVisible) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                        contentDescription = null,
                        tint = colorScheme.onSurface.copy(alpha = if (uiState.isHudVisible) 0.86f else 0.50f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // Bottom-right: Scene-specific interactive controls + Time Speed + Camera Reset 「リセット」
        AnimatedVisibility(
            visible = uiState.isHudVisible,
            enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                scaleIn(initialScale = 0.92f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut(spring(stiffness = Spring.StiffnessMediumLow)) +
                scaleOut(targetScale = 0.92f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            modifier = Modifier.align(Alignment.BottomEnd),
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Row 1: Preset-specific actions (all 6 presets now have real physical interactions)
                PresetSpecificActionsRow(
                    uiState = uiState,
                    onThrowStar = onThrowStar,
                    onToggleJetActivity = onToggleJetActivity,
                    onToggleCompanionStar = onToggleCompanionStar,
                    onToggleLensBackground = onToggleLensBackground,
                    onToggleBinaryMode = onToggleBinaryMode,
                    onToggleGwOverlay = onToggleGwOverlay,
                    onReplaySequence = onReplaySequence,
                )

                // Row 2: Audio Mute/Unmute + 3-step Time Speed + Camera Reset (katakana 「リセット」)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val audioDesc = stringResource(
                        if (uiState.isAudioEnabled) R.string.cd_audio_off else R.string.cd_audio_on,
                    )
                    Surface(
                        onClick = onToggleAudio,
                        shape = CircleShape,
                        color = if (uiState.isAudioEnabled) {
                            colorScheme.secondary.copy(alpha = 0.22f)
                        } else {
                            colorScheme.surface.copy(alpha = 0.72f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (uiState.isAudioEnabled) {
                                colorScheme.secondary.copy(alpha = 0.65f)
                            } else {
                                colorScheme.outline.copy(alpha = 0.30f)
                            },
                        ),
                        tonalElevation = 4.dp,
                        modifier = Modifier
                            .size(52.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("audio_toggle_button")
                            .semantics { contentDescription = audioDesc },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (uiState.isAudioEnabled) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
                                contentDescription = null,
                                tint = if (uiState.isAudioEnabled) {
                                    colorScheme.secondary
                                } else {
                                    colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    val speedLabel = when (uiState.timeSpeedMode) {
                        TimeSpeedMode.SLOW -> stringResource(R.string.speed_slow)
                        TimeSpeedMode.NORMAL -> stringResource(R.string.speed_normal)
                        TimeSpeedMode.FAST -> stringResource(R.string.speed_fast)
                    }
                    val speedIcon = when (uiState.timeSpeedMode) {
                        TimeSpeedMode.SLOW -> Icons.Filled.SlowMotionVideo
                        TimeSpeedMode.NORMAL -> Icons.Filled.PlayArrow
                        TimeSpeedMode.FAST -> Icons.Filled.FastForward
                    }
                    val isModifiedSpeed = uiState.timeSpeedMode != TimeSpeedMode.NORMAL

                    HudActionPill(
                        label = speedLabel,
                        icon = speedIcon,
                        accentColor = if (isModifiedSpeed) colorScheme.secondary else colorScheme.onSurfaceVariant,
                        highlighted = isModifiedSpeed,
                        contentDesc = stringResource(R.string.cd_time_speed),
                        testTag = "time_speed_button",
                        onClick = onCycleTimeSpeed,
                    )

                    HudActionPill(
                        label = stringResource(R.string.action_camera_reset),
                        icon = Icons.Filled.CenterFocusStrong,
                        accentColor = colorScheme.primary,
                        highlighted = false,
                        borderOverride = colorScheme.primary.copy(alpha = 0.45f),
                        contentDesc = stringResource(R.string.cd_camera_reset),
                        testTag = "camera_reset_button",
                        onClick = onResetCamera,
                    )
                }
            }
        }

        // Hidden Parent/Developer Observatory Diagnostics Panel (triggered via top-right triple-tap)
        AnimatedVisibility(
            visible = uiState.isDebugPanelVisible,
            enter = fadeIn(spring(stiffness = Spring.StiffnessMedium)) +
                scaleIn(initialScale = 0.94f, animationSpec = spring(stiffness = Spring.StiffnessMedium)),
            exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                scaleOut(targetScale = 0.94f, animationSpec = spring(stiffness = Spring.StiffnessMedium)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 56.dp),
        ) {
            DiagnosticsDebugPanel(
                telemetry = uiState.telemetry,
                selectedQuality = uiState.qualityMode,
                onSelectQuality = onSelectQualityMode,
                onClose = onCloseDebugPanel,
            )
        }
    }
}

/**
 * Kid-safe Back button:
 * - Holding for 600ms fills a circular progress ring and returns to Home.
 * - Alternatively, 2 quick consecutive taps (within 480ms) also return to Home.
 */
@Composable
private fun KidSafeBackButton(
    onNavigateHome: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val latestOnNavigateHome by rememberUpdatedState(onNavigateHome)
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    val backDesc = stringResource(R.string.cd_back_button)

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(
            width = 1.dp,
            color = if (progress.value > 0.02f) {
                colorScheme.primary.copy(alpha = 0.85f)
            } else {
                colorScheme.outline.copy(alpha = 0.32f)
            },
        ),
        tonalElevation = 4.dp,
        modifier = Modifier
            .height(52.dp)
            .minimumInteractiveComponentSize()
            .testTag("back_home_button")
            .semantics {
                contentDescription = backDesc
                onClick(label = backDesc) {
                    latestOnNavigateHome()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var triggeredByHold = false
                    val holdJob = scope.launch {
                        try {
                            progress.snapTo(0f)
                            progress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = BACK_HOLD_DURATION_MS,
                                    easing = LinearEasing,
                                ),
                            )
                            triggeredByHold = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnNavigateHome()
                        } catch (_: CancellationException) {
                            // Released before hold completed
                        }
                    }

                    val up = waitForUpOrCancellation()
                    if (!triggeredByHold) {
                        holdJob.cancel()
                        scope.launch { progress.animateTo(0f, animationSpec = tween(160)) }
                        if (up != null) {
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastTapTimeMs <= BACK_DOUBLE_TAP_WINDOW_MS) {
                                lastTapTimeMs = 0L
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestOnNavigateHome()
                            } else {
                                lastTapTimeMs = now
                            }
                        }
                    } else {
                        scope.launch { progress.snapTo(0f) }
                    }
                }
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 8.dp, end = 14.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(34.dp),
            ) {
                val trackColor = colorScheme.outline.copy(alpha = 0.25f)
                val sweepColor = colorScheme.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 2.5.dp.toPx()
                    drawCircle(
                        color = trackColor,
                        style = Stroke(width = strokeWidth),
                    )
                    if (progress.value > 0.01f) {
                        drawArc(
                            color = sweepColor,
                            startAngle = -90f,
                            sweepAngle = 360f * progress.value,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column {
                Text(
                    text = stringResource(R.string.action_back),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colorScheme.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(R.string.action_back_hint),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ActivePresetBadge(
    title: String,
    subtitle: String,
    accentColor: Color,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surface.copy(alpha = 0.56f),
        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.22f)),
        modifier = Modifier.testTag("active_preset_badge"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
            Spacer(modifier = Modifier.width(7.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PresetSpecificActionsRow(
    uiState: SimulatorUiState,
    onThrowStar: () -> Unit,
    onToggleJetActivity: () -> Unit,
    onToggleCompanionStar: () -> Unit,
    onToggleLensBackground: () -> Unit,
    onToggleBinaryMode: () -> Unit,
    onToggleGwOverlay: () -> Unit,
    onReplaySequence: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current

    when (uiState.activePreset) {
        SimulationPresetId.SGR_A_STAR -> {
            HudActionPill(
                label = stringResource(R.string.action_throw_star),
                icon = Icons.Filled.AutoAwesome,
                accentColor = colorScheme.primary,
                highlighted = true,
                contentDesc = stringResource(R.string.cd_throw_star),
                testTag = "throw_star_button",
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onThrowStar()
                },
            )
        }

        SimulationPresetId.M87_JET -> {
            val isActive = uiState.jetActivityMode == JetActivityMode.ACTIVE
            HudActionPill(
                label = stringResource(if (isActive) R.string.action_jet_active else R.string.action_jet_quiet),
                icon = if (isActive) Icons.Filled.Bolt else Icons.Outlined.Bolt,
                accentColor = if (isActive) colorScheme.secondary else colorScheme.onSurfaceVariant,
                highlighted = isActive,
                contentDesc = stringResource(R.string.cd_jet_power_toggle),
                testTag = "jet_power_toggle_button",
                onClick = onToggleJetActivity,
            )
        }

        SimulationPresetId.XRAY_BINARY -> {
            val isBlue = uiState.companionStarType == CompanionStarType.BLUE_SUPERGIANT
            HudActionPill(
                label = stringResource(if (isBlue) R.string.action_star_blue else R.string.action_star_red),
                icon = Icons.Filled.WbSunny,
                accentColor = if (isBlue) colorScheme.secondary else colorScheme.primary,
                highlighted = true,
                contentDesc = stringResource(R.string.cd_companion_toggle),
                testTag = "companion_star_toggle_button",
                onClick = onToggleCompanionStar,
            )
        }

        SimulationPresetId.BINARY_MERGER -> {
            val isDance = uiState.binaryMode == BinaryMode.NASA_DANCE
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HudActionPill(
                    label = stringResource(if (isDance) R.string.action_binary_dance else R.string.action_binary_merger),
                    icon = Icons.Filled.Loop,
                    accentColor = if (isDance) colorScheme.primary else colorScheme.secondary,
                    highlighted = true,
                    contentDesc = stringResource(R.string.cd_binary_mode_toggle),
                    testTag = "binary_mode_toggle_button",
                    onClick = onToggleBinaryMode,
                )
                if (!isDance) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HudActionPill(
                            label = stringResource(R.string.action_replay),
                            icon = Icons.Filled.Replay,
                            accentColor = colorScheme.primary,
                            highlighted = false,
                            borderOverride = colorScheme.primary.copy(alpha = 0.45f),
                            contentDesc = stringResource(R.string.cd_replay_sequence),
                            testTag = "replay_sequence_button",
                            onClick = onReplaySequence,
                        )
                        HudActionPill(
                            label = stringResource(if (uiState.isGwOverlayEnabled) R.string.action_gw_on else R.string.action_gw_off),
                            icon = Icons.Filled.Waves,
                            accentColor = if (uiState.isGwOverlayEnabled) colorScheme.secondary else colorScheme.onSurfaceVariant,
                            highlighted = uiState.isGwOverlayEnabled,
                            contentDesc = stringResource(R.string.cd_gw_overlay_toggle),
                            testTag = "gw_overlay_toggle_button",
                            onClick = onToggleGwOverlay,
                        )
                    }
                }
            }
        }

        SimulationPresetId.GRAVITATIONAL_LENS -> {
            val isGalaxy = uiState.lensBackgroundType == LensBackgroundType.SPIRAL_GALAXY
            HudActionPill(
                label = stringResource(if (isGalaxy) R.string.action_bg_galaxy else R.string.action_bg_milkyway),
                icon = Icons.Filled.Public,
                accentColor = if (isGalaxy) colorScheme.secondary else colorScheme.primary,
                highlighted = true,
                contentDesc = stringResource(R.string.cd_lens_bg_toggle),
                testTag = "lens_bg_toggle_button",
                onClick = onToggleLensBackground,
            )
        }

        SimulationPresetId.TIDAL_DISRUPTION -> {
            HudActionPill(
                label = stringResource(R.string.action_replay),
                icon = Icons.Filled.Replay,
                accentColor = colorScheme.primary,
                highlighted = true,
                contentDesc = stringResource(R.string.cd_replay_sequence),
                testTag = "replay_sequence_button",
                onClick = onReplaySequence,
            )
        }
    }
}

@Composable
private fun HudActionPill(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    highlighted: Boolean,
    contentDesc: String,
    testTag: String,
    onClick: () -> Unit,
    borderOverride: Color? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor = if (highlighted) {
        accentColor.copy(alpha = 0.22f)
    } else {
        colorScheme.surface.copy(alpha = 0.72f)
    }
    val borderColor = borderOverride ?: if (highlighted) {
        accentColor.copy(alpha = 0.65f)
    } else {
        colorScheme.outline.copy(alpha = 0.30f)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
        border = BorderStroke(width = 1.dp, color = borderColor),
        tonalElevation = 4.dp,
        modifier = Modifier
            .height(52.dp)
            .minimumInteractiveComponentSize()
            .testTag(testTag)
            .semantics { contentDescription = contentDesc },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.padding(horizontal = 15.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DiagnosticsDebugPanel(
    telemetry: RenderTelemetry,
    selectedQuality: QualityMode,
    onSelectQuality: (QualityMode) -> Unit,
    onClose: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colorScheme.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.35f)),
        tonalElevation = 8.dp,
        modifier = Modifier
            .widthIn(min = 264.dp, max = 320.dp)
            .testTag("debug_panel"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.debug_panel_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.secondary,
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("debug_panel_close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_close_debug),
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MetricCell(
                    label = stringResource(R.string.debug_fps_label),
                    value = String.format(Locale.US, "%.1f", telemetry.fps),
                    accent = if (telemetry.fps >= 30f) colorScheme.secondary else colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                MetricCell(
                    label = stringResource(R.string.debug_frame_ms_label),
                    value = String.format(Locale.US, "%.1f ms", telemetry.frameTimeMs),
                    accent = colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MetricCell(
                    label = stringResource(R.string.debug_mode_label),
                    value = telemetry.activePresetCodeName,
                    accent = colorScheme.primary,
                    modifier = Modifier.weight(1.2f),
                )
                MetricCell(
                    label = stringResource(R.string.debug_speed_label),
                    value = String.format(Locale.US, "%.2fx", telemetry.timeSpeedMultiplier),
                    accent = colorScheme.secondary,
                    modifier = Modifier.weight(0.8f),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MetricCell(
                    label = stringResource(R.string.debug_scale_label),
                    value = "${(telemetry.renderScale * 100).toInt()}% (${telemetry.renderWidth}x${telemetry.renderHeight})",
                    accent = colorScheme.onSurface,
                    modifier = Modifier.weight(1.35f),
                )
                MetricCell(
                    label = stringResource(R.string.debug_steps_label),
                    value = "${telemetry.maxSteps} (${telemetry.activeTierLabel})",
                    accent = colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MetricCell(
                    label = stringResource(R.string.debug_hdr_label),
                    value = if (telemetry.isHdrFloatActive) "RGBA16F + ACES" else "RGBA8 FALLBACK",
                    accent = if (telemetry.isHdrFloatActive) colorScheme.secondary else colorScheme.primary,
                    modifier = Modifier.weight(1.25f),
                )
                MetricCell(
                    label = stringResource(R.string.debug_cam_label),
                    value = String.format(Locale.US, "r=%.1f rs", telemetry.cameraDistance),
                    accent = colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = stringResource(R.string.debug_quality_label),
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val options = listOf(
                    QualityMode.AUTO to stringResource(R.string.debug_quality_auto),
                    QualityMode.HIGH to stringResource(R.string.debug_quality_high),
                    QualityMode.MEDIUM to stringResource(R.string.debug_quality_medium),
                    QualityMode.LOW to stringResource(R.string.debug_quality_low),
                )
                options.forEach { (mode, label) ->
                    val isSelected = selectedQuality == mode
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) {
                            colorScheme.primary.copy(alpha = 0.24f)
                        } else {
                            colorScheme.surfaceVariant.copy(alpha = 0.72f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) colorScheme.primary else colorScheme.outline,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .testTag("quality_option_${mode.name.lowercase(Locale.US)}")
                            .clickable(role = Role.RadioButton) { onSelectQuality(mode) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                maxLines = 1,
            )
        }
    }
}

private const val BACK_HOLD_DURATION_MS = 600
private const val BACK_DOUBLE_TAP_WINDOW_MS = 480L
