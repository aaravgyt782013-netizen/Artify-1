package com.artifyws.app.ui.common

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.foundation.Canvas

/**
 * The Artify brand loader: a blue→yellow gradient disc with a breathing
 * halo ring. Used everywhere a whole screen (not just one row or button)
 * waits on a first load, so loading always looks intentional and on-brand
 * instead of a bare spinner.
 */
@Composable
fun ArtifyLoader(modifier: Modifier = Modifier, size: Dp = 64.dp, icon: ImageVector = Icons.Rounded.MusicNote) {
    val transition = rememberInfiniteTransition(label = "artifyLoader")
    val breathe by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "loaderScale",
    )
    val haloAlpha by transition.animateFloat(
        initialValue = 0.10f,
        targetValue = 0.32f,
        animationSpec = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "loaderHalo",
    )
    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.secondary

    Box(modifier.size(size * 1.9f), contentAlignment = Alignment.Center) {
        // Soft halo that breathes in step with the disc.
        Canvas(Modifier.size(size * 1.9f)) {
            val stroke = this.size.minDimension * 0.012f
            drawCircle(
                color = primary.copy(alpha = haloAlpha),
                radius = this.size.minDimension / 2f - stroke,
                style = Stroke(width = stroke),
            )
        }
        Box(
            Modifier
                .size(size * breathe)
                .background(
                    Brush.linearGradient(listOf(primary, accent)),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(size * 0.46f),
            )
        }
    }
}

/**
 * The full-screen "this screen is loading" state, shared across the app.
 * Branded [ArtifyLoader] + optional message.
 */
@Composable
fun ExpressiveLoadingIndicator(message: String? = null, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ArtifyLoader()
            if (!message.isNullOrBlank()) {
                Spacer(Modifier.height(16.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Compact shared loader for pagination, buttons and row-level work. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveInlineLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 22.dp,
    @Suppress("UNUSED_PARAMETER") strokeWidth: Dp = 2.5.dp,
) {
    LoadingIndicator(
        modifier = modifier.size(size),
        color = color,
    )
}
