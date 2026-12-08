@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.artifyws.app.ui.admin

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.artifyws.app.data.admin.RemoteConfigRepository
import com.artifyws.app.ui.settings.SettingsActionCard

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
    // Tabs are filtered by the caller's permissions: owner accounts (admin
    // token / ADMIN_EMAILS) get everything, granted staff see only their tabs.
    data class AdminTabDef(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val perm: String?, val id: Int)
    val allTabs = listOf(
        AdminTabDef("Overview", Icons.Rounded.Dashboard, "stats", 0),
        AdminTabDef("Users", Icons.Rounded.Group, "users", 1),
        AdminTabDef("Texts", Icons.Rounded.TextFields, "texts", 2),
        AdminTabDef("Update", Icons.Rounded.SystemUpdate, "updates", 3),
        AdminTabDef("Security", Icons.Rounded.Key, "users", 4),
        AdminTabDef("Access", Icons.Rounded.ManageAccounts, "access", 5),
    )
    val tabs = allTabs.filter { def ->
        def.perm == null || state.iAmOwner || state.myPerms.contains(def.perm)
    }
    LaunchedEffect(tabs.size) { if (tab >= tabs.size) tab = 0 }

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
            AdminHero(state)
            when {
                // Until the access check answers, iAmOwner/myPerms are still
                // empty and EVERY tab is filtered out — rendering a TabRow
                // with zero tabs crashes (selectedTabIndex 0 indexes an empty
                // position list). Show a loader for that brief window.
                !state.accessMeLoaded -> {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        com.artifyws.app.ui.common.ExpressiveLoadingIndicator(message = "Checking your admin access…")
                    }
                }
                tabs.isEmpty() -> {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No admin tabs are available for your account.\nAsk the owner to grant you a permission.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                else -> {
            ScrollableTabRow(selectedTabIndex = tab.coerceIn(0, tabs.lastIndex), edgePadding = 16.dp) {
                tabs.forEachIndexed { index, def ->
                    Tab(selected = tab == index, onClick = { tab = index }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                def.icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (tab == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(def.label)
                        }
                    }
                }
            }

            state.error?.let { error ->
                AdminNotice(message = error, isError = true, onDismiss = viewModel::clearError)
            }
            state.notice?.let { notice ->
                AdminNotice(message = notice, isError = false, onDismiss = viewModel::clearError)
            }

            Crossfade(
                targetState = tab,
                animationSpec = tween(220),
                label = "adminTab",
            ) { activeTab ->
                val def = tabs.getOrElse(activeTab) { tabs.firstOrNull() ?: allTabs.first() }
                when (def.id) {
                    0 -> OverviewTab(state, onGoToTab = { tab = it }, onRetry = viewModel::refreshStats)
                    1 -> UsersTab(state, viewModel)
                    2 -> TextsTab(state, viewModel)
                    3 -> UpdateTab(viewModel)
                    4 -> SecurityTab(state, viewModel)
                    5 -> AccessTab(state, viewModel)
                }
            }
                }
            }
        }
    }
}

@Composable
private fun AdminHero(state: AdminUiState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.tertiaryContainer,
                    )
                ),
                RoundedCornerShape(24.dp),
            )
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Aaravune Command Center",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    "Users · themes · announcements · security",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                )
            }
            Spacer(Modifier.width(10.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
            ) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        if (state.loading) Icons.Rounded.Sync else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(
                            alpha = if (state.loading) 1f else rememberInfiniteTransition(label = "livePulse")
                                .animateFloat(
                                    initialValue = 0.45f,
                                    targetValue = 1f,
                                    animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
                                    label = "livePulseAlpha",
                                ).value,
                        ),
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        if (state.loading) "SYNCING" else "LIVE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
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
private fun RowScope.StatCard(label: String, value: Int, accent: Color, icon: ImageVector) {
    // Count-up animation: numbers roll from their previous value instead of
    // snapping — the dashboard feels alive on every refresh.
    val shown by animateIntAsState(
        targetValue = value,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "statValue",
    )
    Card(
        modifier = Modifier.weight(1f),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(accent.copy(alpha = 0.15f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
            }
            Column {
                Text(shown.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class AdminStat(val label: String, val value: Int, val accent: Color, val icon: ImageVector)

private data class QuickAction(val label: String, val icon: ImageVector, val tab: Int)

@Composable
private fun OverviewTab(state: AdminUiState, onGoToTab: (Int) -> Unit, onRetry: () -> Unit) {
    if (state.loading && state.totalUsers == 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            com.artifyws.app.ui.common.ExpressiveLoadingIndicator(message = "Loading dashboard…")
        }
        return
    }
    if (!state.loading && state.totalUsers == 0 && state.error != null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Couldn't load the dashboard", style = MaterialTheme.typography.titleMedium)
                Text(state.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
        return
    }
    val stats = listOf(
        AdminStat("Accounts", state.totalUsers, MaterialTheme.colorScheme.primary, Icons.Rounded.Group),
        AdminStat("Signed-in (15m)", state.active15m, MaterialTheme.colorScheme.secondary, Icons.Rounded.Visibility),
        AdminStat("Active (5m)", state.active5m, MaterialTheme.colorScheme.tertiary, Icons.Rounded.Bolt),
        AdminStat("Playing (5m)", state.playing5m, MaterialTheme.colorScheme.primary, Icons.Rounded.PlayArrow),
        AdminStat("New (24h)", state.created24h, MaterialTheme.colorScheme.secondary, Icons.Rounded.PersonAdd),
        AdminStat("New (7d)", state.created7d, MaterialTheme.colorScheme.tertiary, Icons.Rounded.TrendingUp),
        AdminStat("Discord", state.viaDiscord, MaterialTheme.colorScheme.primary, Icons.Rounded.Campaign),
        AdminStat("Google", state.viaGoogle, MaterialTheme.colorScheme.secondary, Icons.Rounded.AutoAwesome),
        AdminStat("Email", state.viaEmail, MaterialTheme.colorScheme.tertiary, Icons.Rounded.AlternateEmail),
        AdminStat("Suspended", state.banned, MaterialTheme.colorScheme.error, Icons.Rounded.Block),
        AdminStat("Lockouts (24h)", state.lockouts24h, MaterialTheme.colorScheme.error, Icons.Rounded.Lock),
        AdminStat("Scanners blocked", state.blockedAgents24h, MaterialTheme.colorScheme.primary, Icons.Rounded.SearchOff),
    )
    val quickActions = listOf(
        QuickAction("Manage users", Icons.Rounded.Group, 1),
        QuickAction("Edit texts", Icons.Rounded.TextFields, 2),
        QuickAction("Push update", Icons.Rounded.SystemUpdate, 3),
        QuickAction("Security log", Icons.Rounded.Key, 4),
    )
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.artifyws.app.ui.common.BrandSectionHeader("Quick actions")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(quickActions) { action ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = { onGoToTab(action.tab) }),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(
                            action.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(action.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        com.artifyws.app.ui.common.BrandSectionHeader("At a glance")
        stats.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { stat -> StatCard(stat.label, stat.value, stat.accent, stat.icon) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Live numbers come from anonymous app heartbeats and the account database. They refresh on pull-to-refresh or the ↻ button.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UsersTab(state: AdminUiState, viewModel: ArtifyAdminViewModel) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("ALL") }
    var banning by remember { mutableStateOf<AdminUserRow?>(null) }
    var unbanning by remember { mutableStateOf<AdminUserRow?>(null) }
    var theming by remember { mutableStateOf<AdminUserRow?>(null) }
    var revoking by remember { mutableStateOf<AdminUserRow?>(null) }
    var devicesFor by remember { mutableStateOf<AdminUserRow?>(null) }

    val filterOptions = listOf("ALL", "SUSPENDED", "GOOGLE", "DISCORD", "EMAIL")
    val shownUsers = state.users.filter { user ->
        when (filter) {
            "SUSPENDED" -> user.banned
            "GOOGLE" -> user.viaGoogle
            "DISCORD" -> user.viaDiscord
            "EMAIL" -> user.viaEmail
            else -> true
        }
    }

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
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filterOptions) { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = {
                        Text(
                            option.lowercase().replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                )
            }
        }
        if (filter != "ALL") {
            Text(
                "${shownUsers.size} of ${state.users.size} users",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.usersLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp))
                Text("Loading users…", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.users.isEmpty() && !state.usersLoading && state.error != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Couldn't load users",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Button(onClick = viewModel::retryUsers) { Text("Retry") }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(shownUsers, key = { index, user -> "user_${user.id}_$index" }) { _, user ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            user.displayName.trim().take(1).uppercase().ifBlank { "?" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(user.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(user.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (user.banned) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Text(
                                "SUSPENDED",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOfNotNull(
                        "Discord".takeIf { user.viaDiscord },
                        "Google".takeIf { user.viaGoogle },
                        "Email".takeIf { user.viaEmail },
                    ).forEach { provider ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                provider,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(
                        "· joined ${user.createdAt}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                user.banReason?.let {
                    Text(
                        "reason: $it",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsActionCard(
                        icon = Icons.Rounded.Palette,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Theme",
                        subtitle = "Personal colors only this account's app uses",
                        onClick = { theming = user },
                    )
                    SettingsActionCard(
                        icon = Icons.Rounded.Smartphone,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Devices",
                        subtitle = "Phones signed into this account",
                        onClick = { viewModel.loadDevices(user.email); devicesFor = user },
                    )
                    SettingsActionCard(
                        icon = Icons.Rounded.Logout,
                        iconContainer = MaterialTheme.colorScheme.surfaceContainerHigh,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        title = "Sign out everywhere",
                        subtitle = "Log this account out on every device now",
                        onClick = { revoking = user },
                    )
                    if (user.banned) {
                        SettingsActionCard(
                            icon = Icons.Rounded.CheckCircle,
                            iconContainer = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            title = "Resume access",
                            subtitle = "They can sign in again right away",
                            onClick = { unbanning = user },
                        )
                    } else {
                        SettingsActionCard(
                            icon = Icons.Rounded.Block,
                            iconContainer = MaterialTheme.colorScheme.errorContainer,
                            iconTint = MaterialTheme.colorScheme.onErrorContainer,
                            title = "Suspend",
                            subtitle = "Block sign-in immediately, with a reason",
                            danger = true,
                            onClick = { banning = user },
                        )
                    }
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
        var pickingSlot by remember(user.email) { mutableStateOf<Int?>(null) }
        var lastSlot by remember(user.email) { mutableStateOf(0) }

        data class UserSlot(val label: String, val hex: String, val fallback: Color, val set: (String) -> Unit)
        val slots = listOf(
            UserSlot("Primary", p, Color(0xFF4D9FFF)) { p = it },
            UserSlot("Secondary", sec, Color(0xFFFFD34D)) { sec = it },
            UserSlot("Tertiary", ter, Color(0xFFFFB74D)) { ter = it },
            UserSlot("Background", bg, Color(0xFF050505)) { bg = it },
            UserSlot("Surface", sf, Color(0xFF050505)) { sf = it },
        )

        ModalBottomSheet(onDismissRequest = { theming = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Theme for " + user.email)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Only this account's app gets these colors. Tap a row to pick a color; leave it untouched to keep the default black & yellow theme.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    slots.forEachIndexed { index, slot ->
                        ColorSlotRow(
                            label = slot.label + if (slot.hex.isBlank()) "  ·  default" else "",
                            hex = slot.hex.ifBlank { toHex(slot.fallback) },
                            onPick = {
                                lastSlot = index
                                pickingSlot = index
                            },
                        )
                    }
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

        pickingSlot?.let { slotIndex ->
            val slot = slots[slotIndex]
            HsvColorPickerSheet(
                title = slot.label,
                initialHex = slot.hex.ifBlank { toHex(slot.fallback) },
                onDismiss = { pickingSlot = null },
                onConfirm = { hex ->
                    slot.set(hex)
                    pickingSlot = null
                },
            )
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

private fun toHex(color: Color): String {
    // Compose packs the ARGB int in the UPPER 32 bits of Color.value; the low
    // bits hold colorspace metadata. Masking the low 24 bits always yielded
    // #000000 — the bug behind "picked colors turn black".
    val argb = ((color.value shr 32).toLong() and 0xFFFFFFL).toInt()
    return String.format("#%06X", argb)
}


@Composable
private fun ColorSlotRow(label: String, hex: String, onPick: () -> Unit) {
    val color = parseOrNull(hex) ?: Color(0xFF050505)
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onPick),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .background(color, CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Palette, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(hex, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "Pick",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun HsvColorPickerSheet(
    title: String,
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val initHsv = FloatArray(3).also { android.graphics.Color.colorToHSV(
        if (initialHex.startsWith("#") && initialHex.length == 7)
            android.graphics.Color.parseColor(initialHex)
        else android.graphics.Color.RED,
        it,
    ) }
    var hue by remember { mutableStateOf(initHsv[0]) }
    var sat by remember { mutableStateOf(initHsv[1]) }
    var value by remember { mutableStateOf(initHsv[2]) }
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var barSize by remember { mutableStateOf(IntSize.Zero) }

    fun currentColor(): Color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))

    fun updateFromPad(x: Float, y: Float) {
        if (padSize == IntSize.Zero) return
        sat = (x / padSize.width.toFloat()).coerceIn(0f, 1f)
        value = 1f - (y / padSize.height.toFloat()).coerceIn(0f, 1f)
    }

    fun updateFromBar(x: Float) {
        if (barSize == IntSize.Zero) return
        hue = ((x / barSize.width.toFloat()).coerceIn(0f, 1f)) * 360f
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            // Saturation/value gradient pad: hue base, white fade, black fade.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .onSizeChanged { padSize = it }
                    .background(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))), RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)), RoundedCornerShape(16.dp))
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)), RoundedCornerShape(16.dp))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset -> updateFromPad(offset.x, offset.y) }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            updateFromPad(change.position.x, change.position.y)
                        }
                    },
            ) {
                Box(
                    Modifier
                        .offset { IntOffset((sat * padSize.width).toInt() - 11, ((1f - value) * padSize.height).toInt() - 11) }
                        .size(22.dp)
                        .background(currentColor(), CircleShape)
                        .border(2.dp, Color.White, CircleShape),
                )
            }
            // Hue slider: the full rainbow gradient.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .onSizeChanged { barSize = it }
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                                Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
                            )
                        ),
                        RoundedCornerShape(17.dp),
                    )
                    .pointerInput(Unit) {
                        detectTapGestures { offset -> updateFromBar(offset.x) }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            updateFromBar(change.position.x)
                        }
                    },
            ) {
                Box(
                    Modifier
                        .offset { IntOffset((hue / 360f * barSize.width).toInt() - 13, 4) }
                        .size(26.dp)
                        .background(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))), CircleShape)
                        .border(2.dp, Color.White, CircleShape),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .size(40.dp)
                        .background(currentColor(), CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                )
                Text(toHex(currentColor()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onConfirm(toHex(currentColor())) }) {
                    Text("Done")
                }
            }
        }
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
            itemsIndexed(state.audit, key = { index, event -> "audit_$index-${event.createdAt}-${event.action}" }) { _, event ->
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
    var notes by remember { mutableStateOf("") }
    var autoUpdate by remember { mutableStateOf(true) }
    var apkName by remember { mutableStateOf<String?>(null) }
    var apkBytes by remember { mutableStateOf<ByteArray?>(null) }
    var preparing by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // "Choose APK file" - pick the release APK from storage; publishing
    // uploads it to the auth API (no external file host needed).
    val pickApk = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        preparing = true
        val resolver = context.contentResolver
        scope.launch {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val name = runCatching {
                        resolver.query(uri, null, null, null, null)?.use { cursor ->
                            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                        }
                    }.getOrNull() ?: "artify-update.apk"
                    val bytes = resolver.openInputStream(uri)?.use { stream -> stream.readBytes() }
                    name to bytes
                }.getOrNull()
            }
            preparing = false
            val pickedName = loaded?.first
            val pickedBytes = loaded?.second
            when {
                pickedBytes == null || pickedBytes.isEmpty() -> {
                    apkName = null; apkBytes = null
                    viewModel.reportAdminError("Could not read the selected file.")
                }
                pickedBytes.size > 90 * 1024 * 1024 ->
                    viewModel.reportAdminError("APK too large (max 90 MB).")
                else -> {
                    apkBytes = pickedBytes
                    apkName = pickedName
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Publish latest APK", style = MaterialTheme.typography.titleMedium)
        Text(
            "Choose the release APK file. It uploads to the server and every app's About & Info → Update section picks it up.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        com.artifyws.app.ui.common.GradientPrimaryButton(
            text = if (preparing) "Reading file…" else if (apkName != null) "Choose a different APK" else "Choose APK file",
            enabled = !preparing,
            onClick = { pickApk.launch("*/*") },
        )
        apkName?.let { name ->
            val sizeMb = apkBytes?.let { "%.1f MB".format(it.size / (1024f * 1024f)) } ?: ""
            Text(
                "$name  •  $sizeMb",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        OutlinedTextField(value = version, onValueChange = { version = it }, label = { Text("Version name (e.g. 5.3.4)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Release notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = autoUpdate, onCheckedChange = { autoUpdate = it })
            Text(
                "Auto update — every app installs this automatically on launch and restarts updated",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = {
                val bytes = apkBytes
                val name = apkName
                if (bytes == null || name == null) {
                    viewModel.reportAdminError("Choose an APK file first.")
                } else {
                    viewModel.publishApkUpdate(version, notes, autoUpdate, bytes, name)
                }
            },
            enabled = version.isNotBlank() && apkBytes != null && !preparing,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (autoUpdate) "Publish auto update" else "Publish update") }
        Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ================= Access (who can use the admin panel, and what they may do) =================

private val ACCESS_ROLE_PRESETS = mapOf(
    "admin" to listOf("stats", "users", "themes", "texts", "updates"),
    "moderator" to listOf("stats", "users"),
    "viewer" to listOf("stats"),
)

private val ACCESS_PERM_LABELS = linkedMapOf(
    "stats" to "Stats",
    "users" to "Users",
    "themes" to "Themes",
    "texts" to "Texts",
    "updates" to "Updates",
    "access" to "Access",
)

@Composable
private fun AccessTab(state: AdminUiState, viewModel: ArtifyAdminViewModel) {
    LaunchedEffect(Unit) { viewModel.refreshAccess() }
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("moderator") }
    var customPerms by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf("stats", "users")) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                "Give other people access to this admin panel. They sign in with their own Google account and only see the tabs you allow.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!state.accessCallerIsOwner) {
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Text(
                        "Only the owner can grant or remove access. You can view who currently has it.",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        item { Text("People with access", style = MaterialTheme.typography.titleMedium) }
        if (state.accessLoading) {
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text("Loading…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (!state.accessLoading && state.accessAdmins.isEmpty()) {
            item {
                Text(
                    "No extra staff yet. Everyone in the built-in owner list always has full access; add people below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(state.accessAdmins) { person ->
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(person.email, style = MaterialTheme.typography.titleSmall)
                    Text(
                        person.role.replaceFirstChar { it.uppercase() } + " · " +
                            (person.perms?.mapNotNull { ACCESS_PERM_LABELS[it] }?.joinToString(", ")
                                ?: "role default permissions"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Added by " + (person.createdBy ?: "—") + " · " + person.createdAt,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.accessCallerIsOwner) {
                        TextButton(onClick = { viewModel.revokeAccess(person.email) }) {
                            Text("Remove access")
                        }
                    }
                }
            }
        }
        if (state.accessCallerIsOwner) {
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Grant access", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("admin", "moderator", "viewer").forEach { r ->
                                FilterChip(
                                    selected = !customPerms && role == r,
                                    onClick = {
                                        role = r
                                        customPerms = false
                                        picked = (ACCESS_ROLE_PRESETS[r] ?: emptyList()).toSet()
                                    },
                                    label = { Text(r.replaceFirstChar { it.uppercase() }) },
                                )
                            }
                        }
                        FilterChip(
                            selected = customPerms,
                            onClick = { customPerms = !customPerms },
                            label = { Text("Pick permissions myself") },
                        )
                        if (customPerms) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ACCESS_PERM_LABELS.forEach { (perm, label) ->
                                    FilterChip(
                                        selected = perm in picked,
                                        onClick = { picked = if (perm in picked) picked - perm else picked + perm },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = {
                                viewModel.grantAccess(
                                    email,
                                    if (customPerms) "custom" else role,
                                    if (customPerms) picked.toList() else null,
                                )
                                email = ""
                            },
                            enabled = email.contains("@") && (!customPerms || picked.isNotEmpty()),
                        ) {
                            Text("Grant access")
                        }
                        Text(
                            if (customPerms)
                                "Saved with exactly the permissions you picked."
                            else
                                "Admin: everything except managing access · Moderator: stats + users · Viewer: stats only.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
