package com.artifyws.app.ui.startup

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** One startup permission the user must allow before the app unlocks. */
data class PermissionStep(
    val key: String,
    val title: String,
    val description: String,
    val granted: Boolean,
)

/**
 * The permission set the gate requires. Only what the OS actually needs on
 * this device: notifications (Android 13+), music/audio access (skipped when
 * downloads were already scanned), and install-updates consent (Android 8+).
 */
fun computePermissionSteps(activity: Activity): List<PermissionStep> {
    fun granted(permission: String): Boolean =
        runCatching {
            activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        }.getOrNull() == true

    val installGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        runCatching { activity.packageManager.canRequestPackageInstalls() }.getOrNull() == true

    return buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(
                PermissionStep(
                    key = "notifications",
                    title = "Notifications",
                    description = "Show the player, downloads and update alerts",
                    granted = granted(Manifest.permission.POST_NOTIFICATIONS),
                ),
            )
        }
        if (!com.artifyws.app.data.download.TrackDownloadManager.isDownloadsScanned(activity)) {
            add(
                PermissionStep(
                    key = "audio",
                    title = "Music & audio access",
                    description = "Play and download songs on this device",
                    granted = granted(com.artifyws.app.data.download.TrackDownloadManager.getRequiredAudioPermission()),
                ),
            )
        }
        add(
            PermissionStep(
                key = "install",
                title = "Install updates",
                description = "Let the app install updates by itself",
                granted = installGranted,
            ),
        )
    }
}

/**
 * The startup gate: rendered INSTEAD of the app until every step is granted.
 * The primary button walks the user through the pending permissions in order.
 */
@Composable
fun PermissionGateScreen(
    steps: List<PermissionStep>,
    onAllow: (PermissionStep) -> Unit,
) {
    val pending = steps.filter { !it.granted }
    val next = pending.firstOrNull()
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .padding(top = 48.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(84.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(Color(0xFFB6F26B), Color(0xFF57C430)),
                        ),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.MusicNote,
                    contentDescription = "Aaravune",
                    tint = Color.White,
                    modifier = Modifier.size(42.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Welcome to Aaravune",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Allow these to continue — the app opens right after.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(22.dp))
            steps.forEach { step ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (step.granted) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                    ),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = step.icon(),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(step.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                step.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (step.granted) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = "Allowed",
                                tint = Color(0xFF57C430),
                                modifier = Modifier.size(24.dp),
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.errorContainer,
                            ) {
                                Text(
                                    "Required",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = { next?.let(onAllow) },
                enabled = next != null,
                colors = ButtonDefaults.buttonColors(),
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                Text(
                    if (next == null) "You're all set" else "Allow “" + next.title + "”",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "You can change these anytime in system settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun PermissionStep.icon(): ImageVector = when (key) {
    "notifications" -> Icons.Rounded.Notifications
    "audio" -> Icons.Rounded.LibraryMusic
    else -> Icons.Rounded.InstallMobile
}
