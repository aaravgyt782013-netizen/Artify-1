@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.artifyws.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.artifyws.app.data.admin.RemoteConfigRepository

/**
 * The in-app Admin Panel: live stats, user management, color changer with
 * live preview, update publishing and announcements. Reachable only through
 * the email-gated entry; the server independently enforces the allowlist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminPanelScreen(
    onBack: () -> Unit,
    viewModel: ArtifyAdminViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    var tab by remember { mutableStateOf(0) }
    val tabs = listOf("Overview", "Users", "Colors", "Texts", "Update", "Security")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Admin Panel") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refreshStats) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 16.dp) {
                tabs.forEachIndexed { index, label ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
                }
            }

            state.error?.let { error ->
                AdminNotice(message = error, isError = true, onDismiss = viewModel::clearError)
            }
            state.notice?.let { notice ->
                AdminNotice(message = notice, isError = false, onDismiss = viewModel::clearError)
            }

            when (tab) {
                0 -> OverviewTab(state)
                1 -> UsersTab(state, viewModel)
                2 -> ColorsTab(viewModel)
                3 -> TextsTab(state, viewModel)
                4 -> UpdateTab(viewModel)
                5 -> SecurityTab(state, viewModel)
            }
        }
    }
}

@Composable
private fun AdminNotice(message: String, isError: Boolean, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
private fun RowScope.StatCard(label: String, value: String, accent: Color) {
    Card(
        modifier = Modifier
            .weight(1f)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = accent)
            Spacer(Modifier.height(2.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OverviewTab(state: AdminUiState) {
    if (state.loading && state.totalUsers == 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Accounts", state.totalUsers.toString(), MaterialTheme.colorScheme.primary)
            StatCard("Signed-in (15m)", state.active15m.toString(), MaterialTheme.colorScheme.secondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Active (5m)", state.active5m.toString(), MaterialTheme.colorScheme.tertiary)
            StatCard("Playing (5m)", state.playing5m.toString(), MaterialTheme.colorScheme.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("New (24h)", state.created24h.toString(), MaterialTheme.colorScheme.secondary)
            StatCard("New (7d)", state.created7d.toString(), MaterialTheme.colorScheme.tertiary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Discord", state.viaDiscord.toString(), MaterialTheme.colorScheme.primary)
            StatCard("Google", state.viaGoogle.toString(), MaterialTheme.colorScheme.secondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Email", state.viaEmail.toString(), MaterialTheme.colorScheme.tertiary)
            StatCard("Suspended", state.banned.toString(), MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Lockouts (24h)", state.lockouts24h.toString(), MaterialTheme.colorScheme.error)
            StatCard("Scanners blocked (24h)", state.blockedAgents24h.toString(), MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Live numbers come from anonymous app heartbeats and the account database. They refresh on pull-to-refresh or the ↻ button.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun UsersTab(state: AdminUiState, viewModel: ArtifyAdminViewModel) {
    var query by remember { mutableStateOf("") }
    var banning by remember { mutableStateOf<AdminUserRow?>(null) }
    var unbanning by remember { mutableStateOf<AdminUserRow?>(null) }
    var theming by remember { mutableStateOf<AdminUserRow?>(null) }
    var revoking by remember { mutableStateOf<AdminUserRow?>(null) }
    var devicesFor by remember { mutableStateOf<AdminUserRow?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                viewModel.searchUsers(it)
            },
            label = { Text("Search email or name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.usersLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp))
                Text("Loading users…", style = MaterialTheme.typography.bodySmall)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            items(state.users, key = { it.id }) { user ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(user.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(user.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (user.banned) {
                                Text(
                                    "SUSPENDED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Text(
                            buildString {
                                append(listOfNotNull(
                                    "Discord".takeIf { user.viaDiscord },
                                    "Google".takeIf { user.viaGoogle },
                                    "Email".takeIf { user.viaEmail },
                                ).joinToString(" · "))
                                append("  ·  joined ${user.createdAt}")
                                user.banReason?.let { append("  ·  reason: $it") }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (user.banned) {
                                OutlinedButton(onClick = { unbanning = user }) { Text("Resume", style = MaterialTheme.typography.labelSmall) }
                            } else {
                                OutlinedButton(onClick = { banning = user }) { Text("Suspend", style = MaterialTheme.typography.labelSmall) }
                            }
                            OutlinedButton(onClick = { theming = user }) { Text("Theme", style = MaterialTheme.typography.labelSmall) }
                            OutlinedButton(onClick = { viewModel.loadDevices(user.email); devicesFor = user }) { Text("Devices", style = MaterialTheme.typography.labelSmall) }
                            OutlinedButton(onClick = { revoking = user }) { Text("Sign out all", style = MaterialTheme.typography.labelSmall) }
                        }
                        state.userThemes[user.email]?.let { theme ->
                            Text(
                                "Personal theme: " + listOfNotNull(
                                    theme["primary"]?.let { "primary $it" },
                                    theme["secondary"]?.let { "secondary $it" },
                                    theme["background"]?.let { "bg $it" },
                                    theme["surface"]?.let { "surface $it" },
                                ).joinToString(", "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
            }
        }
    }

    theming?.let { user ->
        val current = state.userThemes[user.email].orEmpty()
        var p by remember(user.email) { mutableStateOf(current["primary"] ?: "") }
        var sec by remember(user.email) { mutableStateOf(current["secondary"] ?: "") }
        var ter by remember(user.email) { mutableStateOf(current["tertiary"] ?: "") }
        var bg by remember(user.email) { mutableStateOf(current["background"] ?: "") }
        var sf by remember(user.email) { mutableStateOf(current["surface"] ?: "") }
        ModalBottomSheet(onDismissRequest = { theming = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Theme for " + user.email)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Only this account's app gets these colors. Leave a field empty to keep the global color.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(value = p, onValueChange = { p = it }, label = { Text("Primary (#RRGGBB)") }, singleLine = true)
                    OutlinedTextField(value = sec, onValueChange = { sec = it }, label = { Text("Secondary (#RRGGBB)") }, singleLine = true)
                    OutlinedTextField(value = ter, onValueChange = { ter = it }, label = { Text("Tertiary (#RRGGBB)") }, singleLine = true)
                    OutlinedTextField(value = bg, onValueChange = { bg = it }, label = { Text("Background (#RRGGBB)") }, singleLine = true)
                    OutlinedTextField(value = sf, onValueChange = { sf = it }, label = { Text("Surface (#RRGGBB)") }, singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                    viewModel.publishUserTheme(
                        user.email,
                        mapOf("primary" to p, "secondary" to sec, "tertiary" to ter, "background" to bg, "surface" to sf),
                    )
                    theming = null
                }) { Text("Publish") }
                    TextButton(onClick = { viewModel.removeUserTheme(user.email); theming = null }) { Text("Remove override") }
                }
            }
        }
    }

    revoking?.let { user ->
        ModalBottomSheet(onDismissRequest = { revoking = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Sign out " + user.email + " everywhere?")
                Text("Every phone signed into this account is logged out of the app on its next check — usually seconds.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.revokeSessions(user); revoking = null }) { Text("Sign out all") }
                    TextButton(onClick = { revoking = null }) { Text("Cancel") }
                }
            }
        }
    }

    devicesFor?.let { user ->
        ModalBottomSheet(onDismissRequest = { devicesFor = null; viewModel.clearDevices() }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Devices — " + user.email)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.devicesLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp))
                            Text("Loading devices…", style = MaterialTheme.typography.bodySmall)
                        }
                    } else if (state.devices.isEmpty()) {
                        Text("No devices seen yet. Devices appear once the app pings from that phone.", style = MaterialTheme.typography.bodySmall)
                    }
                    state.devices.forEach { device ->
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
                    Text("Location is approximate (country/state/city level), never exact coordinates.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { devicesFor = null; viewModel.clearDevices() }) { Text("Close") }
                    
                }
            }
        }
    }

    banning?.let { user ->
        var reason by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = { banning = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Suspend ${user.email}?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("They are signed out everywhere immediately and cannot sign back in.")
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Reason (shown to them)") }, singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.ban(user, reason.ifBlank { "No reason given" }); banning = null }) { Text("Suspend") }
                    TextButton(onClick = { banning = null }) { Text("Cancel") }
                }
            }
        }
    }
    unbanning?.let { user ->
        ModalBottomSheet(onDismissRequest = { unbanning = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Unban ${user.email}?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("They can sign in again right away.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.unban(user); unbanning = null }) { Text("Unban") }
                    TextButton(onClick = { unbanning = null }) { Text("Cancel") }
                }
            }
        }
    }
}

private val PRESETS: List<Pair<String, Pair<String, String>>> = listOf(
    "Aaravune signature" to ("#FF5449" to "#4ADE80"),
    "Crimson & mint" to ("#E23B3B" to "#34D399"),
    "Sunset & forest" to ("#F97316" to "#16A34A"),
    "Rose & teal" to ("#F43F5E" to "#14B8A6"),
    "Violet & lime" to ("#A78BFA" to "#A3E635"),
)

@Composable
private fun ColorsTab(viewModel: ArtifyAdminViewModel) {
    var primary by remember { mutableStateOf("#FF5449") }
    var secondary by remember { mutableStateOf("#4ADE80") }
    var tertiary by remember { mutableStateOf("#2E9E5B") }
    var background by remember { mutableStateOf("#050505") }
    var surface by remember { mutableStateOf("#050505") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Color changer", style = MaterialTheme.typography.titleMedium)
        Text(
            "Changes show in the preview instantly. Publish pushes them to every Aaravune app.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PRESETS.forEach { (name, colors) ->
                OutlinedButton(onClick = {
                    primary = colors.first
                    secondary = colors.second
                }) { Text(name, style = MaterialTheme.typography.labelSmall) }
            }
        }

        AdminColorField("Primary / accents", primary) { primary = it }
        AdminColorField("Secondary / accents", secondary) { secondary = it }
        AdminColorField("Tertiary / accents", tertiary) { tertiary = it }
        AdminColorField("Background", background) { background = it }
        AdminColorField("Surface", surface) { surface = it }

        Text("Live preview", style = MaterialTheme.typography.titleMedium)
        val previewBackground = parseOrNull(background) ?: Color(0xFF050505)
        val previewSurface = parseOrNull(surface) ?: previewBackground
        val previewPrimary = parseOrNull(primary) ?: Color(0xFFFF5449)
        val previewSecondary = parseOrNull(secondary) ?: Color(0xFF4ADE80)
        Column(
            Modifier
                .fillMaxWidth()
                .background(previewBackground, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Aaravune", color = previewPrimary, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth().height(44.dp).background(previewSurface, RoundedCornerShape(12.dp))) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).background(previewPrimary, RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(10.dp))
                    Text("Play a song", color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Box(Modifier.size(20.dp).background(previewSecondary, RoundedCornerShape(6.dp)))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {}, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = previewPrimary)) {
                    Text("Primary button")
                }
                OutlinedButton(onClick = {}) { Text("Outlined", color = previewSecondary) }
            }
        }

        Button(
            onClick = { viewModel.publishTheme(primary, secondary, tertiary, background, surface) },
            enabled = primary.isNotBlank() && secondary.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Publish to all users")
        }
    }
}

@Composable
private fun AdminColorField(label: String, value: String, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .size(40.dp)
                .background(parseOrNull(value) ?: Color.Transparent, RoundedCornerShape(10.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
        )
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun parseOrNull(hex: String): Color? = runCatching {
    if (hex.startsWith("#") && hex.length == 7) Color(android.graphics.Color.parseColor(hex)) else null
}.getOrNull()

@Composable
private fun TextsTab(state: AdminUiState, viewModel: ArtifyAdminViewModel) {
    var loginTitle by remember(state.loginTitle) { mutableStateOf(state.loginTitle) }
    var loginSubtitle by remember(state.loginSubtitle) { mutableStateOf(state.loginSubtitle) }
    var newText by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("App editor — texts", style = MaterialTheme.typography.titleMedium)
        Text(
            "Override what the app says. Empty field = keep the built-in text. Saved globally for every user.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(value = loginTitle, onValueChange = { loginTitle = it }, label = { Text("Login screen title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = loginSubtitle, onValueChange = { loginSubtitle = it }, label = { Text("Login screen subtitle") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Button(onClick = { viewModel.publishTexts(loginTitle, loginSubtitle) }, modifier = Modifier.fillMaxWidth()) {
            Text("Publish texts")
        }

        Spacer(Modifier.height(8.dp))
        Text("Custom texts (About & Info)", style = MaterialTheme.typography.titleMedium)
        Text(
            "Add your own notes/announcements that show in every app's About & Info section. Remove them any time.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newText,
                onValueChange = { newText = it },
                label = { Text("New text") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { viewModel.addCustomText(newText); newText = "" }, enabled = newText.isNotBlank()) { Text("Add") }
        }
        state.customTexts.forEach { (id, text, _) ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.removeCustomText(id) }) { Text("Remove") }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text("Announcement banner", style = MaterialTheme.typography.titleMedium)
        Text(
            "A highlighted banner shown in every app's About & Info. Clear it by publishing an empty message.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var announcement by remember { mutableStateOf("") }
        OutlinedTextField(value = announcement, onValueChange = { announcement = it }, label = { Text("Announcement") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.publishAnnouncement(announcement) }, enabled = announcement.isNotBlank()) { Text("Publish banner") }
            OutlinedButton(onClick = { announcement = ""; viewModel.publishAnnouncement("") }) { Text("Clear banner") }
        }
    }
}

@Composable
private fun SecurityTab(state: AdminUiState, viewModel: ArtifyAdminViewModel) {
    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.loadAudit() }
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Security & management log", style = MaterialTheme.typography.titleMedium)
        Text(
            "Latest events from the server audit log: bans, remote sign-outs, brute-force lockouts, scanner blocks, signups, config changes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.auditLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp))
                Text("Loading events…", style = MaterialTheme.typography.bodySmall)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            items(state.audit, key = { it.createdAt + it.action + (it.details ?: "") }) { event ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(event.action, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        event.details?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Text(
                            listOfNotNull(event.ip, event.createdAt).joinToString("  ·  "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateTab(viewModel: ArtifyAdminViewModel) {
    var version by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var force by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Publish latest APK", style = MaterialTheme.typography.titleMedium)
        Text(
            "Paste a direct https link to the APK (e.g. the latest GitHub release asset). It appears in every app's About & Info → Update section for download.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(value = version, onValueChange = { version = it }, label = { Text("Version name (e.g. 5.3.4)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("APK download URL (https://…apk)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Release notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = force, onCheckedChange = { force = it })
            Text("Strongly recommend (show caution banner)", style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = { viewModel.publishUpdate(version, url, notes, force) },
            enabled = version.isNotBlank() && url.trim().startsWith("https://"),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Publish update") }
        Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

