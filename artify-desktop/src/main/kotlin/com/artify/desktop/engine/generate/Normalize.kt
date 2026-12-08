package com.artify.desktop.engine.generate

/** Ported verbatim from the Android app (data/generate/GeneratedTrack.kt). */
fun String.normalizeTrackText(): String {
    val trimmed = trim()
    var needsWork = false
    for (i in trimmed.indices) {
        val c = trimmed[i]
        if (c.isRegexWhitespace() && (c != ' ' || (i + 1 < trimmed.length && trimmed[i + 1].isRegexWhitespace()))) {
            needsWork = true
            break
        }
    }
    if (!needsWork) return trimmed
    val out = StringBuilder(trimmed.length)
    var inRun = false
    for (c in trimmed) {
        if (c.isRegexWhitespace()) {
            if (!inRun) out.append(' ')
            inRun = true
        } else {
            out.append(c)
            inRun = false
        }
    }
    return out.toString()
}

/** The characters Java regex `\s` matches: space, tab, LF, VT, FF, CR. */
private fun Char.isRegexWhitespace(): Boolean =
    this == ' ' || this == '\t' || this == '\n' || this == '' || this == '' || this == '\r'
