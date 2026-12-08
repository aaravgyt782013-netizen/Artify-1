package com.artify.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.GraphicEq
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
fun ArtistScreen(vm: AppViewModel, name: String, browseId: String?, slug: String?) {
    val page = vm.artistPage
    val catalogSongs = vm.artistCatalogSongs

    Column(Modifier.fillMaxSize()) {
        // Top bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            NavIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { vm.back() }
            Text(
                name,
                color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        if (vm.artistLoading && page == null) {
            LoadingBox("Loading $name…")
            return
        }

        LazyColumn(Modifier.fillMaxSize()) {
            // Header
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .clip(MaterialTheme.shapes.large)
                        .background(
                            Brush.linearGradient(
                                listOf(BrandBlue.copy(alpha = 0.30f), InkBlack)
                            )
                        )
                        .padding(20.dp),
                ) {
                    val art = page?.artworkUrl ?: catalogSongs.firstOrNull()?.artworkUrl
                        ?: vm.topArtists.firstOrNull { it.name.equals(name, ignoreCase = true) }?.artworkUrl
                    SongArtwork(art, 96.dp, circle = true)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("ARTIST", color = BrandYellow, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp)
                        Text(name, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        page?.monthlyListeners?.let {
                            Text(it, color = TextSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }

            // Songs (InnerTube artist page wins; tracker catalog fills in / backs up)
            val innerTubeSongs = page?.topSongs.orEmpty()
            item {
                val count = innerTubeSongs.size + catalogSongs.size
                if (count > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Icon(Icons.Rounded.GraphicEq, null, tint = BrandGreen, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Songs", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text("$count", color = TextSecondary, fontSize = 13.sp)
                    }
                }
            }

            val current = vm.player.state.value.track
            val seen = HashSet<String>()

            items(innerTubeSongs.size) { i ->
                val song = innerTubeSongs[i]
                val vid = song.videoId
                if (vid != null && seen.add(vid)) {
                    SongRow(
                        title = song.title,
                        artist = song.artist,
                        artworkUrl = song.artworkUrl,
                        durationSeconds = song.durationMs?.div(1000)?.toInt(),
                        playing = current?.videoId == vid,
                    ) { vm.playPlayableTrack(song, innerTubeSongs) }
                }
            }

            val catalogContext = catalogSongs.map {
                com.artify.desktop.engine.catalog.CatalogSong(
                    videoId = it.videoId, title = it.title, artist = it.artist,
                    durationSeconds = it.durationSeconds, artworkUrl = it.artworkUrl,
                    source = null, addedAt = null,
                )
            }
            items(catalogSongs.size) { i ->
                val song = catalogSongs[i]
                if (seen.add(song.videoId)) {
                    SongRow(
                        title = song.title,
                        artist = song.artist,
                        artworkUrl = song.artworkUrl,
                        durationSeconds = song.durationSeconds,
                        playing = current?.videoId == song.videoId,
                    ) { vm.playCatalogSong(song, catalogContext) }
                }
            }

            if (innerTubeSongs.isEmpty() && catalogSongs.isEmpty()) {
                item { ErrorBox("No songs found for this artist yet") }
            }

            // Albums / singles
            if (!page?.albums.isNullOrEmpty()) {
                item { SectionHeader("Albums") }
                item {
                    val scroll = androidx.compose.foundation.rememberScrollState()
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(scroll),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        page.albums.forEach { album ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(140.dp),
                            ) {
                                SongArtwork(album.artworkUrl, 140.dp)
                                Spacer(Modifier.height(6.dp))
                                Text(album.title, color = TextPrimary, fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                listOfNotNull(album.year).forEach {
                                    Text(it, color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (!page?.similarArtists.isNullOrEmpty()) {
                item { SectionHeader("Fans also like") }
                item {
                    val scroll = androidx.compose.foundation.rememberScrollState()
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(scroll),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        page.similarArtists.forEach { similar ->
                            ArtistCardView(
                                ArtistCard(similar.name, browseId = similar.browseId, artworkUrl = similar.artworkUrl),
                                size = 92.dp,
                            ) { vm.openArtist(similar.name, similar.browseId, null) }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(90.dp)) }
        }
    }
}
