package com.melaik.wifiguard.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF006B57),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEFE5),
    onPrimaryContainer = Color(0xFF00382D),
    secondaryContainer = Color(0xFFCDEFE5),
    onSecondaryContainer = Color(0xFF00382D),
    background = Color(0xFFF1F5F7),
    onBackground = Color(0xFF0B2530),
    surface = Color(0xFFF1F5F7),
    onSurface = Color(0xFF0B2530),
    onSurfaceVariant = Color(0xFF4A626D),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceVariant = Color(0xFFE0E9ED),
    outlineVariant = Color(0xFFCBD8DE),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4FD1B0),
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF0F4A3E),
    onPrimaryContainer = Color(0xFFB9F2E2),
    secondaryContainer = Color(0xFF0F4A3E),
    onSecondaryContainer = Color(0xFFB9F2E2),
    background = Color(0xFF0C1B22),
    onBackground = Color(0xFFE3EDF1),
    surface = Color(0xFF0C1B22),
    onSurface = Color(0xFFE3EDF1),
    onSurfaceVariant = Color(0xFFA0B5BF),
    surfaceContainerLowest = Color(0xFF142831),
    surfaceContainerLow = Color(0xFF142831),
    surfaceVariant = Color(0xFF1E3640),
    outlineVariant = Color(0xFF2B4550),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

@Composable
fun WifiGuardTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
