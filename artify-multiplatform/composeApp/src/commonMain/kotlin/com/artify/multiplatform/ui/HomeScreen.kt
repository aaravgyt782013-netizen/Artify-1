package com.artify.multiplatform.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.artify.multiplatform.data.ArtifyApi
import com.artify.multiplatform.data.Session
import com.artify.multiplatform.data.array
import com.artify.multiplatform.data.obj
import com.artify.multiplatform.data.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.artify.multiplatform.theme.AdvancementGold
import com.artify.multiplatform.theme.ArtifyBlue
import com.artify.multiplatform.theme.ArtifyGreen
import com.artify.multiplatform.theme.SplashYellow
import kotlinx.coroutines.delay

private val SPLASH_LINES = listOf(
    "Feel Every Frequency",
    "Beyond the Sound",
    "Every Beat Has a Story",
    "Own Your Sound",
    "The Future Sounds Like You.",
)

@Composable
fun HomeScreen(api: ArtifyApi, session: Session, onLogout: () -> Unit) {
    var splashIndex by remember { mutableStateOf(SPLASH_LINES.indices.random()) }
    var logoTaps by remember { mutableStateOf(0) }
    var advancement by remember { mutableStateOf(false) }
    var announcement by remember { mutableStateOf<String?>(null) }
    var devices by remember { mutableStateOf(listOf<List<String>>()) }

    LaunchedEffect(Unit) {
        runCatching {
            announcement = extractAnnouncement(api.configForMe(session.token))
            devices = api.myDevices(session.token)
                .mapNotNull { it as? JsonObject }
                .map { row ->
                listOf(
                    row.string("device") ?: "Unknown device",
                    (row.string("os_version") ?: "—") + " · " + (row.string("app_version") ?: "—"),
                    row.string("last_seen") ?: "—",
                )
            }
        }
    }
    LaunchedEffect(advancement) {
        if (advancement) {
            delay(2_900L)
            advancement = false
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Advancement toast: slides from the top of the screen, golden glow.
        AnimatedVisibility(
            visible = advancement,
            enter = slideInVertically(tween(420)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(260)) { -it } + fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val glow by rememberInfiniteTransition(label = "musicGlow").animateFloat(
                initialValue = 0.45f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                label = "musicGlow",
            )
            Card(
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF212121)),
                border = androidx.compose.foundation.BorderStroke(2.dp, AdvancementGold.copy(alpha = glow)),
                modifier = Modifier.padding(top = 24.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(38.dp)
                            .background(AdvancementGold.copy(alpha = 0.16f), CircleShape)
                            .border(1.dp, AdvancementGold.copy(alpha = glow), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = "Music",
                            tint = AdvancementGold, modifier = Modifier.size(26.dp))
                    }
                    Column {
                        Text("AARAVUNE", style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, color = Color(0xFFFFFF55))
                        Text("Your Universe, Unmuted.", style = MaterialTheme.typography.bodySmall, color = Color.White)
                    }
                }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(84.dp)
                            .background(
                                androidx.compose.ui.graphics.Brush.linearGradient(listOf(ArtifyBlue, ArtifyGreen)),
                                CircleShape,
                            )
                            .clickable {
                                logoTaps++
                                if (logoTaps % 3 == 0) advancement = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = "Aaravune",
                            tint = Color.White, modifier = Modifier.size(50.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("AARAVUNE", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        SPLASH_LINES[splashIndex],
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = SplashYellow,
                        modifier = Modifier
                            .graphicsLayer { scaleX = 1.04f; scaleY = 1.04f }
                            .clickable { splashIndex = (SPLASH_LINES.indices).filter { it != splashIndex }.random() }
                            .padding(4.dp),
                    )
                    Text(
                        "Your Universe, Unmuted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            announcement?.let { message ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Announcement", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Signed in", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(session.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(session.email, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Text("Your devices", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            if (devices.isEmpty()) {
                item {
                    Text(
                        "Loading devices…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            devices.forEach { device ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(device[0], style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(device[1], style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(device[2], style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onLogout) { Text("Sign out") }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Music playback on desktop & iOS is coming in the next update — your account, config and theme are already live here.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Announcement from the personalized config; tolerant of both response shapes. */
private fun extractAnnouncement(root: JsonObject): String? {
    val candidates = mutableListOf<JsonObject>()
    root.obj("announcement")?.let { candidates += it }
    (root["config"] as? JsonArray)?.forEach { entry ->
        val obj = entry as? JsonObject ?: return@forEach
        if (obj.string("key") == "announcement") obj.obj("value")?.let { candidates += it }
    }
    val value = candidates.firstOrNull() ?: return null
    return value.string("message") ?: value.string("text") ?: value.string("title")
}
