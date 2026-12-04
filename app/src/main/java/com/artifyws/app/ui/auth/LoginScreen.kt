package com.artifyws.app.ui.auth

import androidx.compose.foundation.Image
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.artifyws.app.R
import com.artifyws.app.ui.common.adaptiveContentWidth

@Composable
fun LoginScreen(
    onLoginWithYouTube: () -> Unit,
    onDiscordLogin: () -> Unit,
    onEmailLogin: (String, String) -> Unit,
    onEmailRegister: (String, String) -> Unit,
    onEmailVerify: (String, String) -> Unit,
    accountState: ArtifyAccountUiState = ArtifyAccountUiState(),
    onDismissAccountMessage: () -> Unit = {},
    onDismissError: (() -> Unit)? = null,
    errorMessage: String? = null,
    isBusy: Boolean = false,
    onOpenDownloads: (() -> Unit)? = null,
) {
    var showEmailDialog by remember { mutableStateOf(false) }
    var isSignup by remember { mutableStateOf(false) }
    var emailStep by remember { mutableStateOf(EmailStep.EMAIL) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var verificationCode by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.fillMaxSize().adaptiveContentWidth(maxWidth = 480.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(padding)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Surface(shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.primaryContainer, tonalElevation = 5.dp) {
                    Image(painter = painterResource(R.drawable.ic_launcher_logo), contentDescription = "Artify", modifier = Modifier.padding(16.dp).size(64.dp))
                }
                Spacer(Modifier.height(22.dp))
                Text("Welcome to Artify", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text("Your music. Your mood. Your world.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.height(28.dp))
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Start listening", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text("Sign in to your Artify account or connect YouTube Music.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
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
                        OutlinedButton(onClick = { showEmailDialog = true; emailStep = EmailStep.EMAIL; localError = null }, enabled = !isBusy && !accountState.busy, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(54.dp)) {
                            Text("Continue with Email")
                        }
                        if (accountState.busy) {
                            Spacer(Modifier.height(12.dp))
                            androidx.compose.material3.CircularProgressIndicator()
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
                        Text("Download Artify")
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

    if (showEmailDialog) {
        // Advance to the code entry step as soon as the server accepted the
        // signup (it sends the Resend verification email at that point).
        LaunchedEffect(accountState.needsVerification) {
            if (accountState.needsVerification) emailStep = EmailStep.CODE
        }
        AlertDialog(
            onDismissRequest = { if (!accountState.busy) showEmailDialog = false },
            title = {
                Text(
                    when (emailStep) {
                        EmailStep.EMAIL -> if (isSignup) "Create Artify account" else "Sign in with email"
                        EmailStep.PASSWORD -> if (isSignup) "Create Artify account" else "Sign in with email"
                        EmailStep.CODE -> "Verify your email"
                    }
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (emailStep) {
                        EmailStep.EMAIL -> {
                            Text(
                                if (isSignup) "Step 1 of 3 — we'll email you a 6-digit verification code."
                                else "Step 1 of 2 — enter the email of your account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = email,
                                onValueChange = { email = it },
                                label = { Text("Email address") },
                                singleLine = true,
                                enabled = !accountState.busy,
                            )
                        }
                        EmailStep.PASSWORD -> if (isSignup) {
                            Text(
                                "Step 2 of 3 — choose a password of at least 10 characters.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password (10+ characters)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                enabled = !accountState.busy,
                            )
                            OutlinedTextField(
                                value = confirmPassword,
                                onValueChange = { confirmPassword = it },
                                label = { Text("Confirm password") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                enabled = !accountState.busy,
                            )
                        } else {
                            Text(
                                "Step 2 of 2 — enter your password.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                enabled = !accountState.busy,
                            )
                        }
                        EmailStep.CODE -> {
                            Text(
                                "Step 3 of 3 — we emailed a 6-digit code to\n$email. It expires in 10 minutes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = verificationCode,
                                onValueChange = { verificationCode = it.filter(Char::isDigit).take(6) },
                                label = { Text("6-digit verification code") },
                                singleLine = true,
                                enabled = !accountState.busy,
                            )
                            TextButton(
                                enabled = !accountState.busy,
                                onClick = {
                                    localError = null
                                    // Re-running register generates and emails a fresh code.
                                    onEmailRegister(email, password)
                                },
                            ) { Text("Resend code") }
                        }
                    }
                    localError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    accountState.message?.let {
                        val isGoodNews = accountState.signedIn ||
                            accountState.message.startsWith("Verification code sent") ||
                            accountState.message.startsWith("Signed in")
                        Text(
                            it,
                            color = if (isGoodNews) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !accountState.busy, onClick = {
                    localError = null
                    when (emailStep) {
                        EmailStep.EMAIL -> {
                            val trimmed = email.trim()
                            if (!trimmed.contains("@") || trimmed.substringAfter("@", "").indexOf('.') <= 0) {
                                localError = "Enter a valid email address."
                            } else {
                                email = trimmed
                                emailStep = EmailStep.PASSWORD
                            }
                        }
                        EmailStep.PASSWORD -> when {
                            password.isBlank() -> localError = "Enter a password."
                            isSignup && password.length < 10 -> localError = "Password must be at least 10 characters."
                            isSignup && password != confirmPassword -> localError = "Passwords do not match."
                            isSignup -> onEmailRegister(email, password)
                            else -> onEmailLogin(email, password)
                        }
                        EmailStep.CODE -> {
                            if (verificationCode.length != 6) localError = "Enter the 6-digit code."
                            else onEmailVerify(email, verificationCode)
                        }
                    }
                }) {
                    if (accountState.busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            when (emailStep) {
                                EmailStep.EMAIL -> "Continue"
                                EmailStep.PASSWORD -> if (isSignup) "Continue" else "Sign in"
                                EmailStep.CODE -> "Verify & finish"
                            }
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !accountState.busy, onClick = {
                    localError = null
                    when (emailStep) {
                        EmailStep.EMAIL -> isSignup = !isSignup
                        EmailStep.PASSWORD -> emailStep = EmailStep.EMAIL
                        EmailStep.CODE -> emailStep = EmailStep.PASSWORD
                    }
                }) {
                    Text(
                        when (emailStep) {
                            EmailStep.EMAIL -> if (isSignup) "Have an account? Sign in" else "New here? Create account"
                            EmailStep.PASSWORD -> "Back"
                            EmailStep.CODE -> "Back"
                        }
                    )
                }
            },
        )
    }
}

/** Steps of the email sign-in/sign-up flow inside the login dialog. */
private enum class EmailStep { EMAIL, PASSWORD, CODE }
