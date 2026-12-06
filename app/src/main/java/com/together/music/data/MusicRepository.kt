package com.together.music.data

import android.content.Context
import android.content.pm.PackageManager
import com.together.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class MusicTrack(val videoId: String, val title: String, val channel: String, val thumbnail: String = "", val publishedAt: String = "")
data class SearchPage(val tracks: List<MusicTrack>, val nextPage: String?)

class MusicRepository(private val context: Context) {
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private val cache = object : LinkedHashMap<String, Pair<Long, SearchPage>>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, SearchPage>>?) = size > 20
    }
    suspend fun search(query: String, page: String? = null): SearchPage = withContext(Dispatchers.IO) {
        check(BuildConfig.YOUTUBE_API_KEY.isNotBlank() && BuildConfig.YOUTUBE_API_KEY != "YOUR_API_KEY_HERE") {
            "Song search isn’t set up yet. A YouTube API key is needed to show results. You can paste a YouTube video link into this same search field."
        }
        val cacheKey = "${query.trim().lowercase()}|${page.orEmpty()}"
        synchronized(cache) { cache[cacheKey] }?.takeIf { System.currentTimeMillis() - it.first < 600_000 }?.let { return@withContext it.second }
        val url = "https://www.googleapis.com/youtube/v3/search".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet").addQueryParameter("type", "video")
            .addQueryParameter("q", query.trim()).addQueryParameter("maxResults", "15")
            .addQueryParameter("videoEmbeddable", "true").addQueryParameter("videoSyndicated", "true")
            .addQueryParameter("key", BuildConfig.YOUTUBE_API_KEY).apply { page?.let { addQueryParameter("pageToken", it) } }.build()
        @Suppress("DEPRECATION")
        val signature = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        val sha1 = signature?.let { MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).joinToString("") { byte -> "%02X".format(byte) } }.orEmpty()
        val request = Request.Builder().url(url).header("X-Android-Package", context.packageName).header("X-Android-Cert", sha1).build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val reason = runCatching { JSONObject(body).getJSONObject("error").getJSONArray("errors").getJSONObject(0).getString("reason") }.getOrDefault("")
                error(when (reason) {
                    "quotaExceeded", "dailyLimitExceeded" -> "YouTube search quota reached. Try again after the quota resets."
                    "keyInvalid", "ipRefererBlocked", "forbidden" -> "YouTube rejected the API key. Check its API and Android restrictions."
                    else -> "YouTube search failed (${response.code}). Check your key and internet connection."
                })
            }
            parseSearch(body).also { synchronized(cache) { cache[cacheKey] = System.currentTimeMillis() to it } }
        }
    }
}

fun parseSearch(json: String): SearchPage {
    val root = JSONObject(json)
    val items = root.getJSONArray("items")
    return SearchPage((0 until items.length()).mapNotNull { index ->
        val item = items.getJSONObject(index)
        val id = item.getJSONObject("id").optString("videoId")
        if (id.isBlank()) null else item.getJSONObject("snippet").let { snippet ->
            MusicTrack(id, snippet.getString("title"), snippet.getString("channelTitle"),
                snippet.optJSONObject("thumbnails")?.let { it.optJSONObject("high") ?: it.optJSONObject("default") }?.optString("url").orEmpty(), snippet.optString("publishedAt"))
        }
    }, root.optString("nextPageToken").takeIf { it.isNotBlank() })
}

fun parseVideoId(value: String): String? {
    val text = value.trim()
    if (Regex("[A-Za-z0-9_-]{11}").matches(text)) return text
    val uri = runCatching { java.net.URI(text) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in listOf("https", "http")) return null
    return when (uri.host?.lowercase()) {
        "youtu.be" -> uri.path.trim('/')
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" -> if (listOf("/shorts/", "/embed/", "/live/").any { uri.path.startsWith(it) }) uri.path.split('/').getOrNull(2) else uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
        else -> null
    }?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }
}

sealed interface MusicInput {
    data class Name(val query: String) : MusicInput
    data class Video(val videoId: String) : MusicInput
    data object InvalidLink : MusicInput
}

fun parseMusicInput(value: String): MusicInput {
    val text = value.trim()
    val isLink = text.contains("://") || Regex("^(?:(?:www|m|music)\\.)?(?:youtube\\.com|youtu\\.be)(?:/|$)", RegexOption.IGNORE_CASE).containsMatchIn(text) || text.startsWith("www.", ignoreCase = true)
    if (!isLink) return MusicInput.Name(text)
    val normalized = if (text.contains("://")) text else "https://$text"
    return parseVideoId(normalized)?.let { MusicInput.Video(it) } ?: MusicInput.InvalidLink
}
