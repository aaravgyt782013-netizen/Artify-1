package com.artify.desktop.engine.playback

import kotlinx.serialization.Serializable

@Serializable
enum class MediaType {
    SONG,
    PODCAST_EPISODE,
}

@Serializable
@androidx.compose.runtime.Immutable
data class PlayableTrack(
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val videoId: String? = null,
    /** Stable library id when one exists. Never a title or artist string. */
    val internalTrackId: String? = null,
    val playbackUrl: String? = null,
    val playbackMimeType: String? = null,
    val durationMs: Long? = null,
    val mediaType: MediaType = MediaType.SONG,
    /** Podcast show id (MPSPPL…) when this entry is a podcast episode. */
    val showId: String? = null,
    val trackNumber: Int? = null,
)
