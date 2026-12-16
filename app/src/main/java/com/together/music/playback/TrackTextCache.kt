package com.together.music.playback

import com.together.music.data.cleanLyricsQuery

object TrackTextCache {
    private const val MAX_ENTRIES = 256
    private val displayLock = Any()
    private val displayCache = object : LinkedHashMap<String, String>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_ENTRIES
    }

    private val shortLock = Any()
    private val shortCache = object : LinkedHashMap<String, String>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_ENTRIES
    }

    private val numericEntityRegex = Regex("&#(x?[0-9a-fA-F]+);")

    fun cleanDisplayTitle(raw: String): String {
        if (raw.isEmpty()) return ""
        synchronized(displayLock) {
            displayCache[raw]?.let { return it }
        }
        val decoded = decodeEntitiesFast(raw)
        synchronized(displayLock) {
            displayCache[raw] = decoded
        }
        return decoded
    }

    fun cleanShortTitle(raw: String): String {
        if (raw.isEmpty()) return ""
        synchronized(shortLock) {
            shortCache[raw]?.let { return it }
        }
        val cleaned = cleanLyricsQuery(cleanDisplayTitle(raw)).ifBlank { cleanDisplayTitle(raw) }
        synchronized(shortLock) {
            shortCache[raw] = cleaned
        }
        return cleaned
    }

    internal fun decodeEntitiesFast(value: String): String {
        if (!value.contains('&')) return value
        val named = value
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        if (!named.contains("&#")) return named
        return numericEntityRegex.replace(named) { match ->
            val token = match.groupValues[1]
            val codePoint = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
    }
}
