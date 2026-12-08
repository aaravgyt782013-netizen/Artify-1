package com.artify.desktop.engine.playlist

/** Liked-songs playlist identifiers, ported from PlaylistImportManager/PlaylistRepository. */
const val LIKED_YT_SONGS_TITLE = "Liked Yt Song"

object PlaylistImportManager {
    fun isYtLikedId(id: String): Boolean {
        val clean = id.trim()
        return clean == "LM" || clean == "VLLM" || clean.removePrefix("VL") == "LM" ||
            clean == "LL" || clean == "VLLL" || clean.removePrefix("VL") == "LL" ||
            clean == "FEmusic_liked_videos" || clean == "yt_liked" || clean == "VLM"
    }
}
