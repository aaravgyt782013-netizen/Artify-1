package com.artify.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HomeScreen(vm: AppViewModel, onOpenSearch: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            // Hero banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .height(150.dp)
                    .clip(MaterialTheme.shapes.large)
                    .background(
                        Brush.linearGradient(
                            listOf(BrandBlue.copy(alpha = 0.35f), BrandGreen.copy(alpha = 0.22f), InkBlack)
                        )
                    )
                    .clickable(onClick = onOpenSearch),
                contentAlignment = Alignment.CenterStart,
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text("AARAVUNE", color = BrandYellow, fontSize = 30.sp, fontWeight = FontWeight.Black,
                        letterSpacing = 3.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Your Universe, Unmuted.", color = TextPrimary, fontSize = 15.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Search, null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search songs and artists", color = TextSecondary, fontSize = 13.sp)
                    }
                }
            }
        }

        if (vm.homeLoading) {
            item { LoadingBox("Loading your universe…") }
        } else {
            item { SectionHeader("New songs") }
            items(vm.newSongs, key = { it.videoId }) { song ->
                val current = vm.player.state.value.track
                SongRow(
                    title = song.title,
                    artist = song.artist,
                    artworkUrl = song.artworkUrl,
                    durationSeconds = song.durationSeconds,
                    playing = current?.videoId == song.videoId,
                ) {
                    vm.playCatalogSong(song, vm.newSongs)
                }
            }
            item { SectionHeader("Top tracked artists") }
            item {
                val scroll = androidx.compose.foundation.rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scroll),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    vm.topArtists.forEach { artist ->
                        ArtistCardView(artist) {
                            vm.openArtist(artist.name, artist.browseId, artist.slug)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(90.dp)) }
        }
    }
}
