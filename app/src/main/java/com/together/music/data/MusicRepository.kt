package com.together.music.data

import android.content.Context
import android.content.pm.PackageManager
import com.together.music.BuildConfig
import com.together.music.playback.upgradeYtmArtworkUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class MusicTrack(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String = "",
    val publishedAt: String = "",
    val durationSec: Int = 0,
    val durationText: String = ""
)

data class YouTubePlaylistItem(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String = ""
)

data class SearchPage(val tracks: List<MusicTrack>, val nextPage: String?)

enum class TrendingRegion(val id: String, val label: String, val query: String, val ytmCategoryParams: String? = null) {
    GLOBAL_AND_INDIA("all", "Global & India", "Latest trending hit songs 2026"),
    TAMIL("tamil", "Tamil", "Tamil latest trending songs", "ggMPOg1uX2p2emtjU3J3ZVFB"),
    TELUGU("telugu", "Telugu", "Telugu latest trending songs", "ggMPOg1uX0syaEVmTXhSOVl6"),
    MALAYALAM("malayalam", "Malayalam", "Malayalam latest trending songs", "ggMPOg1uX050dDRiSWN3R1ZN"),
    KANNADA("kannada", "Kannada", "Kannada latest trending songs", "ggMPOg1uX29zOEp0MzY3djA5")
}

data class VideoDetails(
    val videoId: String,
    val durationSec: Int,
    val durationText: String,
    val categoryId: String,
    val embeddable: Boolean,
    val liveBroadcastContent: String,
    val title: String = "",
    val channel: String = "",
    val thumbnail: String = ""
)

class MusicRepository(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 12; maxRequests = 24 })
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val cache = object : LinkedHashMap<String, Pair<Long, SearchPage>>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, SearchPage>>?) = size > 20
    }
    private val playlistSearchCache = LinkedHashMap<String, Pair<Long, List<YouTubePlaylistItem>>>()
    private val playlistTracksCache = LinkedHashMap<String, Pair<Long, List<MusicTrack>>>()
    private val southTrendingCache = LinkedHashMap<String, Pair<Long, List<MusicTrack>>>()
    private val categoryFeedCache = LinkedHashMap<String, Pair<Long, Pair<List<MusicTrack>, List<YouTubePlaylistItem>>>>()
    private val radioCache = LinkedHashMap<String, Pair<Long, List<MusicTrack>>>()
    private val categoryLocks = LinkedHashMap<String, Mutex>()

    private fun lockForCategory(params: String): Mutex =
        synchronized(categoryLocks) { categoryLocks.getOrPut(params) { Mutex() } }

    suspend fun fetchTrendingSouthMusic(
        region: TrendingRegion = TrendingRegion.GLOBAL_AND_INDIA,
        forceRefresh: Boolean = false
    ): List<MusicTrack> = withContext(Dispatchers.IO) {
        val cached = synchronized(southTrendingCache) { southTrendingCache[region.id] }
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.first < 1_800_000L) {
            return@withContext cached.second
        }

        // Primary: YouTube Music Global + India "Songs" shelves (clean individual tracks across Pop, Hindi, Tamil, Telugu, Indie).
        val ytmTracks = runCatching {
            fetchYtmTrendingSouthSongs(region, forceRefresh)
        }.getOrDefault(emptyList())

        if (ytmTracks.size >= 8) {
            return@withContext ytmTracks.also {
                synchronized(southTrendingCache) { southTrendingCache[region.id] = System.currentTimeMillis() to it }
            }
        }

        // Fallback: YouTube Data API v3 when InnerTube is unreachable and an API key is configured.
        val hasApiKey = BuildConfig.YOUTUBE_API_KEY.isNotBlank() && BuildConfig.YOUTUBE_API_KEY != "YOUR_API_KEY_HERE"
        if (!hasApiKey) {
            if (ytmTracks.isNotEmpty()) return@withContext ytmTracks
            if (cached != null) return@withContext cached.second
            error("Could not load music right now. Check your internet connection.")
        }

        val certSha1 = appCertSha1()
        val url = "https://www.googleapis.com/youtube/v3/videos".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet,contentDetails,status")
            .addQueryParameter("chart", "mostPopular")
            .addQueryParameter("videoCategoryId", "10")
            .addQueryParameter("regionCode", "IN")
            .addQueryParameter("maxResults", "35")
            .addQueryParameter("key", BuildConfig.YOUTUBE_API_KEY)
            .build()

        val chartTracks = runCatching {
            val request = buildAuthorizedRequest(url.toString(), certSha1)
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) throw mapYouTubeError(response.code, body)
                parseVideoDetails(body).values
                    .filter { it.embeddable && it.liveBroadcastContent != "upcoming" }
                    .map { d ->
                        MusicTrack(
                            videoId = d.videoId,
                            title = d.title,
                            channel = d.channel,
                            thumbnail = d.thumbnail,
                            durationSec = d.durationSec,
                            durationText = d.durationText
                        )
                    }
                    .filterNot { isLikelyNonMusic(it, null) }
                    .distinctBy { it.videoId }
            }
        }.getOrDefault(emptyList())

        val combinedFallback = (ytmTracks + chartTracks).distinctBy { it.videoId }
        val resolved = if (combinedFallback.size >= 10 && region == TrendingRegion.GLOBAL_AND_INDIA) {
            combinedFallback
        } else {
            val queryTracks = runCatching { search(region.query).tracks }.getOrElse { err ->
                if (combinedFallback.isNotEmpty()) emptyList()
                else if (cached != null) return@withContext cached.second
                else throw err
            }
            (combinedFallback + queryTracks).distinctBy { it.videoId }
        }

        resolved
    }

    private suspend fun fetchYtmTrendingSouthSongs(region: TrendingRegion, forceRefresh: Boolean): List<MusicTrack> = coroutineScope {
        val paramsList = region.ytmCategoryParams?.let(::listOf) ?: listOf(
            YTM_CAT_POP,
            YTM_CAT_HINDI,
            TrendingRegion.TAMIL.ytmCategoryParams!!,
            TrendingRegion.TELUGU.ytmCategoryParams!!,
            YTM_CAT_INDIAN_INDIE
        )
        val perRegionLists = paramsList.map { params ->
            async { runCatching { fetchYtmCategory(params, forceRefresh).first }.getOrDefault(emptyList()) }
        }.map { it.await() }

        if (perRegionLists.size == 1) return@coroutineScope perRegionLists.first().distinctBy { it.videoId }

        val interleaved = mutableListOf<MusicTrack>()
        val seen = HashSet<String>()
        val maxLen = perRegionLists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in perRegionLists) {
                val track = list.getOrNull(i) ?: continue
                if (seen.add(track.videoId)) interleaved.add(track)
            }
        }
        interleaved
    }

    suspend fun fetchHomePlaylists(
        moodOnly: Boolean,
        region: TrendingRegion = TrendingRegion.GLOBAL_AND_INDIA,
        forceRefresh: Boolean = false
    ): List<YouTubePlaylistItem> = withContext(Dispatchers.IO) {
        coroutineScope {
            val paramQueue = if (moodOnly) {
                listOf(
                    YTM_CAT_ROMANCE,
                    YTM_CAT_SLEEP,
                    YTM_CAT_FOCUS,
                    YTM_CAT_CHILL,
                    YTM_CAT_FEEL_GOOD
                )
            } else {
                buildList {
                    region.ytmCategoryParams?.let { add(it) } ?: run {
                        add(YTM_CAT_POP)
                        add(YTM_CAT_HINDI)
                        add(TrendingRegion.TAMIL.ytmCategoryParams!!)
                        add(TrendingRegion.TELUGU.ytmCategoryParams!!)
                        add(YTM_CAT_INDIAN_INDIE)
                    }
                    add(TrendingRegion.MALAYALAM.ytmCategoryParams!!)
                }
            }

            val perCategory = paramQueue.map { params ->
                async {
                    runCatching { fetchYtmCategory(params, forceRefresh).second }.getOrDefault(emptyList())
                }
            }.map { it.await() }

            val interleaved = mutableListOf<YouTubePlaylistItem>()
            val seen = HashSet<String>()
            val limitPerCategory = if (moodOnly) 3 else 4
            for (i in 0 until limitPerCategory) {
                for (list in perCategory) {
                    val item = list.getOrNull(i) ?: continue
                    if (seen.add(item.browseId)) interleaved.add(item)
                }
            }
            interleaved.take(18)
        }
    }

    suspend fun loadMixTracks(
        query: String,
        browseId: String? = null,
        categoryParams: String? = null
    ): List<MusicTrack> = withContext(Dispatchers.IO) {
        // 1. Direct YouTube Music playlist browseId (e.g., Kollywood Hitlist, Mollywood Hitlist)
        if (!browseId.isNullOrBlank()) {
            val tracks = runCatching { fetchYtmPlaylistTracks(browseId) }.getOrDefault(emptyList())
            if (tracks.isNotEmpty()) return@withContext tracks
        }

        // 2. Category featured playlist lookup (for preset Tamil/Telugu/Romance/Sleep/Focus mixes)
        if (!categoryParams.isNullOrBlank()) {
            val category = runCatching { fetchYtmCategory(categoryParams, forceRefresh = false) }.getOrNull()
            val firstPlaylistId = category?.second?.firstOrNull()?.browseId
            if (!firstPlaylistId.isNullOrBlank()) {
                val tracks = runCatching { fetchYtmPlaylistTracks(firstPlaylistId) }.getOrDefault(emptyList())
                if (tracks.isNotEmpty()) return@withContext tracks
            }
            if (category != null && category.first.isNotEmpty()) {
                return@withContext category.first
            }
        }

        // 3. Find the top matching real YouTube Music playlist by query before falling back to Songs search.
        val matchingPlaylist = runCatching { searchPlaylists(query).firstOrNull() }.getOrNull()
        if (matchingPlaylist != null) {
            val tracks = runCatching { fetchYtmPlaylistTracks(matchingPlaylist.browseId) }.getOrDefault(emptyList())
            if (tracks.isNotEmpty()) return@withContext tracks
        }

        search(query).tracks
    }

    suspend fun searchPlaylists(query: String): List<YouTubePlaylistItem> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        val cacheKey = clean.lowercase()
        synchronized(playlistSearchCache) { playlistSearchCache[cacheKey] }
            ?.takeIf { System.currentTimeMillis() - it.first < 600_000L }
            ?.let { return@withContext it.second }

        val json = executeYtmPost(
            endpoint = "search",
            body = JSONObject().apply {
                put("query", clean)
                put("params", YTM_SEARCH_PLAYLISTS_PARAMS)
            }
        )
        val parsed = parseYtmPlaylistsSearch(json)
        if (parsed.isNotEmpty()) {
            synchronized(playlistSearchCache) { playlistSearchCache[cacheKey] = System.currentTimeMillis() to parsed }
        }
        parsed
    }

    private suspend fun fetchYtmCategory(
        categoryParams: String,
        forceRefresh: Boolean
    ): Pair<List<MusicTrack>, List<YouTubePlaylistItem>> = lockForCategory(categoryParams).withLock {
        val cached = synchronized(categoryFeedCache) { categoryFeedCache[categoryParams] }
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.first < 1_800_000L) {
            return@withLock cached.second
        }
        val json = executeYtmPost(
            endpoint = "browse",
            body = JSONObject().apply {
                put("browseId", "FEmusic_moods_and_genres_category")
                put("params", categoryParams)
            }
        )
        val parsed = parseYtmCategoryFeed(json)
        if (parsed.first.isNotEmpty() || parsed.second.isNotEmpty()) {
            synchronized(categoryFeedCache) { categoryFeedCache[categoryParams] = System.currentTimeMillis() to parsed }
        }
        parsed
    }

    suspend fun fetchUpNextRadio(
        seedTrack: MusicTrack,
        excludeVideoIds: Set<String> = emptySet(),
        userAffinityQueries: List<String> = emptyList()
    ): List<MusicTrack> = withContext(Dispatchers.IO) {
        val seedId = seedTrack.videoId.trim()
        if (seedId.isBlank()) return@withContext emptyList()
        val cached = synchronized(radioCache) { radioCache[seedId] }
            ?.takeIf { System.currentTimeMillis() - it.first < 1_800_000L }
            ?.second
        val baseTracks = if (!cached.isNullOrEmpty()) {
            cached
        } else {
            val watchNext = runCatching {
                val json = executeYtmPost(
                    endpoint = "next",
                    body = JSONObject().apply {
                        put("videoId", seedId)
                        put("playlistId", "RDAMVM$seedId")
                        put("isAudioOnly", true)
                    }
                )
                parseYtmWatchNextRadio(json)
            }.getOrDefault(emptyList())
            val combined = watchNext.toMutableList()
            if (combined.size < 8) {
                val cleanArtist = seedTrack.channel.removeSuffix(" - Topic").substringBefore("·").trim()
                val fallbackQuery = userAffinityQueries.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: "$cleanArtist ${seedTrack.title.substringBefore("(").take(28)}".trim()
                if (fallbackQuery.length >= 2) {
                    val searched = runCatching { search(fallbackQuery).tracks }.getOrDefault(emptyList())
                    val seen = combined.mapTo(HashSet()) { it.videoId }
                    searched.forEach { if (seen.add(it.videoId)) combined.add(it) }
                }
            }
            if (combined.isNotEmpty()) {
                synchronized(radioCache) { radioCache[seedId] = System.currentTimeMillis() to combined }
            }
            combined
        }
        baseTracks
            .filter { it.videoId != seedId && it.videoId !in excludeVideoIds }
            .distinctBy { it.videoId }
            .take(20)
    }

    private fun fetchYtmPlaylistTracks(rawBrowseId: String): List<MusicTrack> {
        val normalizedId = normalizePlaylistBrowseId(rawBrowseId)
        val cached = synchronized(playlistTracksCache) { playlistTracksCache[normalizedId] }
        if (cached != null && System.currentTimeMillis() - cached.first < 1_800_000L) {
            return cached.second
        }
        val json = executeYtmPost(
            endpoint = "browse",
            body = JSONObject().apply {
                put("browseId", normalizedId)
            }
        )
        val tracks = parseYtmPlaylistTracks(json)
        if (tracks.isNotEmpty()) {
            synchronized(playlistTracksCache) { playlistTracksCache[normalizedId] = System.currentTimeMillis() to tracks }
        }
        return tracks
    }

    suspend fun search(query: String, page: String? = null): SearchPage = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val cacheKey = "${cleanQuery.lowercase()}|${page.orEmpty()}"
        synchronized(cache) { cache[cacheKey] }?.takeIf { System.currentTimeMillis() - it.first < 600_000 }?.let { return@withContext it.second }

        // Primary: YouTube Music Songs search (individual songs + official album artwork, no 1-hour video mixes).
        val ytmResult = runCatching {
            val continuation = page?.takeIf { it.startsWith("ytm:") }?.removePrefix("ytm:")
            val json = if (continuation != null) {
                executeYtmPost(
                    endpoint = "search",
                    body = JSONObject(),
                    queryParams = mapOf("continuation" to continuation, "ctoken" to continuation, "type" to "next")
                )
            } else {
                executeYtmPost(
                    endpoint = "search",
                    body = JSONObject().apply {
                        put("query", cleanQuery)
                        put("params", YTM_SEARCH_SONGS_PARAMS)
                    }
                )
            }
            parseYtmSongsSearch(json)
        }.getOrNull()

        if (ytmResult != null && ytmResult.tracks.isNotEmpty()) {
            return@withContext ytmResult.also {
                synchronized(cache) { cache[cacheKey] = System.currentTimeMillis() to it }
            }
        }

        // Fallback: YouTube Data API v3 when YouTube Music search returns no results or fails.
        check(BuildConfig.YOUTUBE_API_KEY.isNotBlank() && BuildConfig.YOUTUBE_API_KEY != "YOUR_API_KEY_HERE") {
            "Could not reach YouTube Music search right now. Check your internet connection or paste a YouTube link."
        }

        val certSha1 = appCertSha1()
        val dataApiPage = page?.takeUnless { it.startsWith("ytm:") }
        val strictPage = executeSearch(cleanQuery, dataApiPage, strictTopic = true, certSha1 = certSha1)
        val combinedCandidates = strictPage.tracks.toMutableList()
        var nextToken = strictPage.nextPage

        // Graceful fallback: if strict Music + topic filter returns too few candidates on page 1,
        // relax topicId while keeping videoCategoryId=10 (Music).
        if (dataApiPage == null && combinedCandidates.size < 6) {
            val relaxedPage = executeSearch(cleanQuery, null, strictTopic = false, certSha1 = certSha1)
            val seen = combinedCandidates.mapTo(HashSet()) { it.videoId }
            relaxedPage.tracks.forEach { track ->
                if (seen.add(track.videoId)) combinedCandidates.add(track)
            }
            if (nextToken == null) nextToken = relaxedPage.nextPage
        }

        val deduped = combinedCandidates.distinctBy { it.videoId }
        val detailsMap = if (deduped.isNotEmpty()) {
            runCatching { fetchVideoDetails(deduped.map { it.videoId }, certSha1) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val ranked = filterAndRankMusicResults(cleanQuery, deduped, detailsMap)
        SearchPage(ranked, nextToken).also {
            synchronized(cache) { cache[cacheKey] = System.currentTimeMillis() to it }
        }
    }

    suspend fun importPlaylistFromInput(
        rawInput: String,
        onProgress: (done: Int, total: Int, currentSong: String) -> Unit = { _, _, _ -> }
    ): Pair<String, List<MusicTrack>> = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "Paste a JioSaavn or YouTube playlist link, or enter song names (one per line)." }

        val extractedUrl = extractUrlFromSharedText(trimmed)
        val urlCandidate = extractedUrl ?: trimmed

        extractYouTubePlaylistId(urlCandidate)?.let { listId ->
            val tracks = fetchYtmPlaylistTracks(listId)
            require(tracks.isNotEmpty()) { "Could not load tracks from that YouTube playlist." }
            onProgress(tracks.size, tracks.size, tracks.firstOrNull()?.title.orEmpty())
            return@withContext "Imported Playlist" to tracks
        }

        val saavnToken = extractJioSaavnPlaylistToken(urlCandidate)
        val (playlistTitle, entries) = if (saavnToken != null || isJioSaavnUrl(urlCandidate)) {
            fetchJioSaavnPlaylistEntries(urlCandidate, saavnToken)
        } else {
            val lines = parseSongLines(trimmed)
            require(lines.isNotEmpty()) { "Paste a valid JioSaavn/YouTube link or song names (one per line)." }
            "My Playlist" to lines.map { it to "" }
        }

        require(entries.isNotEmpty()) { "No songs were found to import." }
        val resolved = resolveEntriesToTracks(entries.take(80), onProgress)
        require(resolved.isNotEmpty()) { "Could not match songs on YouTube Music right now." }
        playlistTitle.ifBlank { "My Playlist" } to resolved
    }

    private fun fetchJioSaavnPlaylistEntries(
        rawUrl: String,
        token: String?
    ): Pair<String, List<Pair<String, String>>> {
        val normalizedUrl = rawUrl
            .trim()
            .replace("://saavn.com", "://www.jiosaavn.com")
            .replace("://www.saavn.com", "://www.jiosaavn.com")
        val endpoints = buildList {
            if (!token.isNullOrBlank()) {
                add(
                    "https://www.jiosaavn.com/api.php?__call=webapi.get&token=$token&type=playlist&p=1&n=100&includeMetaTags=0&ctx=web6dot0&api_version=4&_format=json&_marker=0"
                )
                add(
                    "https://www.jiosaavn.com/api.php?__call=webapi.get&token=$token&type=playlist&includeMetaTags=0&ctx=web6dot0&_format=json&_marker=0"
                )
            }
        }
        var lastError: Throwable? = null
        for (apiUrl in endpoints) {
            val parsed = runCatching {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "application/json, text/plain, */*")
                    .header("Referer", "https://www.jiosaavn.com/")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body.string()
                    if (!resp.isSuccessful) throw IllegalStateException("JioSaavn returned HTTP ${resp.code}")
                    parseJioSaavnPlaylistJson(text)
                }
            }.onFailure { lastError = it }.getOrNull()
            if (parsed != null && parsed.second.isNotEmpty()) {
                return parsed
            }
        }

        val htmlParsed = runCatching {
            val req = Request.Builder()
                .url(if (normalizedUrl.startsWith("http")) normalizedUrl else "https://$normalizedUrl")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            client.newCall(req).execute().use { resp ->
                val html = resp.body.string()
                if (!resp.isSuccessful) throw IllegalStateException("JioSaavn page HTTP ${resp.code}")
                parseJioSaavnHtmlInitialData(html)
            }
        }.onFailure { lastError = it }.getOrNull()
        if (htmlParsed != null && htmlParsed.second.isNotEmpty()) {
            return htmlParsed
        }

        val reason = lastError?.message.orEmpty()
        if (reason.contains("CertPath", ignoreCase = true) || reason.contains("SSL", ignoreCase = true) || reason.contains("Trust", ignoreCase = true)) {
            throw IllegalStateException("This Wi-Fi/firewall blocked JioSaavn's certificate. Switch to mobile data or paste song names one per line.")
        }
        throw IllegalStateException("Could not read that JioSaavn playlist from this connection. Make sure the playlist is public, or paste the song list instead.")
    }

    private suspend fun resolveEntriesToTracks(
        entries: List<Pair<String, String>>,
        onProgress: (done: Int, total: Int, currentSong: String) -> Unit
    ): List<MusicTrack> {
        val total = entries.size
        val matched = mutableListOf<MusicTrack>()
        val seenIds = HashSet<String>()
        var done = 0
        for (chunk in entries.chunked(4)) {
            val chunkTracks = coroutineScope {
                chunk.map { (title, artist) ->
                    async {
                        val query = listOf(title.trim(), artist.substringBefore(",").trim())
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        if (query.isBlank()) return@async null
                        val candidates = runCatching { search(query).tracks }.getOrDefault(emptyList())
                        pickBestImportedMatch(title, artist, candidates)
                    }
                }.awaitAll()
            }
            chunkTracks.forEach { track ->
                done++
                if (track != null && seenIds.add(track.videoId)) {
                    matched.add(track)
                    onProgress(done, total, track.title)
                } else {
                    val fallbackLabel = chunk.getOrNull((done - 1) % chunk.size)?.first.orEmpty()
                    onProgress(done, total, fallbackLabel)
                }
            }
        }
        return matched
    }

    private fun pickBestImportedMatch(
        wantedTitle: String,
        wantedArtist: String,
        candidates: List<MusicTrack>
    ): MusicTrack? {
        if (candidates.isEmpty()) return null
        val titleTokens = wantedTitle.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        val artistTokens = wantedArtist.lowercase().split(Regex("[,&\\s]+")).filter { it.length >= 2 }
        return candidates.maxByOrNull { c ->
            val tLow = c.title.lowercase()
            val cLow = c.channel.lowercase()
            var score = 0
            titleTokens.forEach { if (tLow.contains(it)) score += 10 }
            artistTokens.forEach { if (cLow.contains(it) || tLow.contains(it)) score += 6 }
            if (cLow.endsWith(" - topic")) score += 8
            if (listOf("slowed", "reverb", "8d", "karaoke", "remix").any { tLow.contains(it) } &&
                !wantedTitle.lowercase().contains("remix")) {
                score -= 12
            }
            score
        } ?: candidates.first()
    }

    private fun executeYtmPost(
        endpoint: String,
        body: JSONObject,
        queryParams: Map<String, String> = emptyMap()
    ): String {
        val urlBuilder = "https://music.youtube.com/youtubei/v1/$endpoint".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false")
        queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val payload = JSONObject().apply {
            body.keys().forEach { key -> put(key, body.get(key)) }
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", YTM_CLIENT_VERSION)
                    put("hl", "en")
                    put("gl", "IN")
                })
            })
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", "Mozilla/5.0")
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .build()

        client.newCall(request).execute().use { response ->
            val responseText = response.body.string()
            if (!response.isSuccessful) {
                throw IllegalStateException("YouTube Music request failed (${response.code}).")
            }
            return responseText
        }
    }

    private fun executeSearch(query: String, page: String?, strictTopic: Boolean, certSha1: String): SearchPage {
        val urlBuilder = "https://www.googleapis.com/youtube/v3/search".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet")
            .addQueryParameter("type", "video")
            .addQueryParameter("videoCategoryId", "10")
            .addQueryParameter("regionCode", "IN")
            .addQueryParameter("videoEmbeddable", "true")
            .addQueryParameter("videoSyndicated", "true")
            .addQueryParameter("maxResults", "20")
            .addQueryParameter("q", query)
            .addQueryParameter("key", BuildConfig.YOUTUBE_API_KEY)
        if (strictTopic) {
            urlBuilder.addQueryParameter("topicId", "/m/04rlf")
        }
        page?.let { urlBuilder.addQueryParameter("pageToken", it) }

        val request = buildAuthorizedRequest(urlBuilder.build().toString(), certSha1)
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw mapYouTubeError(response.code, body)
            return parseSearch(body)
        }
    }

    private fun fetchVideoDetails(videoIds: List<String>, certSha1: String): Map<String, VideoDetails> {
        val result = LinkedHashMap<String, VideoDetails>()
        videoIds.distinct().chunked(50).forEach { chunk ->
            val url = "https://www.googleapis.com/youtube/v3/videos".toHttpUrl().newBuilder()
                .addQueryParameter("part", "snippet,contentDetails,status")
                .addQueryParameter("id", chunk.joinToString(","))
                .addQueryParameter("key", BuildConfig.YOUTUBE_API_KEY)
                .build()
            val request = buildAuthorizedRequest(url.toString(), certSha1)
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.isSuccessful) {
                    result.putAll(parseVideoDetails(body))
                }
            }
        }
        return result
    }

    private fun buildAuthorizedRequest(url: String, certSha1: String): Request =
        Request.Builder()
            .url(url)
            .header("X-Android-Package", context.packageName)
            .header("X-Android-Cert", certSha1)
            .build()

    @Suppress("DEPRECATION")
    private fun appCertSha1(): String {
        val signature = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            .signatures?.firstOrNull()
        return signature?.let {
            MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).joinToString("") { byte -> "%02X".format(byte) }
        }.orEmpty()
    }

    private fun mapYouTubeError(code: Int, body: String): IllegalStateException {
        val reason = runCatching {
            JSONObject(body).getJSONObject("error").getJSONArray("errors").getJSONObject(0).getString("reason")
        }.getOrDefault("")
        val message = when (reason) {
            "quotaExceeded", "dailyLimitExceeded" -> "YouTube search quota reached. Try again after the quota resets."
            "keyInvalid", "ipRefererBlocked", "forbidden" -> "YouTube rejected the API key. Check its API and Android restrictions."
            else -> "YouTube search failed ($code). Check your key and internet connection."
        }
        return IllegalStateException(message)
    }
}

fun parseSearch(json: String): SearchPage {
    val root = JSONObject(json)
    val items = root.getJSONArray("items")
    return SearchPage((0 until items.length()).mapNotNull { index ->
        val item = items.getJSONObject(index)
        val id = item.getJSONObject("id").optString("videoId")
        if (id.isBlank()) null else item.getJSONObject("snippet").let { snippet ->
            val thumbs = snippet.optJSONObject("thumbnails")
            val thumb = thumbs?.let { it.optJSONObject("medium") ?: it.optJSONObject("high") ?: it.optJSONObject("default") }
                ?.optString("url").orEmpty()
            MusicTrack(
                videoId = id,
                title = decodeHtmlEntities(snippet.getString("title")),
                channel = decodeHtmlEntities(snippet.getString("channelTitle")),
                thumbnail = thumb,
                publishedAt = snippet.optString("publishedAt")
            )
        }
    }.distinctBy { it.videoId }, root.optString("nextPageToken").takeIf { it.isNotBlank() })
}

fun parseVideoDetails(json: String): Map<String, VideoDetails> {
    val root = JSONObject(json)
    val items = root.optJSONArray("items") ?: return emptyMap()
    val map = LinkedHashMap<String, VideoDetails>()
    for (i in 0 until items.length()) {
        val item = items.getJSONObject(i)
        val id = item.optString("id")
        if (id.isBlank()) continue
        val snippet = item.optJSONObject("snippet")
        val contentDetails = item.optJSONObject("contentDetails")
        val status = item.optJSONObject("status")
        val durationSec = parseIsoDurationSeconds(contentDetails?.optString("duration").orEmpty())
        val thumbs = snippet?.optJSONObject("thumbnails")
        val thumb = thumbs?.let { it.optJSONObject("medium") ?: it.optJSONObject("high") ?: it.optJSONObject("default") }
            ?.optString("url").orEmpty()
        map[id] = VideoDetails(
            videoId = id,
            durationSec = durationSec,
            durationText = formatDuration(durationSec),
            categoryId = snippet?.optString("categoryId").orEmpty(),
            embeddable = status?.optBoolean("embeddable", true) ?: true,
            liveBroadcastContent = snippet?.optString("liveBroadcastContent", "none").orEmpty(),
            title = decodeHtmlEntities(snippet?.optString("title").orEmpty()),
            channel = decodeHtmlEntities(snippet?.optString("channelTitle").orEmpty()),
            thumbnail = thumb
        )
    }
    return map
}

fun parseIsoDurationSeconds(iso: String): Int {
    if (iso.isBlank() || !iso.startsWith("P")) return 0
    val match = Regex("^PT?(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$", RegexOption.IGNORE_CASE).matchEntire(iso.trim())
        ?: return 0
    val days = match.groupValues[1].toIntOrNull() ?: 0
    val hours = match.groupValues[2].toIntOrNull() ?: 0
    val minutes = match.groupValues[3].toIntOrNull() ?: 0
    val seconds = match.groupValues[4].toIntOrNull() ?: 0
    return days * 86400 + hours * 3600 + minutes * 60 + seconds
}

fun formatDuration(seconds: Int): String {
    if (seconds <= 0) return ""
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) "%d:%02d:%02d".format(hrs, mins, secs) else "%d:%02d".format(mins, secs)
}

private val NON_MUSIC_PATTERNS = listOf(
    "movie explained", "ending explained", "story explained", "plot explained",
    "film review", "movie review", "trailer breakdown", "box office",
    "reacts to", "reaction to", "reaction video", "first time hearing", "first time watching",
    "how to play", "guitar tutorial", "piano tutorial", "keyboard tutorial", "flute tutorial",
    "drum tutorial", "singing lesson", "vocal lesson", "chords tutorial", "guitar chords",
    "gameplay", "walkthrough", "playthrough", "bgmi", "free fire", "pubg", "minecraft", "valorant",
    "daily vlog", "travel vlog", "mini vlog", "unboxing", "podcast", "standup comedy",
    "status editing", "alight motion", "capcut template", "whatsapp status"
)

private val MUSIC_TITLE_STRONG = listOf(
    "official audio", "official music video", "official video", "full video song",
    "video song", "audio song", "official lyric", "lyric video", "lyrical", "visualizer"
)

private val MUSIC_TITLE_LIVE = listOf(
    "live performance", "live at", "unplugged", "acoustic", "ost", "soundtrack", "jukebox", "album"
)

private val MUSIC_LABELS = listOf(
    "vevo", "sony music", "t-series", "think music", "aditya music", "lahari music",
    "saregama", "zee music", "muzik247", "sun music", "anand audio", "tips official",
    "yrf", "universal music", "warner music", "atlantic records", "republic records",
    "mrt music", "divo", "junglee music", "eros now", "wave music", "speeds records", "mango music"
)

private val DEMOTE_DERIVATIVES = listOf(
    "tutorial", "lesson", "karaoke", "8d audio", "slowed", "reverb", "ringtone", "reaction", "review", "explained"
)

fun filterAndRankMusicResults(
    query: String,
    candidates: List<MusicTrack>,
    detailsMap: Map<String, VideoDetails>
): List<MusicTrack> {
    val queryTokens = query.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
    return candidates
        .distinctBy { it.videoId }
        .mapNotNull { track ->
            val details = detailsMap[track.videoId]
            if (details != null) {
                if (!details.embeddable) return@mapNotNull null
                if (details.liveBroadcastContent == "upcoming") return@mapNotNull null
            }
            val merged = track.copy(
                title = details?.title?.takeIf { it.isNotBlank() } ?: track.title,
                channel = details?.channel?.takeIf { it.isNotBlank() } ?: track.channel,
                thumbnail = track.thumbnail.ifBlank { details?.thumbnail.orEmpty() },
                durationSec = details?.durationSec ?: track.durationSec,
                durationText = details?.durationText ?: track.durationText
            )
            if (isLikelyNonMusic(merged, details)) return@mapNotNull null
            val score = scoreMusicRelevance(merged, details, queryTokens)
            merged to score
        }
        .sortedByDescending { it.second }
        .map { it.first }
}

private fun isLikelyNonMusic(track: MusicTrack, details: VideoDetails?): Boolean {
    val titleLower = track.title.lowercase()
    val channelLower = track.channel.lowercase()
    val isTopicOrOfficial = channelLower.endsWith(" - topic") ||
        MUSIC_LABELS.any { channelLower.contains(it) } ||
        MUSIC_TITLE_STRONG.any { titleLower.contains(it) }

    // Filter out YouTube Shorts (< 60s with shorts marker, or very short clips < 40s)
    if (track.durationSec in 1..40) return true
    if (track.durationSec in 1..59 && (titleLower.contains("#short") || titleLower.contains("shorts"))) return true

    // Keep single tracks only — reject long compilation/jukebox/full-album uploads (> 12 minutes).
    if (track.durationSec > 720) return true
    if (listOf("jukebox", "non stop", "nonstop", "1 hour", "full album audio").any { titleLower.contains(it) }) {
        return true
    }

    if (!isTopicOrOfficial && NON_MUSIC_PATTERNS.any { titleLower.contains(it) }) {
        return true
    }

    // If videos.list confirms it's NOT category 10 (Music) AND lacks music signals while looking derivative/non-music
    if (details != null && details.categoryId.isNotBlank() && details.categoryId != "10" && !isTopicOrOfficial) {
        if (DEMOTE_DERIVATIVES.any { titleLower.contains(it) }) return true
    }
    return false
}

private val SOUTH_LABELS_ALL = listOf(
    "think music", "sony music south", "aditya music", "lahari music", "sun music",
    "muzik247", "divo music", "mango music", "anand audio", "mrt music", "saregama tamil",
    "saregama telugu", "saregama malayalam", "saregama kannada", "manorama music",
    "satyam videos", "goodwill entertainments", "t-series tamil", "t-series telugu",
    "t-series malayalam", "t-series kannada"
)

private val NON_SOUTH_SIGNALS = listOf(
    "bhojpuri", "punjabi", "haryanvi", "rajasthani", "marathi", "gujarati", "bengali",
    "odia", "assamese", "apna punjab", "white hill", "speed records", "wave music",
    "t-series apna", "bollywood", "hindi song", "hindi full video"
)

private fun isExplicitlyNonSouth(track: MusicTrack): Boolean {
    val combined = "${track.title} ${track.channel}".lowercase()
    return NON_SOUTH_SIGNALS.any { combined.contains(it) }
}

private fun hasUnicodeBlock(text: String, range: IntRange): Boolean = text.any { it.code in range }

fun isLikelySouthMusic(track: MusicTrack, region: TrendingRegion = TrendingRegion.GLOBAL_AND_INDIA): Boolean {
    if (region != TrendingRegion.GLOBAL_AND_INDIA && isExplicitlyNonSouth(track)) return false
    val combined = "${track.title} ${track.channel}".lowercase()
    val tamilScript = hasUnicodeBlock(track.title, 0x0B80..0x0BFF) || hasUnicodeBlock(track.channel, 0x0B80..0x0BFF)
    val teluguScript = hasUnicodeBlock(track.title, 0x0C00..0x0C7F) || hasUnicodeBlock(track.channel, 0x0C00..0x0C7F)
    val kannadaScript = hasUnicodeBlock(track.title, 0x0C80..0x0CFF) || hasUnicodeBlock(track.channel, 0x0C80..0x0CFF)
    val malayalamScript = hasUnicodeBlock(track.title, 0x0D00..0x0D7F) || hasUnicodeBlock(track.channel, 0x0D00..0x0D7F)

    return when (region) {
        TrendingRegion.TAMIL -> tamilScript || listOf(
            "tamil", "kollywood", "think music", "sony music south", "sun music",
            "saregama tamil", "t-series tamil", "anirudh", "ar rahman", "a.r. rahman",
            "yuvan", "gv prakash", "harris jayaraj", "ilayaraja"
        ).any { combined.contains(it) }
        TrendingRegion.TELUGU -> teluguScript || listOf(
            "telugu", "tollywood", "aditya music", "mango music", "saregama telugu",
            "t-series telugu", "devi sri prasad", "thaman", "anirudh telugu"
        ).any { combined.contains(it) }
        TrendingRegion.MALAYALAM -> malayalamScript || listOf(
            "malayalam", "mollywood", "muzik247", "manorama music", "satyam videos",
            "saregama malayalam", "goodwill entertainments", "t-series malayalam", "sushin shyam"
        ).any { combined.contains(it) }
        TrendingRegion.KANNADA -> kannadaScript || listOf(
            "kannada", "sandalwood", "anand audio", "lahari music", "mrt music",
            "saregama kannada", "t-series kannada", "paramvah"
        ).any { combined.contains(it) }
        TrendingRegion.GLOBAL_AND_INDIA -> true
    }
}

private fun scoreMusicRelevance(track: MusicTrack, details: VideoDetails?, queryTokens: List<String>): Int {
    val titleLower = track.title.lowercase()
    val channelLower = track.channel.lowercase()
    var score = 0

    if (channelLower.endsWith(" - topic")) score += 50
    if (MUSIC_TITLE_STRONG.any { titleLower.contains(it) }) score += 45
    if (MUSIC_LABELS.any { channelLower.contains(it) }) score += 28
    if (MUSIC_TITLE_LIVE.any { titleLower.contains(it) }) score += 20
    if (details?.categoryId == "10") score += 15
    if (track.durationSec in 90..480) score += 15
    else if (track.durationSec in 41..75) score -= 30

    if (queryTokens.isNotEmpty()) {
        val matched = queryTokens.count { token -> titleLower.contains(token) || channelLower.contains(token) }
        score += matched * 6
    }

    if (listOf("cover", "remix", "mashup", "karaoke", "instrumental", "slowed", "reverb", "8d").any { titleLower.contains(it) }) {
        score -= 18
    }
    return score
}

private fun decodeHtmlEntities(text: String): String {
    if (!text.contains('&')) return text
    var result = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
    result = Regex("&#(\\d+);").replace(result) { match ->
        match.groupValues[1].toIntOrNull()?.let { code -> String(Character.toChars(code)) } ?: match.value
    }
    return result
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

internal const val YTM_CLIENT_VERSION = "1.20260304.03.00"
internal const val YTM_SEARCH_SONGS_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA"
internal const val YTM_SEARCH_PLAYLISTS_PARAMS = "EgWKAQIoAWoKEAkQChAFEAMQBA"
internal const val YTM_CAT_HINDI = "ggMPOg1uX2ZvbzNJMzJwRkFT"
internal const val YTM_CAT_INDIAN_INDIE = "ggMPOg1uX3FzMXBrNWlUMWNH"
internal const val YTM_CAT_POP = "ggMPOg1uX1lLQkxHbHhWQUUy"
internal const val YTM_CAT_ROMANCE = "ggMPOg1uX0FzQ2FhZWtUY211"
internal const val YTM_CAT_SLEEP = "ggMPOg1uX1MxaFQ3Z0JMZkN4"
internal const val YTM_CAT_FOCUS = "ggMPOg1uX0NvNGNhWThMYWRh"
internal const val YTM_CAT_CHILL = "ggMPOg1uX1JOQWZFeDByc2Jm"
internal const val YTM_CAT_FEEL_GOOD = "ggMPOg1uXzZQbDB5eThLRTQ3"

internal fun normalizePlaylistBrowseId(rawId: String): String {
    val id = rawId.trim()
    if (id.startsWith("VL")) return id
    if (id.startsWith("PL") || id.startsWith("RD") || id.startsWith("OLAK")) return "VL$id"
    return id
}

internal fun parseDurationTextToSeconds(text: String): Int {
    val parts = text.trim().split(':').mapNotNull { it.toIntOrNull() }
    return when (parts.size) {
        2 -> parts[0] * 60 + parts[1]
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        else -> 0
    }
}

private fun runsText(obj: JSONObject?): String {
    val runs = obj?.optJSONArray("runs") ?: return ""
    return buildString {
        for (i in 0 until runs.length()) {
            append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
    }.trim()
}

private fun extractLastThumbnail(thumbnailsObj: JSONObject?): String {
    val arr = thumbnailsObj?.optJSONArray("thumbnails") ?: return ""
    if (arr.length() == 0) return ""
    val raw = arr.optJSONObject(arr.length() - 1)?.optString("url").orEmpty()
    return upgradeYtmArtworkUrl(raw, 544)
}

private fun cleanYtmSubtitle(rawSubtitle: String, fallback: String = "YouTube Music"): Pair<String, String> {
    val tokens = rawSubtitle.split("•", "·")
        .map { it.trim() }
        .filter { it.isNotBlank() }
    var duration = ""
    val metaParts = mutableListOf<String>()
    val durationRegex = Regex("^(\\d+:)?\\d+:\\d{2}$")
    val viewsRegex = Regex("^[\\d.,]+[KMBkmb]?\\s+(views|plays|likes)$")
    for (part in tokens) {
        when {
            durationRegex.matches(part) -> duration = part
            part.equals("Song", ignoreCase = true) || part.equals("Video", ignoreCase = true) -> Unit
            viewsRegex.matches(part) -> Unit
            else -> metaParts.add(part)
        }
    }
    val artist = metaParts.take(2).joinToString(" · ").ifBlank { fallback }
    return artist to duration
}

private fun parseYtmResponsiveTrack(rl: JSONObject?): MusicTrack? {
    if (rl == null) return null
    val videoId = rl.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
        .ifBlank {
            rl.optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId").orEmpty()
        }
    if (videoId.isBlank()) return null

    val flexCols = rl.optJSONArray("flexColumns") ?: JSONArray()
    val title = runsText(
        flexCols.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
    )
    if (title.isBlank()) return null

    val subRaw = runsText(
        flexCols.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
    )
    val (artist, subDuration) = cleanYtmSubtitle(subRaw)

    val fixedCols = rl.optJSONArray("fixedColumns")
    val fixedDuration = runsText(
        fixedCols?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
            ?.optJSONObject("text")
    )
    val durationText = fixedDuration.ifBlank { subDuration }
    val durationSec = parseDurationTextToSeconds(durationText)
    if (durationSec > 720) return null

    val thumb = extractLastThumbnail(
        rl.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
    )

    val track = MusicTrack(
        videoId = videoId,
        title = title,
        channel = artist,
        thumbnail = thumb,
        durationSec = durationSec,
        durationText = durationText
    )
    return if (isLikelyNonMusic(track, null)) null else track
}

private fun parseYtmTwoRowPlaylist(tr: JSONObject?): YouTubePlaylistItem? {
    if (tr == null) return null
    val browseId = tr.optJSONObject("navigationEndpoint")
        ?.optJSONObject("browseEndpoint")
        ?.optString("browseId").orEmpty()
    if (!browseId.startsWith("VL") && !browseId.startsWith("PL") && !browseId.startsWith("RDCLAK")) {
        return null
    }
    val title = runsText(tr.optJSONObject("title"))
    if (title.isBlank()) return null
    val subtitle = runsText(tr.optJSONObject("subtitle"))
    val thumb = extractLastThumbnail(
        tr.optJSONObject("thumbnailRenderer")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
    )
    return YouTubePlaylistItem(
        browseId = normalizePlaylistBrowseId(browseId),
        title = title,
        subtitle = subtitle.ifBlank { "YouTube Music Playlist" },
        thumbnail = thumb
    )
}

internal fun parseYtmSongsSearch(json: String): SearchPage {
    val root = JSONObject(json)
    val shelves = mutableListOf<JSONObject>()

    root.optJSONObject("contents")
        ?.optJSONObject("tabbedSearchResultsRenderer")
        ?.optJSONArray("tabs")
        ?.optJSONObject(0)
        ?.optJSONObject("tabRenderer")
        ?.optJSONObject("content")
        ?.optJSONObject("sectionListRenderer")
        ?.optJSONArray("contents")
        ?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.let { shelves.add(it) }
            }
        }

    root.optJSONObject("continuationContents")
        ?.optJSONObject("musicShelfContinuation")
        ?.let { shelves.add(it) }

    val tracks = mutableListOf<MusicTrack>()
    var nextToken: String? = null
    for (shelf in shelves) {
        val contents = shelf.optJSONArray("contents") ?: continue
        for (i in 0 until contents.length()) {
            val rl = contents.optJSONObject(i)?.optJSONObject("musicResponsiveListItemRenderer")
            parseYtmResponsiveTrack(rl)?.let { tracks.add(it) }
        }
        if (nextToken == null) {
            val rawCont = shelf.optJSONArray("continuations")
                ?.optJSONObject(0)
                ?.optJSONObject("nextContinuationData")
                ?.optString("continuation")
                ?.takeIf { it.isNotBlank() }
            if (rawCont != null) nextToken = "ytm:$rawCont"
        }
    }
    return SearchPage(tracks.distinctBy { it.videoId }, nextToken)
}

internal fun parseYtmPlaylistsSearch(json: String): List<YouTubePlaylistItem> {
    val root = JSONObject(json)
    val tabs = root.optJSONObject("contents")
        ?.optJSONObject("tabbedSearchResultsRenderer")
        ?.optJSONArray("tabs") ?: return emptyList()
    val sections = tabs.optJSONObject(0)
        ?.optJSONObject("tabRenderer")
        ?.optJSONObject("content")
        ?.optJSONObject("sectionListRenderer")
        ?.optJSONArray("contents") ?: return emptyList()

    val result = mutableListOf<YouTubePlaylistItem>()
    for (i in 0 until sections.length()) {
        val items = sections.optJSONObject(i)
            ?.optJSONObject("musicShelfRenderer")
            ?.optJSONArray("contents") ?: continue
        for (j in 0 until items.length()) {
            val rl = items.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
            val browseId = rl.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId").orEmpty()
            if (browseId.isBlank()) continue
            val cols = rl.optJSONArray("flexColumns") ?: continue
            val title = runsText(cols.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
            if (title.isBlank()) continue
            val sub = runsText(cols.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
            val thumb = extractLastThumbnail(
                rl.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")
            )
            result.add(
                YouTubePlaylistItem(
                    browseId = normalizePlaylistBrowseId(browseId),
                    title = title,
                    subtitle = cleanYtmSubtitle(sub, "YouTube Music Playlist").first,
                    thumbnail = thumb
                )
            )
        }
    }
    return result.distinctBy { it.browseId }
}

internal fun parseYtmCategoryFeed(json: String): Pair<List<MusicTrack>, List<YouTubePlaylistItem>> {
    val root = JSONObject(json)
    val sections = root.optJSONObject("contents")
        ?.optJSONObject("singleColumnBrowseResultsRenderer")
        ?.optJSONArray("tabs")
        ?.optJSONObject(0)
        ?.optJSONObject("tabRenderer")
        ?.optJSONObject("content")
        ?.optJSONObject("sectionListRenderer")
        ?.optJSONArray("contents") ?: return emptyList<MusicTrack>() to emptyList()

    val songs = mutableListOf<MusicTrack>()
    val featuredPlaylists = mutableListOf<YouTubePlaylistItem>()
    val otherPlaylists = mutableListOf<YouTubePlaylistItem>()

    for (i in 0 until sections.length()) {
        val sec = sections.optJSONObject(i) ?: continue
        val container = sec.optJSONObject("musicCarouselShelfRenderer")
            ?: sec.optJSONObject("gridRenderer")
            ?: continue
        val headerObj = container.optJSONObject("header")
            ?.let { it.optJSONObject("musicCarouselShelfBasicHeaderRenderer") ?: it.optJSONObject("gridHeaderRenderer") }
        val sectionTitle = runsText(headerObj?.optJSONObject("title"))
        val items = container.optJSONArray("contents") ?: container.optJSONArray("items") ?: continue

        for (j in 0 until items.length()) {
            val entry = items.optJSONObject(j) ?: continue
            entry.optJSONObject("musicResponsiveListItemRenderer")?.let { rl ->
                parseYtmResponsiveTrack(rl)?.let { songs.add(it) }
            }
            entry.optJSONObject("musicTwoRowItemRenderer")?.let { tr ->
                parseYtmTwoRowPlaylist(tr)?.let { pl ->
                    if (sectionTitle.contains("Featured", ignoreCase = true)) {
                        featuredPlaylists.add(pl)
                    } else if (!sectionTitle.contains("Community", ignoreCase = true)) {
                        otherPlaylists.add(pl)
                    }
                }
            }
        }
    }

    val playlists = (featuredPlaylists + otherPlaylists).distinctBy { it.browseId }
    return songs.distinctBy { it.videoId } to playlists
}

internal fun parseYtmPlaylistTracks(json: String): List<MusicTrack> {
    val root = JSONObject(json)
    val contentsObj = root.optJSONObject("contents") ?: return emptyList()
    val sections = contentsObj.optJSONObject("twoColumnBrowseResultsRenderer")
        ?.optJSONObject("secondaryContents")
        ?.optJSONObject("sectionListRenderer")
        ?.optJSONArray("contents")
        ?: contentsObj.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
        ?: return emptyList()

    val tracks = mutableListOf<MusicTrack>()
    for (i in 0 until sections.length()) {
        val sec = sections.optJSONObject(i) ?: continue
        val shelf = sec.optJSONObject("musicPlaylistShelfRenderer")
            ?: sec.optJSONObject("musicShelfRenderer")
            ?: continue
        val items = shelf.optJSONArray("contents") ?: continue
        for (j in 0 until items.length()) {
            val rl = items.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer")
            parseYtmResponsiveTrack(rl)?.let { tracks.add(it) }
        }
    }
    return tracks.distinctBy { it.videoId }
}

internal fun parseYtmWatchNextRadio(json: String): List<MusicTrack> {
    val root = JSONObject(json)
    val tabs = root.optJSONObject("contents")
        ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
        ?.optJSONObject("tabbedRenderer")
        ?.optJSONObject("watchNextTabbedResultsRenderer")
        ?.optJSONArray("tabs") ?: return emptyList()
    val panel = tabs.optJSONObject(0)
        ?.optJSONObject("tabRenderer")
        ?.optJSONObject("content")
        ?.optJSONObject("musicQueueRenderer")
        ?.optJSONObject("content")
        ?.optJSONObject("playlistPanelRenderer")
        ?: return emptyList()
    val contents = panel.optJSONArray("contents") ?: return emptyList()
    val tracks = mutableListOf<MusicTrack>()
    for (i in 0 until contents.length()) {
        val entry = contents.optJSONObject(i) ?: continue
        val vr = entry.optJSONObject("playlistPanelVideoRenderer")
            ?: entry.optJSONObject("playlistPanelVideoWrapperRenderer")
                ?.optJSONObject("primaryRenderer")
                ?.optJSONObject("playlistPanelVideoRenderer")
            ?: continue
        val videoId = vr.optString("videoId").trim()
        val title = runsText(vr.optJSONObject("title"))
        if (videoId.isBlank() || title.isBlank()) continue
        val bylineRaw = runsText(vr.optJSONObject("longBylineText"))
            .ifBlank { runsText(vr.optJSONObject("shortBylineText")) }
        val (artist, subDur) = cleanYtmSubtitle(bylineRaw)
        val durationText = runsText(vr.optJSONObject("lengthText")).ifBlank { subDur }
        val durationSec = parseDurationTextToSeconds(durationText)
        if (durationSec > 720) continue
        val thumb = extractLastThumbnail(vr.optJSONObject("thumbnail"))
        val track = MusicTrack(
            videoId = videoId,
            title = title,
            channel = artist,
            thumbnail = thumb,
            durationSec = durationSec,
            durationText = durationText
        )
        if (!isLikelyNonMusic(track, null)) {
            tracks.add(track)
        }
    }
    return tracks.distinctBy { it.videoId }
}

internal fun extractUrlFromSharedText(rawText: String): String? =
    Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE).find(rawText.trim())?.value

internal fun extractYouTubePlaylistId(rawInput: String): String? {
    val trimmed = rawInput.trim()
    if (Regex("^(VL|PL|OLAK|RDCLAK)[A-Za-z0-9_-]{8,}$").matches(trimmed)) {
        return normalizePlaylistBrowseId(trimmed)
    }
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
    val host = uri.host?.lowercase().orEmpty()
    if (!host.contains("youtube.com") && !host.contains("youtu.be")) return null
    val listParam = uri.rawQuery?.split('&')
        ?.firstOrNull { it.startsWith("list=") }
        ?.removePrefix("list=")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: return null
    return normalizePlaylistBrowseId(listParam)
}

internal fun isJioSaavnUrl(rawInput: String): Boolean {
    val lower = rawInput.trim().lowercase()
    return lower.contains("saavn.com/") || lower.contains("jiosaavn.com/")
}

internal fun extractJioSaavnPlaylistToken(rawUrl: String): String? {
    val clean = rawUrl.trim().substringBefore('?').substringBefore('#').trimEnd('/')
    if (!isJioSaavnUrl(clean)) return null
    val segments = clean.split('/').filter { it.isNotBlank() }
    val token = segments.lastOrNull().orEmpty()
    return token.takeIf { it.length >= 6 && !it.equals("playlist", ignoreCase = true) }
}

internal fun parseSongLines(rawText: String): List<String> =
    rawText.lines()
        .map { line ->
            line.trim()
                .replace(Regex("^\\d+[.)\\-]\\s*"), "")
                .replace(Regex("^[•\\-*]+\\s*"), "")
                .trim()
        }
        .filter { it.length >= 2 && !it.startsWith("http", ignoreCase = true) }
        .distinct()

internal fun parseJioSaavnPlaylistJson(json: String): Pair<String, List<Pair<String, String>>> {
    val trimmed = json.trim()
    val jsonStart = trimmed.indexOf('{')
    if (jsonStart < 0) return "" to emptyList()
    val root = JSONObject(trimmed.substring(jsonStart))
    val title = decodeHtmlEntities(
        root.optString("title")
            .ifBlank { root.optString("listname") }
            .ifBlank { root.optString("name") }
            .trim()
    )
    val items = root.optJSONArray("list")
        ?: root.optJSONArray("songs")
        ?: return title to emptyList()
    val entries = buildList {
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val songTitle = decodeHtmlEntities(
                obj.optString("title").ifBlank { obj.optString("song") }.trim()
            )
            if (songTitle.isBlank()) continue
            val more = obj.optJSONObject("more_info")
            val primaryFromMap = more?.optJSONObject("artistMap")
                ?.optJSONArray("primary_artists")
                ?.let { arr ->
                    (0 until arr.length()).mapNotNull { idx ->
                        arr.optJSONObject(idx)?.optString("name")?.takeIf { it.isNotBlank() }
                    }.joinToString(", ")
                }.orEmpty()
            val artist = decodeHtmlEntities(
                primaryFromMap
                    .ifBlank { obj.optString("primary_artists") }
                    .ifBlank { obj.optString("singers") }
                    .ifBlank { more?.optString("singers").orEmpty() }
                    .ifBlank { obj.optString("subtitle") }
                    .trim()
            )
            add(songTitle to artist)
        }
    }
    return title to entries
}

internal fun parseJioSaavnHtmlInitialData(html: String): Pair<String, List<Pair<String, String>>>? {
    val match = Regex("""window\.__INITIAL_DATA__\s*=\s*(\{.*?\});\s*</script>""", RegexOption.DOT_MATCHES_ALL)
        .find(html) ?: return null
    val root = runCatching { JSONObject(match.groupValues[1]) }.getOrNull() ?: return null
    val playlistObj = root.optJSONObject("playlist")
        ?: root.optJSONObject("entity")
        ?: root.optJSONObject("listView")?.optJSONObject("playlist")
        ?: return null
    return parseJioSaavnPlaylistJson(playlistObj.toString())
}
