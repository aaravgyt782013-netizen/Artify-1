package com.artify.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SearchScreen(vm: AppViewModel) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Column(Modifier.fillMaxSize()) {
        // Search field
        OutlinedTextField(
            value = TextFieldValue(vm.searchQuery),
            onValueChange = { vm.onSearchChanged(it.text) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .focusRequester(focusRequester),
            placeholder = { Text("Songs, artists…", color = TextSecondary) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = TextSecondary) },
            trailingIcon = {
                if (vm.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { vm.onSearchChanged("") }) {
                        Icon(Icons.Rounded.Close, null, tint = TextSecondary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = BrandBlue,
                unfocusedBorderColor = Color(0xFF2A3140),
                focusedContainerColor = SurfaceCard,
                unfocusedContainerColor = SurfaceCard,
                cursorColor = BrandBlue,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
            ),
        )

        // Tabs
        val tabLabels = listOf("Songs", "Artists")
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabLabels.forEachIndexed { i, label ->
                val selected = vm.searchTab == i
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) BrandBlue else SurfaceCard,
                    onClick = { vm.searchTab = i },
                ) {
                    Text(
                        label,
                        color = if (selected) Color.White else TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        if (vm.searching) {
            LoadingBox("Searching “${vm.searchQuery}”…")
            return
        }

        when (vm.searchTab) {
            0 -> {
                if (vm.searchSongs.isEmpty()) {
                    ErrorBox(if (vm.searchQuery.isBlank()) "Type to search" else "No songs found")
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(vm.searchSongs, key = { "yt_" + it.videoId }) { song ->
                            val current = vm.player.state.value.track
                            SongRow(
                                title = song.title,
                                artist = song.artist,
                                artworkUrl = song.artworkUrl,
                                durationSeconds = song.durationSeconds,
                                playing = current?.videoId == song.videoId,
                            ) { vm.playYouTubeTrack(song, vm.searchSongs) }
                        }
                        item { Spacer(Modifier.height(90.dp)) }
                    }
                }
            }
            else -> {
                if (vm.searchArtistResults.isEmpty()) {
                    ErrorBox(if (vm.searchQuery.isBlank()) "Type to search" else "No artists found")
                } else {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp)
                    ) {
                        vm.searchArtistResults.forEach { artist ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.openArtist(artist.name, artist.browseId, artist.slug) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                SongArtwork(artist.artworkUrl, 52.dp, circle = true)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(artist.name, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    artist.subtitle?.let {
                                        Text(it, color = TextSecondary, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(90.dp))
                    }
                }
            }
        }
    }
}
