package com.artify.desktop.engine.shim

/**
 * Desktop replacements for the handful of Android platform APIs the ported
 * InnerTube engine touches. Behaviour is matched to the Android semantics
 * the engine actually relies on.
 */

// android.util.Base64 constants (subset used by the engine)
const val BASE64_DEFAULT = 0
const val BASE64_NO_PADDING = 1
const val BASE64_NO_WRAP = 2
const val BASE64_CRLF = 4
const val BASE64_URL_SAFE = 8
const val BASE64_NO_CLOSE = 16

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    const val NO_CLOSE = 16

    private fun encoder(flags: Int): java.util.Base64.Encoder {
        var e = java.util.Base64.getEncoder()
        if (flags and BASE64_URL_SAFE != 0) e = e.withoutPadding()
        if (flags and BASE64_NO_PADDING != 0) e = e.withoutPadding()
        return e
    }

    private fun decoder(flags: Int): java.util.Base64.Decoder {
        return if (flags and (BASE64_URL_SAFE or BASE64_NO_PADDING) != 0) {
            java.util.Base64.getUrlDecoder()
        } else {
            java.util.Base64.getDecoder()
        }
    }

    fun encodeToString(input: ByteArray, flags: Int = BASE64_DEFAULT): String {
        val encoded = encoder(flags).encodeToString(input)
        return when {
            flags and BASE64_NO_WRAP != 0 -> encoded.replace("\r\n", "")
            flags and BASE64_CRLF != 0 -> encoded
            else -> encoded
        }
    }

    fun encode(input: ByteArray, flags: Int): ByteArray =
        encodeToString(input, flags).toByteArray(Charsets.US_ASCII)

    fun decode(str: String, flags: Int = BASE64_DEFAULT): ByteArray {
        return try {
            decoder(flags).decode(str)
        } catch (_: IllegalArgumentException) {
            // Android tolerates padded/mixed input better; fall back leniently.
            val cleaned = str.trim().replace("\n", "").replace("\r", "")
                .replace('-', '+').replace('_', '/')
            val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
            java.util.Base64.getMimeDecoder().decode(padded)
        }
    }
}

object Log {
    fun w(tag: String, msg: String) { println("W/$tag: $msg") }
    fun w(tag: String, msg: String, tr: Throwable?) { println("W/$tag: $msg ${tr?.toString().orEmpty()}") }
    fun e(tag: String, msg: String) { println("E/$tag: $msg") }
    fun e(tag: String, msg: String, tr: Throwable?) { println("E/$tag: $msg ${tr?.toString().orEmpty()}") }
    fun i(tag: String, msg: String) { println("I/$tag: $msg") }
    fun i(tag: String, msg: String, tr: Throwable?) { println("I/$tag: $msg ${tr?.toString().orEmpty()}") }
    fun d(tag: String, msg: String) { println("D/$tag: $msg") }
    fun d(tag: String, msg: String, tr: Throwable?) { println("D/$tag: $msg ${tr?.toString().orEmpty()}") }
    fun v(tag: String, msg: String) { println("V/$tag: $msg") }
}

/** Minimal android.net.Uri stand-in covering parse / encode / query reads. */
class Uri private constructor(private val raw: String) {
    private val javaUri: java.net.URI? = try {
        java.net.URI(raw)
    } catch (_: Exception) {
        null
    }

    private val query: Map<String, String> by lazy {
        val q = javaUri?.rawQuery ?: raw.substringAfter('?', "").substringBefore('#')
        if (q.isBlank()) emptyMap()
        else q.split('&').mapNotNull {
            val idx = it.indexOf('=')
            if (idx <= 0) null
            else {
                val k = urlDecode(it.substring(0, idx))
                val v = urlDecode(it.substring(idx + 1))
                k to v
            }
        }.toMap()
    }

    val scheme: String? get() = javaUri?.scheme
    val host: String? get() = javaUri?.host
    val path: String? get() = javaUri?.path
    val isOpaque: Boolean get() = javaUri?.isOpaque ?: false
    val isHierarchical: Boolean get() = javaUri != null && !javaUri.isOpaque
    val schemeSpecificPart: String? get() = javaUri?.schemeSpecificPart

    fun getQueryParameter(key: String): String? = query[key]
    fun getQueryParameterNames(): Set<String> = query.keys
    fun getQueryParameters(key: String): List<String> =
        if (query.containsKey(key)) listOf(query.getValue(key)) else emptyList()
    fun buildUpon(): Builder = Builder(raw)
    override fun toString(): String = raw

    class Builder(private val base: String) {
        private var queryValue: String? = base.substringAfter('?', "").ifEmpty { null }
        fun appendQueryParameter(key: String, value: String): Builder {
            val sep = if (queryValue.isNullOrBlank()) "" else "&"
            queryValue = (queryValue.orEmpty() + sep + urlEncode(key) + "=" + urlEncode(value))
            return this
        }
        fun clearQuery(): Builder { queryValue = null; return this }
        fun build(): Uri {
            val stripped = base.substringBefore('?').substringBefore('#')
            val fragment = base.substringAfter('#', "")
            val rebuilt = stripped + (queryValue?.let { "?$it" } ?: "") +
                (if (fragment.isNotEmpty()) "#$fragment" else "")
            return Uri(rebuilt)
        }
    }

    companion object {
        fun parse(raw: String): Uri = Uri(raw)
        fun encode(s: String): String = urlEncode(s)
        fun decode(s: String): String = urlDecode(s)
        internal fun urlEncode(s: String): String =
            java.net.URLEncoder.encode(s, "UTF-8")
        internal fun urlDecode(s: String): String = try {
            java.net.URLDecoder.decode(s, "UTF-8")
        } catch (_: Exception) { s }
    }
}

object SystemClock {
    /** Milliseconds since boot analog: wall clock is acceptable for cache TTLs. */
    fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000L
    fun uptimeMillis(): Long = System.nanoTime() / 1_000_000L
}
