package com.agentos.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val AgentOSColorScheme = darkColorScheme(
    background = AgentColors.Background,
    surface = AgentColors.Surface,
    primary = AgentColors.Accent,
    secondary = AgentColors.AccentBright,
    error = AgentColors.Error,
    onBackground = AgentColors.TextPrimary,
    onSurface = AgentColors.TextPrimary,
    onPrimary = AgentColors.Background,
    onSecondary = AgentColors.Background,
    // The rest of the Material 3 roles in AgentOS colours — without them, tonal buttons, chips,
    // sheets and tab indicators fell back to M3's baseline purple (Health/Maps screens, 2026-11-06).
    primaryContainer = androidx.compose.ui.graphics.Color(0xFF0B4A55),
    onPrimaryContainer = AgentColors.TextPrimary,
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFF123F4E),
    onSecondaryContainer = AgentColors.TextPrimary,
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFF1A2E4A),
    onSurfaceVariant = AgentColors.TextMuted,
    outline = androidx.compose.ui.graphics.Color(0xFF2E4466),
    outlineVariant = androidx.compose.ui.graphics.Color(0xFF1A2E4A),
    surfaceContainerLowest = AgentColors.Background,
    surfaceContainerLow = androidx.compose.ui.graphics.Color(0xFF0D1B2A),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFF0F1E33),
    surfaceContainerHigh = AgentColors.Surface,
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFF16294A),
    inverseSurface = AgentColors.TextPrimary,
    inverseOnSurface = AgentColors.Background,
    inversePrimary = AgentColors.Accent,
)

/** AgentOS is dark-only by design (background #0A0E1A) — it does not follow system light/dark. */
@Composable
fun AgentOSTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AgentOSColorScheme,
        typography = AgentTypography,
        shapes = AgentMaterialShapes,
        content = content,
    )
}
