package com.together.music.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import java.util.concurrent.TimeUnit

data class LyricLine(val timeMs: Long?, val text: String)
data class SongLyrics(val id: Long, val title: String, val artist: String, val duration: Double,
    val lines: List<LyricLine>, val instrumental: Boolean = false) {
    val synced: Boolean get() = lines.any { it.timeMs != null }
}

fun parseLrc(value: String): List<LyricLine> {
    val offset = Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE).find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val stamp = Regex("\\[(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?]")
    return value.lineSequence().flatMap { raw ->
        val times = stamp.findAll(raw).toList()
        val text = raw.replace(stamp, "").trim()
        times.asSequence().map { match ->
            val fraction = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            LyricLine((match.groupValues[1].toLong() * 60000 + match.groupValues[2].toLong() * 1000 + fraction + offset).coerceAtLeast(0), text)
        }
    }.sortedBy { it.timeMs }.distinct().toList()
}

fun lyricIndexAt(lines: List<LyricLine>, positionMs: Long): Int = lines.indexOfLast { it.timeMs != null && it.timeMs <= positionMs }

fun cleanLyricsQuery(title: String): String = androidFreeDecode(title)
    .substringBefore('|').replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
    .replace(Regex("(?i)\\b(?:official\\s+)?(?:music\\s+)?(?:video|audio|lyrical)(?:\\s+song)?\\b"), " ")
    .replace(Regex("(?i)\\b(official|lyrics|hd|4k)\\b"), " ")
    .replace(Regex("\\s+"), " ").trim().take(140)

private fun androidFreeDecode(value: String) = value.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"")
private fun normalized(value: String) = value.lowercase().filter { it.isLetterOrDigit() }

fun chooseLyrics(track: MusicTrack, candidates: List<SongLyrics>, duration: Float): SongLyrics? {
    val title = normalized(cleanLyricsQuery(track.title))
    return candidates.filter {
        val candidate = normalized(it.title)
        val artistParts = it.artist.split(',', '&', ';').map(::normalized).filter { artist -> artist.length >= 3 }
        val metadata = normalized(track.title + " " + track.channel)
        val artistMatches = artistParts.any { artist -> metadata.contains(artist) }
        artistMatches && candidate.length >= 3 && (title.contains(candidate) || candidate == title) &&
            (duration <= 0 || kotlin.math.abs(it.duration - duration) <= 12)
    }.maxByOrNull { candidate ->
        (if (candidate.synced) 10 else 0) +
            (if (normalized(track.channel).contains(normalized(candidate.artist))) 5 else 0) -
            (if (duration > 0) kotlin.math.abs(candidate.duration - duration).toInt() else 0)
    }
}

/** LRCLIB is also a lyrics provider in SimpMusic. No music or account credentials are sent. */
class LyricsRepository {
    private val client = OkHttpClient.Builder().callTimeout(18, TimeUnit.SECONDS).build()
    private val cache = object : LinkedHashMap<String, List<SongLyrics>>(30, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SongLyrics>>?) = size > 30
    }
    suspend fun search(query: String): List<SongLyrics> = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[query]?.let { return@withContext it } }
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        val result = client.newCall(Request.Builder().url(url).header("User-Agent", "Together/0.1 (Android lyrics client)").build()).execute().use { response ->
            check(response.isSuccessful) { "Lyrics service is unavailable (${response.code}). Try again later." }
            val array = JSONArray(response.body.string())
            (0 until array.length()).mapNotNull { index ->
                val item = array.getJSONObject(index)
                val synced = item.optString("syncedLyrics").takeUnless { it == "null" }.orEmpty()
                val plain = item.optString("plainLyrics").takeUnless { it == "null" }.orEmpty()
                val parsed = parseLrc(synced)
                val lines = parsed.ifEmpty { plain.lines().filter { it.isNotBlank() }.map { LyricLine(null, it) } }
                val instrumental = item.optBoolean("instrumental")
                if (lines.isEmpty() && !instrumental) null else SongLyrics(item.optLong("id"), item.optString("trackName"), item.optString("artistName"), item.optDouble("duration"), lines, instrumental)
            }.take(40)
        }
        synchronized(cache) { cache[query] = result }
        result
    }
}
