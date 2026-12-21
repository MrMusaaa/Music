package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val YtmDarkColorScheme = darkColorScheme(
    primary = YtmRed,
    onPrimary = YtmOnSurface,
    primaryContainer = YtmRedMuted,
    onPrimaryContainer = YtmOnSurface,
    secondary = YtmOnSurface,
    onSecondary = YtmBlack,
    secondaryContainer = YtmSurfaceElevated,
    onSecondaryContainer = YtmOnSurface,
    tertiary = YtmOnSurfaceSecondary,
    onTertiary = YtmBlack,
    background = YtmBlack,
    onBackground = YtmOnSurface,
    surface = YtmSurface,
    onSurface = YtmOnSurface,
    surfaceVariant = YtmSurfaceElevated,
    onSurfaceVariant = YtmOnSurfaceSecondary,
    outline = YtmOutline,
    outlineVariant = YtmOutline,
    error = YtmError,
    onError = YtmOnSurface,
)

@Composable
fun YTMusicTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = YtmDarkColorScheme,
        typography = Typography,
        content = content,
    )
}
