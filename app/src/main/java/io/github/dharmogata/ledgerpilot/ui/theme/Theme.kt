package io.github.dharmogata.ledgerpilot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF1B5E50),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB7EBDC),
    onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4B635C),
    secondaryContainer = Color(0xFFCDE8DF),
    tertiary = Color(0xFF8A5100),
    tertiaryContainer = Color(0xFFFFDCBE),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFF9DEDC),
    background = Color(0xFFF6FAF8),
    surface = Color(0xFFF6FAF8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5F2),
    surfaceContainer = Color(0xFFEAEFEC),
    surfaceContainerHigh = Color(0xFFE4E9E6),
    surfaceContainerHighest = Color(0xFFDEE4E1),
    surfaceVariant = Color(0xFFDBE5E0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9BD0C0),
    onPrimary = Color(0xFF00382E),
    primaryContainer = Color(0xFF005143),
    onPrimaryContainer = Color(0xFFB7EBDC),
    secondary = Color(0xFFB1CCC3),
    secondaryContainer = Color(0xFF334B45),
    tertiary = Color(0xFFFFB870),
    tertiaryContainer = Color(0xFF693C00),
    error = Color(0xFFF2B8B5),
    errorContainer = Color(0xFF8C1D18),
    background = Color(0xFF0F1513),
    surface = Color(0xFF0F1513),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF171D1B),
    surfaceContainer = Color(0xFF1B211F),
    surfaceContainerHigh = Color(0xFF252B29),
    surfaceContainerHighest = Color(0xFF303634),
    surfaceVariant = Color(0xFF3F4945),
)

@Composable
fun LedgerPilotTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
