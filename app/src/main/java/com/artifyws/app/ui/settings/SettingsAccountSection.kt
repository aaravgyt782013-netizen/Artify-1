@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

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
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhonelinkErase
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.material3.ExperimentalMaterial3Api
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
@OptIn(ExperimentalMaterial3Api::class)
internal fun ArtifyAccountSection(
    accountViewModel: ArtifyAccountViewModel,
    onOpenAdminPanel: () -> Unit = {},
    onSignedOut: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountState by accountViewModel.state.collectAsStateWithLifecycle()
    val profile by accountViewModel.profile.collectAsStateWithLifecycle()

    var showEditDialog by remember { mutableStateOf(false) }
    var showDevicesDialog by remember { mutableStateOf(false) }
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
        SectionLabel("Aaravune account")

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
                        icon = Icons.Rounded.AlternateEmail,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Continue with Google",
                        subtitle = "Sign in with your Google account",
                        onClick = {
                            localError = null
                            accountViewModel.beginGoogleLogin()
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
            // Identity first: photo, name, email, login method, member since.
            AccountProfileCard(
                profile = current,
                busy = accountState.busy,
                onEdit = { showEditDialog = true },
                onChangePhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onRemovePhoto = { accountViewModel.savePicture(null) },
                onSignOut = { showSignOutConfirm = true },
            )
            Spacer(Modifier.height(8.dp))
            // Account & security: every session control in one labelled group.
            SettingsGroup(rowCount = 3) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Rounded.DevicesOther,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = "Devices & sessions",
                        subtitle = "Phones signed into this account — see them or sign out everywhere",
                        onClick = {
                            localError = null
                            showDevicesDialog = true
                            accountViewModel.loadDevices()
                        },
                        position = position,
                    )
                    1 -> SettingsActionCard(
                        icon = Icons.Rounded.PhonelinkErase,
                        iconContainer = MaterialTheme.colorScheme.errorContainer,
                        iconTint = MaterialTheme.colorScheme.onErrorContainer,
                        title = "Sign out of all devices",
                        subtitle = "Logs this account out of every phone, including this one",
                        danger = true,
                        onClick = {
                            localError = null
                            accountViewModel.signOutAllDevices(onSignedOut)
                        },
                        position = position,
                    )
                    2 -> SettingsActionCard(
                        icon = Icons.Rounded.Logout,
                        iconContainer = MaterialTheme.colorScheme.surfaceContainerHigh,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        title = "Sign out",
                        subtitle = "End this Aaravune session on this device only",
                        onClick = {
                            localError = null
                            showSignOutConfirm = true
                        },
                        position = position,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            // Management: only for the admin account.
            if (com.artifyws.app.data.admin.AdminGate.isAllowed(current.email)) {
                SettingsGroup(rowCount = 1) { _, position ->
                    SettingsActionCard(
                        icon = Icons.Rounded.AdminPanelSettings,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Admin Panel",
                        subtitle = "Live stats, users, themes, texts, updates — full app management",
                        onClick = {
                            localError = null
                            onOpenAdminPanel()
                        },
                        position = position,
                    )
                }
            }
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
    if (showDevicesDialog) {
        val accountStateCurrent by accountViewModel.state.collectAsStateWithLifecycle()
        ModalBottomSheet(onDismissRequest = { showDevicesDialog = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Devices & sessions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (accountStateCurrent.devicesLoading) {
                        Text("Loading devices…", style = MaterialTheme.typography.bodySmall)
                    } else if (accountStateCurrent.devices.isEmpty()) {
                        Text(
                            "No devices seen yet. This phone shows up within a minute of using the app.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    accountStateCurrent.devices.forEach { device ->
                        Column {
                            Text(device.device, style = MaterialTheme.typography.titleSmall)
                            val place = listOf(device.city, device.region, device.country)
                                .filter { it.isNotBlank() && it != "—" }
                                .joinToString(", ")
                            Text(
                                buildString {
                                    append(device.osVersion + " · app " + device.appVersion)
                                    if (place.isNotBlank()) append(" · " + place)
                                    append(" · seen " + device.lastSeen)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        "Location is approximate (city/state/country level). Use \"Sign out of all devices\" to log out everywhere.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                    showDevicesDialog = false
                    accountViewModel.signOutAllDevices(onSignedOut)
                }) { Text("Sign out everywhere") }
                    TextButton(onClick = { showDevicesDialog = false }) { Text("Close") }
                }
            }
        }
    }
    if (showSignOutConfirm) {
        ModalBottomSheet(onDismissRequest = { showSignOutConfirm = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Sign out?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("You will be signed out of Aaravune on this device. Your YouTube Music connection stays untouched.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                    showSignOutConfirm = false
                    accountViewModel.signOut()
                    onSignedOut()
                }) { Text("Sign out") }
                    TextButton(onClick = { showSignOutConfirm = false }) { Text("Cancel") }
                }
            }
        }
    }
}

@Composable
private fun AccountProfileCard(
    profile: ArtifyProfile,
    busy: Boolean,
    onEdit: () -> Unit,
    onChangePhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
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
                            if (profile.googleProvider) ProviderChip("Google")
                            if (profile.discordProvider) ProviderChip("Discord")
                            if (profile.emailProvider) ProviderChip("Email")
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
        Spacer(Modifier.height(8.dp))
        SettingsGroup(rowCount = 1) { _, position ->
            SettingsActionCard(
                icon = Icons.Rounded.Logout,
                iconContainer = MaterialTheme.colorScheme.errorContainer,
                iconTint = MaterialTheme.colorScheme.onErrorContainer,
                title = "Sign out",
                subtitle = "End this Aaravune session on the device",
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
private fun AccountEditDialog(
    profile: ArtifyProfile,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf(profile.displayName) }
    var bio by remember { mutableStateOf(profile.bio) }
    var localError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Edit profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                enabled = !busy,
                onClick = {
                    if (name.isBlank()) localError = "Name cannot be empty."
                    else onSave(name, bio)
                },
            ) { Text("Save") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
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
