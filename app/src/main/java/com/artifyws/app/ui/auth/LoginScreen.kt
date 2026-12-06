package com.artifyws.app.ui.auth

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.artifyws.app.R
import com.artifyws.app.ui.common.adaptiveContentWidth

@Composable
fun LoginScreen(
    onLoginWithYouTube: () -> Unit,
    onDiscordLogin: () -> Unit,
    onGoogleLogin: () -> Unit,
    accountState: ArtifyAccountUiState = ArtifyAccountUiState(),
    onDismissAccountMessage: () -> Unit = {},
    onDismissError: (() -> Unit)? = null,
    errorMessage: String? = null,
    isBusy: Boolean = false,
    onOpenDownloads: (() -> Unit)? = null,
) {
    var localError by remember { mutableStateOf<String?>(null) }

    // One-shot entrance: the hero fades in and rises while the card settles.
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val heroAlpha by animateFloatAsState(if (appeared) 1f else 0f, tween(520), label = "heroAlpha")
    val heroRise by animateFloatAsState(if (appeared) 0f else 44f, tween(520), label = "heroRise")

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .fillMaxSize().adaptiveContentWidth(maxWidth = 480.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(padding)
                    .padding(horizontal = 24.dp, vertical = 20.dp)
                    .graphicsLayer { alpha = heroAlpha; translationY = heroRise },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    // Soft brand glow radiating from behind the logo — makes
                    // the first screen feel alive instead of flat.
                    Box(
                        Modifier
                            .size(150.dp)
                            .background(
                                Brush.radialGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f),
                                        Color.Transparent,
                                    ),
                                ),
                                CircleShape,
                            ),
                    )
                    Surface(shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.primaryContainer, tonalElevation = 5.dp) {
                        Image(painter = painterResource(R.drawable.ic_launcher_logo), contentDescription = "Aaravune", modifier = Modifier.padding(16.dp).size(64.dp))
                    }
                }
                Spacer(Modifier.height(22.dp))
                Text(
                    com.artifyws.app.data.admin.RemoteTextState.loginTitle.value ?: "Welcome to Aaravune",
                    style = MaterialTheme.typography.headlineLarge.copy(
                        brush = Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.secondary,
                            ),
                        ),
                    ),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text("Your music. Your mood. Your world.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.height(28.dp))
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Start listening", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            com.artifyws.app.data.admin.RemoteTextState.loginSubtitle.value ?: "Sign in to your Aaravune account or connect YouTube Music.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(onClick = onLoginWithYouTube, enabled = !isBusy && !accountState.busy, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(54.dp)) {
                            Icon(Icons.Rounded.Headphones, contentDescription = null, modifier = Modifier.padding(end = 9.dp))
                            Text("Connect YouTube Music")
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onDiscordLogin, enabled = !isBusy && !accountState.busy, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(54.dp)) {
                            Text("Continue with Discord")
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = { localError = null; onGoogleLogin() }, enabled = !isBusy && !accountState.busy, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(54.dp)) {
                            Text("Continue with Google")
                        }
                        if (accountState.busy) {
                            Spacer(Modifier.height(16.dp))
                            com.artifyws.app.ui.common.ArtifyLoader(size = 46.dp)
                        }
                        accountState.message?.let {
                            Spacer(Modifier.height(10.dp))
                            Text(it, color = if (accountState.signedIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                            TextButton(onClick = onDismissAccountMessage) { Text("Dismiss") }
                        }
                    }
                }
                if (onOpenDownloads != null) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onOpenDownloads) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                        Text("Download Aaravune")
                    }
                }
                (errorMessage ?: localError)?.let {
                    Spacer(Modifier.height(14.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    if (onDismissError != null) TextButton(onClick = onDismissError) { Text("Dismiss") }
                }
            }
        }
    }

}
