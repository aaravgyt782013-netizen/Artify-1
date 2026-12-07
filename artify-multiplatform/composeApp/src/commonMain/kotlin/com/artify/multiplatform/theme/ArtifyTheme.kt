package com.artify.multiplatform.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The Artify signature palette — identical hexes to the Android app.
val ArtifyBlue = Color(0xFF4D9FFF)
val ArtifyYellow = Color(0xFFFFD34D)
val ArtifyGreen = Color(0xFF4CAF50)
val ArtifyBlack = Color(0xFF050505)
val SplashYellow = Color(0xFFFFF555)
val AdvancementGold = Color(0xFFFFD83D)

private val SignatureScheme = darkColorScheme(
    primary = ArtifyBlue,
    onPrimary = Color(0xFF002E5C),
    primaryContainer = Color(0xFF10386B),
    onPrimaryContainer = Color(0xFFD6E7FF),
    secondary = ArtifyYellow,
    onSecondary = Color(0xFF3F2E00),
    secondaryContainer = Color(0xFF3A3000),
    onSecondaryContainer = Color(0xFFFFE08D),
    tertiary = ArtifyGreen,
    onTertiary = Color(0xFF0E3818),
    tertiaryContainer = Color(0xFF0B5227),
    onTertiaryContainer = Color(0xFF9CF6B7),
    background = ArtifyBlack,
    onBackground = Color(0xFFE8ECF1),
    surface = ArtifyBlack,
    onSurface = Color(0xFFE8ECF1),
    surfaceContainerLow = Color(0xFF090909),
    surfaceContainer = Color(0xFF0D0D0D),
    surfaceContainerHigh = Color(0xFF141414),
    onSurfaceVariant = Color(0xFFB8C0CA),
    outlineVariant = Color(0xFF2A2A2A),
)

/** The default theme is ALWAYS black — blue / yellow / green on black, both modes. */
@Composable
fun ArtifyTheme(content: @Composable () -> Unit) {
    isSystemInDarkTheme() // acknowledged: the signature palette ignores it, like on Android
    MaterialTheme(colorScheme = SignatureScheme, content = content)
}
