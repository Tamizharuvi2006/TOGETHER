package com.together.music.playback

import android.webkit.CookieManager
import dev.maxrave.pipepipe.extractor.NewPipe
import dev.maxrave.pipepipe.extractor.ServiceList
import dev.maxrave.pipepipe.extractor.services.youtube.YoutubeApiDecoder
import dev.maxrave.pipepipe.extractor.stream.StreamInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.NewPipe as BravePipe
import org.schabi.newpipe.extractor.ServiceList as BraveServices
import org.schabi.newpipe.extractor.stream.StreamInfo as BraveStreamInfo

enum class AudioQualityPreset(val id: String, val label: String, val detail: String) {
    SAVER("saver", "Saver", "~50–70 kbps · Uses minimal data"),
    HIGH("high", "High", "~128–160 kbps · Clean Opus/AAC"),
    STUDIO("studio", "Studio 32-bit", "Highest master + 32-bit float DAC");

    companion object {
        fun fromId(id: String?): AudioQualityPreset = entries.firstOrNull { it.id == id } ?: STUDIO
    }
}

data class ResolvedStreams(
    val audioUrl: String,
    val audioMime: String,
    val duration: Long = 0,
    val title: String = "",
    val artist: String = "",
    val tier: Int = 0,
    val bitrateKbps: Int = 0,
    val isSurround: Boolean = false
)

class StreamResolutionException(val signInRequired: Boolean) : IllegalStateException(
    if (signInRequired) "YouTube requires sign-in for this track. Open Sound controls to sign in, then retry."
    else "The audio provider couldn't return a working stream. Check your connection and retry.")

/** Audio-only adaptation of SimpMusic's local PipePipe -> remote PipePipe -> BravePipe chain. */
class StreamResolver {
    private var initialized = false
    private val mutex = Mutex()
    private val localDecoder by lazy { FaradayJsDecoder() }
    private val healthClient = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
    suspend fun resolve(
        videoId: String,
        qualityPreset: AudioQualityPreset = AudioQualityPreset.STUDIO,
        preferDolby: Boolean = true,
        firstTier: Int = 0
    ): ResolvedStreams = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!initialized) {
                NewPipe.init(NewPipeDownloaderImpl(null))
                BravePipe.init(BraveNewPipeDownloaderImpl(null))
                initialized = true
            }
            ServiceList.YouTube.tokens = CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty()
            val lowData = qualityPreset == AudioQualityPreset.SAVER
            var loginFailures = 0
            for (tier in firstTier.coerceIn(0, 2)..2) {
                try {
                    val result = if (tier < 2) {
                        YoutubeApiDecoder.setLocalDecoder(if (tier == 0) localDecoder else null)
                        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://music.youtube.com/watch?v=$videoId")
                        val audio = info.audioStreams.minWithOrNull(compareBy(
                            { originalAudioRank(it.content) },
                            { if (lowData || !it.isDrc) 0 else 1 },
                            { audioQualityTierRank(it.itagItem?.id, it.averageBitrate, qualityPreset, preferDolby) },
                            { -effectiveBitrateKbps(it.averageBitrate, it.bitrate, it.itagItem?.id) }
                        )) ?: error("No audio stream")
                        val mime = audio.format?.mimeType ?: "audio/webm"
                        val kbps = effectiveBitrateKbps(audio.averageBitrate, audio.bitrate, audio.itagItem?.id)
                        ResolvedStreams(
                            audioUrl = audio.content,
                            audioMime = mime,
                            duration = info.duration,
                            title = info.name,
                            artist = info.uploaderName,
                            tier = tier,
                            bitrateKbps = kbps,
                            isSurround = isSurroundStream(audio.itagItem?.id, mime)
                        )
                    } else {
                        val info = BraveStreamInfo.getInfo(BraveServices.YouTube, "https://www.youtube.com/watch?v=$videoId")
                        val audio = info.audioStreams.minWithOrNull(compareBy(
                            { originalAudioRank(it.content) },
                            { audioQualityTierRank(it.itagItem?.id, it.averageBitrate, qualityPreset, preferDolby) },
                            { -effectiveBitrateKbps(it.averageBitrate, it.bitrate, it.itagItem?.id) }
                        )) ?: error("No audio stream")
                        val mime = audio.format?.mimeType ?: "audio/webm"
                        val kbps = effectiveBitrateKbps(audio.averageBitrate, audio.bitrate, audio.itagItem?.id)
                        ResolvedStreams(
                            audioUrl = audio.content,
                            audioMime = mime,
                            duration = info.duration,
                            title = info.name,
                            artist = info.uploaderName,
                            tier = tier,
                            bitrateKbps = kbps,
                            isSurround = isSurroundStream(audio.itagItem?.id, mime)
                        )
                    }
                    val request = Request.Builder().url(result.audioUrl).head().build()
                    val healthy = healthClient.newCall(request).execute().use { it.isSuccessful }
                    if (!healthy) {
                        if (tier == 0) localDecoder.invalidate()
                        error("Rejected stream")
                    }
                    android.util.Log.i("TogetherPlayback", "Resolved audio-only via tier=$tier mime=${result.audioMime} kbps=${result.bitrateKbps} surround=${result.isSurround}")
                    return@withLock result
                } catch (e: CancellationException) { throw e }
                catch (e: Throwable) {
                    if (e is VirtualMachineError) throw e
                    val message = e.message.orEmpty().lowercase()
                    if (listOf("sign in", "login", "log in", "age-restricted").any { message.contains(it) }) loginFailures++
                    android.util.Log.w("TogetherPlayback", "Extractor tier=$tier failed: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            throw StreamResolutionException(signInRequired = loginFailures > 0)
        }
    }
}

internal fun isSurroundStream(itagId: Int?, mimeType: String?): Boolean {
    if (itagId in setOf(325, 328, 380, 256, 258)) return true
    val lower = mimeType.orEmpty().lowercase()
    return lower.contains("ec-3") || lower.contains("ac-3")
}

internal fun audioQualityTierRank(itagId: Int?, averageBitrate: Int, lowData: Boolean): Int =
    audioQualityTierRank(itagId, averageBitrate, if (lowData) AudioQualityPreset.SAVER else AudioQualityPreset.STUDIO, preferDolby = false)

internal fun audioQualityTierRank(
    itagId: Int?,
    averageBitrate: Int,
    preset: AudioQualityPreset,
    preferDolby: Boolean = false
): Int = when (preset) {
    AudioQualityPreset.SAVER -> when (itagId) {
        249 -> 0
        250 -> 1
        139 -> 2
        140 -> 3
        251 -> 4
        else -> 10
    }
    AudioQualityPreset.HIGH -> when (itagId) {
        251 -> 0
        140 -> 1
        774 -> 2
        141 -> 3
        250 -> 4
        249 -> 5
        139 -> 6
        else -> if (averageBitrate >= 120) 1 else 7
    }
    AudioQualityPreset.STUDIO -> when (itagId) {
        328, 380, 325 -> if (preferDolby) 0 else 4
        258, 256 -> if (preferDolby) 1 else 3
        774 -> if (preferDolby) 2 else 0
        141 -> if (preferDolby) 3 else 1
        251 -> 4
        140 -> 5
        250 -> 6
        249 -> 7
        139 -> 8
        else -> when {
            averageBitrate >= 240 -> 2
            averageBitrate >= 120 -> 4
            else -> 9
        }
    }
}

internal fun effectiveBitrateKbps(averageBitrate: Int, bitrate: Int, itagId: Int?): Int {
    val raw = when {
        averageBitrate > 0 -> averageBitrate
        bitrate > 0 -> bitrate
        else -> 0
    }
    if (raw > 0) return if (raw > 1000) raw / 1000 else raw
    return when (itagId) {
        774, 141, 256 -> 256
        258, 328, 380, 325 -> 384
        251 -> 160
        140 -> 128
        250 -> 70
        249 -> 50
        139 -> 48
        else -> 0
    }
}

/** Prefer original audio to automatic dubbing, matching SimpMusic's AudioTrackOrder policy. */
internal fun originalAudioRank(url: String): Int {
    val tags = url.toHttpUrlOrNull()?.queryParameter("xtags").orEmpty()
        .split(':').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    return if (tags["acont"] == null || tags["acont"] == "original") 0 else 1
}
