package com.together.music.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.together.music.data.MusicRepository
import com.together.music.data.MusicTrack
import com.together.music.data.TogetherConnectionHub
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.TimeUnit

data class DeviceAudioCapabilities(
    val spatialAvailable: Boolean = false,
    val spatialEnabled: Boolean = false,
    val dolbyHardwareSupported: Boolean = false,
    val floatPcmSupported: Boolean = true
)

data class PlaybackSnapshot(
    val track: MusicTrack? = null, val isPlaying: Boolean = false,
    val isBuffering: Boolean = false, val positionSec: Float = 0f,
    val durationSec: Float = 0f, val error: String? = null,
    val autoplayBlocked: Boolean = false, val ready: Boolean = false,
    val hasNext: Boolean = false, val hasPrevious: Boolean = false,
    val audioMime: String = "",
    val bitrateKbps: Int = 0,
    val audioSessionId: Int = 0,
    val isSurround: Boolean = false,
    val qualityPreset: AudioQualityPreset = AudioQualityPreset.STUDIO,
    val dolbyEnabled: Boolean = true,
    val channelMode: AudioChannelMode = AudioChannelMode.BOTH,
    val headphonesConnected: Boolean = false,
    val videoTrackCount: Int = 0,
    val speedMode: PlaybackSpeedMode = PlaybackSpeedMode.NORMAL,
    val eqPreset: EqPreset = EqPreset.FLAT,
    val eqBands: List<Float> = EqPreset.FLAT.normalizedBands,
    val bassBoostStrength: Float = 0f,
    val fxHardwareSupported: Boolean = true,
    val eqBandLabels: List<String> = EqMath.DEFAULT_BAND_LABELS,
    val audioCacheBytes: Long = 0L,
    val systemMonoAudio: Boolean = false
)

@androidx.annotation.OptIn(UnstableApi::class)
object PlaybackEngine {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val resolver = StreamResolver()
    private val channelProcessor = ChannelBalanceProcessor()
    private val streamHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    val snapshot = _snapshot.asStateFlow()
    var nativePlayer: ExoPlayer? = null
        private set
    private var appContext: Context? = null
    private var deviceCallbackRegistered = false
    private var resolving: Job? = null
    private var detachedRadioJob: Job? = null
    private var fadeJob: Job? = null
    private var generation = 0L
    private var wantsPlay = false
    private var foreground = true
    private var connectTabVisible = false
    private var keepPlayingOnClose = true
    private var lowData = false
    private var qualityPreset = AudioQualityPreset.STUDIO
    private var dolbyEnabled = true
    private var speedMode = PlaybackSpeedMode.NORMAL
    private var eqPreset = EqPreset.FLAT
    private var eqBands = EqPreset.FLAT.normalizedBands
    private var bassBoostStrength = 0f
    private var pendingPosition = 0f
    private var recoveryCount = 0
    private var currentTier = 0
    private var bgQueue: List<MusicTrack> = emptyList()
    private var bgHistory: List<MusicTrack> = emptyList()
    private var bgRepeatOne = false
    private var tickCounter = 0
    private var nextHandler: (() -> Unit)? = null
    private var previousHandler: (() -> Unit)? = null
    private var endedHandler: (() -> Unit)? = null
    private var metadataHandler: ((String, String, String) -> Unit)? = null
    private var localStateHandler: ((Boolean, Long) -> Unit)? = null
    @Volatile
    private var activeAudioTrack: WeakReference<AudioTrack>? = null
    @Volatile
    private var lastKnownVolume: Float = 1f
    private var currentVideoTrackCount = 0
    private var tickerRunning = false
    private val ticker = object : Runnable {
        override fun run() {
            val p = nativePlayer
            if (p != null && p.mediaItemCount > 0 && resolving?.isActive != true && p.isPlaying) {
                val posSec = p.currentPosition.coerceAtLeast(0) / 1000f
                val durSec = p.duration.takeIf { d -> d > 0 }?.div(1000f) ?: _snapshot.value.durationSec
                _snapshot.update {
                    if (it.positionSec == posSec && it.durationSec == durSec && it.videoTrackCount == currentVideoTrackCount) {
                        it
                    } else {
                        it.copy(
                            positionSec = posSec,
                            durationSec = durSec,
                            videoTrackCount = currentVideoTrackCount
                        )
                    }
                }
                if (channelProcessor.mode == AudioChannelMode.LEFT || channelProcessor.mode == AudioChannelMode.RIGHT) {
                    applyStereoBalanceToTrack(masterVol = p.volume)
                }
                if (nextHandler == null && ++tickCounter % 4 == 0) {
                    saveBackgroundCheckpoint()
                }
                handler.postDelayed(this, 500)
            } else {
                tickerRunning = false
            }
        }
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun stopTicker() {
        tickerRunning = false
        handler.removeCallbacks(ticker)
    }
    private fun buildAudioAttributes(enableSpatial: Boolean): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setSpatializationBehavior(
                if (enableSpatial) C.SPATIALIZATION_BEHAVIOR_AUTO else C.SPATIALIZATION_BEHAVIOR_NEVER
            )
            .build()

    fun detectAudioCapabilities(context: Context): DeviceAudioCapabilities {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return DeviceAudioCapabilities()
        val spatialAvail = if (Build.VERSION.SDK_INT >= 32) {
            runCatching { am.spatializer.isAvailable }.getOrDefault(false)
        } else false
        val spatialEnabled = if (Build.VERSION.SDK_INT >= 32) {
            runCatching { am.spatializer.isEnabled }.getOrDefault(false)
        } else false
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        val dolbyHw = outputs.any { dev ->
            dev.encodings.any { enc ->
                enc == AudioFormat.ENCODING_AC3 ||
                    enc == AudioFormat.ENCODING_E_AC3 ||
                    enc == AudioFormat.ENCODING_DOLBY_TRUEHD ||
                    (Build.VERSION.SDK_INT >= 28 && enc == AudioFormat.ENCODING_E_AC3_JOC)
            }
        }
        val floatPcm = outputs.any { dev -> dev.encodings.any { it == AudioFormat.ENCODING_PCM_FLOAT } } || Build.VERSION.SDK_INT >= 26
        return DeviceAudioCapabilities(
            spatialAvailable = spatialAvail,
            spatialEnabled = spatialEnabled,
            dolbyHardwareSupported = dolbyHw || spatialAvail,
            floatPcmSupported = floatPcm
        )
    }

    fun detectHeadphonesConnected(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        return outputs.any { dev ->
            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                (Build.VERSION.SDK_INT >= 31 && (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET || dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
    }

    fun detectSystemMonoAudio(context: Context): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, "master_mono", 0) == 1
    }.getOrDefault(false)

    fun refreshHeadphoneStatus(context: Context) {
        val ctx = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val connected = detectHeadphonesConnected(ctx)
            val sysMono = detectSystemMonoAudio(ctx)
            _snapshot.update {
                if (it.headphonesConnected == connected && it.systemMonoAudio == sysMono) it
                else it.copy(headphonesConnected = connected, systemMonoAudio = sysMono)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyStereoBalanceToTrack(
        track: AudioTrack? = activeAudioTrack?.get(),
        masterVol: Float = lastKnownVolume
    ) {
        if (track == null) return
        val (lGain, rGain) = hardwareStereoGains(channelProcessor.mode, masterVol)
        runCatching { track.setStereoVolume(lGain, rGain) }
    }

    fun setChannelMode(mode: AudioChannelMode) {
        val changed = channelProcessor.mode != mode
        channelProcessor.mode = mode
        val isSplitEar = mode == AudioChannelMode.LEFT || mode == AudioChannelMode.RIGHT
        AudioFxController.setSplitMonoBypassAsync(isSplitEar)
        if (changed) {
            // Re-applying AudioAttributes disables Spatializer/Dolby HRTF crossfeed on split modes
            // and flushes stale pre-split AudioTrack frames immediately.
            nativePlayer?.setAudioAttributes(
                buildAudioAttributes(enableSpatial = dolbyEnabled && mode == AudioChannelMode.BOTH),
                false
            )
        }
        applyStereoBalanceToTrack()
        val sysMono = appContext?.let { detectSystemMonoAudio(it) } ?: _snapshot.value.systemMonoAudio
        _snapshot.update { it.copy(channelMode = mode, systemMonoAudio = sysMono) }
    }

    fun setSpeedMode(mode: PlaybackSpeedMode) {
        speedMode = mode
        appContext?.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
            ?.edit()?.putString("speed_mode", mode.id)?.apply()
        nativePlayer?.playbackParameters = PlaybackParameters(mode.speed, mode.pitch)
        _snapshot.update { it.copy(speedMode = mode) }
    }

    fun setEqPreset(preset: EqPreset) {
        val targetBands = if (preset == EqPreset.CUSTOM) eqBands else preset.normalizedBands
        val targetBass = if (preset == EqPreset.CUSTOM) bassBoostStrength else preset.defaultBass
        eqPreset = preset
        eqBands = EqMath.normalizeBandList(targetBands, 5)
        bassBoostStrength = targetBass.coerceIn(0f, 1f)
        persistFxPrefs()
        _snapshot.update {
            it.copy(
                eqPreset = eqPreset,
                eqBands = eqBands,
                bassBoostStrength = bassBoostStrength
            )
        }
        AudioFxController.updateSettingsAsync(eqPreset, eqBands, bassBoostStrength) { fx ->
            _snapshot.update {
                it.copy(
                    fxHardwareSupported = fx.supported,
                    eqBandLabels = fx.bandLabels
                )
            }
        }
    }

    fun setEqBand(bandIndex: Int, levelNormalized: Float) {
        if (bandIndex !in 0..4) return
        val updated = eqBands.toMutableList().apply { set(bandIndex, levelNormalized.coerceIn(-1f, 1f)) }
        eqPreset = EqPreset.CUSTOM
        eqBands = updated
        persistFxPrefs()
        _snapshot.update {
            it.copy(
                eqPreset = eqPreset,
                eqBands = eqBands
            )
        }
        AudioFxController.updateSettingsAsync(eqPreset, eqBands, bassBoostStrength) { fx ->
            _snapshot.update {
                it.copy(
                    fxHardwareSupported = fx.supported,
                    eqBandLabels = fx.bandLabels
                )
            }
        }
    }

    fun setBassBoost(strengthNormalized: Float) {
        bassBoostStrength = strengthNormalized.coerceIn(0f, 1f)
        if (eqPreset == EqPreset.FLAT && bassBoostStrength > 0.02f) {
            eqPreset = EqPreset.CUSTOM
        }
        persistFxPrefs()
        _snapshot.update {
            it.copy(
                eqPreset = eqPreset,
                bassBoostStrength = bassBoostStrength
            )
        }
        AudioFxController.updateSettingsAsync(eqPreset, eqBands, bassBoostStrength) { fx ->
            _snapshot.update {
                it.copy(fxHardwareSupported = fx.supported)
            }
        }
    }

    fun resetAudioFx() {
        setEqPreset(EqPreset.FLAT)
        setSpeedMode(PlaybackSpeedMode.NORMAL)
    }

    fun refreshAudioCacheSize() {
        val ctx = appContext ?: return
        scope.launch(Dispatchers.IO) {
            val size = AudioCacheManager.getCacheSizeBytes(ctx)
            _snapshot.update {
                if (it.audioCacheBytes == size) it else it.copy(audioCacheBytes = size)
            }
        }
    }

    fun clearAudioCache(): Long {
        val ctx = appContext ?: return 0L
        val remaining = AudioCacheManager.clearCache(ctx)
        _snapshot.update { it.copy(audioCacheBytes = remaining) }
        return remaining
    }

    private fun persistFxPrefs() {
        appContext?.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
            ?.edit()
            ?.putString("eq_preset", eqPreset.id)
            ?.putString("eq_bands_csv", EqMath.encodeBandsCsv(eqBands))
            ?.putFloat("bass_boost_strength", bassBoostStrength)
            ?.apply()
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        val prefs = appContext?.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
        if (prefs != null) {
            keepPlayingOnClose = prefs.getBoolean("keep_playing_on_close", true)
            qualityPreset = AudioQualityPreset.fromId(prefs.getString("audio_quality", qualityPreset.id))
            dolbyEnabled = prefs.getBoolean("dolby_enabled", dolbyEnabled)
            speedMode = PlaybackSpeedMode.fromId(prefs.getString("speed_mode", speedMode.id))
            eqPreset = EqPreset.fromId(prefs.getString("eq_preset", eqPreset.id))
            eqBands = EqMath.decodeBandsCsv(prefs.getString("eq_bands_csv", null))
            bassBoostStrength = prefs.getFloat("bass_boost_strength", eqPreset.defaultBass).coerceIn(0f, 1f)
            AudioFxController.updateSettingsAsync(eqPreset, eqBands, bassBoostStrength)
            if (bgQueue.isEmpty()) {
                val restoredQueue = decodeSavedQueue(prefs.getString("last_queue_json", null))
                if (restoredQueue.isNotEmpty()) {
                    bgQueue = restoredQueue
                    updateQueueAvailability(hasNext = bgQueue.isNotEmpty() || bgRepeatOne, hasPrevious = bgHistory.isNotEmpty())
                }
            }
            if (_snapshot.value.track == null) {
                decodeSavedTrack(prefs.getString("last_track_json", null))?.let { savedTrack ->
                    restoreLastTrack(context, savedTrack, prefs.getFloat("last_pos_sec", 0f))
                }
            }
        }
        _snapshot.update {
            it.copy(
                channelMode = channelProcessor.mode,
                qualityPreset = qualityPreset,
                dolbyEnabled = dolbyEnabled,
                speedMode = speedMode,
                eqPreset = eqPreset,
                eqBands = eqBands,
                bassBoostStrength = bassBoostStrength
            )
        }
        refreshHeadphoneStatus(context)
        refreshAudioCacheSize()
        if (!deviceCallbackRegistered) {
            deviceCallbackRegistered = true
            runCatching {
                val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                am?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                        appContext?.let { refreshHeadphoneStatus(it) }
                    }
                    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                        appContext?.let { refreshHeadphoneStatus(it) }
                    }
                }, handler)
            }
        }
        if (nativePlayer != null) return
        val renderersFactory = object : DefaultRenderersFactory(context.applicationContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(qualityPreset == AudioQualityPreset.STUDIO)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(channelProcessor))
                .setAudioTrackProvider { audioTrackConfig, audioAttributes, audioSessionId ->
                    DefaultAudioSink.AudioTrackProvider.DEFAULT
                        .getAudioTrack(audioTrackConfig, audioAttributes, audioSessionId)
                        .also { track ->
                            activeAudioTrack = WeakReference(track)
                            val vol = lastKnownVolume
                            applyStereoBalanceToTrack(track, vol)
                            handler.postDelayed({ applyStereoBalanceToTrack(track, lastKnownVolume) }, 60L)
                        }
                }
                .build()
        }
        nativePlayer = ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(35000, 120000, 1200, 3000).build())
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().apply {
                setAudioAttributes(buildAudioAttributes(dolbyEnabled && channelProcessor.mode == AudioChannelMode.BOTH), true)
                playbackParameters = PlaybackParameters(speedMode.speed, speedMode.pitch)
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxAudioChannelCount(8)
                    .setMaxAudioBitrate(Int.MAX_VALUE)
                    .build()
                setHandleAudioBecomingNoisy(true)
                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        val videoCount = tracks.groups.count { g -> g.type == C.TRACK_TYPE_VIDEO }
                        currentVideoTrackCount = videoCount
                        _snapshot.update {
                            if (it.videoTrackCount == videoCount) it else it.copy(videoTrackCount = videoCount)
                        }
                    }
                    override fun onAudioSessionIdChanged(audioSessionId: Int) {
                        _snapshot.update { it.copy(audioSessionId = audioSessionId) }
                        AudioFxController.attachToSessionAsync(audioSessionId) { fx ->
                            _snapshot.update {
                                it.copy(
                                    audioSessionId = audioSessionId,
                                    fxHardwareSupported = fx.supported,
                                    eqBandLabels = fx.bandLabels
                                )
                            }
                        }
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        val curPos = currentPosition.coerceAtLeast(0L) / 1000f
                        val dur = duration.takeIf { d -> d > 0 }?.div(1000f) ?: _snapshot.value.durationSec
                        _snapshot.update { it.copy(isPlaying = isPlaying, positionSec = curPos, durationSec = dur) }
                        if (isPlaying) {
                            applyStereoBalanceToTrack()
                            startTicker()
                        } else {
                            stopTicker()
                            refreshAudioCacheSize()
                        }
                    }
                    override fun onPlaybackStateChanged(state: Int) {
                        _snapshot.update { it.copy(isBuffering = state == Player.STATE_BUFFERING,
                            ready = state == Player.STATE_READY || state == Player.STATE_ENDED) }
                        if (state == Player.STATE_READY) {
                            refreshAudioCacheSize()
                            applyStereoBalanceToTrack()
                        }
                        if (state == Player.STATE_ENDED) {
                            val handler = endedHandler
                            if (handler != null) {
                                handler.invoke()
                            } else if (bgRepeatOne) {
                                seekTo(0f, fromSync = false)
                                play()
                            } else {
                                performDetachedNext()
                            }
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        val track = _snapshot.value.track
                        android.util.Log.w(
                            "TogetherPlayback",
                            "Player error code=${error.errorCodeName} tier=$currentTier recovery=$recoveryCount msg=${error.message} cause=${error.cause?.javaClass?.simpleName}:${error.cause?.message}"
                        )
                        if (track != null) {
                            AudioCacheManager.evictKey(AudioCacheManager.buildAudioCacheKey(track.videoId, qualityPreset))
                        }
                        if (track != null && wantsPlay && recoveryCount < 3) {
                            recoveryCount++
                            val position = _snapshot.value.positionSec
                            val nextTier = if (currentTier >= 1 && recoveryCount >= 2) 0 else (currentTier + 1) % 3
                            android.util.Log.i("TogetherPlayback", "Refreshing rejected stream attempt=$recoveryCount nextTier=$nextTier")
                            prepare(track, position, true, firstTier = nextTier, resetRecovery = false)
                            return
                        }
                        val message = when (error.errorCode) {
                            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Connection interrupted. Check your internet and retry."
                            else -> "This audio stream couldn't play. Tap Retry to request a fresh stream."
                        }
                        _snapshot.update { it.copy(isPlaying = false, isBuffering = false, error = message) }
                    }
                })
                val sessionId = audioSessionId
                _snapshot.update {
                    it.copy(
                        audioSessionId = sessionId,
                        qualityPreset = qualityPreset,
                        dolbyEnabled = dolbyEnabled
                    )
                }
                AudioFxController.attachToSessionAsync(sessionId) { fxInit ->
                    _snapshot.update {
                        it.copy(
                            audioSessionId = sessionId,
                            fxHardwareSupported = fxInit.supported,
                            eqBandLabels = fxInit.bandLabels
                        )
                    }
                }
            }
        if (nativePlayer?.isPlaying == true) {
            startTicker()
        }
    }
    fun setHandlers(onNext: () -> Unit, onPrevious: () -> Unit, onTrackEnded: () -> Unit,
        onMetadata: (String, String, String) -> Unit, onLocalStateChanged: (Boolean, Long) -> Unit = { _, _ -> }) {
        nextHandler = onNext; previousHandler = onPrevious; endedHandler = onTrackEnded
        metadataHandler = onMetadata; localStateHandler = onLocalStateChanged
    }
    fun detachUiHandlers() {
        nextHandler = null
        previousHandler = null
        endedHandler = null
        metadataHandler = null
        localStateHandler = null
    }
    fun syncQueueState(queue: List<MusicTrack>, history: List<MusicTrack>, repeatOne: Boolean) {
        bgQueue = queue
        bgHistory = history
        bgRepeatOne = repeatOne
        updateQueueAvailability(
            hasNext = bgQueue.isNotEmpty() || bgRepeatOne,
            hasPrevious = bgHistory.isNotEmpty()
        )
    }
    fun detachedQueue(): List<MusicTrack> = bgQueue
    fun detachedHistory(): List<MusicTrack> = bgHistory
    fun setConnectTabVisible(visible: Boolean) { connectTabVisible = visible }
    fun isConnectTabVisible(): Boolean = foreground && connectTabVisible
    fun setKeepPlayingOnClose(enabled: Boolean) {
        keepPlayingOnClose = enabled
        appContext?.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("keep_playing_on_close", enabled)?.apply()
    }
    fun getKeepPlayingOnClose(): Boolean = keepPlayingOnClose
    fun shouldKeepAliveOnTaskRemoved(): Boolean = PlaybackSynchronizer.shouldKeepAliveOnTaskRemoved(
        keepPlayingOnClose = keepPlayingOnClose,
        isPlaying = _snapshot.value.isPlaying,
        isBuffering = _snapshot.value.isBuffering,
        wantsPlay = wantsPlay
    )
    fun saveBackgroundCheckpoint(positionOverrideSec: Float? = null) {
        val ctx = appContext ?: return
        val snap = _snapshot.value
        val cur = snap.track ?: return
        val prefs = ctx.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
        val safePos = (positionOverrideSec ?: snap.positionSec).coerceAtLeast(0f)
        val effectiveTrack = if (cur.durationSec <= 0 && snap.durationSec > 1f) {
            cur.copy(durationSec = snap.durationSec.toInt())
        } else cur
        val editor = prefs.edit()
            .putString("last_track_json", encodeTrackJson(effectiveTrack).toString())
            .putFloat("last_pos_sec", safePos)
        val paired = runCatching { TogetherConnectionHub.get(ctx).state.value.paired }.getOrDefault(false)
        if (!paired) {
            val arr = JSONArray()
            bgQueue.take(15).forEach { arr.put(encodeTrackJson(it)) }
            editor.putString("last_queue_json", arr.toString())
        }
        editor.apply()
    }
    fun updateQueueAvailability(hasNext: Boolean, hasPrevious: Boolean) { _snapshot.update { it.copy(hasNext = hasNext, hasPrevious = hasPrevious) } }
    fun updateCurrentTrackMetadata(track: MusicTrack?) { if (track?.videoId == _snapshot.value.track?.videoId) _snapshot.update { it.copy(track = track) } }
    fun setLowDataMode(enabled: Boolean) =
        setQualityAndDolby(appContext, if (enabled) AudioQualityPreset.SAVER else AudioQualityPreset.STUDIO, dolbyEnabled)

    fun setQualityAndDolby(context: Context?, preset: AudioQualityPreset, dolby: Boolean) {
        val floatChanged = (qualityPreset == AudioQualityPreset.STUDIO) != (preset == AudioQualityPreset.STUDIO)
        qualityPreset = preset
        lowData = preset == AudioQualityPreset.SAVER
        dolbyEnabled = dolby
        _snapshot.update { it.copy(qualityPreset = preset, dolbyEnabled = dolby) }
        nativePlayer?.setAudioAttributes(buildAudioAttributes(dolby && channelProcessor.mode == AudioChannelMode.BOTH), true)
        if (floatChanged && nativePlayer != null && context != null) {
            val wasPlaying = wantsPlay
            val pos = _snapshot.value.positionSec
            val track = _snapshot.value.track
            nativePlayer?.release()
            nativePlayer = null
            init(context)
            if (track != null && _snapshot.value.ready) {
                prepare(track, pos, autoplay = wasPlaying)
            }
        }
    }

    fun restoreLastTrack(context: Context, track: MusicTrack, positionSec: Float) {
        appContext = context.applicationContext
        if (_snapshot.value.track == null) {
            _snapshot.update {
                it.copy(
                    track = track,
                    positionSec = positionSec.coerceAtLeast(0f),
                    durationSec = track.durationSec.toFloat().coerceAtLeast(0f),
                    isPlaying = false,
                    isBuffering = false,
                    ready = false,
                    error = null,
                    qualityPreset = qualityPreset,
                    dolbyEnabled = dolbyEnabled
                )
            }
        }
    }
    fun setPlayerVisibility(visible: Boolean) = Unit // Background audio playback continues regardless of player sheet visibility.
    fun setLifecycleResumed(resumed: Boolean) {
        foreground = resumed
    }
    fun loadAndPlay(context: Context, track: MusicTrack, startSec: Float = 0f, fromSync: Boolean = false) {
        init(context)
        PlaybackService.start(context)
        if (_snapshot.value.track?.videoId == track.videoId && nativePlayer?.mediaItemCount != 0 && _snapshot.value.error == null) {
            if (startSec > 0) seekTo(startSec, fromSync)
            play(fromSync)
            return
        }
        prepare(track, startSec, true)
    }
    fun cueTrack(context: Context, track: MusicTrack, positionSec: Float = 0f, fromSync: Boolean = true) {
        init(context); prepare(track, positionSec, false)
    }
    private fun prepare(track: MusicTrack, position: Float, autoplay: Boolean, firstTier: Int = 0, resetRecovery: Boolean = true) {
        if (resetRecovery) recoveryCount = 0
        stopTicker()
        currentVideoTrackCount = 0
        fadeJob?.cancel()
        resolving?.cancel()
        val token = ++generation
        wantsPlay = autoplay; pendingPosition = position.coerceAtLeast(0f)
        nativePlayer?.stop(); nativePlayer?.clearMediaItems()
        _snapshot.update { it.copy(track = track, positionSec = pendingPosition, durationSec = track.durationSec.toFloat(),
            isPlaying = false, isBuffering = true, ready = false, error = null, audioMime = "", bitrateKbps = 0, isSurround = false, videoTrackCount = 0) }
        resolving = scope.launch {
            try {
                val result = resolver.resolve(track.videoId, qualityPreset = qualityPreset, preferDolby = dolbyEnabled, firstTier = firstTier)
                ensureActive()
                if (token != generation) return@launch
                val ctx = appContext ?: return@launch
                val factory = AudioCacheManager.createMediaSourceFactory(ctx, streamHttpClient, bypassCache = !resetRecovery)
                val cacheKey = AudioCacheManager.buildAudioCacheKey(track.videoId, qualityPreset)
                val audio = factory.createMediaSource(
                    MediaItem.Builder()
                        .setUri(result.audioUrl)
                        .setMimeType(result.audioMime)
                        .setCustomCacheKey(cacheKey)
                        .build()
                )
                currentTier = result.tier
                if (result.title.isNotBlank()) metadataHandler?.invoke(track.videoId, result.title, result.artist)
                _snapshot.update { it.copy(audioMime = result.audioMime, bitrateKbps = result.bitrateKbps, isSurround = result.isSurround, durationSec = result.duration.toFloat()) }
                nativePlayer?.apply {
                    playbackParameters = PlaybackParameters(speedMode.speed, speedMode.pitch)
                    val splitEar = channelProcessor.mode == AudioChannelMode.LEFT || channelProcessor.mode == AudioChannelMode.RIGHT
                    val initialVol = if (wantsPlay && !splitEar) 0.15f else 1f
                    lastKnownVolume = initialVol
                    volume = initialVol
                    applyStereoBalanceToTrack(masterVol = initialVol)
                    setMediaSource(audio)
                    seekTo((pendingPosition * 1000).toLong())
                    prepare()
                    playWhenReady = wantsPlay
                    handler.postDelayed({ applyStereoBalanceToTrack(masterVol = lastKnownVolume) }, 60L)
                }
                if (wantsPlay && channelProcessor.mode != AudioChannelMode.LEFT && channelProcessor.mode != AudioChannelMode.RIGHT) {
                    fadeInSmoothly()
                } else {
                    applyStereoBalanceToTrack(masterVol = 1f)
                }
                android.util.Log.i("TogetherPlayback", "mode=audio-only audioMime=${result.audioMime} kbps=${result.bitrateKbps} surround=${result.isSurround} videoSource=false")
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) {
                if (e is VirtualMachineError) throw e
                if (token == generation) {
                    _snapshot.update { it.copy(isBuffering = false, isPlaying = false, error = if (e is StreamResolutionException) e.message else "Couldn't load the audio stream. Check your connection and retry.") }
                    android.util.Log.w("TogetherPlayback", "Stream resolution failed: ${e.javaClass.simpleName}: ${e.message.orEmpty().replace(Regex("https?://\\S+"), "[url]").take(180)}")
                }
            }
        }
    }
    fun play(fromSync: Boolean = false) {
        wantsPlay = true
        if (nativePlayer == null) { appContext?.let { init(it) } }
        appContext?.let { PlaybackService.start(it) }
        if ((_snapshot.value.error != null || nativePlayer?.mediaItemCount == 0) && _snapshot.value.track != null) {
            _snapshot.value.track?.let { prepare(it, _snapshot.value.positionSec, true) }
            return
        }
        nativePlayer?.play()
    }
    fun pause() {
        fadeJob?.cancel()
        wantsPlay = false
        lastKnownVolume = 1f
        nativePlayer?.volume = 1f
        applyStereoBalanceToTrack(masterVol = 1f)
        nativePlayer?.pause()
    }
    fun pauseFromSync() = pause()
    fun fadeOutAndPause(durationMs: Long = 1200L) {
        fadeJob?.cancel()
        val player = nativePlayer
        if (player == null || !wantsPlay) {
            pause()
            return
        }
        fadeJob = scope.launch {
            val steps = 12
            val stepDelay = (durationMs / steps).coerceAtLeast(30L)
            for (i in steps - 1 downTo 0) {
                val vol = (i.toFloat() / steps).coerceIn(0f, 1f)
                lastKnownVolume = vol
                player.volume = vol
                applyStereoBalanceToTrack(masterVol = vol)
                delay(stepDelay)
            }
            wantsPlay = false
            player.pause()
            lastKnownVolume = 1f
            player.volume = 1f
            applyStereoBalanceToTrack(masterVol = 1f)
            saveBackgroundCheckpoint()
        }
    }
    private fun fadeInSmoothly() {
        fadeJob?.cancel()
        val player = nativePlayer ?: return
        fadeJob = scope.launch {
            for (step in 1..6) {
                if (!wantsPlay) break
                val vol = (0.15f + step * (0.85f / 6f)).coerceIn(0.15f, 1f)
                lastKnownVolume = vol
                player.volume = vol
                applyStereoBalanceToTrack(masterVol = vol)
                delay(65L)
            }
            lastKnownVolume = 1f
            player.volume = 1f
            delay(40L)
            applyStereoBalanceToTrack(masterVol = 1f)
        }
    }
    fun togglePlayPause() { if (wantsPlay) pause() else play() }
    fun playFromExternalControl() {
        val posMs = (_snapshot.value.positionSec * 1000f).toLong().coerceAtLeast(0L)
        play(fromSync = false)
        notifyOrPublishExternalState(isPlaying = true, posMs = posMs)
    }
    fun pauseFromExternalControl() {
        val posMs = (_snapshot.value.positionSec * 1000f).toLong().coerceAtLeast(0L)
        pause()
        saveBackgroundCheckpoint()
        notifyOrPublishExternalState(isPlaying = false, posMs = posMs)
    }
    fun seekFromExternalControl(seconds: Float) {
        seekTo(seconds, fromSync = false)
        saveBackgroundCheckpoint(seconds)
        notifyOrPublishExternalState(isPlaying = _snapshot.value.isPlaying, posMs = (seconds * 1000f).toLong().coerceAtLeast(0L))
    }
    private fun notifyOrPublishExternalState(isPlaying: Boolean, posMs: Long) {
        val handler = localStateHandler
        if (handler != null) {
            handler.invoke(isPlaying, posMs)
            return
        }
        val ctx = appContext ?: return
        val track = _snapshot.value.track ?: return
        val conn = TogetherConnectionHub.get(ctx)
        if (conn.state.value.paired) {
            scope.launch {
                conn.publishPlayback(
                    videoId = track.videoId,
                    title = track.title,
                    channel = track.channel,
                    thumbnailUrl = track.thumbnail,
                    isPlaying = isPlaying,
                    positionMs = posMs,
                    commandId = UUID.randomUUID().toString()
                )
            }
        }
    }
    private fun performDetachedNext() {
        val ctx = appContext ?: return
        val cur = _snapshot.value.track
        val transition = PlaybackSynchronizer.advanceNext(cur, bgQueue, bgHistory)
        if (transition != null && transition.current != null) {
            bgQueue = transition.queue
            bgHistory = transition.history
            loadAndPlay(ctx, transition.current, startSec = 0f, fromSync = false)
            saveBackgroundCheckpoint(0f)
            updateQueueAvailability(hasNext = bgQueue.isNotEmpty() || bgRepeatOne, hasPrevious = bgHistory.isNotEmpty())
            val conn = TogetherConnectionHub.get(ctx)
            if (conn.state.value.paired) {
                scope.launch {
                    conn.publishPlayback(
                        videoId = transition.current.videoId,
                        title = transition.current.title,
                        channel = transition.current.channel,
                        thumbnailUrl = transition.current.thumbnail,
                        isPlaying = true,
                        positionMs = 0L,
                        commandId = UUID.randomUUID().toString()
                    )
                    conn.updateActivity("listening", title = transition.current.title, videoId = transition.current.videoId)
                }
            }
            return
        }
        val seed = cur ?: return
        detachedRadioJob?.cancel()
        detachedRadioJob = scope.launch {
            val suggestions = runCatching {
                MusicRepository(ctx).fetchUpNextRadio(
                    seedTrack = seed,
                    excludeVideoIds = buildSet {
                        add(seed.videoId)
                        bgHistory.takeLast(12).forEach { add(it.videoId) }
                    }
                )
            }.getOrDefault(emptyList())
            val first = suggestions.firstOrNull() ?: return@launch
            bgQueue = suggestions.drop(1).take(18)
            bgHistory = (bgHistory + seed).takeLast(30)
            loadAndPlay(ctx, first, startSec = 0f, fromSync = false)
            saveBackgroundCheckpoint(0f)
            updateQueueAvailability(hasNext = bgQueue.isNotEmpty() || bgRepeatOne, hasPrevious = bgHistory.isNotEmpty())
        }
    }
    private fun performDetachedPrevious() {
        val ctx = appContext ?: return
        val transition = PlaybackSynchronizer.rewindPrevious(_snapshot.value.track, bgQueue, bgHistory) ?: return
        val prev = transition.current ?: return
        bgQueue = transition.queue
        bgHistory = transition.history
        loadAndPlay(ctx, prev, startSec = 0f, fromSync = false)
        saveBackgroundCheckpoint(0f)
        updateQueueAvailability(hasNext = bgQueue.isNotEmpty() || bgRepeatOne, hasPrevious = bgHistory.isNotEmpty())
    }
    fun seekTo(seconds: Float, fromSync: Boolean = false) {
        pendingPosition = seconds.coerceAtLeast(0f)
        nativePlayer?.seekTo((pendingPosition * 1000).toLong())
        _snapshot.update { it.copy(positionSec = pendingPosition) }
    }
    fun skipNext() {
        val custom = nextHandler
        if (custom != null) custom.invoke() else performDetachedNext()
    }
    fun skipPrevious() {
        if (_snapshot.value.positionSec > 4f) {
            seekFromExternalControl(0f)
            return
        }
        val custom = previousHandler
        if (custom != null) custom.invoke() else performDetachedPrevious()
    }
    fun stopFromService() {
        detachedRadioJob?.cancel()
        resolving?.cancel()
        wantsPlay = false
        nativePlayer?.pause()
        saveBackgroundCheckpoint()
    }
    fun releaseWebView() { // Explicit reset only; ViewModel teardown leaves active service alive.
        detachedRadioJob?.cancel()
        generation++; resolving?.cancel(); stopTicker()
        AudioFxController.releaseAsync()
        nativePlayer?.release(); nativePlayer = null
        _snapshot.value = PlaybackSnapshot()
    }
}

internal fun encodeTrackJson(track: MusicTrack): JSONObject = JSONObject().apply {
    put("videoId", track.videoId)
    put("title", track.title)
    put("channel", track.channel)
    put("thumbnail", track.thumbnail)
    put("durationSec", track.durationSec)
    put("durationText", track.durationText)
}

internal fun decodeTrackJson(obj: JSONObject?): MusicTrack? {
    if (obj == null) return null
    val videoId = obj.optString("videoId").trim()
    val title = obj.optString("title").trim()
    if (videoId.isBlank() || title.isBlank()) return null
    return MusicTrack(
        videoId = videoId,
        title = title,
        channel = obj.optString("channel").ifBlank { "YouTube" },
        thumbnail = obj.optString("thumbnail"),
        durationSec = obj.optInt("durationSec", 0),
        durationText = obj.optString("durationText")
    )
}

internal fun decodeSavedTrack(raw: String?): MusicTrack? {
    if (raw.isNullOrBlank()) return null
    return runCatching { decodeTrackJson(JSONObject(raw)) }.getOrNull()
}

internal fun decodeSavedQueue(raw: String?): List<MusicTrack> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                decodeTrackJson(arr.optJSONObject(i))?.let { add(it) }
            }
        }
    }.getOrDefault(emptyList())
}
