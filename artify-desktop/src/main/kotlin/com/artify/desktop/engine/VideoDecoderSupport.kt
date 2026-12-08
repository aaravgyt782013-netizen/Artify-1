package com.artify.desktop.engine

/**
 * Desktop replacement for the MediaCodec-based Android decoder probe.
 * The bundled FFmpeg decodes every codec YouTube serves, so the answer is
 * always "can decode". Codec preference helpers are ported verbatim.
 */

/** Higher is better for the same resolution: H.264 is the one every device decodes well. */
internal fun videoCodecPreference(codec: String?): Int {
    val value = codec.orEmpty().lowercase()
    return when {
        value.startsWith("avc") -> 3
        value.startsWith("vp9") || value.startsWith("vp09") -> 2
        value.startsWith("hev") || value.startsWith("hvc") -> 1
        else -> 0
    }
}

/** Decoder MIME type for a stream's codec string, or null when it is not recognised. */
internal fun videoCodecMime(codec: String?): String? {
    val value = codec.orEmpty().lowercase()
    return when {
        value.startsWith("avc") -> "video/avc"
        value.startsWith("vp9") || value.startsWith("vp09") -> "video/x-vnd.on2.vp9"
        value.startsWith("av01") -> "video/av01"
        value.startsWith("hev") || value.startsWith("hvc") -> "video/hevc"
        else -> null
    }
}

internal object VideoDecoderSupport {
    /** Unknown codecs count as decodable; FFmpeg handles the rest. */
    fun canDecode(codec: String?, width: Int, height: Int): Boolean = true
}
