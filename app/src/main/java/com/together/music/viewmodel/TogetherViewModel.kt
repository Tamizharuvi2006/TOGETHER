package com.together.music.viewmodel

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.together.music.BuildConfig
import com.together.music.InviteNotifier
import com.together.music.data.*
import com.together.music.playback.AudioChannelMode
import com.together.music.playback.AudioQualityPreset
import com.together.music.playback.EqPreset
import com.together.music.playback.PlaybackEngine
import com.together.music.playback.PlaybackSnapshot
import com.together.music.playback.PlaybackSpeedMode
import com.together.music.playback.PlaybackState
import com.together.music.playback.PlaybackSynchronizer
import com.together.music.playback.QueueMath
import com.together.music.playback.decodeSavedQueue
import com.together.music.playback.decodeSavedTrack
import com.together.music.playback.encodeTrackJson
import com.together.music.playback.partnerComplementChannel
import com.together.music.playback.swapSplitEar
import com.together.music.update.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.Locale
import java.util.UUID

enum class RepeatMode { OFF, ALL, ONE }
enum class SearchMode { SONGS, PLAYLISTS }

private val Context.preferences by preferencesDataStore("together")

data class HomeMixSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val query: String,
    val browseId: String? = null,
    val categoryParams: String? = null,
    val artworkUrl: String = "",
    val isTrendingChart: Boolean = false
)

val HOME_MIXES = listOf(
    HomeMixSpec("english", "Pop Hits", "Global pop & chartbusters", "Today's Biggest Hits", categoryParams = YTM_CAT_POP),
    HomeMixSpec("hindi", "Bollywood Hits", "Hindi hits & melodies", "Hindi latest hit songs", categoryParams = YTM_CAT_HINDI),
    HomeMixSpec("tamil", "Tamil Hits", "Trending Kollywood & indie", "Tamil latest hit songs", categoryParams = TrendingRegion.TAMIL.ytmCategoryParams),
    HomeMixSpec("telugu", "Telugu Hits", "Tollywood & melodies", "Telugu latest hit songs", categoryParams = TrendingRegion.TELUGU.ytmCategoryParams),
    HomeMixSpec("malayalam", "Malayalam Hits", "Fresh tracks & classics", "Malayalam latest hit songs", categoryParams = TrendingRegion.MALAYALAM.ytmCategoryParams),
    HomeMixSpec("latenight", "Late Night", "Midnight chill vibes", "Late night chill songs", categoryParams = YTM_CAT_SLEEP),
    HomeMixSpec("love", "Love & Acoustic", "Soft romantic tracks", "Romantic love songs", categoryParams = YTM_CAT_ROMANCE),
    HomeMixSpec("focus", "Lo-Fi Focus", "Instrumental study beats", "Lofi beats study music", categoryParams = YTM_CAT_FOCUS)
)

data class UiState(
    val nickname: String = "You",
    val playlists: List<Playlist> = emptyList(),
    val sharedPlaylists: List<SharedPlaylist> = emptyList(),
    val history: List<MusicTrack> = emptyList(),
    val playbackPlaylistId: String? = null,
    val saveTarget: MusicTrack? = null,
    val bulkSaveTracks: List<MusicTrack> = emptyList(),
    val playlistBusy: Boolean = false,
    val showImportPlaylistSheet: Boolean = false,
    val importPrefillText: String = "",
    val playlistImporting: Boolean = false,
    val playlistImportProgress: String = "",
    val playlistImportError: String? = null,
    val libraryError: String? = null,
    val connection: ConnectionState = ConnectionState(),
    val devSoloMode: Boolean = false,
    val lowDataPlayback: Boolean = false,
    val audioQuality: AudioQualityPreset = AudioQualityPreset.STUDIO,
    val dolbyEnabled: Boolean = true,
    val keepPlayingOnClose: Boolean = true,
    val channelMode: AudioChannelMode = AudioChannelMode.BOTH,
    val sessionInvite: SessionInvite? = null,
    val pairSession: PairSessionState = PairSessionState(),
    val partnerActivity: PartnerActivity = PartnerActivity(),
    val chatMessages: List<ChatMessage> = emptyList(),
    val liveReaction: LiveReaction? = null,
    val sharedFavorites: List<SharedFavorite> = emptyList(),
    val pairStats: PairListeningStats = PairListeningStats(),
    val sleepTimerRemainingSec: Int = 0,
    val sleepAfterCurrentSong: Boolean = false,
    val trendingRegion: TrendingRegion = TrendingRegion.GLOBAL_AND_INDIA,
    val trendingTracks: List<MusicTrack> = emptyList(),
    val trendingLoading: Boolean = false,
    val trendingError: String? = null,
    val homePlaylists: List<HomeMixSpec> = emptyList(),
    val moodPlaylists: List<HomeMixSpec> = emptyList(),
    val playlistsLoading: Boolean = false,
    val activeMix: HomeMixSpec? = null,
    val mixTracks: List<MusicTrack> = emptyList(),
    val mixLoading: Boolean = false,
    val mixError: String? = null,
    val current: MusicTrack? = null,
    val queue: List<MusicTrack> = emptyList(),
    val sharedQueue: List<SharedQueueItem> = emptyList(),
    val shuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val syncNotice: String? = null,
    val playerOpenSignal: Int = 0,
    val searchHistory: List<String> = emptyList(),
    val query: String = "",
    val searchMode: SearchMode = SearchMode.SONGS,
    val results: List<MusicTrack> = emptyList(),
    val playlistResults: List<HomeMixSpec> = emptyList(),
    val loading: Boolean = false,
    val searched: Boolean = false,
    val nextPage: String? = null,
    val error: String? = null
) {
    val library: List<MusicTrack> get() = playlists.flatMap { it.tracks }.distinctBy { it.videoId }
    val canAccessMusic: Boolean
        get() = connection.paired
    val playbackTracks: List<MusicTrack> get() {
        val id = playbackPlaylistId ?: return emptyList()
        if (id.startsWith("shared:")) {
            val spId = id.removePrefix("shared:")
            return sharedPlaylists.firstOrNull { it.playlistId == spId }?.tracks?.map { it.toMusicTrack() }.orEmpty()
        }
        return playlists.firstOrNull { it.id == id }?.tracks.orEmpty()
    }
    val hasNextTrack: Boolean
        get() = (if (connection.paired) sharedQueue.isNotEmpty() else queue.isNotEmpty()) ||
            nextLibraryTrack(playbackTracks, current?.videoId) != null ||
            (playbackTracks.size > 1 && (shuffle || repeatMode == RepeatMode.ALL))
    val sleepTimerLabel: String
        get() = when {
            sleepAfterCurrentSong -> "End of song"
            sleepTimerRemainingSec > 0 -> {
                val mins = sleepTimerRemainingSec / 60
                val secs = sleepTimerRemainingSec % 60
                String.format(Locale.US, "%d:%02d", mins, secs)
            }
            else -> ""
        }
}

class TogetherViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = MusicRepository(app)
    private val connections: ConnectionRepository = TogetherConnectionHub.get(app)

    private val sessionCache by lazy {
        app.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
    }

    private val mutable = MutableStateFlow(
        run {
            val activeTrack = PlaybackEngine.snapshot.value.track
            val savedTrack = activeTrack ?: decodeSavedTrack(sessionCache.getString("last_track_json", null))
            val savedQueue = if (activeTrack != null && PlaybackEngine.detachedQueue().isNotEmpty()) {
                PlaybackEngine.detachedQueue()
            } else {
                decodeSavedQueue(sessionCache.getString("last_queue_json", null))
            }
            val savedHistory = if (activeTrack != null) PlaybackEngine.detachedHistory() else emptyList()
            val savedPreset = AudioQualityPreset.fromId(sessionCache.getString("audio_quality", AudioQualityPreset.STUDIO.id))
            val savedDolby = sessionCache.getBoolean("dolby_enabled", true)
            val savedKeepBg = sessionCache.getBoolean("keep_playing_on_close", true)
            UiState(
                devSoloMode = false,
                lowDataPlayback = savedPreset == AudioQualityPreset.SAVER,
                audioQuality = savedPreset,
                dolbyEnabled = savedDolby,
                keepPlayingOnClose = savedKeepBg,
                current = savedTrack,
                queue = savedQueue,
                history = savedHistory
            )
        }
    )
    val state = mutable.asStateFlow()
    val playback: StateFlow<PlaybackSnapshot> = PlaybackEngine.snapshot
    private val appUpdateMutable = MutableStateFlow(AppUpdateState())
    val appUpdate = appUpdateMutable.asStateFlow()

    private var searchJob: Job? = null
    private var trendingJob: Job? = null
    private var mixJob: Job? = null
    private var radioJob: Job? = null
    private var updateJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var noticeJob: Job? = null
    private var duoSecondsAccum = 0
    private val mixCache = LinkedHashMap<String, Pair<Long, List<MusicTrack>>>()
    private var currentSyncState = PlaybackState()
    private var lastLocalCommandId: String? = null
    private var lastDriftCorrectionMs = 0L
    private var lastHeartbeatPublishMs = 0L
    private var lastNotifiedInviteId: String? = null
    private var activityJob: Job? = null
    @Volatile private var lastLocalChannelChangeMs = 0L

    init {
        PlaybackEngine.setHandlers(
            onNext = { next() },
            onPrevious = { previous() },
            onTrackEnded = {
                val snap = state.value
                if (snap.sleepAfterCurrentSong) {
                    cancelSleepTimer()
                    PlaybackEngine.fadeOutAndPause(800L)
                    snap.current?.let { publishPlaybackState(it, isPlaying = false, positionMs = 0L) }
                } else if (snap.repeatMode == RepeatMode.ONE) {
                    seekTo(0f)
                    PlaybackEngine.play()
                    snap.current?.let { publishPlaybackState(it, isPlaying = true, positionMs = 0L) }
                } else if (snap.hasNextTrack) {
                    next()
                }
            },
            onMetadata = { videoId, title, author -> metadata(videoId, title, author) },
            onLocalStateChanged = { isPlaying, posMs ->
                val cur = state.value.current
                if (cur != null && state.value.connection.paired) {
                    publishPlaybackState(cur, isPlaying = isPlaying, positionMs = posMs)
                }
            }
        )
        val restoredPreset = mutable.value.audioQuality
        val restoredDolby = mutable.value.dolbyEnabled
        PlaybackEngine.setQualityAndDolby(null, restoredPreset, restoredDolby)
        mutable.value.current?.let { savedTrack ->
            val savedPos = sessionCache.getFloat("last_pos_sec", 0f)
            PlaybackEngine.restoreLastTrack(app, savedTrack, savedPos)
            syncQueueAvailability()
        }
        viewModelScope.launch {
            delay(180L)
            PlaybackEngine.init(app)
        }
        viewModelScope.launch {
            delay(2200L)
            checkForAppUpdate(manual = false)
        }

        viewModelScope.launch {
            connections.state.collect { connection ->
                mutable.update { current ->
                    val resolvedName = connection.authUser?.displayName?.takeIf { it.isNotBlank() } ?: current.nickname
                    current.copy(connection = connection, nickname = resolvedName)
                }
            }
        }

        viewModelScope.launch {
            connections.sharedQueue.collect { items ->
                mutable.update { it.copy(sharedQueue = items) }
                syncQueueAvailability()
            }
        }

        viewModelScope.launch {
            connections.sharedPlayback.collect { record ->
                if (record != null) {
                    applyRemotePlaybackRecord(record)
                }
            }
        }

        viewModelScope.launch {
            connections.sessionInvite.collect { invite ->
                val myUid = state.value.connection.authUser?.uid
                mutable.update { it.copy(sessionInvite = invite) }
                if (invite != null && invite.status == "pending" && invite.fromUid != myUid) {
                    if (invite.inviteId != lastNotifiedInviteId) {
                        lastNotifiedInviteId = invite.inviteId
                        InviteNotifier.showInviteNotification(app, invite)
                    }
                } else {
                    InviteNotifier.dismissInviteNotification(app)
                }
            }
        }

        viewModelScope.launch {
            connections.pairSession.collect { session ->
                mutable.update { it.copy(pairSession = session) }
                val assigned = session.myChannel
                val recentlyEdited = System.currentTimeMillis() - lastLocalChannelChangeMs < 1800L
                if (session.active && assigned != null && state.value.connection.paired && playback.value.channelMode != assigned && !recentlyEdited) {
                    PlaybackEngine.setChannelMode(assigned)
                    mutable.update { it.copy(channelMode = assigned) }
                }
            }
        }

        viewModelScope.launch {
            connections.partnerActivity.collect { activity ->
                mutable.update { it.copy(partnerActivity = activity) }
            }
        }

        viewModelScope.launch {
            connections.chatMessages.collect { messages ->
                mutable.update { it.copy(chatMessages = messages) }
                val latest = messages.lastOrNull()
                val myUid = state.value.connection.authUser?.uid
                if (latest == null || latest.senderUid == myUid || PlaybackEngine.isConnectTabVisible()) {
                    InviteNotifier.syncLatestChatId(latest?.msgId)
                } else {
                    val partnerName = state.value.connection.connectedUser?.nickname
                        ?: latest.senderName.ifBlank { "Partner" }
                    InviteNotifier.showChatNotificationIfNew(app, latest.msgId, partnerName, latest.text)
                }
            }
        }

        viewModelScope.launch {
            connections.liveReaction.collect { reaction ->
                mutable.update { it.copy(liveReaction = reaction) }
            }
        }

        viewModelScope.launch {
            connections.sharedFavorites.collect { favs ->
                mutable.update { it.copy(sharedFavorites = favs) }
            }
        }

        viewModelScope.launch {
            connections.sharedPlaylists.collect { lists ->
                mutable.update { it.copy(sharedPlaylists = lists) }
            }
        }

        viewModelScope.launch {
            connections.pairStats.collect { stats ->
                mutable.update { it.copy(pairStats = stats) }
            }
        }

        // Periodic drift correction, low-frequency playback position heartbeat while paired, and local checkpointing.
        viewModelScope.launch {
            while (isActive) {
                delay(3000)
                val ui = state.value
                val snap = playback.value
                if (ui.current != null && snap.isPlaying) {
                    persistPlaybackCheckpoint(snap.positionSec)
                }
                if (ui.connection.paired && ui.connection.connectedUser?.online == true && snap.isPlaying) {
                    duoSecondsAccum += 3
                    if (duoSecondsAccum >= 60) {
                        duoSecondsAccum -= 60
                        connections.incrementPairStats(addMinutes = 1L, addSongs = 0L)
                    }
                }
                if (ui.connection.paired && ui.current != null && snap.isPlaying && currentSyncState.playing) {
                    val now = System.currentTimeMillis()
                    val serverNow = PlaybackSynchronizer.estimatedServerNow(now, connections.serverTimeOffsetMs.value)
                    val expectedMs = PlaybackSynchronizer.expectedPosition(currentSyncState, serverNow)
                    val localMs = (snap.positionSec * 1000f).toLong()
                    if (PlaybackSynchronizer.shouldCorrect(localMs, expectedMs) && now - lastDriftCorrectionMs > 5000L) {
                        lastDriftCorrectionMs = now
                        PlaybackEngine.seekTo(expectedMs / 1000f, fromSync = true)
                    } else if (now - lastHeartbeatPublishMs > 15000L && connections.sharedPlayback.value?.updatedBy == ui.connection.authUser?.uid) {
                        lastHeartbeatPublishMs = now
                        publishPlaybackState(ui.current, isPlaying = true, positionMs = localMs)
                    }
                }
            }
        }

        viewModelScope.launch {
            app.preferences.data.catch {
                mutable.update { it.copy(libraryError = "Saved songs could not be loaded. Please reopen the app to try again.") }
            }.collect { prefs ->
                val saved = runCatching { decodePlaylists(prefs[stringPreferencesKey("playlists")], prefs[stringPreferencesKey("library")]) }
                val legacySaver = prefs[booleanPreferencesKey("video_data_saver")] == true
                val preset = AudioQualityPreset.fromId(
                    prefs[stringPreferencesKey("audio_quality_preset")]
                        ?: if (legacySaver) AudioQualityPreset.SAVER.id else AudioQualityPreset.STUDIO.id
                )
                val dolby = prefs[booleanPreferencesKey("dolby_enabled")] ?: true
                val keepBg = prefs[booleanPreferencesKey("keep_playing_on_close")] ?: true
                PlaybackEngine.setQualityAndDolby(app, preset, dolby)
                PlaybackEngine.setKeepPlayingOnClose(keepBg)
                sessionCache.edit()
                    .putString("audio_quality", preset.id)
                    .putBoolean("dolby_enabled", dolby)
                    .putBoolean("keep_playing_on_close", keepBg)
                    .remove("dev_solo")
                    .apply()
                mutable.update {
                    val authName = it.connection.authUser?.displayName
                    it.copy(
                        nickname = authName ?: prefs[stringPreferencesKey("nickname")] ?: "You",
                        devSoloMode = false,
                        lowDataPlayback = preset == AudioQualityPreset.SAVER,
                        audioQuality = preset,
                        dolbyEnabled = dolby,
                        keepPlayingOnClose = keepBg,
                        searchHistory = runCatching {
                            val array = org.json.JSONArray(prefs[stringPreferencesKey("search_history")] ?: "[]")
                            (0 until array.length()).map { index -> array.getString(index) }.take(12)
                        }.getOrDefault(emptyList()),
                        playlists = saved.getOrDefault(it.playlists),
                        libraryError = if (saved.isFailure) "Playlists could not be read. Your stored songs have been preserved." else null
                    )
                }
            }
        }
    }

    override fun onCleared() {
        persistPlaybackState()
        PlaybackEngine.syncQueueState(state.value.queue, state.value.history, state.value.repeatMode == RepeatMode.ONE)
        PlaybackEngine.detachUiHandlers()
        super.onCleared()
    }

    private fun applyRemotePlaybackRecord(record: SharedPlaybackRecord) {
        val myUid = state.value.connection.authUser?.uid
        val incoming = PlaybackState(
            playing = record.isPlaying,
            positionMs = record.positionMs,
            updatedAt = record.updatedAt,
            revision = record.revision
        )

        if (PlaybackSynchronizer.isSelfEcho(record.updatedBy, myUid, record.commandId, lastLocalCommandId)) {
            currentSyncState = PlaybackSynchronizer.accept(currentSyncState, incoming)
            return
        }

        val accepted = PlaybackSynchronizer.accept(currentSyncState, incoming)
        if (accepted.revision <= currentSyncState.revision && currentSyncState.revision > 0L) {
            return
        }
        currentSyncState = accepted

        val serverNow = PlaybackSynchronizer.estimatedServerNow(System.currentTimeMillis(), connections.serverTimeOffsetMs.value)
        val expectedMs = PlaybackSynchronizer.expectedPosition(accepted, serverNow)
        val expectedSec = expectedMs / 1000f
        val partnerName = state.value.connection.connectedUser?.nickname ?: "Partner"
        val incomingTrack = MusicTrack(
            videoId = record.videoId,
            title = record.title.ifBlank { "YouTube video" },
            channel = record.channel.ifBlank { "YouTube" },
            thumbnail = record.thumbnailUrl
        )

        val sameTrack = state.value.current?.videoId == record.videoId
        if (!sameTrack) {
            mutable.update {
                it.copy(
                    current = incomingTrack,
                    history = it.history + listOfNotNull(it.current),
                    playerOpenSignal = if (record.isPlaying) it.playerOpenSignal + 1 else it.playerOpenSignal
                )
            }
            showNotice("$partnerName selected ${incomingTrack.title}")
            if (record.isPlaying) {
                PlaybackEngine.loadAndPlay(getApplication(), incomingTrack, startSec = expectedSec, fromSync = true)
            } else {
                PlaybackEngine.cueTrack(getApplication(), incomingTrack, positionSec = expectedSec, fromSync = true)
            }
            syncQueueAvailability()
            return
        }

        val snap = playback.value
        val localMs = (snap.positionSec * 1000f).toLong()
        if (record.isPlaying && !snap.isPlaying) {
            mutable.update {
                it.copy(
                    playerOpenSignal = it.playerOpenSignal + 1
                )
            }
            showNotice("$partnerName resumed playback")
            if (PlaybackSynchronizer.shouldCorrect(localMs, expectedMs)) {
                PlaybackEngine.seekTo(expectedSec, fromSync = true)
            }
            PlaybackEngine.play(fromSync = true)
        } else if (!record.isPlaying && snap.isPlaying) {
            showNotice("$partnerName paused playback")
            PlaybackEngine.pauseFromSync()
            if (PlaybackSynchronizer.shouldCorrect(localMs, expectedMs)) {
                PlaybackEngine.seekTo(expectedSec, fromSync = true)
            }
        } else if (PlaybackSynchronizer.shouldCorrect(localMs, expectedMs)) {
            val now = System.currentTimeMillis()
            if (now - lastDriftCorrectionMs > 3000L) {
                lastDriftCorrectionMs = now
                PlaybackEngine.seekTo(expectedSec, fromSync = true)
            }
        }
    }

    private fun publishPlaybackState(track: MusicTrack, isPlaying: Boolean, positionMs: Long) {
        if (!state.value.connection.paired) return
        val cmdId = UUID.randomUUID().toString()
        lastLocalCommandId = cmdId
        lastHeartbeatPublishMs = System.currentTimeMillis()
        viewModelScope.launch {
            connections.publishPlayback(
                videoId = track.videoId,
                title = track.title,
                channel = track.channel,
                thumbnailUrl = track.thumbnail,
                isPlaying = isPlaying,
                positionMs = positionMs.coerceAtLeast(0L),
                commandId = cmdId
            )
        }
    }

    fun register(username: String, email: String, password: String, confirmPassword: String, avatarKey: String) {
        viewModelScope.launch { connections.register(username, email, password, confirmPassword, avatarKey) }
    }
    fun login(email: String, password: String) {
        viewModelScope.launch { connections.login(email, password) }
    }
    fun sendPasswordReset(email: String) {
        viewModelScope.launch { connections.sendPasswordReset(email) }
    }
    fun resendVerificationEmail() {
        viewModelScope.launch { connections.resendVerificationEmail() }
    }
    fun refreshAuthUser() {
        viewModelScope.launch { connections.refreshAuthUser() }
    }
    fun updateProfilePhoto(avatarKey: String) {
        viewModelScope.launch { connections.updateProfilePhoto(avatarKey) }
    }
    fun signOut() {
        radioJob?.cancel()
        InviteNotifier.resetSessionTracking()
        InviteNotifier.dismissInviteNotification(getApplication(), resetId = true)
        InviteNotifier.dismissChatNotification(getApplication())
        PlaybackEngine.stopFromService()
        sessionCache.edit()
            .remove("dev_solo")
            .remove("last_track_json")
            .remove("last_pos_sec")
            .remove("last_queue_json")
            .apply()
        viewModelScope.launch {
            getApplication<Application>().preferences.edit { it.remove(booleanPreferencesKey("dev_solo_mode")) }
            connections.signOut()
        }
    }
    fun setDevSoloMode(enabled: Boolean) {
        sessionCache.edit().remove("dev_solo").apply()
        mutable.update { it.copy(devSoloMode = false) }
        viewModelScope.launch {
            getApplication<Application>().preferences.edit { it.remove(booleanPreferencesKey("dev_solo_mode")) }
        }
    }
    fun submitPairingCode(rawCode: String) {
        viewModelScope.launch { connections.submitPairingCode(rawCode) }
    }
    fun cancelPendingCode() {
        viewModelScope.launch { connections.cancelPendingCode() }
    }
    fun clearConnectionError() = connections.clearError()
    fun refreshConnections() { viewModelScope.launch { connections.refresh() } }
    fun unlinkPair() { viewModelScope.launch { connections.unlinkPair() } }

    private fun showNotice(message: String, durationMs: Long = 3600L) {
        noticeJob?.cancel()
        mutable.update { it.copy(syncNotice = message) }
        noticeJob = viewModelScope.launch {
            delay(durationMs)
            mutable.update { cur -> if (cur.syncNotice == message) cur.copy(syncNotice = null) else cur }
        }
    }

    fun sendSessionInvite() {
        val partner = state.value.connection.connectedUser
        val title = state.value.current?.title.orEmpty()
        viewModelScope.launch {
            connections.sendSessionInvite(title)
            val note = when {
                partner == null -> "Invite sent."
                partner.online -> "Calling ${partner.nickname}…"
                else -> "Call queued for ${partner.nickname} when their phone checks in."
            }
            showNotice(note)
        }
    }

    fun sendReaction(emoji: String) {
        val videoId = state.value.current?.videoId.orEmpty()
        viewModelScope.launch { connections.sendReaction(emoji, videoId) }
    }

    fun toggleSharedFavorite(track: MusicTrack) {
        if (!state.value.connection.paired) {
            requestSave(track)
            return
        }
        viewModelScope.launch {
            val saved = connections.toggleSharedFavorite(track)
            showNotice(if (saved) "Saved to Our Favorites ♡" else "Removed from Our Favorites")
        }
    }

    fun playSharedFavorites(startTrack: MusicTrack? = null) {
        val tracks = state.value.sharedFavorites.map {
            MusicTrack(it.videoId, it.title, it.channel, it.thumbnailUrl, durationText = it.durationText)
        }
        if (tracks.isEmpty()) return
        val start = startTrack?.let { target -> tracks.indexOfFirst { it.videoId == target.videoId }.takeIf { it >= 0 } } ?: 0
        val head = tracks[start]
        val rest = tracks.drop(start + 1)
        if (state.value.connection.paired) {
            mutable.update { it.copy(playbackPlaylistId = null) }
            play(head, playlistId = null, autoSuggestUpNext = false)
            if (rest.isNotEmpty()) {
                viewModelScope.launch { connections.addQueueItems(rest.take(15)) }
            }
        } else {
            mutable.update { it.copy(queue = rest, playbackPlaylistId = null) }
            play(head, playlistId = null, autoSuggestUpNext = false)
        }
    }

    fun tuneInPartner() {
        val act = state.value.partnerActivity
        val videoId = act.videoId.trim()
        if (videoId.isBlank()) return
        val remote = connections.sharedPlayback.value
        if (remote != null && remote.videoId == videoId) {
            applyRemotePlaybackRecord(remote)
            mutable.update { it.copy(playerOpenSignal = it.playerOpenSignal + 1) }
            return
        }
        val track = MusicTrack(
            videoId = videoId,
            title = act.title.ifBlank { "Listening together" },
            channel = state.value.connection.connectedUser?.nickname ?: "Partner"
        )
        play(track, autoSuggestUpNext = false)
        mutable.update { it.copy(playerOpenSignal = it.playerOpenSignal + 1) }
    }

    fun setSleepTimer(minutes: Int, afterCurrentSong: Boolean = false) {
        sleepTimerJob?.cancel()
        if (minutes <= 0 && !afterCurrentSong) {
            cancelSleepTimer()
            return
        }
        if (afterCurrentSong) {
            mutable.update { it.copy(sleepAfterCurrentSong = true, sleepTimerRemainingSec = 0) }
            showNotice("Stops after this song")
            return
        }
        val totalSec = minutes * 60
        mutable.update { it.copy(sleepAfterCurrentSong = false, sleepTimerRemainingSec = totalSec) }
        showNotice("Sleep timer set for ${minutes}m")
        sleepTimerJob = viewModelScope.launch {
            var remaining = totalSec
            while (remaining > 0 && isActive) {
                delay(1000L)
                remaining--
                mutable.update { it.copy(sleepTimerRemainingSec = remaining) }
            }
            if (isActive) {
                cancelSleepTimer()
                PlaybackEngine.fadeOutAndPause(1400L)
                state.value.current?.let { publishPlaybackState(it, isPlaying = false, positionMs = (playback.value.positionSec * 1000f).toLong()) }
            }
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        mutable.update { it.copy(sleepAfterCurrentSong = false, sleepTimerRemainingSec = 0) }
    }

    fun respondToInvite(accept: Boolean) {
        InviteNotifier.dismissInviteNotification(getApplication())
        viewModelScope.launch {
            connections.respondToInvite(accept)
            if (accept) {
                connections.sharedPlayback.value?.let { applyRemotePlaybackRecord(it) }
            }
        }
    }

    fun refreshAudioRouting() = PlaybackEngine.refreshHeadphoneStatus(getApplication())

    fun leaveSession() {
        lastLocalChannelChangeMs = System.currentTimeMillis()
        PlaybackEngine.setChannelMode(AudioChannelMode.BOTH)
        mutable.update {
            it.copy(
                channelMode = AudioChannelMode.BOTH,
                pairSession = it.pairSession.copy(active = false, myChannel = AudioChannelMode.BOTH, partnerChannel = AudioChannelMode.BOTH)
            )
        }
        viewModelScope.launch { connections.leaveSession() }
    }

    fun setChannelMode(mode: AudioChannelMode) {
        lastLocalChannelChangeMs = System.currentTimeMillis()
        PlaybackEngine.setChannelMode(mode)
        if (mode == AudioChannelMode.BOTH) {
            resetBothChannels()
            return
        }
        val partnerSide = partnerComplementChannel(mode)
        mutable.update {
            it.copy(
                channelMode = mode,
                pairSession = if (it.connection.paired) {
                    it.pairSession.copy(active = true, myChannel = mode, partnerChannel = partnerSide)
                } else it.pairSession
            )
        }
        if (state.value.connection.paired) {
            viewModelScope.launch { connections.publishChannelSplit(mode, partnerSide) }
            showNotice("Split: You ${mode.shortLabel} · Partner ${partnerSide.shortLabel}")
        } else {
            showNotice("Audio: ${mode.label}")
        }
    }

    fun swapChannelSplit() {
        lastLocalChannelChangeMs = System.currentTimeMillis()
        val nextMine = swapSplitEar(state.value.channelMode)
        val nextPartner = partnerComplementChannel(nextMine)
        PlaybackEngine.setChannelMode(nextMine)
        mutable.update {
            it.copy(
                channelMode = nextMine,
                pairSession = if (it.connection.paired) {
                    it.pairSession.copy(active = true, myChannel = nextMine, partnerChannel = nextPartner)
                } else it.pairSession
            )
        }
        if (state.value.connection.paired) {
            viewModelScope.launch { connections.publishChannelSplit(nextMine, nextPartner) }
            showNotice("Swapped: You ${nextMine.shortLabel} · Partner ${nextPartner.shortLabel}")
        } else {
            showNotice("Audio: ${nextMine.label}")
        }
    }

    fun randomizeChannelSplit() {
        lastLocalChannelChangeMs = System.currentTimeMillis()
        val leftFirst = kotlin.random.Random.nextBoolean()
        val mySide = if (leftFirst) AudioChannelMode.LEFT else AudioChannelMode.RIGHT
        val partnerSide = if (leftFirst) AudioChannelMode.RIGHT else AudioChannelMode.LEFT
        PlaybackEngine.setChannelMode(mySide)
        mutable.update {
            it.copy(
                channelMode = mySide,
                pairSession = if (it.connection.paired) {
                    it.pairSession.copy(active = true, myChannel = mySide, partnerChannel = partnerSide)
                } else it.pairSession
            )
        }
        if (state.value.connection.paired) {
            viewModelScope.launch { connections.publishChannelSplit(mySide, partnerSide) }
            showNotice("Split: You ${mySide.shortLabel} · Partner ${partnerSide.shortLabel}")
        } else {
            showNotice("Audio: ${mySide.label}")
        }
    }

    fun resetBothChannels() {
        lastLocalChannelChangeMs = System.currentTimeMillis()
        PlaybackEngine.setChannelMode(AudioChannelMode.BOTH)
        mutable.update {
            it.copy(
                channelMode = AudioChannelMode.BOTH,
                pairSession = if (it.connection.paired) {
                    it.pairSession.copy(active = false, myChannel = AudioChannelMode.BOTH, partnerChannel = AudioChannelMode.BOTH)
                } else it.pairSession
            )
        }
        if (state.value.connection.paired) {
            viewModelScope.launch { connections.leaveSession() }
            showNotice("Stereo restored on both phones")
        } else {
            showNotice("Audio: Both ears (Stereo)")
        }
    }

    fun sendChatMessage(text: String, shareCurrentTrack: Boolean = false) {
        val track = if (shareCurrentTrack) state.value.current else null
        viewModelScope.launch { connections.sendChatMessage(text, track) }
    }

    private fun reportActivity(status: String, query: String = "", title: String = "", videoId: String = "") {
        if (!state.value.connection.paired) return
        activityJob?.cancel()
        activityJob = viewModelScope.launch {
            if (status == "searching") delay(220)
            connections.updateActivity(status, query, title, videoId)
        }
    }

    fun preference(name: String, value: String) {
        viewModelScope.launch { getApplication<Application>().preferences.edit { it[stringPreferencesKey(name)] = value } }
    }
    fun clearPreferences() {
        viewModelScope.launch { getApplication<Application>().preferences.edit { it.remove(stringPreferencesKey("nickname")) } }
    }
    fun setAudioQuality(preset: AudioQualityPreset) {
        val dolby = state.value.dolbyEnabled
        PlaybackEngine.setQualityAndDolby(getApplication(), preset, dolby)
        sessionCache.edit().putString("audio_quality", preset.id).apply()
        mutable.update { it.copy(audioQuality = preset, lowDataPlayback = preset == AudioQualityPreset.SAVER) }
        viewModelScope.launch {
            getApplication<Application>().preferences.edit {
                it[stringPreferencesKey("audio_quality_preset")] = preset.id
                it[booleanPreferencesKey("video_data_saver")] = preset == AudioQualityPreset.SAVER
            }
        }
    }

    fun setDolbyEnabled(enabled: Boolean) {
        val preset = state.value.audioQuality
        PlaybackEngine.setQualityAndDolby(getApplication(), preset, enabled)
        sessionCache.edit().putBoolean("dolby_enabled", enabled).apply()
        mutable.update { it.copy(dolbyEnabled = enabled) }
        viewModelScope.launch {
            getApplication<Application>().preferences.edit {
                it[booleanPreferencesKey("dolby_enabled")] = enabled
            }
        }
    }

    fun setKeepPlayingOnClose(enabled: Boolean) {
        PlaybackEngine.setKeepPlayingOnClose(enabled)
        sessionCache.edit().putBoolean("keep_playing_on_close", enabled).apply()
        mutable.update { it.copy(keepPlayingOnClose = enabled) }
        viewModelScope.launch {
            getApplication<Application>().preferences.edit {
                it[booleanPreferencesKey("keep_playing_on_close")] = enabled
            }
        }
    }

    fun toggleLowDataPlayback() {
        val nextPreset = if (state.value.lowDataPlayback) AudioQualityPreset.STUDIO else AudioQualityPreset.SAVER
        setAudioQuality(nextPreset)
    }

    fun setSpeedMode(mode: PlaybackSpeedMode) {
        PlaybackEngine.setSpeedMode(mode)
        showNotice(mode.label)
    }

    fun setEqPreset(preset: EqPreset) {
        PlaybackEngine.setEqPreset(preset)
        showNotice("EQ: ${preset.label}")
    }

    fun setEqBand(bandIndex: Int, levelNormalized: Float) {
        PlaybackEngine.setEqBand(bandIndex, levelNormalized)
    }

    fun setBassBoost(strengthNormalized: Float) {
        PlaybackEngine.setBassBoost(strengthNormalized)
    }

    fun resetAudioFx() {
        PlaybackEngine.resetAudioFx()
        showNotice("Sound reset to flat")
    }

    fun refreshAudioCache() = PlaybackEngine.refreshAudioCacheSize()

    fun clearAudioCache() {
        PlaybackEngine.clearAudioCache()
        showNotice("Audio cache cleared")
    }

    fun persistPlaybackState() {
        persistPlaybackCheckpoint(playback.value.positionSec)
    }

    private fun persistPlaybackCheckpoint(positionSec: Float? = null) {
        val ui = state.value
        val cur = ui.current
        val editor = sessionCache.edit()
        if (cur == null) {
            editor.remove("last_track_json").remove("last_pos_sec").remove("last_queue_json").apply()
            return
        }
        val safePos = (positionSec ?: playback.value.positionSec).coerceAtLeast(0f)
        val effectiveTrack = if (cur.durationSec <= 0 && playback.value.durationSec > 1f) {
            cur.copy(durationSec = playback.value.durationSec.toInt())
        } else cur
        editor.putString("last_track_json", encodeTrackJson(effectiveTrack).toString())
        editor.putFloat("last_pos_sec", safePos)
        if (!ui.connection.paired) {
            val arr = org.json.JSONArray()
            ui.queue.take(15).forEach { arr.put(encodeTrackJson(it)) }
            editor.putString("last_queue_json", arr.toString())
        }
        editor.apply()
    }

    fun message(message: String?) { mutable.update { it.copy(error = message) } }

    fun clearSearchHistory() {
        mutable.update { it.copy(searchHistory = emptyList()) }
        viewModelScope.launch { getApplication<Application>().preferences.edit { it.remove(stringPreferencesKey("search_history")) } }
    }

    fun query(value: String) {
        searchJob?.cancel()
        when (val input = parseMusicInput(value)) {
            is MusicInput.Video -> {
                mutable.update {
                    it.copy(
                        query = value,
                        searchMode = SearchMode.SONGS,
                        loading = false,
                        results = listOf(MusicTrack(input.videoId, "YouTube video", "YouTube")),
                        playlistResults = emptyList(),
                        searched = true,
                        nextPage = null,
                        error = null
                    )
                }
                return
            }
            MusicInput.InvalidLink -> {
                mutable.update {
                    it.copy(
                        query = value,
                        loading = false,
                        results = emptyList(),
                        playlistResults = emptyList(),
                        searched = true,
                        nextPage = null,
                        error = "Use a YouTube video link, or search by song or artist."
                    )
                }
                return
            }
            is MusicInput.Name -> {
                if (input.query.length < 2) {
                    mutable.update {
                        it.copy(
                            query = value,
                            loading = false,
                            results = emptyList(),
                            playlistResults = emptyList(),
                            searched = false,
                            nextPage = null,
                            error = null
                        )
                    }
                    if (value.isBlank()) reportActivity("browsing")
                    return
                }
                mutable.update {
                    it.copy(
                        query = value,
                        loading = true,
                        searched = false,
                        error = null
                    )
                }
                searchJob = viewModelScope.launch {
                    delay(380)
                    reportActivity("searching", query = input.query)
                    search(false)
                }
            }
        }
    }

    fun setSearchMode(mode: SearchMode) {
        if (state.value.searchMode == mode) return
        mutable.update { it.copy(searchMode = mode, error = null) }
        val input = parseMusicInput(state.value.query)
        if (input is MusicInput.Name && input.query.length >= 2) {
            val needsFetch = if (mode == SearchMode.PLAYLISTS) state.value.playlistResults.isEmpty() else state.value.results.isEmpty()
            if (needsFetch) {
                searchJob?.cancel()
                searchJob = viewModelScope.launch { search(false) }
            }
        }
    }

    fun submitSearch(): MusicTrack? {
        val input = parseMusicInput(state.value.query)
        if (input is MusicInput.Video) return MusicTrack(input.videoId, "YouTube video", "YouTube")
        if (input is MusicInput.Name && input.query.length >= 2 && !state.value.loading) {
            searchJob?.cancel()
            searchJob = viewModelScope.launch { search(false) }
        }
        return null
    }

    fun more() { if (!state.value.loading && state.value.searchMode == SearchMode.SONGS) { searchJob = viewModelScope.launch { search(true) } } }

    private fun YouTubePlaylistItem.toHomeMixSpec(): HomeMixSpec =
        HomeMixSpec(
            id = browseId,
            title = title,
            subtitle = subtitle,
            query = title,
            browseId = browseId,
            artworkUrl = thumbnail
        )

    fun loadHomeFeed(region: TrendingRegion = state.value.trendingRegion, force: Boolean = false) {
        val regionChanged = region != state.value.trendingRegion
        if (!force && !regionChanged && (state.value.trendingLoading || (state.value.trendingTracks.isNotEmpty() && state.value.homePlaylists.isNotEmpty()))) return
        trendingJob?.cancel()
        trendingJob = viewModelScope.launch {
            mutable.update {
                it.copy(
                    trendingRegion = region,
                    trendingLoading = true,
                    playlistsLoading = it.homePlaylists.isEmpty() || regionChanged || force,
                    trendingError = null,
                    trendingTracks = if (regionChanged) emptyList() else it.trendingTracks,
                    homePlaylists = if (regionChanged) emptyList() else it.homePlaylists
                )
            }
            try {
                // Fetch regional songs and mood playlists concurrently where distinct,
                // while homePlaylists waits briefly for categoryFeedCache population.
                val needMoodFetch = force || state.value.moodPlaylists.isEmpty()
                coroutineScope {
                    val moodDeferred = if (needMoodFetch) {
                        async {
                            runCatching { repository.fetchHomePlaylists(moodOnly = true, region = region, forceRefresh = force) }
                                .getOrDefault(emptyList())
                                .map { it.toHomeMixSpec() }
                        }
                    } else null
                    val tracks = repository.fetchTrendingSouthMusic(region = region, forceRefresh = force)
                    mutable.update {
                        it.copy(
                            trendingLoading = false,
                            trendingTracks = tracks,
                            trendingError = null
                        )
                    }
                    val homePls = runCatching { repository.fetchHomePlaylists(moodOnly = false, region = region, forceRefresh = force) }
                        .getOrDefault(emptyList())
                        .map { it.toHomeMixSpec() }
                    val moodPls = moodDeferred?.await() ?: state.value.moodPlaylists
                    mutable.update {
                        it.copy(
                            playlistsLoading = false,
                            homePlaylists = homePls.ifEmpty { it.homePlaylists },
                            moodPlaylists = moodPls.ifEmpty { it.moodPlaylists }
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                val homePls = runCatching { repository.fetchHomePlaylists(moodOnly = false, region = region, forceRefresh = false) }
                    .getOrDefault(emptyList())
                    .map { it.toHomeMixSpec() }
                val moodPls = if (state.value.moodPlaylists.isNotEmpty()) {
                    state.value.moodPlaylists
                } else {
                    runCatching { repository.fetchHomePlaylists(moodOnly = true, region = region, forceRefresh = false) }
                        .getOrDefault(emptyList())
                        .map { it.toHomeMixSpec() }
                }
                mutable.update {
                    it.copy(
                        trendingLoading = false,
                        playlistsLoading = false,
                        homePlaylists = homePls.ifEmpty { it.homePlaylists },
                        moodPlaylists = moodPls.ifEmpty { it.moodPlaylists },
                        trendingError = e.message ?: "Could not load trending music."
                    )
                }
            }
        }
    }

    fun openMix(spec: HomeMixSpec) {
        val cached = mixCache[spec.id]?.takeIf { System.currentTimeMillis() - it.first < 1_800_000L }?.second
        mutable.update {
            it.copy(
                activeMix = spec,
                mixTracks = cached ?: if (spec.isTrendingChart) it.trendingTracks else emptyList(),
                mixLoading = cached == null && !(spec.isTrendingChart && it.trendingTracks.isNotEmpty()),
                mixError = null
            )
        }
        if (cached != null || (spec.isTrendingChart && state.value.trendingTracks.isNotEmpty())) return
        mixJob?.cancel()
        mixJob = viewModelScope.launch {
            try {
                val tracks = if (spec.isTrendingChart) {
                    repository.fetchTrendingSouthMusic(state.value.trendingRegion)
                } else {
                    repository.loadMixTracks(spec.query, browseId = spec.browseId, categoryParams = spec.categoryParams)
                }
                mixCache[spec.id] = System.currentTimeMillis() to tracks
                if (state.value.activeMix?.id == spec.id) {
                    mutable.update { it.copy(mixLoading = false, mixTracks = tracks, mixError = null) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                if (state.value.activeMix?.id == spec.id) {
                    mutable.update { it.copy(mixLoading = false, mixError = e.message ?: "Could not load ${spec.title}.") }
                }
            }
        }
    }

    fun closeMix() {
        mixJob?.cancel()
        mutable.update { it.copy(activeMix = null, mixLoading = false, mixError = null) }
    }

    fun playMix(spec: HomeMixSpec, onStarted: () -> Unit = {}) {
        val cached = mixCache[spec.id]?.takeIf { System.currentTimeMillis() - it.first < 1_800_000L }?.second
            ?: if (spec.isTrendingChart && state.value.trendingTracks.isNotEmpty()) state.value.trendingTracks else null
        if (!cached.isNullOrEmpty()) {
            playFromCollection(cached, 0)
            onStarted()
            return
        }
        mixJob?.cancel()
        mutable.update { it.copy(activeMix = spec, mixTracks = emptyList(), mixLoading = true, mixError = null) }
        mixJob = viewModelScope.launch {
            try {
                val tracks = if (spec.isTrendingChart) {
                    repository.fetchTrendingSouthMusic(state.value.trendingRegion)
                } else {
                    repository.loadMixTracks(spec.query, browseId = spec.browseId, categoryParams = spec.categoryParams)
                }
                mixCache[spec.id] = System.currentTimeMillis() to tracks
                mutable.update { it.copy(mixLoading = false, mixTracks = tracks, mixError = null) }
                if (tracks.isNotEmpty()) {
                    playFromCollection(tracks, 0)
                    onStarted()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                mutable.update { it.copy(mixLoading = false, mixError = e.message ?: "Could not load ${spec.title}.") }
            }
        }
    }

    fun playFromCollection(tracks: List<MusicTrack>, startIndex: Int = 0) {
        if (startIndex !in tracks.indices) return
        val first = tracks[startIndex]
        val remaining = tracks.drop(startIndex + 1).take(15)
        play(first, autoSuggestUpNext = false)
        if (remaining.isEmpty()) {
            if (!state.value.connection.paired) loadAutoUpNext(first)
            return
        }
        if (state.value.connection.paired) {
            viewModelScope.launch {
                connections.addQueueItems(remaining.take(20))
            }
        } else {
            mutable.update { current ->
                current.copy(queue = remaining.distinctBy { it.videoId })
            }
            syncQueueAvailability()
            persistPlaybackCheckpoint(0f)
        }
    }

    fun queueAllTracks(tracks: List<MusicTrack>) {
        val batch = tracks.take(15).distinctBy { it.videoId }
        if (batch.isEmpty()) return
        if (state.value.current == null) {
            playFromCollection(batch, 0)
            return
        }
        if (state.value.connection.paired) {
            viewModelScope.launch {
                connections.addQueueItems(batch)
                showNotice("Added ${batch.size} songs to queue")
            }
            return
        }
        mutable.update { current ->
            current.copy(queue = QueueMath.appendAllFifo(current.queue, batch))
        }
        syncQueueAvailability()
        persistPlaybackCheckpoint()
        showNotice("Added ${batch.size} songs to queue")
    }

    private suspend fun search(more: Boolean) {
        val snapshot = state.value
        mutable.update { it.copy(loading = true, error = null) }
        try {
            if (snapshot.searchMode == SearchMode.PLAYLISTS && !more) {
                val playlists = repository.searchPlaylists(snapshot.query)
                    .map { it.toHomeMixSpec() }
                currentCoroutineContext().ensureActive()
                mutable.update {
                    it.copy(
                        loading = false,
                        searched = true,
                        playlistResults = playlists
                    )
                }
            } else {
                val page = repository.search(snapshot.query, if (more) snapshot.nextPage else null)
                currentCoroutineContext().ensureActive()
                mutable.update {
                    it.copy(
                        loading = false,
                        searched = true,
                        results = if (more) (it.results + page.tracks).distinctBy { t -> t.videoId } else page.tracks,
                        nextPage = page.nextPage
                    )
                }
            }
            if (!more) {
                val history = (listOf(snapshot.query.trim()) + state.value.searchHistory).filter { it.isNotBlank() }.distinct().take(12)
                getApplication<Application>().preferences.edit { prefs -> prefs[stringPreferencesKey("search_history")] = org.json.JSONArray(history).toString() }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            mutable.update { it.copy(loading = false, searched = true, error = e.message ?: "Search failed. Check your connection.") }
        }
    }

    private fun editPlaylists(closeSave: Boolean = false, transform: (List<Playlist>) -> List<Playlist>) {
        if (state.value.playlistBusy) return
        mutable.update { it.copy(playlistBusy = true) }
        viewModelScope.launch {
            try {
                getApplication<Application>().preferences.edit { prefs ->
                    val key = stringPreferencesKey("playlists")
                    prefs[key] = encodePlaylists(transform(decodePlaylists(prefs[key], prefs[stringPreferencesKey("library")])))
                }
                mutable.update { it.copy(saveTarget = if (closeSave) null else it.saveTarget, libraryError = null) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                mutable.update { it.copy(libraryError = "Could not update playlists. Please try again.") }
            } finally {
                mutable.update { it.copy(playlistBusy = false) }
            }
        }
    }

    fun requestSave(track: MusicTrack) {
        mutable.update { it.copy(saveTarget = track, bulkSaveTracks = emptyList(), libraryError = null) }
    }
    fun requestSaveAll(tracks: List<MusicTrack>) {
        val unique = tracks.distinctBy { it.videoId }
        if (unique.isEmpty()) return
        mutable.update { it.copy(saveTarget = null, bulkSaveTracks = unique, libraryError = null) }
    }
    fun dismissSave() { mutable.update { it.copy(saveTarget = null, bulkSaveTracks = emptyList()) } }
    fun saveTo(playlistId: String, track: MusicTrack) = editPlaylists(closeSave = true) { addToPlaylist(it, playlistId, track) }
    fun saveAllToLocalPlaylist(playlistId: String, tracks: List<MusicTrack>) = editPlaylists(closeSave = true) { current ->
        var updated = current
        tracks.distinctBy { it.videoId }.forEach { t -> updated = addToPlaylist(updated, playlistId, t) }
        updated
    }
    fun createPlaylist(name: String, track: MusicTrack? = null, initialTracks: List<MusicTrack> = emptyList()) =
        editPlaylists(closeSave = track != null || initialTracks.isNotEmpty()) { current ->
            val newId = UUID.randomUUID().toString()
            val seed = (listOfNotNull(track) + initialTracks).distinctBy { it.videoId }
            var updated = com.together.music.data.createPlaylist(current, newId, name, seed.firstOrNull())
            seed.drop(1).forEach { extra -> updated = addToPlaylist(updated, newId, extra) }
            updated
        }
    fun removeSaved(playlistId: String, videoId: String) = editPlaylists {
        it.map { p -> if (p.id == playlistId) p.copy(tracks = p.tracks.filterNot { track -> track.videoId == videoId }) else p }
    }
    fun renamePlaylist(playlistId: String, name: String) = editPlaylists {
        require(name.trim().isNotEmpty() && name.trim().length <= 40)
        it.map { p -> if (p.id == playlistId) p.copy(name = name.trim()) else p }
    }
    fun deletePlaylist(playlistId: String) = editPlaylists { it.filterNot { p -> p.id == playlistId } }

    fun saveToSharedPlaylist(playlistId: String, tracks: List<MusicTrack>) {
        if (!state.value.connection.paired || tracks.isEmpty()) return
        mutable.update { it.copy(playlistBusy = true, libraryError = null) }
        viewModelScope.launch {
            val added = connections.addTracksToSharedPlaylist(playlistId, tracks)
            mutable.update { it.copy(playlistBusy = false, saveTarget = null, bulkSaveTracks = emptyList()) }
            showNotice(if (added > 0) "Added $added ${if (added == 1) "song" else "songs"} to Shared Playlist" else "All songs already in playlist")
        }
    }

    fun createSharedPlaylist(
        name: String,
        initialTracks: List<MusicTrack> = emptyList(),
        onCreated: (String) -> Unit = {}
    ) {
        val clean = name.trim().take(48)
        if (clean.isEmpty() || !state.value.connection.paired) return
        mutable.update { it.copy(playlistBusy = true, libraryError = null) }
        viewModelScope.launch {
            val id = connections.createSharedPlaylist(clean, initialTracks)
            mutable.update { it.copy(playlistBusy = false, saveTarget = null, bulkSaveTracks = emptyList()) }
            if (id != null) {
                val msg = if (initialTracks.isNotEmpty()) {
                    "Shared playlist \"$clean\" created with ${initialTracks.size} songs"
                } else {
                    "Shared playlist \"$clean\" created"
                }
                showNotice(msg)
                onCreated(id)
            }
        }
    }

    fun copyLocalPlaylistToShared(localPlaylist: Playlist, onCopied: (String) -> Unit = {}) {
        createSharedPlaylist(localPlaylist.name, localPlaylist.tracks, onCopied)
    }

    fun removeFromSharedPlaylist(playlistId: String, videoId: String) {
        viewModelScope.launch { connections.removeTrackFromSharedPlaylist(playlistId, videoId) }
    }

    fun renameSharedPlaylist(playlistId: String, name: String) {
        viewModelScope.launch {
            connections.renameSharedPlaylist(playlistId, name)
            showNotice("Renamed shared playlist")
        }
    }

    fun deleteSharedPlaylist(playlistId: String) {
        viewModelScope.launch {
            connections.deleteSharedPlaylist(playlistId)
            showNotice("Deleted shared playlist")
        }
    }

    fun playSharedPlaylist(playlistId: String, startTrack: MusicTrack? = null, shuffled: Boolean = false) {
        val baseTracks = state.value.sharedPlaylists.firstOrNull { it.playlistId == playlistId }
            ?.tracks?.map { it.toMusicTrack() }.orEmpty()
        if (baseTracks.isEmpty()) return
        val ordered = if (shuffled) baseTracks.shuffled() else baseTracks
        val start = if (shuffled || startTrack == null) 0 else ordered.indexOfFirst { it.videoId == startTrack.videoId }.coerceAtLeast(0)
        val head = ordered[start]
        val rest = ordered.drop(start + 1)
        val taggedId = "shared:$playlistId"
        if (state.value.connection.paired) {
            play(head, playlistId = taggedId, autoSuggestUpNext = false)
            if (rest.isNotEmpty()) {
                viewModelScope.launch { connections.addQueueItems(rest.take(25)) }
            }
        } else {
            mutable.update { it.copy(queue = rest) }
            play(head, playlistId = taggedId, autoSuggestUpNext = false)
        }
    }

    fun queueSharedPlaylist(playlistId: String) {
        val tracks = state.value.sharedPlaylists.firstOrNull { it.playlistId == playlistId }
            ?.tracks?.map { it.toMusicTrack() }.orEmpty()
        if (tracks.isNotEmpty()) queueAllTracks(tracks)
    }

    fun openImportPlaylistSheet(prefill: String = "") {
        mutable.update {
            it.copy(
                showImportPlaylistSheet = true,
                importPrefillText = prefill,
                playlistImportError = null,
                playlistImportProgress = ""
            )
        }
    }

    fun dismissImportPlaylistSheet() {
        if (state.value.playlistImporting) return
        mutable.update {
            it.copy(
                showImportPlaylistSheet = false,
                importPrefillText = "",
                playlistImportError = null,
                playlistImportProgress = ""
            )
        }
    }

    fun importPlaylist(
        rawInput: String,
        customName: String = "",
        sharedWithPartner: Boolean = state.value.connection.paired,
        onImported: (id: String, isShared: Boolean) -> Unit = { _, _ -> }
    ) {
        if (state.value.playlistImporting) return
        mutable.update {
            it.copy(
                playlistImporting = true,
                playlistImportError = null,
                playlistImportProgress = "Reading playlist..."
            )
        }
        viewModelScope.launch {
            try {
                val (detectedTitle, tracks) = repository.importPlaylistFromInput(rawInput) { done, total, currentTitle ->
                    mutable.update { it.copy(playlistImportProgress = "Matching $done / $total · $currentTitle") }
                }
                val finalName = customName.trim().ifBlank { detectedTitle }.ifBlank { "Imported Playlist" }.take(48)
                val wantShared = sharedWithPartner && state.value.connection.paired
                if (wantShared) {
                    val createdId = connections.createSharedPlaylist(finalName, tracks)
                    if (createdId == null) error("Could not save shared playlist to Firebase.")
                    mutable.update {
                        it.copy(
                            playlistImporting = false,
                            playlistImportProgress = "",
                            playlistImportError = null,
                            showImportPlaylistSheet = false
                        )
                    }
                    showNotice("Added ${tracks.size} songs to Shared \"$finalName\"!")
                    onImported(createdId, true)
                } else {
                    val localId = UUID.randomUUID().toString()
                    getApplication<Application>().preferences.edit { prefs ->
                        val key = stringPreferencesKey("playlists")
                        var list = decodePlaylists(prefs[key], prefs[stringPreferencesKey("library")])
                        list = com.together.music.data.createPlaylist(list, localId, finalName.take(40), tracks.firstOrNull())
                        tracks.drop(1).forEach { extra -> list = addToPlaylist(list, localId, extra) }
                        prefs[key] = encodePlaylists(list)
                    }
                    mutable.update {
                        it.copy(
                            playlistImporting = false,
                            playlistImportProgress = "",
                            playlistImportError = null,
                            showImportPlaylistSheet = false
                        )
                    }
                    showNotice("Imported ${tracks.size} songs to \"$finalName\"!")
                    onImported(localId, false)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                mutable.update {
                    it.copy(
                        playlistImporting = false,
                        playlistImportProgress = "",
                        playlistImportError = e.message ?: "Could not import playlist."
                    )
                }
            }
        }
    }

    fun play(track: MusicTrack, playlistId: String? = null, autoSuggestUpNext: Boolean = true) {
        mutable.update {
            it.copy(
                current = track,
                playbackPlaylistId = playlistId,
                syncNotice = null,
                history = if (it.playbackPlaylistId == playlistId) it.history + listOfNotNull(it.current) else emptyList()
            )
        }
        PlaybackEngine.loadAndPlay(getApplication(), track)
        publishPlaybackState(track, isPlaying = true, positionMs = 0L)
        reportActivity("listening", title = track.title, videoId = track.videoId)
        if (state.value.connection.paired && state.value.connection.connectedUser?.online == true) {
            viewModelScope.launch { connections.incrementPairStats(addMinutes = 0L, addSongs = 1L) }
        }
        syncQueueAvailability()
        persistPlaybackCheckpoint(0f)
        if (autoSuggestUpNext && !state.value.connection.paired) {
            loadAutoUpNext(track, clearExisting = true)
        }
    }

    private fun loadAutoUpNext(seedTrack: MusicTrack, clearExisting: Boolean = false) {
        val snapshot = state.value
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            val exclude = buildSet {
                add(seedTrack.videoId)
                if (!clearExisting) snapshot.queue.forEach { add(it.videoId) }
                snapshot.history.takeLast(12).forEach { add(it.videoId) }
            }
            val affinity = snapshot.searchHistory.take(2)
            val suggestions = runCatching {
                repository.fetchUpNextRadio(seedTrack, excludeVideoIds = exclude, userAffinityQueries = affinity)
            }.getOrDefault(emptyList())
            if (suggestions.isEmpty() || state.value.current?.videoId != seedTrack.videoId) return@launch
            mutable.update { current ->
                val baseQueue = if (clearExisting) emptyList() else current.queue
                val seen = baseQueue.mapTo(HashSet()) { it.videoId }.apply { add(seedTrack.videoId) }
                val additions = suggestions.filter { seen.add(it.videoId) }.take(18)
                current.copy(queue = baseQueue + additions)
            }
            syncQueueAvailability()
            persistPlaybackCheckpoint()
        }
    }

    fun togglePlayPause() {
        val nextPlaying = !playback.value.isPlaying
        PlaybackEngine.togglePlayPause()
        val posSec = playback.value.positionSec
        persistPlaybackCheckpoint(posSec)
        state.value.current?.let { track ->
            val posMs = (posSec * 1000f).toLong()
            publishPlaybackState(track, isPlaying = nextPlaying, positionMs = posMs)
        }
    }

    fun seekTo(seconds: Float) {
        PlaybackEngine.seekTo(seconds)
        persistPlaybackCheckpoint(seconds)
        state.value.current?.let { track ->
            publishPlaybackState(track, isPlaying = playback.value.isPlaying, positionMs = (seconds * 1000f).toLong())
        }
    }

    fun toggleShuffle() {
        mutable.update { it.copy(shuffle = !it.shuffle) }
        syncQueueAvailability()
    }

    fun cycleRepeatMode() {
        mutable.update {
            val nextMode = when (it.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            it.copy(repeatMode = nextMode)
        }
        syncQueueAvailability()
    }

    fun addToQueue(track: MusicTrack) {
        if (state.value.current == null) {
            play(track)
            return
        }
        if (state.value.connection.paired) {
            viewModelScope.launch {
                connections.addQueueItem(track)
                showNotice("Added to shared queue")
            }
            return
        }
        mutable.update { current ->
            current.copy(queue = QueueMath.appendFifo(current.queue, track))
        }
        syncQueueAvailability()
        persistPlaybackCheckpoint()
        showNotice("Added to queue")
    }

    fun playNext(track: MusicTrack) {
        if (state.value.current == null) {
            play(track)
            return
        }
        if (state.value.connection.paired) {
            viewModelScope.launch {
                connections.addQueueItemFirst(track)
                showNotice("Playing next")
            }
            return
        }
        mutable.update { current ->
            current.copy(queue = QueueMath.insertNext(current.queue, track))
        }
        syncQueueAvailability()
        persistPlaybackCheckpoint()
        showNotice("Playing next")
    }

    fun moveQueueItemNext(itemIdOrVideoId: String) {
        if (state.value.connection.paired) {
            viewModelScope.launch {
                connections.moveQueueItemToFront(itemIdOrVideoId)
                showNotice("Moved to next")
            }
            return
        }
        mutable.update { current ->
            current.copy(queue = QueueMath.moveToFront(current.queue, itemIdOrVideoId))
        }
        syncQueueAvailability()
        persistPlaybackCheckpoint()
    }

    fun clearQueue() {
        if (state.value.connection.paired) {
            viewModelScope.launch {
                connections.clearQueue()
                showNotice("Shared queue cleared")
            }
            return
        }
        mutable.update { it.copy(queue = emptyList()) }
        syncQueueAvailability()
        persistPlaybackCheckpoint()
        showNotice("Queue cleared")
    }

    fun suggestUpNextToQueue() {
        val seed = state.value.current ?: return
        if (state.value.connection.paired) {
            viewModelScope.launch {
                val exclude = buildSet {
                    add(seed.videoId)
                    state.value.sharedQueue.forEach { add(it.videoId) }
                    state.value.history.takeLast(12).forEach { add(it.videoId) }
                }
                val suggestions = runCatching {
                    repository.fetchUpNextRadio(seed, excludeVideoIds = exclude, userAffinityQueries = state.value.searchHistory.take(2))
                }.getOrDefault(emptyList()).take(10)
                if (suggestions.isNotEmpty()) {
                    connections.addQueueItems(suggestions)
                    showNotice("Added ${suggestions.size} suggestions")
                } else {
                    showNotice("No fresh suggestions found right now")
                }
            }
        } else {
            loadAutoUpNext(seed, clearExisting = false)
            showNotice("Adding Up Next suggestions…")
        }
    }

    fun removeFromQueue(itemIdOrVideoId: String) {
        if (state.value.connection.paired) {
            viewModelScope.launch { connections.removeQueueItem(itemIdOrVideoId) }
            return
        }
        mutable.update { current ->
            current.copy(queue = current.queue.filterNot { it.videoId == itemIdOrVideoId })
        }
        syncQueueAvailability()
        persistPlaybackCheckpoint()
    }

    fun playQueuedLocal(index: Int) {
        var selected: MusicTrack? = null
        mutable.update { current ->
            if (index !in current.queue.indices) current
            else {
                val track = current.queue[index]
                selected = track
                val remaining = current.queue.filterIndexed { i, _ -> i != index }
                current.copy(
                    current = track,
                    queue = remaining,
                    history = current.history + listOfNotNull(current.current),
                    syncNotice = null
                )
            }
        }
        selected?.let { track ->
            PlaybackEngine.loadAndPlay(getApplication(), track)
            publishPlaybackState(track, isPlaying = true, positionMs = 0L)
            persistPlaybackCheckpoint(0f)
            if (!state.value.connection.paired && state.value.queue.size <= 2) {
                loadAutoUpNext(track, clearExisting = false)
            }
        }
        syncQueueAvailability()
    }

    fun playQueuedItem(item: SharedQueueItem) {
        val track = MusicTrack(item.videoId, item.title, item.channel, item.thumbnailUrl)
        mutable.update {
            it.copy(
                current = track,
                history = it.history + listOfNotNull(it.current),
                syncNotice = null
            )
        }
        PlaybackEngine.loadAndPlay(getApplication(), track)
        persistPlaybackCheckpoint(0f)
        val cmdId = UUID.randomUUID().toString()
        lastLocalCommandId = cmdId
        viewModelScope.launch {
            connections.playQueueItem(item, cmdId)
            if (state.value.connection.paired && state.value.connection.connectedUser?.online == true) {
                connections.incrementPairStats(addMinutes = 0L, addSongs = 1L)
            }
        }
        reportActivity("listening", title = track.title, videoId = track.videoId)
        syncQueueAvailability()
    }

    fun metadata(videoId: String, title: String, author: String) {
        var updatedTrack: MusicTrack? = null
        mutable.update { state ->
            val current = state.current
            if (current?.videoId == videoId && title.isNotBlank()) {
                val updated = current.copy(title = title, channel = author.ifBlank { current.channel })
                updatedTrack = updated
                state.copy(current = updated)
            } else state
        }
        updatedTrack?.let { PlaybackEngine.updateCurrentTrackMetadata(it) }
        if (title.isNotBlank() && state.value.library.any { it.videoId == videoId && (it.title != title || (author.isNotBlank() && it.channel != author)) }) {
            editPlaylists { playlists ->
                playlists.map { p ->
                    p.copy(tracks = p.tracks.map {
                        if (it.videoId == videoId) it.copy(title = title, channel = author.ifBlank { it.channel }) else it
                    })
                }
            }
        }
    }

    fun next() {
        val currentState = state.value
        if (currentState.connection.paired && currentState.sharedQueue.isNotEmpty()) {
            val picked = QueueMath.pickNextSharedItem(currentState.sharedQueue, currentState.shuffle)
            if (picked != null) {
                playQueuedItem(picked)
                return
            }
        }
        var nextTrack: MusicTrack? = null
        mutable.update { state ->
            if (!state.connection.paired && state.queue.isNotEmpty()) {
                val pickedIdx = QueueMath.pickNextLocalIndex(state.queue, state.shuffle) ?: 0
                val queued = state.queue[pickedIdx]
                val remaining = if (pickedIdx == 0) state.queue.drop(1) else state.queue.filterIndexed { i, _ -> i != pickedIdx }
                nextTrack = queued
                state.copy(
                    current = queued,
                    queue = remaining,
                    history = state.history + listOfNotNull(state.current)
                )
            } else {
                val candidate = when {
                    state.shuffle && state.playbackTracks.size > 1 ->
                        state.playbackTracks.filter { it.videoId != state.current?.videoId }.randomOrNull()
                    else -> nextLibraryTrack(state.playbackTracks, state.current?.videoId)
                        ?: if (state.repeatMode == RepeatMode.ALL && state.playbackTracks.isNotEmpty()) state.playbackTracks.first() else null
                }
                candidate?.let {
                    nextTrack = it
                    state.copy(current = it, history = state.history + listOfNotNull(state.current))
                } ?: state
            }
        }
        nextTrack?.let { track ->
            PlaybackEngine.loadAndPlay(getApplication(), track)
            publishPlaybackState(track, isPlaying = true, positionMs = 0L)
            persistPlaybackCheckpoint(0f)
            if (state.value.connection.paired && state.value.connection.connectedUser?.online == true) {
                viewModelScope.launch { connections.incrementPairStats(addMinutes = 0L, addSongs = 1L) }
            }
            if (!state.value.connection.paired && state.value.queue.size <= 2) {
                loadAutoUpNext(track, clearExisting = false)
            }
        }
        syncQueueAvailability()
    }

    fun previous() {
        var prevTrack: MusicTrack? = null
        mutable.update {
            if (it.history.isEmpty()) it
            else {
                prevTrack = it.history.last()
                it.copy(current = it.history.last(), history = it.history.dropLast(1))
            }
        }
        prevTrack?.let { track ->
            PlaybackEngine.loadAndPlay(getApplication(), track)
            publishPlaybackState(track, isPlaying = true, positionMs = 0L)
            persistPlaybackCheckpoint(0f)
        }
        syncQueueAvailability()
    }

    private fun syncQueueAvailability() {
        val snap = state.value
        PlaybackEngine.syncQueueState(snap.queue, snap.history, snap.repeatMode == RepeatMode.ONE)
        PlaybackEngine.updateQueueAvailability(hasNext = snap.hasNextTrack, hasPrevious = snap.history.isNotEmpty())
    }

    fun checkForAppUpdate(manual: Boolean = true) {
        val current = appUpdateMutable.value
        if (current.phase == UpdatePhase.DOWNLOADING) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            if (manual) {
                appUpdateMutable.update {
                    it.copy(phase = UpdatePhase.CHECKING, error = null, dismissed = false)
                }
            }
            try {
                val release = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                if (release != null) {
                    if (!manual) {
                        InviteNotifier.showAppUpdateNotification(getApplication(), release.versionName)
                    }
                    appUpdateMutable.update {
                        it.copy(
                            phase = UpdatePhase.AVAILABLE,
                            availableRelease = release,
                            error = null,
                            dismissed = false
                        )
                    }
                } else {
                    appUpdateMutable.update {
                        it.copy(
                            phase = if (manual) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE,
                            availableRelease = null,
                            error = null
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                appUpdateMutable.update {
                    if (manual) {
                        it.copy(
                            phase = UpdatePhase.ERROR,
                            error = e.message ?: "Could not check for updates."
                        )
                    } else {
                        it.copy(phase = UpdatePhase.IDLE)
                    }
                }
            }
        }
    }

    fun startAppUpdate(context: Context) {
        val release = appUpdateMutable.value.availableRelease ?: return
        if (appUpdateMutable.value.phase == UpdatePhase.DOWNLOADING) return
        val appCtx = context.applicationContext
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            appUpdateMutable.update {
                it.copy(
                    phase = UpdatePhase.DOWNLOADING,
                    progressPercent = 0,
                    downloadedBytes = 0L,
                    totalBytes = release.apkSizeBytes,
                    error = null,
                    dismissed = false
                )
            }
            try {
                val apkFile = AppUpdater.downloadUpdateApk(appCtx, release) { downloaded, total, percent ->
                    appUpdateMutable.update {
                        it.copy(
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            progressPercent = percent
                        )
                    }
                }
                installDownloadedUpdate(appCtx, apkFile)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                appUpdateMutable.update {
                    it.copy(
                        phase = UpdatePhase.ERROR,
                        error = e.message ?: "Failed to download update."
                    )
                }
            }
        }
    }

    fun installPendingUpdate(context: Context) {
        val path = appUpdateMutable.value.downloadedFilePath
        val file = path?.let(::File)
        if (file != null && AppUpdater.isValidApkFile(file)) {
            installDownloadedUpdate(context.applicationContext, file)
        } else {
            startAppUpdate(context)
        }
    }

    fun onAppResumedForUpdate(context: Context) {
        val snap = appUpdateMutable.value
        if (snap.phase == UpdatePhase.NEEDS_INSTALL_PERMISSION && AppUpdater.canRequestPackageInstalls(context)) {
            installPendingUpdate(context)
        }
    }

    fun dismissUpdatePrompt() {
        appUpdateMutable.update { it.copy(dismissed = true) }
    }

    private fun installDownloadedUpdate(context: Context, apkFile: File) {
        when (AppUpdater.launchApkInstaller(context, apkFile)) {
            InstallLaunchResult.LAUNCHED -> {
                appUpdateMutable.update {
                    it.copy(
                        phase = UpdatePhase.READY_TO_INSTALL,
                        downloadedFilePath = apkFile.absolutePath,
                        progressPercent = 100,
                        error = null
                    )
                }
            }
            InstallLaunchResult.NEEDS_PERMISSION -> {
                appUpdateMutable.update {
                    it.copy(
                        phase = UpdatePhase.NEEDS_INSTALL_PERMISSION,
                        downloadedFilePath = apkFile.absolutePath,
                        progressPercent = 100,
                        error = null,
                        dismissed = false
                    )
                }
            }
            InstallLaunchResult.INVALID_APK -> {
                appUpdateMutable.update {
                    it.copy(
                        phase = UpdatePhase.ERROR,
                        downloadedFilePath = null,
                        error = "Downloaded update file was incomplete. Try again."
                    )
                }
            }
        }
    }
}
