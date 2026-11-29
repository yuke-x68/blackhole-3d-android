package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ObservatoryDarkColorScheme = darkColorScheme(
    primary = AccretionAmber,
    onPrimary = AccretionAmberDark,
    primaryContainer = AccretionAmberDark,
    onPrimaryContainer = AccretionAmber,
    secondary = DopplerIceBlue,
    onSecondary = DopplerIceBlueDark,
    secondaryContainer = DopplerIceBlueDark,
    onSecondaryContainer = DopplerIceBlue,
    tertiary = PhotonWhite,
    background = SpaceVoid,
    onBackground = TelemetryTextPrimary,
    surface = ObservatorySurface,
    onSurface = TelemetryTextPrimary,
    surfaceVariant = ObservatorySurfaceContainer,
    onSurfaceVariant = TelemetryTextSecondary,
    surfaceContainerHigh = ObservatorySurfaceHigh,
    outline = MonitorHairline,
    error = AlertRed,
)

@Composable
fun BlackHoleTheme(
    content: @Composable () -> Unit,
) {
    // Space observatory aesthetic is intentionally dark to preserve contrast with deep-space rendering
    MaterialTheme(
        colorScheme = ObservatoryDarkColorScheme,
        typography = ObservatoryTypography,
        content = content,
    )
}
