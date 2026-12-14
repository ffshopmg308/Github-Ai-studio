package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme =
  darkColorScheme(
    primary = ElectricOrange,
    onPrimary = Color.White,
    primaryContainer = ElectricOrangeDark,
    onPrimaryContainer = Color.White,
    secondary = SkyCyan,
    onSecondary = ObsidianBg,
    secondaryContainer = SlateSurfaceElevated,
    onSecondaryContainer = TextPrimary,
    tertiary = TelemetryGreen,
    onTertiary = ObsidianBg,
    tertiaryContainer = TelemetryGreenMuted,
    onTertiaryContainer = TelemetryGreen,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = SlateBorder,
    error = AlertRed,
    onError = Color.White,
  )

private val LightColorScheme =
  lightColorScheme(
    primary = ElectricOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4D6),
    onPrimaryContainer = ElectricOrangeDark,
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceVariant,
    onSecondaryContainer = LightTextPrimary,
    tertiary = Color(0xFF16A34A),
    onTertiary = Color.White,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = Color(0xFFCBD5E1),
    error = AlertRed,
    onError = Color.White,
  )

@Composable
fun TaskPilotTheme(
  darkTheme: Boolean = true,
  content: @Composable () -> Unit,
) {
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

  MaterialTheme(
    colorScheme = colorScheme,
    typography = TaskPilotTypography,
    content = content,
  )
}
