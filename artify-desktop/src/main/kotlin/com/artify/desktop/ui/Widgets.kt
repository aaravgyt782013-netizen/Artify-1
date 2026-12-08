package com.artify.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.TimeUnit

/** Shared image fetch client (tiny, no extra dependency). */
private val imageClient = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()

private val imageCache = java.util.concurrent.ConcurrentHashMap<String, androidx.compose.ui.graphics.ImageBitmap>()

/** Network image without third-party loader dependencies. */
@Composable
fun NetImage(url: String?, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    if (url == null) return
    var bitmap by remember(url) { mutableStateOf(imageCache[url]) }
    LaunchedEffect(url) {
        if (bitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    imageClient.newCall(Request.Builder().url(url).build())
                        .execute().use { resp ->
                            if (!resp.isSuccessful) null
                            else resp.body?.bytes()?.takeIf { it.isNotEmpty() }
                                ?.let { SkiaImage.makeFromEncoded(it).asImageBitmap() }
                        }
                }.getOrNull()
            } ?: return@LaunchedEffect
            imageCache[url] = loaded
            bitmap = loaded
        }
    }
    bitmap?.let { bmp ->
        androidx.compose.foundation.Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = contentScale,
            modifier = modifier,
        )
    }
}

@Composable
fun SongRow(
    title: String,
    artist: String,
    artworkUrl: String?,
    durationSeconds: Int?,
    playing: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongArtwork(artworkUrl, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (playing) BrandBlue else TextPrimary,
                fontSize = 15.sp,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(artist, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        durationSeconds?.let {
            Text(formatDuration(it), color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
fun SongArtwork(url: String?, size: androidx.compose.ui.unit.Dp, circle: Boolean = false) {
    if (url != null) {
        NetImage(
            url = url,
            modifier = Modifier
                .size(size)
                .clip(if (circle) CircleShape else RoundedCornerShape(8.dp))
                .background(SurfaceCard),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(if (circle) CircleShape else RoundedCornerShape(8.dp))
                .background(Brush.linearGradient(listOf(SurfaceCard, Color(0xFF232A38)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.MusicNote, null, tint = TextSecondary, modifier = Modifier.size(size / 2))
        }
    }
}

fun formatDuration(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

fun formatMs(ms: Long): String {
    val total = ms / 1000
    return formatDuration(total.toInt().coerceAtLeast(0))
}

@Composable
fun ArtistCardView(card: ArtistCard, size: androidx.compose.ui.unit.Dp = 112.dp, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(size + 8.dp)
            .clickable(onClick = onClick),
    ) {
        SongArtwork(card.artworkUrl, size, circle = true)
        Spacer(Modifier.height(6.dp))
        Text(card.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
        card.subtitle?.let {
            Text(it, color = TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SectionHeader(title: String) {
    Text(title, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
fun LoadingBox(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = BrandBlue)
            Spacer(Modifier.height(12.dp))
            Text(text, color = TextSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
fun ErrorBox(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = TextSecondary, fontSize = 14.sp)
    }
}

/** Small nav icon button used in the top bars. */
@Composable
fun NavIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription, tint = TextPrimary)
    }
}
