package com.mcp.bunservice.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class AccentColor(val light: Color, val dark: Color, val label: String) {
    BLUE(BluePrimary, BlueDark, "Blue"),
    TEAL(TealPrimary, TealDark, "Teal"),
    INDIGO(IndigoPrimary, IndigoDark, "Indigo"),
    PURPLE(PurplePrimary, PurpleDark, "Purple"),
    GREEN(GreenPrimary, GreenDark, "Green"),
    ORANGE(OrangePrimary, OrangeDark, "Orange"),
    RED(RedPrimary, RedDark, "Red"),
    GRAY(GrayPrimary, GrayDark, "Gray"),
}

data class SpacingConfig(
    val cornerRadius: Int = 10,
)

val LocalSpacingConfig = staticCompositionLocalOf { SpacingConfig() }

@Composable
fun BunServiceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accentColor: AccentColor = AccentColor.BLUE,
    spacing: SpacingConfig = SpacingConfig(),
    content: @Composable () -> Unit,
) {
    val primary = if (darkTheme) accentColor.dark else accentColor.light
    val background = if (darkTheme) DarkBackground else LightBackground
    val surface = if (darkTheme) DarkSurface else LightSurface
    val secondaryBg = if (darkTheme) DarkSecondaryBg else LightSecondaryBg
    val textColor = if (darkTheme) DarkTextColor else LightTextColor
    val secondaryText = if (darkTheme) DarkSecondaryText else LightSecondaryText
    val separator = if (darkTheme) DarkSeparator else LightSeparator

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = primary.copy(alpha = 0.3f),
            onPrimaryContainer = primary,
            secondary = secondaryBg,
            onSecondary = textColor,
            secondaryContainer = secondaryBg,
            onSecondaryContainer = textColor,
            tertiary = primary,
            onTertiary = Color.White,
            background = background,
            onBackground = textColor,
            surface = surface,
            onSurface = textColor,
            surfaceVariant = secondaryBg,
            onSurfaceVariant = secondaryText,
            outline = separator,
            outlineVariant = separator,
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = primary.copy(alpha = 0.1f),
            onPrimaryContainer = primary,
            secondary = secondaryBg,
            onSecondary = textColor,
            secondaryContainer = secondaryBg,
            onSecondaryContainer = textColor,
            tertiary = primary,
            onTertiary = Color.White,
            background = background,
            onBackground = textColor,
            surface = surface,
            onSurface = textColor,
            surfaceVariant = secondaryBg,
            onSurfaceVariant = secondaryText,
            outline = separator,
            outlineVariant = separator,
        )
    }

    CompositionLocalProvider(LocalSpacingConfig provides spacing) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
        )
    }
}