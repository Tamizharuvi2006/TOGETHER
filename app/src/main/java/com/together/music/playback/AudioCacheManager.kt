package com.together.music.playback

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient
import java.io.File
import java.util.Locale

@OptIn(UnstableApi::class)
object AudioCacheManager {
    const val MAX_CACHE_BYTES: Long = 120L * 1024L * 1024L
    private const val CACHE_DIR_NAME = "together_audio_cache"

    @Volatile
    private var simpleCache: SimpleCache? = null
    private var dbProvider: StandaloneDatabaseProvider? = null

    fun buildAudioCacheKey(videoId: String, preset: AudioQualityPreset): String =
        "yt_${videoId}_${preset.id}"

    private fun cacheDir(context: Context): File = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

    @Synchronized
    private fun getOrCreateCache(context: Context): SimpleCache? {
        simpleCache?.let { return it }
        val app = context.applicationContext
        val dir = cacheDir(app)
        if (!dir.exists()) dir.mkdirs()
        return runCatching {
            val db = dbProvider ?: StandaloneDatabaseProvider(app).also { dbProvider = it }
            SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), db).also {
                simpleCache = it
            }
        }.onFailure { e ->
            Log.w("TogetherAudioCache", "SimpleCache init failed, streaming directly: ${e.message}")
        }.getOrNull()
    }

    fun createMediaSourceFactory(
        context: Context,
        upstreamClient: OkHttpClient,
        bypassCache: Boolean = false
    ): DefaultMediaSourceFactory {
        val upstreamFactory = OkHttpDataSource.Factory(upstreamClient).setUserAgent("Mozilla/5.0")
        if (bypassCache) {
            return DefaultMediaSourceFactory(upstreamFactory)
        }
        val cache = getOrCreateCache(context)
        if (cache == null) {
            return DefaultMediaSourceFactory(upstreamFactory)
        }
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DefaultMediaSourceFactory(cacheDataSourceFactory)
    }

    @Synchronized
    fun evictKey(key: String) {
        runCatching { simpleCache?.removeResource(key) }
    }

    @Synchronized
    fun getCacheSizeBytes(context: Context): Long {
        simpleCache?.let { return it.cacheSpace }
        return calculateDirectorySize(cacheDir(context))
    }

    @Synchronized
    fun clearCache(context: Context): Long {
        val cache = simpleCache
        if (cache != null) {
            runCatching {
                val keys = cache.keys.toList()
                keys.forEach { key -> cache.removeResource(key) }
            }.onFailure { e ->
                Log.w("TogetherAudioCache", "Clear cache error: ${e.message}")
            }
            return cache.cacheSpace
        }
        val dir = cacheDir(context)
        runCatching { dir.deleteRecursively() }
        return 0L
    }

    fun formatCacheSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe == 0L) return "0 MB"
        val mb = safe / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else "${(safe / 1024L).coerceAtLeast(1L)} KB"
    }

    private fun calculateDirectorySize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { calculateDirectorySize(it) } ?: 0L
    }
}
