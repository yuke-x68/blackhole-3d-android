package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.config.BlackHoleParams
import com.example.config.SimulationConfig
import com.example.config.SimulationPresetId
import java.util.Locale

/**
 * Screen A: Picture-book / Space-Encyclopedia Home Grid for all 6 black hole simulations.
 *
 * Adapts cleanly without scrolling:
 * - Portrait phones: 2 columns x 3 rows
 * - Landscape phones / tablets: 3 columns x 2 rows
 *
 * Uses realistic scientific visualization thumbnails with dark observatory framing and
 * prominent hiragana titles so a 3-year-old can recognize and tap any phenomenon directly.
 */
@Composable
fun HomeScreen(
    onSelectPreset: (SimulationPresetId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val presets = SimulationConfig.ALL_PRESETS

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colorScheme.surface.copy(alpha = 0.55f),
                        colorScheme.background,
                        colorScheme.background,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("home_screen"),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            val isLandscape = maxWidth >= maxHeight
            val isWideScreen = maxWidth >= 600.dp
            val isCompact = isLandscape && maxHeight < 460.dp
            val columnCount = if (isLandscape) 3 else 2
            val gridGap = if (isWideScreen) 14.dp else 10.dp
            val rows = presets.chunked(columnCount)

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(if (isLandscape) 10.dp else 12.dp),
            ) {
                // Restrained Space Observatory Header
                ObservatoryHomeHeader(compact = isCompact)

                // Full-screen 6-card grid filling remaining height with zero scroll required
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(gridGap),
                ) {
                    rows.forEachIndexed { rowIndex, rowPresets ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(gridGap),
                        ) {
                            rowPresets.forEachIndexed { colIndex, preset ->
                                val catalogIndex = rowIndex * columnCount + colIndex + 1
                                PresetSelectionCard(
                                    preset = preset,
                                    catalogIndex = catalogIndex,
                                    compact = isCompact,
                                    onClick = { onSelectPreset(preset.presetId) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ObservatoryHomeHeader(
    compact: Boolean,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = if (compact) 0.dp else 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 8.dp else 10.dp)
                .clip(CircleShape)
                .background(colorScheme.primary),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = stringResource(R.string.app_name),
                style = if (compact) {
                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                } else {
                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                },
                color = colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!compact) {
                Text(
                    text = stringResource(R.string.home_subtitle),
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PresetSelectionCard(
    preset: BlackHoleParams,
    catalogIndex: Int,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val title = stringResource(preset.titleRes)
    val subtitle = stringResource(preset.subtitleRes)
    val accent = when (preset.presetId) {
        SimulationPresetId.M87_JET,
        SimulationPresetId.XRAY_BINARY,
        SimulationPresetId.BINARY_MERGER,
        -> colorScheme.secondary
        else -> colorScheme.primary
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = colorScheme.surface,
        border = BorderStroke(1.dp, colorScheme.outline),
        tonalElevation = 2.dp,
        modifier = modifier
            .testTag("preset_card_${preset.presetId.name.lowercase(Locale.US)}")
            .semantics { contentDescription = "$title $subtitle" },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Realistic scientific visualization thumbnail
            Image(
                painter = painterResource(id = preset.thumbnailRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            // Deep space bottom scrim for razor-sharp Japanese legibility without washing out image
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x55020306),
                            0.36f to Color.Transparent,
                            0.62f to Color(0x88020306),
                            1.0f to Color(0xEB020306),
                        ),
                    ),
            )

            // Top-start scientific catalog plate badge (e.g., 01 · SGR A*)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colorScheme.background.copy(alpha = 0.68f),
                border = BorderStroke(0.75.dp, accent.copy(alpha = 0.42f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (compact) 8.dp else 10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = String.format(Locale.US, "%02d · %s", catalogIndex, preset.codeName),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = colorScheme.onSurface.copy(alpha = 0.90f),
                        maxLines = 1,
                    )
                }
            }

            // Bottom-start kid-friendly hiragana title + subtle scientific subtitle
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 9.dp else 12.dp),
            ) {
                Text(
                    text = title,
                    style = if (compact) {
                        MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    } else {
                        MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    },
                    color = colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
