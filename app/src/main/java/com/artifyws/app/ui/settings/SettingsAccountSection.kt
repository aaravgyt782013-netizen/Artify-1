package com.artifyws.app.ui.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.artifyws.app.ui.auth.ArtifyAccountViewModel
import com.artifyws.app.ui.auth.ArtifyProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The Settings "Account" tab: shows the signed-in Artify profile (picture, name,
 * bio, email, providers, member-since) with editing, photo upload, password
 * change for email accounts, and sign out. When signed out it offers Artify
 * sign-in (Discord / email); the YouTube Music connection lives under Connectors.
 */
@Composable
internal fun ArtifyAccountSection(accountViewModel: ArtifyAccountViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountState by accountViewModel.state.collectAsStateWithLifecycle()
    val profile by accountViewModel.profile.collectAsStateWithLifecycle()

    var showEmailDialog by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val dataUri = compressProfileImage(context, uri)
            if (dataUri == null) {
                localError = "Could not read that image. Try another photo."
            } else {
                accountViewModel.savePicture(dataUri)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel("Artify account")

        val current = profile
        if (current == null) {
            // Signed out: offer Artify sign-in (Discord / email).
            SettingsGroup(rowCount = 3) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Rounded.Person,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Continue with Discord",
                        subtitle = "Use your Discord name, bio and profile picture",
                        onClick = {
                            localError = null
                            accountViewModel.beginDiscordLogin()
                        },
                        position = position,
                    )
                    1 -> SettingsActionCard(
                        icon = Icons.Rounded.Lock,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Continue with Email",
                        subtitle = "Create an account or sign in with email and password",
                        onClick = {
                            localError = null
                            showEmailDialog = true
                        },
                        position = position,
                    )
                    2 -> SettingsActionCard(
                        icon = Icons.Rounded.PhotoLibrary,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = "YouTube Music",
                        subtitle = "Connected separately under Connectors; the channel you connect fills your profile",
                        onClick = {},
                        position = position,
                    )
                }
            }
        } else {
            AccountProfileCard(
                profile = current,
                busy = accountState.busy,
                onEdit = { showEditDialog = true },
                onChangePhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onRemovePhoto = { accountViewModel.savePicture(null) },
                onChangePassword = { showPasswordDialog = true },
                onSignOut = { showSignOutConfirm = true },
            )
        }

        accountState.message?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        localError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    if (showEmailDialog) {
        AccountEmailDialog(
            state = accountState,
            onDismiss = {
                if (!accountState.busy) {
                    showEmailDialog = false
                    accountViewModel.dismissMessage()
                }
            },
            onRegister = accountViewModel::register,
            onLogin = accountViewModel::login,
            onVerify = accountViewModel::verify,
        )
    }
    if (showEditDialog) {
        profile?.let { current ->
            AccountEditDialog(
                profile = current,
                busy = accountState.busy,
                onDismiss = { showEditDialog = false },
                onSave = { name, bio ->
                    accountViewModel.saveNameBio(name, bio)
                    showEditDialog = false
                },
            )
        }
    }
    if (showPasswordDialog) {
        AccountPasswordDialog(
            busy = accountState.busy,
            onDismiss = { showPasswordDialog = false },
            onSave = { currentPassword, newPassword ->
                accountViewModel.changePassword(currentPassword, newPassword)
                showPasswordDialog = false
            },
        )
    }
    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            title = { Text("Sign out?") },
            text = { Text("You will be signed out of Artify on this device. Your YouTube Music connection stays untouched.") },
            confirmButton = {
                TextButton(onClick = {
                    showSignOutConfirm = false
                    accountViewModel.signOut()
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { showSignOutConfirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AccountProfileCard(
    profile: ArtifyProfile,
    busy: Boolean,
    onEdit: () -> Unit,
    onChangePhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onChangePassword: () -> Unit,
    onSignOut: () -> Unit,
) {
    Column {
        SettingsGroup(rowCount = 1) { _, _ ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AccountAvatar(pictureUrl = profile.pictureUrl, name = profile.displayName, size = 64.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            profile.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        Text(
                            profile.email,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (profile.emailProvider) ProviderChip("Email")
                            if (profile.discordProvider) ProviderChip("Discord")
                        }
                    }
                }
                if (profile.bio.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        profile.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                profile.memberSince?.let { since ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        formatMemberSince(since),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onEdit, enabled = !busy) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Edit profile")
            }
            OutlinedButton(onClick = onChangePhoto, enabled = !busy) {
                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Photo")
            }
            if (profile.pictureUrl != null) {
                OutlinedButton(onClick = onRemovePhoto, enabled = !busy) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (profile.hasPasswordLogin) {
            Spacer(Modifier.height(8.dp))
            SettingsGroup(rowCount = 1) { _, position ->
                SettingsActionCard(
                    icon = Icons.Rounded.Lock,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Change password",
                    subtitle = "For your email sign-in",
                    onClick = onChangePassword,
                    position = position,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        SettingsGroup(rowCount = 1) { _, position ->
            SettingsActionCard(
                icon = Icons.Rounded.Logout,
                iconContainer = MaterialTheme.colorScheme.errorContainer,
                iconTint = MaterialTheme.colorScheme.onErrorContainer,
                title = "Sign out",
                subtitle = "End this Artify session on the device",
                danger = true,
                onClick = onSignOut,
                position = position,
            )
        }
    }
}

@Composable
private fun AccountAvatar(pictureUrl: String?, name: String, size: androidx.compose.ui.unit.Dp) {
    val dataBitmap = remember(pictureUrl) {
        pictureUrl?.takeIf { it.startsWith("data:") }?.let { data ->
            runCatching {
                val bytes = Base64.decode(data.substringAfter("base64,"), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    val remoteModel = pictureUrl?.takeIf { it.startsWith("http") || it.startsWith("file") }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when {
            dataBitmap != null -> Image(
                bitmap = dataBitmap.asImageBitmap(),
                contentDescription = "Profile picture",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
            remoteModel != null -> AsyncImage(
                model = remoteModel,
                contentDescription = "Profile picture",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
            else -> Text(
                text = name.firstOrNull()?.uppercase()?.takeIf { it.isNotBlank() } ?: "A",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderChip(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun AccountEmailDialog(
    state: com.artifyws.app.ui.auth.ArtifyAccountUiState,
    onDismiss: () -> Unit,
    onRegister: (String, String) -> Unit,
    onLogin: (String, String) -> Unit,
    onVerify: (String, String) -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var isSignup by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val verifying = state.needsVerification

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    verifying -> "Verify your email"
                    isSignup -> "Create Artify account"
                    else -> "Sign in with email"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email address") },
                    singleLine = true,
                    enabled = !verifying && !state.busy,
                )
                if (!verifying) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(if (isSignup) "Password (at least 10 characters)" else "Password") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        enabled = !state.busy,
                    )
                } else {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text("6-digit code from your email") },
                        singleLine = true,
                        enabled = !state.busy,
                    )
                }
                localError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { isSignup = !isSignup; localError = null }, enabled = !verifying && !state.busy) {
                    Text(if (isSignup) "I already have an account" else "Create a new account")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !state.busy,
                onClick = {
                    localError = when {
                        !verifying && (email.isBlank() || password.isBlank()) -> "Enter your email and password."
                        verifying && code.isBlank() -> "Enter the 6-digit code."
                        else -> null
                    }
                    if (localError == null) {
                        when {
                            verifying -> onVerify(email, code)
                            isSignup -> onRegister(email, password)
                            else -> onLogin(email, password)
                        }
                    }
                },
            ) {
                if (state.busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(if (verifying) "Verify" else if (isSignup) "Create account" else "Sign in")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun AccountEditDialog(
    profile: ArtifyProfile,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf(profile.displayName) }
    var bio by remember { mutableStateOf(profile.bio) }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    enabled = !busy,
                )
                OutlinedTextField(
                    value = bio,
                    onValueChange = { bio = it },
                    label = { Text("Bio") },
                    minLines = 2,
                    maxLines = 5,
                    enabled = !busy,
                )
                localError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (name.isBlank()) localError = "Name cannot be empty."
                    else onSave(name, bio)
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AccountPasswordDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = current,
                    onValueChange = { current = it },
                    label = { Text("Current password") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    enabled = !busy,
                )
                OutlinedTextField(
                    value = next,
                    onValueChange = { next = it },
                    label = { Text("New password (at least 10 characters)") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    enabled = !busy,
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Repeat new password") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    enabled = !busy,
                )
                localError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    localError = when {
                        current.isBlank() || next.isBlank() -> "Enter your current and new password."
                        next.length < 10 -> "New password must be at least 10 characters."
                        next != confirm -> "The new passwords do not match."
                        else -> null
                    }
                    if (localError == null) onSave(current, next)
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Down-scales and JPEG-compresses the picked photo into a base64 data URI (~<=300KB). */
private suspend fun compressProfileImage(context: android.content.Context, uri: android.net.Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val source = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return@runCatching null
            val maxSide = 512f
            val scale = minOf(1f, maxSide / maxOf(source.width, source.height).coerceAtLeast(1))
            val scaled = Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                out.toByteArray()
            }
            "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrNull()
    }

private fun formatMemberSince(raw: String): String {
    val parsed = runCatching {
        val instant = java.time.Instant.parse(raw)
        SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(java.util.Date.from(instant))
    }.getOrElse { return "Member since $raw" }
    return "Member since $parsed"
}
