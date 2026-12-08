package com.artify.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.window.Window
import com.artify.desktop.ui.AppViewModel
import com.artify.desktop.ui.ArtistScreen
import com.artify.desktop.ui.Dest
import com.artify.desktop.ui.HomeScreen
import com.artify.desktop.ui.PlayerBar
import com.artify.desktop.ui.SearchScreen
import com.artify.desktop.ui.ArtifyDesktopTheme
import com.artify.desktop.ui.BrandYellow
import com.artify.desktop.ui.InkBlack
import com.artify.desktop.ui.SurfaceDark
import com.artify.desktop.ui.TextPrimary
import com.artify.desktop.ui.TextSecondary

fun main() = application {
    val state = rememberWindowState(width = 1180.dp, height = 780.dp)
    Window(
        onCloseRequest = ::exitApplication,
        title = "Aaravune — Artify for Desktop",
        state = state,
    ) {
        ArtifyDesktopTheme {
            AppScaffold()
        }
    }
}

@Composable
fun AppScaffold() {
    val vm = remember { AppViewModel() }

    Row(Modifier.fillMaxSize().background(InkBlack)) {
        // Sidebar
        Column(
            modifier = Modifier
                .width(200.dp)
                .fillMaxHeight()
                .background(SurfaceDark)
                .padding(vertical = 20.dp),
        ) {
            Text(
                "AARAVUNE",
                color = BrandYellow,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Text(
                "Your Universe, Unmuted.",
                color = TextSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(18.dp))

            NavItem(Icons.Rounded.Home, "Home", vm.dest is Dest.Home) {
                vm.backStack.clear(); vm.backStack.add(Dest.Home)
            }
            NavItem(Icons.Rounded.Search, "Search", vm.dest is Dest.Search) {
                vm.backStack.clear(); vm.backStack.add(Dest.Search)
            }

            Spacer(Modifier.weight(1f))
            Text(
                "Artify for Desktop v1.0.0",
                color = TextSecondary,
                fontSize = 10.sp,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }

        // Content + player
        Column(Modifier.weight(1f)) {
            Box(Modifier.weight(1f)) {
                when (val d = vm.dest) {
                    is Dest.Home -> HomeScreen(
                        vm,
                        onOpenSearch = { vm.backStack.clear(); vm.backStack.add(Dest.Search) },
                    )
                    is Dest.Search -> SearchScreen(vm)
                    is Dest.Artist -> ArtistScreen(vm, d.name, d.browseId, d.slug)
                }
            }
            PlayerBar(vm)
        }
    }
}

@Composable
private fun NavItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .let {
                if (selected) it.background(
                    androidx.compose.ui.graphics.Color(0xFF3D7FFF).copy(alpha = 0.15f)
                ) else it
            },
    ) {
        Icon(
            icon, null,
            tint = if (selected) androidx.compose.ui.graphics.Color(0xFF3D7FFF) else TextSecondary,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = if (selected) TextPrimary else TextSecondary,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}
