package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val CinemaDarkColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = ObsidianDeep,
    primaryContainer = AmberGoldContainer,
    onPrimaryContainer = AmberGoldBright,
    secondary = IceCyan,
    onSecondary = ObsidianDeep,
    secondaryContainer = IceCyanContainer,
    onSecondaryContainer = IceCyan,
    tertiary = EmeraldReady,
    onTertiary = ObsidianDeep,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldReady,
    error = CoralError,
    onError = ObsidianDeep,
    errorContainer = CoralContainer,
    onErrorContainer = CoralError,
    background = ObsidianBg,
    onBackground = AlabasterText,
    surface = SurfaceCard,
    onSurface = AlabasterText,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = SteelMuted,
    outline = SubtleStroke,
    outlineVariant = SlateDim
)

@Composable
fun AirBridgeTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CinemaDarkColorScheme,
        typography = AirBridgeTypography,
        content = content
    )
}
