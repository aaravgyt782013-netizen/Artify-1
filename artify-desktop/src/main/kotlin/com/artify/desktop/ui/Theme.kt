package com.artify.desktop.ui

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Artify brand palette: blue / yellow / green on black.
val BrandBlue = Color(0xFF3D7FFF)
val BrandYellow = Color(0xFFFFD400)
val BrandGreen = Color(0xFF22C55E)
val InkBlack = Color(0xFF0A0C10)
val SurfaceDark = Color(0xFF12151C)
val SurfaceCard = Color(0xFF191E28)
val TextPrimary = Color(0xFFF2F5FA)
val TextSecondary = Color(0xFF9AA4B5)

private val ArtifyColors = darkColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    secondary = BrandYellow,
    onSecondary = Color.Black,
    tertiary = BrandGreen,
    background = InkBlack,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextSecondary,
    error = Color(0xFFFF5D5D),
)

@Composable
fun ArtifyDesktopTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ArtifyColors,
        typography = Typography(),
        content = content,
    )
}
