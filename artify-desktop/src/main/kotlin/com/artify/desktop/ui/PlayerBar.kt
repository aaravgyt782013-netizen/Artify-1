package com.artify.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.artify.desktop.player.RepeatMode

@Composable
fun PlayerBar(vm: AppViewModel) {
    val st = vm.player.state
    val track = st.value.track ?: return

    Surface(
        color = SurfaceCard,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            // Seek slider
            val fraction = if (st.value.durationMs > 0)
                st.value.positionMs.toFloat() / st.value.durationMs else 0f
            Slider(
                value = fraction.coerceIn(0f, 1f),
                onValueChange = { vm.seekTo(it) },
                colors = SliderDefaults.colors(
                    thumbColor = BrandBlue,
                    activeTrackColor = BrandBlue,
                    inactiveTrackColor = Color(0xFF2A3140),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(18.dp),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 16.dp, bottom = 8.dp),
            ) {
                SongArtwork(track.artworkUrl, 44.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.widthIn(max = 240.dp)) {
                    Text(track.title, color = TextPrimary, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = TextSecondary, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "${formatMs(st.value.positionMs)} / ${formatMs(st.value.durationMs)}",
                    color = TextSecondary, fontSize = 11.sp,
                    modifier = Modifier.padding(start = 10.dp),
                )

                Spacer(Modifier.weight(1f))

                IconButton(onClick = { vm.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, "Shuffle",
                        tint = if (st.value.shuffle) BrandBlue else TextSecondary)
                }
                IconButton(onClick = { vm.prev() }) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = TextPrimary)
                }
                IconButton(onClick = { vm.playPause() }) {
                    Icon(
                        if (st.value.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(onClick = { vm.next() }) {
                    Icon(Icons.Rounded.SkipNext, "Next", tint = TextPrimary)
                }
                IconButton(onClick = { vm.cycleRepeat() }) {
                    Icon(
                        if (st.value.repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        "Repeat",
                        tint = if (st.value.repeat != RepeatMode.OFF) BrandBlue else TextSecondary,
                    )
                }

                VolumeSlider(vm, Modifier.width(120.dp))
            }

            st.value.error?.let {
                Text(it, color = Color(0xFFFF5D5D), fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp))
            }
            if (st.value.isBuffering) {
                Text("Buffering…", color = TextSecondary, fontSize = 11.sp,
                    modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
            }
        }
    }
}

@Composable
private fun VolumeSlider(vm: AppViewModel, modifier: Modifier = Modifier) {
    val volume = vm.player.state.value.volume
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        IconButton(onClick = { vm.setVolume(if (volume > 0.05f) 0f else 1f) }, modifier = Modifier.size(28.dp)) {
            Icon(
                if (volume > 0.05f) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                "Volume", tint = TextSecondary, modifier = Modifier.size(18.dp),
            )
        }
        Slider(
            value = volume,
            onValueChange = { vm.setVolume(it) },
            colors = SliderDefaults.colors(
                thumbColor = TextSecondary,
                activeTrackColor = BrandGreen,
                inactiveTrackColor = Color(0xFF2A3140),
            ),
            modifier = Modifier.weight(1f).height(18.dp),
        )
    }
}
