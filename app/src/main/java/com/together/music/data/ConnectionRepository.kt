package com.together.music.data

import android.content.Context
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import com.together.music.BuildConfig
import com.together.music.DuoInviteJobService
import com.together.music.TogetherWidgetProvider
import com.together.music.playback.AudioChannelMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class AvailableUser(
    val id: String,
    val nickname: String,
    val photoUrl: String = "",
    val online: Boolean = false,
    val lastSeenMs: Long = 0L
)

enum class PresenceStatus { DISCONNECTED, CONNECTING, CONNECTED }

data class SharedPlaybackRecord(
    val videoId: String = "",
    val title: String = "",
    val channel: String = "",
    val thumbnailUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val updatedAt: Long = 0L,
    val revision: Long = 0L,
    val updatedBy: String = "",
    val commandId: String = ""
)

data class SharedQueueItem(
    val itemId: String,
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String = "",
    val addedBy: String = "",
    val addedByName: String = "",
    val addedAt: Long = 0L
)

data class SessionInvite(
    val inviteId: String = "",
    val fromUid: String = "",
    val fromName: String = "",
    val status: String = "",
    val trackTitle: String = "",
    val updatedAt: Long = 0L
)

data class PartnerActivity(
    val status: String = "idle",
    val query: String = "",
    val title: String = "",
    val videoId: String = "",
    val updatedAt: Long = 0L
)

data class PairSessionState(
    val active: Boolean = false,
    val hostUid: String = "",
    val updatedAt: Long = 0L,
    val myChannel: AudioChannelMode? = null,
    val partnerChannel: AudioChannelMode? = null
)

data class ChatMessage(
    val msgId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val text: String = "",
    val trackVideoId: String = "",
    val trackTitle: String = "",
    val sentAt: Long = 0L
)

data class LiveReaction(
    val reactionId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val emoji: String = "",
    val trackVideoId: String = "",
    val sentAt: Long = 0L
)

data class SharedFavorite(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String = "",
    val durationText: String = "",
    val addedBy: String = "",
    val addedByName: String = "",
    val addedAt: Long = 0L
)

data class SharedPlaylistTrack(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String = "",
    val durationText: String = "",
    val durationSec: Int = 0,
    val addedBy: String = "",
    val addedByName: String = "",
    val addedAt: Long = 0L
) {
    fun toMusicTrack(): MusicTrack = MusicTrack(
        videoId = videoId,
        title = title,
        channel = channel,
        thumbnail = thumbnailUrl,
        durationSec = durationSec,
        durationText = durationText
    )
}

data class SharedPlaylist(
    val playlistId: String,
    val name: String,
    val createdBy: String = "",
    val createdByName: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val tracks: List<SharedPlaylistTrack> = emptyList()
) {
    fun toPlaylist(): Playlist = Playlist(
        id = playlistId,
        name = name,
        tracks = tracks.map { it.toMusicTrack() }
    )
}

data class PairListeningStats(
    val minutesTogether: Long = 0L,
    val songsTogether: Long = 0L,
    val updatedAt: Long = 0L
)

data class ConnectionState(
    val configured: Boolean = false,
    val authChecked: Boolean = false,
    val authUser: AuthUser? = null,
    val authBusy: Boolean = false,
    val verificationNotice: String? = null,
    val passwordResetNotice: String? = null,
    val presenceStatus: PresenceStatus = PresenceStatus.DISCONNECTED,
    val loading: Boolean = false,
    val profileLoaded: Boolean = false,
    val paired: Boolean = false,
    val pairId: String? = null,
    val waitingForPartner: Boolean = false,
    val pendingExpiresAtMs: Long = 0L,
    val pairingBusy: Boolean = false,
    val connectedUser: AvailableUser? = null,
    val error: String? = null
)

fun normalizePairingCode(raw: String): String? {
    val normalized = raw.trim().uppercase(Locale.ROOT)
    if (normalized.length !in 8..64) return null
    return if (normalized.all { it in 'A'..'Z' || it in '0'..'9' }) normalized else null
}

fun pairingCodeValidationError(raw: String): String? {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> "Enter a private code."
        trimmed.length < 8 -> "Code must be at least 8 characters."
        trimmed.length > 64 -> "Code must be 64 characters or fewer."
        !trimmed.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' } ->
            "Use letters and numbers only (no spaces or symbols)."
        else -> null
    }
}

fun hashPairingCode(normalizedCode: String): String {
    val bytes = MessageDigest.getInstance("SHA-256")
        .digest("together-pair-v1:$normalizedCode".toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

const val LOCKED_PAIRING_CODE_HASH =
    "37fe85742cdbe5549bee305486910955b5e815c6deb48cc2c16cf1d8988a0f34"

fun isAllowedPairingCodeHash(codeHash: String): Boolean =
    codeHash == LOCKED_PAIRING_CODE_HASH

interface ConnectionRepository {
    val state: StateFlow<ConnectionState>
    val serverTimeOffsetMs: StateFlow<Long>
    val sharedPlayback: StateFlow<SharedPlaybackRecord?>
    val sharedQueue: StateFlow<List<SharedQueueItem>>
    val sessionInvite: StateFlow<SessionInvite?>
    val pairSession: StateFlow<PairSessionState>
    val partnerActivity: StateFlow<PartnerActivity>
    val chatMessages: StateFlow<List<ChatMessage>>
    val liveReaction: StateFlow<LiveReaction?>
    val sharedFavorites: StateFlow<List<SharedFavorite>>
    val sharedPlaylists: StateFlow<List<SharedPlaylist>>
    val pairStats: StateFlow<PairListeningStats>

    suspend fun register(username: String, email: String, password: String, confirmPassword: String, avatarKey: String)
    suspend fun login(email: String, password: String)
    suspend fun sendPasswordReset(email: String)
    suspend fun resendVerificationEmail()
    suspend fun refreshAuthUser()
    suspend fun updateProfilePhoto(avatarKey: String)
    suspend fun signOut()

    suspend fun submitPairingCode(rawCode: String)
    suspend fun cancelPendingCode()
    suspend fun refresh()
    suspend fun unlinkPair()
    fun clearError()

    suspend fun publishPlayback(
        videoId: String,
        title: String,
        channel: String,
        thumbnailUrl: String,
        isPlaying: Boolean,
        positionMs: Long,
        commandId: String
    )

    suspend fun addQueueItem(track: MusicTrack)
    suspend fun addQueueItems(tracks: List<MusicTrack>)
    suspend fun addQueueItemFirst(track: MusicTrack)
    suspend fun moveQueueItemToFront(itemId: String)
    suspend fun removeQueueItem(itemId: String)
    suspend fun clearQueue()
    suspend fun playQueueItem(item: SharedQueueItem, commandId: String)
    suspend fun sendSessionInvite(trackTitle: String = "")
    suspend fun respondToInvite(accept: Boolean)
    suspend fun leaveSession()
    suspend fun publishChannelSplit(myChannel: AudioChannelMode, partnerChannel: AudioChannelMode? = null)
    suspend fun updateActivity(status: String, query: String = "", title: String = "", videoId: String = "")
    suspend fun sendChatMessage(text: String, track: MusicTrack? = null)
    suspend fun sendReaction(emoji: String, trackVideoId: String = "")
    suspend fun toggleSharedFavorite(track: MusicTrack): Boolean
    suspend fun createSharedPlaylist(name: String, initialTracks: List<MusicTrack> = emptyList()): String?
    suspend fun addTracksToSharedPlaylist(playlistId: String, tracks: List<MusicTrack>): Int
    suspend fun removeTrackFromSharedPlaylist(playlistId: String, videoId: String)
    suspend fun renameSharedPlaylist(playlistId: String, name: String)
    suspend fun deleteSharedPlaylist(playlistId: String)
    suspend fun incrementPairStats(addMinutes: Long, addSongs: Long)
}

fun friendlyConnectionError(err: Throwable?, fallback: String): String {
    val raw = err?.message.orEmpty().trim()
    if (raw.isEmpty()) return fallback
    val lower = raw.lowercase(Locale.ROOT)
    return when {
        "permission denied" in lower || "permission_denied" in lower ||
            "firebase" in lower || "database" in lower || "rules" in lower ||
            "google" in lower || "client is offline" in lower || "unavailable" in lower ->
            fallback
        else -> raw
    }
}

object TogetherConnectionHub {
    @Volatile private var instance: ConnectionRepository? = null

    fun get(context: Context): ConnectionRepository =
        instance ?: synchronized(this) {
            instance ?: (
                if (BuildConfig.FIREBASE_CONFIGURED) FirebaseConnectionRepository(context.applicationContext)
                else UnconfiguredConnectionRepository()
            ).also { instance = it }
        }
}

class UnconfiguredConnectionRepository : ConnectionRepository {
    private val mutable = MutableStateFlow(ConnectionState(authChecked = true, profileLoaded = true))
    override val state = mutable.asStateFlow()
    override val serverTimeOffsetMs = MutableStateFlow(0L).asStateFlow()
    override val sharedPlayback = MutableStateFlow<SharedPlaybackRecord?>(null).asStateFlow()
    override val sharedQueue = MutableStateFlow<List<SharedQueueItem>>(emptyList()).asStateFlow()
    override val sessionInvite = MutableStateFlow<SessionInvite?>(null).asStateFlow()
    override val pairSession = MutableStateFlow(PairSessionState()).asStateFlow()
    override val partnerActivity = MutableStateFlow(PartnerActivity()).asStateFlow()
    override val chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList()).asStateFlow()
    override val liveReaction = MutableStateFlow<LiveReaction?>(null).asStateFlow()
    override val sharedFavorites = MutableStateFlow<List<SharedFavorite>>(emptyList()).asStateFlow()
    override val sharedPlaylists = MutableStateFlow<List<SharedPlaylist>>(emptyList()).asStateFlow()
    override val pairStats = MutableStateFlow(PairListeningStats()).asStateFlow()

    override suspend fun register(username: String, email: String, password: String, confirmPassword: String, avatarKey: String) {
        mutable.update { it.copy(error = "Connection service is temporarily unavailable.") }
    }
    override suspend fun login(email: String, password: String) {
        mutable.update { it.copy(error = "Connection service is temporarily unavailable.") }
    }
    override suspend fun sendPasswordReset(email: String) {
        mutable.update { it.copy(error = "Connection service is temporarily unavailable.") }
    }
    override suspend fun resendVerificationEmail() = Unit
    override suspend fun refreshAuthUser() = Unit
    override suspend fun updateProfilePhoto(avatarKey: String) = Unit
    override suspend fun signOut() = Unit
    override suspend fun submitPairingCode(rawCode: String) {
        mutable.update { it.copy(error = "Connection service is temporarily unavailable.") }
    }
    override suspend fun cancelPendingCode() { mutable.update { it.copy(waitingForPartner = false) } }
    override suspend fun refresh() {
        mutable.update { it.copy(error = "Connection service is temporarily unavailable.") }
    }
    override suspend fun unlinkPair() = Unit
    override fun clearError() { mutable.update { it.copy(error = null) } }
    override suspend fun publishPlayback(
        videoId: String, title: String, channel: String, thumbnailUrl: String,
        isPlaying: Boolean, positionMs: Long, commandId: String
    ) = Unit
    override suspend fun addQueueItem(track: MusicTrack) = Unit
    override suspend fun addQueueItems(tracks: List<MusicTrack>) = Unit
    override suspend fun addQueueItemFirst(track: MusicTrack) = Unit
    override suspend fun moveQueueItemToFront(itemId: String) = Unit
    override suspend fun removeQueueItem(itemId: String) = Unit
    override suspend fun clearQueue() = Unit
    override suspend fun playQueueItem(item: SharedQueueItem, commandId: String) = Unit
    override suspend fun sendSessionInvite(trackTitle: String) = Unit
    override suspend fun respondToInvite(accept: Boolean) = Unit
    override suspend fun leaveSession() = Unit
    override suspend fun publishChannelSplit(myChannel: AudioChannelMode, partnerChannel: AudioChannelMode?) = Unit
    override suspend fun updateActivity(status: String, query: String, title: String, videoId: String) = Unit
    override suspend fun sendChatMessage(text: String, track: MusicTrack?) = Unit
    override suspend fun sendReaction(emoji: String, trackVideoId: String) = Unit
    override suspend fun toggleSharedFavorite(track: MusicTrack): Boolean = false
    override suspend fun createSharedPlaylist(name: String, initialTracks: List<MusicTrack>): String? = null
    override suspend fun addTracksToSharedPlaylist(playlistId: String, tracks: List<MusicTrack>): Int = 0
    override suspend fun removeTrackFromSharedPlaylist(playlistId: String, videoId: String) = Unit
    override suspend fun renameSharedPlaylist(playlistId: String, name: String) = Unit
    override suspend fun deleteSharedPlaylist(playlistId: String) = Unit
    override suspend fun incrementPairStats(addMinutes: Long, addSongs: Long) = Unit
}

class FirebaseConnectionRepository(private val appContext: Context) : ConnectionRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val authHelper = FirebaseAuthHelper(appContext)
    private val database: FirebaseDatabase? = if (BuildConfig.FIREBASE_CONFIGURED) {
        runCatching { FirebaseDatabase.getInstance() }.getOrNull()
    } else null

    private val failedAttemptTimestamps = mutableListOf<Long>()
    private val sessionCache by lazy {
        appContext.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(
        ConnectionState(
            configured = BuildConfig.FIREBASE_CONFIGURED,
            authChecked = false,
            authUser = authHelper.currentUser()
        )
    )
    override val state = _state.asStateFlow()

    private val _serverTimeOffsetMs = MutableStateFlow(0L)
    override val serverTimeOffsetMs = _serverTimeOffsetMs.asStateFlow()

    private val _sharedPlayback = MutableStateFlow<SharedPlaybackRecord?>(null)
    override val sharedPlayback = _sharedPlayback.asStateFlow()

    private val _sharedQueue = MutableStateFlow<List<SharedQueueItem>>(emptyList())
    override val sharedQueue = _sharedQueue.asStateFlow()

    private val _sessionInvite = MutableStateFlow<SessionInvite?>(null)
    override val sessionInvite = _sessionInvite.asStateFlow()

    private val _pairSession = MutableStateFlow(PairSessionState())
    override val pairSession = _pairSession.asStateFlow()

    private val _partnerActivity = MutableStateFlow(PartnerActivity())
    override val partnerActivity = _partnerActivity.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val chatMessages = _chatMessages.asStateFlow()

    private val _liveReaction = MutableStateFlow<LiveReaction?>(null)
    override val liveReaction = _liveReaction.asStateFlow()

    private val _sharedFavorites = MutableStateFlow<List<SharedFavorite>>(emptyList())
    override val sharedFavorites = _sharedFavorites.asStateFlow()

    private val _sharedPlaylists = MutableStateFlow<List<SharedPlaylist>>(emptyList())
    override val sharedPlaylists = _sharedPlaylists.asStateFlow()

    private val _pairStats = MutableStateFlow(PairListeningStats())
    override val pairStats = _pairStats.asStateFlow()

    private var activeUid: String? = null
    private var activePairId: String? = null
    private var activePartnerUid: String? = null
    private var activePendingHash: String? = null

    private var connectedListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var offsetListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var selfUserListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var pendingCodeListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var pairMembersListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var partnerListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var partnerActivityListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var playbackListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var queueListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var inviteListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var sessionListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var chatListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var reactionListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var favoritesListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var playlistsListener: Pair<DatabaseReference, ValueEventListener>? = null
    private var statsListener: Pair<DatabaseReference, ValueEventListener>? = null

    init {
        scope.launch {
            authHelper.observeAuthUser().collect { user ->
                handleAuthUserChanged(user)
            }
        }
    }

    private fun handleAuthUserChanged(user: AuthUser?) {
        if (user == null) {
            detachAllListeners()
            activeUid = null
            activePairId = null
            activePartnerUid = null
            _sharedPlayback.value = null
            _sharedQueue.value = emptyList()
            _sharedFavorites.value = emptyList()
            _sharedPlaylists.value = emptyList()
            _state.update {
                ConnectionState(
                    configured = BuildConfig.FIREBASE_CONFIGURED,
                    authChecked = true,
                    authUser = null,
                    profileLoaded = true,
                    presenceStatus = PresenceStatus.DISCONNECTED
                )
            }
            return
        }

        if (activeUid != user.uid) {
            detachAllListeners()
            activeUid = user.uid
            activePairId = null
            activePartnerUid = null
            val cachedLoaded = sessionCache.getBoolean("loaded_${user.uid}", false)
            val cachedPairId = sessionCache.getString("pair_${user.uid}", null)?.takeIf { it.isNotBlank() }
            val cachedPartnerUid = sessionCache.getString("partner_uid_${user.uid}", null)?.takeIf { it.isNotBlank() }
            val cachedPartnerName = sessionCache.getString("partner_name_${user.uid}", null)?.takeIf { it.isNotBlank() }
            val cachedPartnerPhoto = sessionCache.getString("partner_photo_${user.uid}", null).orEmpty()
            val cachedPartner = if (cachedPartnerUid != null && cachedPartnerName != null) {
                AvailableUser(
                    id = cachedPartnerUid,
                    nickname = cachedPartnerName,
                    photoUrl = cachedPartnerPhoto,
                    online = false,
                    lastSeenMs = 0L
                )
            } else null
            _state.update {
                it.copy(
                    configured = BuildConfig.FIREBASE_CONFIGURED,
                    authChecked = true,
                    authUser = user,
                    profileLoaded = cachedLoaded,
                    connectedUser = cachedPartner ?: it.connectedUser,
                    presenceStatus = PresenceStatus.CONNECTING,
                    error = null
                )
            }
            if (cachedPairId != null) {
                switchActivePair(cachedPairId)
            }
            if (!cachedLoaded) {
                scope.launch {
                    kotlinx.coroutines.delay(300L)
                    if (activeUid == user.uid && !_state.value.profileLoaded) {
                        _state.update { it.copy(profileLoaded = true) }
                    }
                }
            }
            attachUserAndPresence(user)
        } else {
            _state.update { it.copy(authChecked = true, authUser = user) }
        }
    }

    private fun attachUserAndPresence(user: AuthUser) {
        val db = database ?: return
        val userRef = db.getReference("users").child(user.uid)

        userRef.child("displayName").setValue(user.displayName.take(60))
        userRef.child("photoUrl").setValue(user.photoUrl.take(512))

        val offsetRef = db.getReference(".info/serverTimeOffset")
        val offsetVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                _serverTimeOffsetMs.value = snapshot.getValue(Long::class.java) ?: 0L
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        offsetRef.addValueEventListener(offsetVal)
        offsetListener = offsetRef to offsetVal

        val connRef = db.getReference(".info/connected")
        val connVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) == true
                if (connected) {
                    userRef.child("online").onDisconnect().setValue(false)
                    userRef.child("lastSeen").onDisconnect().setValue(ServerValue.TIMESTAMP)
                    userRef.child("online").setValue(true)
                    userRef.child("lastSeen").setValue(ServerValue.TIMESTAMP)
                    _state.update { it.copy(presenceStatus = PresenceStatus.CONNECTED, error = null) }
                } else {
                    _state.update { it.copy(presenceStatus = PresenceStatus.CONNECTING) }
                }
            }
            override fun onCancelled(error: DatabaseError) {
                _state.update { it.copy(presenceStatus = PresenceStatus.DISCONNECTED, error = error.message) }
            }
        }
        connRef.addValueEventListener(connVal)
        connectedListener = connRef to connVal

        val selfVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val pairId = snapshot.child("pairId").getValue(String::class.java)?.takeIf { it.isNotBlank() }
                val pendingHash = snapshot.child("pendingCodeHash").getValue(String::class.java)?.takeIf { it.isNotBlank() }
                activeUid?.let { uid ->
                    sessionCache.edit().apply {
                        putBoolean("loaded_$uid", true)
                        if (pairId != null) {
                            putString("pair_$uid", pairId)
                        } else {
                            remove("pair_$uid")
                            remove("partner_uid_$uid")
                            remove("partner_name_$uid")
                            remove("partner_photo_$uid")
                        }
                    }.apply()
                }
                _state.update {
                    it.copy(
                        profileLoaded = true,
                        waitingForPartner = pairId == null && pendingHash != null
                    )
                }
                if (pairId == null) {
                    attachPendingCodeWatcher(pendingHash)
                } else {
                    attachPendingCodeWatcher(null)
                }
                if (pairId != activePairId) {
                    switchActivePair(pairId)
                }
            }
            override fun onCancelled(error: DatabaseError) {
                _state.update { it.copy(profileLoaded = true, error = error.message) }
            }
        }
        userRef.addValueEventListener(selfVal)
        selfUserListener = userRef to selfVal
    }

    private fun switchActivePair(pairId: String?) {
        detachPairListeners()
        activePairId = pairId
        activePartnerUid = null
        _sharedPlayback.value = null
        _sharedQueue.value = emptyList()
        _sessionInvite.value = null
        _pairSession.value = PairSessionState()
        _partnerActivity.value = PartnerActivity()
        _chatMessages.value = emptyList()
        _liveReaction.value = null
        _sharedFavorites.value = emptyList()
        _sharedPlaylists.value = emptyList()
        _pairStats.value = PairListeningStats()

        if (pairId == null) {
            DuoInviteJobService.cancel(appContext)
            _state.update {
                it.copy(paired = false, pairId = null, connectedUser = null)
            }
            return
        }

        DuoInviteJobService.schedule(appContext)
        _state.update {
            it.copy(
                paired = true,
                pairId = pairId,
                waitingForPartner = false,
                pendingExpiresAtMs = 0L,
                loading = true
            )
        }

        val db = database ?: return
        val myUid = activeUid ?: return
        val membersRef = db.getReference("pairs").child(pairId).child("members")
        val membersVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val partnerUid = snapshot.children
                    .firstOrNull { it.key != myUid && it.getValue(Boolean::class.java) == true }
                    ?.key
                if (partnerUid != null && partnerUid != activePartnerUid) {
                    attachPartnerProfile(partnerUid)
                } else if (partnerUid == null) {
                    _state.update { it.copy(loading = false, connectedUser = null) }
                }
            }
            override fun onCancelled(error: DatabaseError) {
                _state.update { it.copy(loading = false, error = friendlyConnectionError(error.toException(), "Could not reach your partner connection.")) }
            }
        }
        membersRef.addValueEventListener(membersVal)
        pairMembersListener = membersRef to membersVal

        val playbackRef = db.getReference("pairs").child(pairId).child("playback")
        val playbackVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    _sharedPlayback.value = null
                    return
                }
                val videoId = snapshot.child("videoId").getValue(String::class.java).orEmpty()
                if (videoId.isBlank()) return
                _sharedPlayback.value = SharedPlaybackRecord(
                    videoId = videoId,
                    title = snapshot.child("title").getValue(String::class.java).orEmpty(),
                    channel = snapshot.child("channel").getValue(String::class.java).orEmpty(),
                    thumbnailUrl = snapshot.child("thumbnailUrl").getValue(String::class.java).orEmpty(),
                    isPlaying = snapshot.child("isPlaying").getValue(Boolean::class.java) ?: false,
                    positionMs = snapshot.child("positionMs").getValue(Long::class.java) ?: 0L,
                    updatedAt = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L,
                    revision = snapshot.child("revision").getValue(Long::class.java) ?: 0L,
                    updatedBy = snapshot.child("updatedBy").getValue(String::class.java).orEmpty(),
                    commandId = snapshot.child("commandId").getValue(String::class.java).orEmpty()
                )
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        playbackRef.addValueEventListener(playbackVal)
        playbackListener = playbackRef to playbackVal

        val queueRef = db.getReference("pairs").child(pairId).child("queue")
        val queueVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val items = snapshot.children.mapNotNull { child ->
                    val itemId = child.child("itemId").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                    val videoId = child.child("videoId").getValue(String::class.java).orEmpty()
                    if (videoId.isBlank()) return@mapNotNull null
                    SharedQueueItem(
                        itemId = itemId,
                        videoId = videoId,
                        title = child.child("title").getValue(String::class.java).orEmpty(),
                        channel = child.child("channel").getValue(String::class.java).orEmpty(),
                        thumbnailUrl = child.child("thumbnailUrl").getValue(String::class.java).orEmpty(),
                        addedBy = child.child("addedBy").getValue(String::class.java).orEmpty(),
                        addedByName = child.child("addedByName").getValue(String::class.java).orEmpty(),
                        addedAt = child.child("addedAt").getValue(Long::class.java) ?: 0L
                    )
                }.sortedWith(compareBy<SharedQueueItem>({ it.addedAt }, { it.itemId }))
                _sharedQueue.value = items
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        queueRef.addValueEventListener(queueVal)
        queueListener = queueRef to queueVal

        val inviteRef = db.getReference("pairs").child(pairId).child("invite")
        val inviteVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    _sessionInvite.value = null
                    return
                }
                val inviteId = snapshot.child("inviteId").getValue(String::class.java).orEmpty()
                val fromUid = snapshot.child("fromUid").getValue(String::class.java).orEmpty()
                val fromName = snapshot.child("fromName").getValue(String::class.java).orEmpty()
                val status = snapshot.child("status").getValue(String::class.java).orEmpty()
                val trackTitle = snapshot.child("trackTitle").getValue(String::class.java).orEmpty()
                val updatedAt = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L
                _sessionInvite.value = if (inviteId.isBlank() || status.isBlank()) null else {
                    SessionInvite(inviteId, fromUid, fromName, status, trackTitle, updatedAt)
                }
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        inviteRef.addValueEventListener(inviteVal)
        inviteListener = inviteRef to inviteVal

        val sessionRef = db.getReference("pairs").child(pairId).child("session")
        val sessionVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    _pairSession.value = PairSessionState()
                    return
                }
                val active = snapshot.child("active").getValue(Boolean::class.java) == true
                val hostUid = snapshot.child("hostUid").getValue(String::class.java).orEmpty()
                val updatedAt = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L
                val channelsSnap = snapshot.child("channels")
                val myCh = activeUid?.let { uid ->
                    channelsSnap.child(uid).getValue(String::class.java)?.let { AudioChannelMode.fromId(it) }
                }
                val partnerCh = channelsSnap.children
                    .firstOrNull { it.key != activeUid }
                    ?.getValue(String::class.java)
                    ?.let { AudioChannelMode.fromId(it) }
                _pairSession.value = PairSessionState(
                    active = active,
                    hostUid = hostUid,
                    updatedAt = updatedAt,
                    myChannel = myCh,
                    partnerChannel = partnerCh
                )
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        sessionRef.addValueEventListener(sessionVal)
        sessionListener = sessionRef to sessionVal

        val chatRef = db.getReference("pairs").child(pairId).child("chat")
        val chatQuery = chatRef.orderByChild("sentAt").limitToLast(60)
        val chatVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { child ->
                    val msgId = child.child("msgId").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                    val senderUid = child.child("senderUid").getValue(String::class.java).orEmpty()
                    val senderName = child.child("senderName").getValue(String::class.java).orEmpty()
                    val text = child.child("text").getValue(String::class.java).orEmpty()
                    if (text.isBlank()) return@mapNotNull null
                    ChatMessage(
                        msgId = msgId,
                        senderUid = senderUid,
                        senderName = senderName,
                        text = text,
                        trackVideoId = child.child("trackVideoId").getValue(String::class.java).orEmpty(),
                        trackTitle = child.child("trackTitle").getValue(String::class.java).orEmpty(),
                        sentAt = child.child("sentAt").getValue(Long::class.java) ?: 0L
                    )
                }.sortedBy { it.sentAt }
                _chatMessages.value = list
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        chatQuery.addValueEventListener(chatVal)
        chatListener = chatRef to chatVal

        val reactionRef = db.getReference("pairs").child(pairId).child("reaction")
        val reactionVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    _liveReaction.value = null
                    return
                }
                val id = snapshot.child("reactionId").getValue(String::class.java).orEmpty()
                val emoji = snapshot.child("emoji").getValue(String::class.java).orEmpty()
                if (id.isBlank() || emoji.isBlank()) return
                _liveReaction.value = LiveReaction(
                    reactionId = id,
                    senderUid = snapshot.child("senderUid").getValue(String::class.java).orEmpty(),
                    senderName = snapshot.child("senderName").getValue(String::class.java).orEmpty(),
                    emoji = emoji,
                    trackVideoId = snapshot.child("trackVideoId").getValue(String::class.java).orEmpty(),
                    sentAt = snapshot.child("sentAt").getValue(Long::class.java) ?: 0L
                )
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        reactionRef.addValueEventListener(reactionVal)
        reactionListener = reactionRef to reactionVal

        val favRef = db.getReference("pairs").child(pairId).child("favorites")
        val favVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val items = snapshot.children.mapNotNull { child ->
                    val videoId = child.child("videoId").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                    val title = child.child("title").getValue(String::class.java).orEmpty()
                    if (videoId.length != 11 || title.isBlank()) return@mapNotNull null
                    SharedFavorite(
                        videoId = videoId,
                        title = title,
                        channel = child.child("channel").getValue(String::class.java).orEmpty(),
                        thumbnailUrl = child.child("thumbnailUrl").getValue(String::class.java).orEmpty(),
                        durationText = child.child("durationText").getValue(String::class.java).orEmpty(),
                        addedBy = child.child("addedBy").getValue(String::class.java).orEmpty(),
                        addedByName = child.child("addedByName").getValue(String::class.java).orEmpty(),
                        addedAt = child.child("addedAt").getValue(Long::class.java) ?: 0L
                    )
                }.sortedByDescending { it.addedAt }
                _sharedFavorites.value = items
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        favRef.addValueEventListener(favVal)
        favoritesListener = favRef to favVal

        val playlistsRef = db.getReference("pairs").child(pairId).child("playlists")
        val playlistsVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val lists = snapshot.children.mapNotNull { pl ->
                    val playlistId = pl.child("playlistId").getValue(String::class.java) ?: pl.key ?: return@mapNotNull null
                    val name = pl.child("name").getValue(String::class.java).orEmpty().trim()
                    if (name.isBlank()) return@mapNotNull null
                    val trackItems = pl.child("tracks").children.mapNotNull { tr ->
                        val videoId = tr.child("videoId").getValue(String::class.java) ?: tr.key ?: return@mapNotNull null
                        val title = tr.child("title").getValue(String::class.java).orEmpty()
                        if (videoId.length != 11 || title.isBlank()) return@mapNotNull null
                        SharedPlaylistTrack(
                            videoId = videoId,
                            title = title,
                            channel = tr.child("channel").getValue(String::class.java).orEmpty(),
                            thumbnailUrl = tr.child("thumbnailUrl").getValue(String::class.java).orEmpty(),
                            durationText = tr.child("durationText").getValue(String::class.java).orEmpty(),
                            durationSec = (tr.child("durationSec").getValue(Long::class.java) ?: 0L).toInt(),
                            addedBy = tr.child("addedBy").getValue(String::class.java).orEmpty(),
                            addedByName = tr.child("addedByName").getValue(String::class.java).orEmpty(),
                            addedAt = tr.child("addedAt").getValue(Long::class.java) ?: 0L
                        )
                    }.sortedBy { it.addedAt }
                    SharedPlaylist(
                        playlistId = playlistId,
                        name = name,
                        createdBy = pl.child("createdBy").getValue(String::class.java).orEmpty(),
                        createdByName = pl.child("createdByName").getValue(String::class.java).orEmpty(),
                        createdAt = pl.child("createdAt").getValue(Long::class.java) ?: 0L,
                        updatedAt = pl.child("updatedAt").getValue(Long::class.java) ?: 0L,
                        tracks = trackItems
                    )
                }.sortedByDescending { it.updatedAt.coerceAtLeast(it.createdAt) }
                _sharedPlaylists.value = lists
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        playlistsRef.addValueEventListener(playlistsVal)
        playlistsListener = playlistsRef to playlistsVal

        val statsRef = db.getReference("pairs").child(pairId).child("stats")
        val statsVal = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    _pairStats.value = PairListeningStats()
                    return
                }
                _pairStats.value = PairListeningStats(
                    minutesTogether = snapshot.child("minutesTogether").getValue(Long::class.java) ?: 0L,
                    songsTogether = snapshot.child("songsTogether").getValue(Long::class.java) ?: 0L,
                    updatedAt = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L
                )
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        statsRef.addValueEventListener(statsVal)
        statsListener = statsRef to statsVal
    }

    private fun attachPartnerProfile(partnerUid: String) {
        partnerListener?.let { (ref, listener) -> ref.removeEventListener(listener) }
        partnerActivityListener?.let { (ref, listener) -> ref.removeEventListener(listener) }
        activePartnerUid = partnerUid
        val db = database ?: return
        activePairId?.let { pairId ->
            val actRef = db.getReference("pairs").child(pairId).child("activity").child(partnerUid)
            val actListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists()) {
                        _partnerActivity.value = PartnerActivity()
                        return
                    }
                    _partnerActivity.value = PartnerActivity(
                        status = snapshot.child("status").getValue(String::class.java).orEmpty().ifBlank { "idle" },
                        query = snapshot.child("query").getValue(String::class.java).orEmpty(),
                        title = snapshot.child("title").getValue(String::class.java).orEmpty(),
                        videoId = snapshot.child("videoId").getValue(String::class.java).orEmpty(),
                        updatedAt = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L
                    )
                }
                override fun onCancelled(error: DatabaseError) = Unit
            }
            actRef.addValueEventListener(actListener)
            partnerActivityListener = actRef to actListener
        }
        val partnerRef = db.getReference("users").child(partnerUid)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val profile = AvailableUser(
                    id = partnerUid,
                    nickname = snapshot.child("displayName").getValue(String::class.java) ?: "Partner",
                    photoUrl = snapshot.child("photoUrl").getValue(String::class.java).orEmpty(),
                    online = snapshot.child("online").getValue(Boolean::class.java) == true,
                    lastSeenMs = snapshot.child("lastSeen").getValue(Long::class.java) ?: 0L
                )
                activeUid?.let { uid ->
                    sessionCache.edit()
                        .putString("partner_uid_$uid", partnerUid)
                        .putString("partner_name_$uid", profile.nickname)
                        .putString("partner_photo_$uid", profile.photoUrl)
                        .apply()
                }
                _state.update { it.copy(loading = false, connectedUser = profile, error = null) }
                TogetherWidgetProvider.refresh(appContext)
            }
            override fun onCancelled(error: DatabaseError) {
                _state.update { it.copy(loading = false, error = friendlyConnectionError(error.toException(), "Could not load partner profile.")) }
            }
        }
        partnerRef.addValueEventListener(listener)
        partnerListener = partnerRef to listener
    }

    override suspend fun register(
        username: String,
        email: String,
        password: String,
        confirmPassword: String,
        avatarKey: String
    ) {
        _state.update { it.copy(authBusy = true, error = null, verificationNotice = null, passwordResetNotice = null) }
        try {
            val user = authHelper.register(username, email, password, confirmPassword, avatarKey)
            val db = database
            if (db != null) {
                val userRef = db.getReference("users").child(user.uid)
                runCatching {
                    userRef.child("displayName").setValue(user.displayName.take(60)).await()
                    userRef.child("photoUrl").setValue(user.photoUrl.take(512)).await()
                }
            }
            _state.update {
                it.copy(
                    authBusy = false,
                    authUser = user,
                    verificationNotice = "Verification email sent to ${user.email}."
                )
            }
        } catch (e: Exception) {
            _state.update { it.copy(authBusy = false, error = e.message ?: "Registration failed.") }
        }
    }

    override suspend fun login(email: String, password: String) {
        _state.update { it.copy(authBusy = true, error = null, passwordResetNotice = null) }
        try {
            val user = authHelper.login(email, password)
            _state.update { it.copy(authBusy = false, authUser = user, error = null) }
        } catch (e: Exception) {
            _state.update { it.copy(authBusy = false, error = e.message ?: "Sign-in failed.") }
        }
    }

    override suspend fun sendPasswordReset(email: String) {
        _state.update { it.copy(authBusy = true, error = null, passwordResetNotice = null) }
        try {
            authHelper.sendPasswordReset(email)
            _state.update {
                it.copy(authBusy = false, passwordResetNotice = "Password reset email sent to ${email.trim()}.")
            }
        } catch (e: Exception) {
            _state.update { it.copy(authBusy = false, error = e.message ?: "Could not send password reset email.") }
        }
    }

    override suspend fun resendVerificationEmail() {
        _state.update { it.copy(authBusy = true, error = null) }
        try {
            authHelper.sendVerificationEmail()
            _state.update {
                it.copy(authBusy = false, verificationNotice = "Verification email sent. Check your inbox.")
            }
        } catch (e: Exception) {
            _state.update { it.copy(authBusy = false, error = e.message ?: "Could not send verification email.") }
        }
    }

    override suspend fun refreshAuthUser() {
        _state.update { it.copy(authBusy = true, error = null) }
        try {
            val reloaded = authHelper.reloadUser()
            _state.update {
                it.copy(
                    authBusy = false,
                    authUser = reloaded,
                    verificationNotice = if (reloaded?.emailVerified == true) "Email verified." else it.verificationNotice
                )
            }
        } catch (e: Exception) {
            _state.update { it.copy(authBusy = false, error = e.message ?: "Could not refresh profile.") }
        }
    }

    override suspend fun updateProfilePhoto(avatarKey: String) {
        val db = database
        _state.update { it.copy(authBusy = true, error = null) }
        try {
            val updated = authHelper.updateProfilePhoto(avatarKey)
            if (db != null) {
                db.getReference("users").child(updated.uid).child("photoUrl").setValue(updated.photoUrl.take(512)).await()
            }
            _state.update { it.copy(authBusy = false, authUser = updated) }
        } catch (e: Exception) {
            _state.update { it.copy(authBusy = false, error = e.message ?: "Could not update avatar.") }
        }
    }

    override suspend fun signOut() {
        val uid = activeUid
        val db = database
        sessionCache.edit().clear().apply()
        authHelper.signOut {
            if (uid != null && db != null) {
                val userRef = db.getReference("users").child(uid)
                userRef.child("online").setValue(false).await()
                userRef.child("lastSeen").setValue(ServerValue.TIMESTAMP).await()
            }
        }
    }

    override suspend fun submitPairingCode(rawCode: String) {
        pairingCodeValidationError(rawCode)?.let { msg ->
            _state.update { it.copy(error = msg) }
            return
        }
        val normalized = normalizePairingCode(rawCode) ?: return
        val codeHash = hashPairingCode(normalized)
        val uid = activeUid ?: return
        val db = database ?: return

        val nowLocal = System.currentTimeMillis()
        failedAttemptTimestamps.removeAll { it < nowLocal - 15 * 60 * 1000L }
        if (failedAttemptTimestamps.size >= 5) {
            _state.update { it.copy(error = "Too many pairing attempts. Wait 15 minutes before trying again.") }
            return
        }
        if (!isAllowedPairingCodeHash(codeHash)) {
            failedAttemptTimestamps += nowLocal
            _state.update { it.copy(error = "Invalid private code. Only the authorized code can be used.") }
            return
        }

        _state.update { it.copy(pairingBusy = true, error = null) }
        try {
            val userSnap = db.getReference("users").child(uid).get().await()
            val existingPair = userSnap.child("pairId").getValue(String::class.java)?.takeIf { it.isNotBlank() }
            if (existingPair != null) {
                switchActivePair(existingPair)
                _state.update { it.copy(pairingBusy = false, error = "This account is already paired. Unlink before entering a new code.") }
                return
            }

            val previousPending = activePendingHash
                ?: userSnap.child("pendingCodeHash").getValue(String::class.java)?.takeIf { it.isNotBlank() }
            val serverNow = System.currentTimeMillis() + _serverTimeOffsetMs.value
            val expiresAt = serverNow + 25 * 60 * 1000L
            val generatedPairId = "pair_" + UUID.randomUUID().toString().replace("-", "").take(24)

            val existingCodeSnap = db.getReference("pairingCodes").child(codeHash).get().await()
            val preStatus = existingCodeSnap.child("status").getValue(String::class.java)
            val preFirstUid = existingCodeSnap.child("firstUid").getValue(String::class.java).orEmpty()
            val preSecondUid = existingCodeSnap.child("secondUid").getValue(String::class.java).orEmpty()
            val prePairId = existingCodeSnap.child("pairId").getValue(String::class.java).orEmpty()

            var abortReason: String? = null
            var waitingSelf = false
            var resumedPairData: Triple<String, String, String>? = null
            val txDeferred = CompletableDeferred<DataSnapshot?>()

            if (preStatus == "paired") {
                if (preFirstUid == uid || preSecondUid == uid) {
                    resumedPairData = Triple(prePairId, preFirstUid, preSecondUid)
                    txDeferred.complete(existingCodeSnap)
                } else {
                    error("This code has already been used.")
                }
            } else {
                db.getReference("pairingCodes").child(codeHash).runTransaction(object : Transaction.Handler {
                    override fun doTransaction(currentData: MutableData): Transaction.Result {
                        val status = currentData.child("status").getValue(String::class.java)
                        val firstUid = currentData.child("firstUid").getValue(String::class.java)
                        val secondUid = currentData.child("secondUid").getValue(String::class.java)
                        val curPairId = currentData.child("pairId").getValue(String::class.java).orEmpty()
                        val currentExpires = currentData.child("expiresAt").getValue(Long::class.java) ?: 0L

                        if (status == "paired") {
                            if (firstUid == uid || secondUid == uid) {
                                resumedPairData = Triple(curPairId, firstUid.orEmpty(), secondUid.orEmpty())
                                abortReason = null
                                return Transaction.abort()
                            }
                            abortReason = "This code has already been used."
                            return Transaction.abort()
                        }

                        if (status == "pending" && currentExpires >= serverNow) {
                            if (firstUid == uid) {
                                waitingSelf = true
                                abortReason = null
                                return Transaction.abort()
                            }
                            currentData.value = mapOf(
                                "status" to "paired",
                                "firstUid" to firstUid,
                                "secondUid" to uid,
                                "pairId" to generatedPairId,
                                "completedAt" to ServerValue.TIMESTAMP
                            )
                            waitingSelf = false
                            abortReason = null
                            return Transaction.success(currentData)
                        }

                        currentData.value = mapOf(
                            "status" to "pending",
                            "firstUid" to uid,
                            "createdAt" to ServerValue.TIMESTAMP,
                            "expiresAt" to expiresAt
                        )
                        waitingSelf = true
                        abortReason = null
                        return Transaction.success(currentData)
                    }

                    override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                        when {
                            resumedPairData != null || waitingSelf -> txDeferred.complete(currentData)
                            abortReason != null -> txDeferred.completeExceptionally(IllegalStateException(abortReason))
                            error != null -> txDeferred.completeExceptionally(error.toException())
                            !committed -> txDeferred.completeExceptionally(IllegalStateException("Could not claim that code. Please try again."))
                            else -> txDeferred.complete(currentData)
                        }
                    }
                })
            }

            val finalSnap = txDeferred.await()
            val finalStatus = if (resumedPairData != null) "paired" else finalSnap?.child("status")?.getValue(String::class.java)

            if (finalStatus == "pending" || waitingSelf) {
                if (previousPending != null && previousPending != codeHash) {
                    runCatching { db.getReference("pairingCodes").child(previousPending).removeValue().await() }
                }
                db.getReference("users").child(uid).child("pendingCodeHash").setValue(codeHash).await()
                val pendingExp = finalSnap?.child("expiresAt")?.getValue(Long::class.java) ?: expiresAt
                attachPendingCodeWatcher(codeHash)
                _state.update {
                    it.copy(
                        pairingBusy = false,
                        waitingForPartner = true,
                        pendingExpiresAtMs = pendingExp,
                        error = null
                    )
                }
            } else if (finalStatus == "paired") {
                val (pairId, firstUid, secondUid) = resumedPairData ?: Triple(
                    finalSnap?.child("pairId")?.getValue(String::class.java).orEmpty(),
                    finalSnap?.child("firstUid")?.getValue(String::class.java).orEmpty(),
                    finalSnap?.child("secondUid")?.getValue(String::class.java).orEmpty()
                )
                if (pairId.isBlank() || firstUid.isBlank() || secondUid.isBlank()) {
                    error("Pairing data was incomplete.")
                }
                ensurePairRecord(db, pairId, codeHash, firstUid, secondUid)
                db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await()
                db.getReference("users").child(uid).child("pairId").setValue(pairId).await()
                if (previousPending != null && previousPending != codeHash) {
                    runCatching { db.getReference("pairingCodes").child(previousPending).removeValue().await() }
                }
                _state.update { it.copy(pairingBusy = false, waitingForPartner = false, error = null) }
                if (pairId != activePairId) switchActivePair(pairId)
            } else {
                _state.update { it.copy(pairingBusy = false) }
            }
        } catch (e: Exception) {
            failedAttemptTimestamps += System.currentTimeMillis()
            _state.update { it.copy(pairingBusy = false, error = friendlyConnectionError(e, "Could not connect with that code. Check your internet and try again.")) }
        }
    }

    override suspend fun cancelPendingCode() {
        val uid = activeUid ?: return
        val db = database ?: return
        _state.update { it.copy(pairingBusy = true, error = null) }
        try {
            val hash = activePendingHash
                ?: db.getReference("users").child(uid).child("pendingCodeHash").get().await().getValue(String::class.java)
            if (!hash.isNullOrBlank()) {
                runCatching { db.getReference("pairingCodes").child(hash).removeValue().await() }
            }
            db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await()
            attachPendingCodeWatcher(null)
            _state.update { it.copy(pairingBusy = false, waitingForPartner = false, pendingExpiresAtMs = 0L) }
        } catch (e: Exception) {
            _state.update { it.copy(pairingBusy = false, error = friendlyConnectionError(e, "Could not cancel pending code.")) }
        }
    }

    override suspend fun refresh() {
        val uid = activeUid ?: return
        val db = database ?: return
        _state.update { it.copy(loading = true, error = null) }
        try {
            val snap = db.getReference("users").child(uid).get().await()
            val pairId = snap.child("pairId").getValue(String::class.java)?.takeIf { it.isNotBlank() }
            val pendingHash = snap.child("pendingCodeHash").getValue(String::class.java)?.takeIf { it.isNotBlank() }
            if (pairId != null) {
                attachPendingCodeWatcher(null)
                if (pairId != activePairId) switchActivePair(pairId)
            } else if (!pendingHash.isNullOrBlank()) {
                val pendingSnap = db.getReference("pairingCodes").child(pendingHash).get().await()
                val status = pendingSnap.child("status").getValue(String::class.java)
                val firstUid = pendingSnap.child("firstUid").getValue(String::class.java).orEmpty()
                val secondUid = pendingSnap.child("secondUid").getValue(String::class.java).orEmpty()
                val matchedPairId = pendingSnap.child("pairId").getValue(String::class.java).orEmpty()
                if (status == "paired" && (firstUid == uid || secondUid == uid) && matchedPairId.isNotBlank()) {
                    ensurePairRecord(db, matchedPairId, pendingHash, firstUid, secondUid)
                    db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await()
                    db.getReference("users").child(uid).child("pairId").setValue(matchedPairId).await()
                    attachPendingCodeWatcher(null)
                    if (matchedPairId != activePairId) switchActivePair(matchedPairId)
                } else {
                    attachPendingCodeWatcher(null)
                    attachPendingCodeWatcher(pendingHash)
                }
            } else {
                attachPendingCodeWatcher(null)
            }
            _state.update { it.copy(loading = false) }
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = friendlyConnectionError(e, "Could not refresh connection.")) }
        }
    }

    override suspend fun unlinkPair() {
        val uid = activeUid ?: return
        val db = database ?: return
        val currentPair = activePairId
        val partnerUid = activePartnerUid
        _state.update { it.copy(pairingBusy = true, error = null) }
        try {
            val resolvedPartner = partnerUid ?: currentPair?.let { pairId ->
                db.getReference("pairs").child(pairId).child("members").get().await().children
                    .firstOrNull { it.key != uid && it.getValue(Boolean::class.java) == true }?.key
            }
            db.getReference("users").child(uid).child("pairId").removeValue().await()
            db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await()
            if (!resolvedPartner.isNullOrBlank()) {
                runCatching { db.getReference("users").child(resolvedPartner).child("pairId").removeValue().await() }
            }
            attachPendingCodeWatcher(null)
            switchActivePair(null)
            _state.update { it.copy(pairingBusy = false) }
        } catch (e: Exception) {
            _state.update { it.copy(pairingBusy = false, error = friendlyConnectionError(e, "Could not unlink partner.")) }
        }
    }

    override fun clearError() {
        _state.update { it.copy(error = null) }
    }

    override suspend fun publishPlayback(
        videoId: String,
        title: String,
        channel: String,
        thumbnailUrl: String,
        isPlaying: Boolean,
        positionMs: Long,
        commandId: String
    ) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val ref = db.getReference("pairs").child(pairId).child("playback")
        ref.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                val currentRev = currentData.child("revision").getValue(Long::class.java) ?: 0L
                val payload = mapOf(
                    "videoId" to videoId,
                    "title" to title.take(200),
                    "channel" to channel.take(120),
                    "thumbnailUrl" to thumbnailUrl.take(512),
                    "isPlaying" to isPlaying,
                    "positionMs" to positionMs.coerceAtLeast(0L),
                    "updatedAt" to ServerValue.TIMESTAMP,
                    "revision" to (currentRev + 1L),
                    "updatedBy" to uid,
                    "commandId" to commandId
                )
                currentData.value = payload
                return Transaction.success(currentData)
            }
            override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) = Unit
        })
    }

    override suspend fun addQueueItem(track: MusicTrack) {
        addQueueItems(listOf(track))
    }

    override suspend fun addQueueItems(tracks: List<MusicTrack>) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val existing = _sharedQueue.value
        val seen = existing.mapTo(HashSet()) { it.videoId }
        val filtered = tracks.filter { it.videoId.length == 11 && seen.add(it.videoId) }.take(25)
        if (filtered.isEmpty()) return
        val queueRef = db.getReference("pairs").child(pairId).child("queue")
        val myName = (_state.value.authUser?.displayName ?: "Partner").take(60)
        val estimatedNow = System.currentTimeMillis() + _serverTimeOffsetMs.value
        val baseAt = maxOf(estimatedNow, (existing.maxOfOrNull { it.addedAt } ?: 0L) + 1L)
        val updates = HashMap<String, Any>(filtered.size)
        filtered.forEachIndexed { idx, track ->
            val itemId = queueRef.push().key ?: UUID.randomUUID().toString()
            updates[itemId] = mapOf(
                "itemId" to itemId,
                "videoId" to track.videoId,
                "title" to track.title.take(200),
                "channel" to track.channel.take(120),
                "thumbnailUrl" to track.thumbnail.take(512),
                "addedBy" to uid,
                "addedByName" to myName,
                "addedAt" to (baseAt + idx)
            )
        }
        runCatching { queueRef.updateChildren(updates).await() }
            .onFailure { e -> Log.w("TogetherPair", "addQueueItems failed: ${e.message}") }
    }

    override suspend fun addQueueItemFirst(track: MusicTrack) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val existing = _sharedQueue.value
        val already = existing.firstOrNull { it.videoId == track.videoId }
        if (already != null) {
            moveQueueItemToFront(already.itemId)
            return
        }
        if (track.videoId.length != 11) return
        val queueRef = db.getReference("pairs").child(pairId).child("queue")
        val itemId = queueRef.push().key ?: UUID.randomUUID().toString()
        val myName = (_state.value.authUser?.displayName ?: "Partner").take(60)
        val frontAt = ((existing.minOfOrNull { it.addedAt } ?: (System.currentTimeMillis() + _serverTimeOffsetMs.value)) - 1000L).coerceAtLeast(1L)
        val payload = mapOf(
            "itemId" to itemId,
            "videoId" to track.videoId,
            "title" to track.title.take(200),
            "channel" to track.channel.take(120),
            "thumbnailUrl" to track.thumbnail.take(512),
            "addedBy" to uid,
            "addedByName" to myName,
            "addedAt" to frontAt
        )
        runCatching { queueRef.child(itemId).setValue(payload).await() }
            .onFailure { e -> Log.w("TogetherPair", "addQueueItemFirst failed: ${e.message}") }
    }

    override suspend fun moveQueueItemToFront(itemId: String) {
        val pairId = activePairId ?: return
        val db = database ?: return
        val existing = _sharedQueue.value
        if (existing.none { it.itemId == itemId }) return
        val frontAt = ((existing.minOfOrNull { it.addedAt } ?: (System.currentTimeMillis() + _serverTimeOffsetMs.value)) - 1000L).coerceAtLeast(1L)
        runCatching {
            db.getReference("pairs").child(pairId).child("queue").child(itemId).child("addedAt").setValue(frontAt).await()
        }.onFailure { e -> Log.w("TogetherPair", "moveQueueItemToFront failed: ${e.message}") }
    }

    override suspend fun removeQueueItem(itemId: String) {
        val pairId = activePairId ?: return
        val db = database ?: return
        runCatching {
            db.getReference("pairs").child(pairId).child("queue").child(itemId).removeValue().await()
        }.onFailure { e -> Log.w("TogetherPair", "removeQueueItem failed: ${e.message}") }
    }

    override suspend fun clearQueue() {
        val pairId = activePairId ?: return
        val db = database ?: return
        runCatching {
            db.getReference("pairs").child(pairId).child("queue").removeValue().await()
        }.onFailure { e -> Log.w("TogetherPair", "clearQueue failed: ${e.message}") }
    }

    override suspend fun playQueueItem(item: SharedQueueItem, commandId: String) {
        val pairId = activePairId ?: return
        val db = database ?: return
        runCatching {
            db.getReference("pairs").child(pairId).child("queue").child(item.itemId).removeValue().await()
        }.onFailure { e -> Log.w("TogetherPair", "playQueueItem remove failed: ${e.message}") }
        publishPlayback(
            videoId = item.videoId,
            title = item.title,
            channel = item.channel,
            thumbnailUrl = item.thumbnailUrl,
            isPlaying = true,
            positionMs = 0L,
            commandId = commandId
        )
    }

    override suspend fun sendSessionInvite(trackTitle: String) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val myName = _state.value.authUser?.displayName ?: "Partner"
        val inviteId = UUID.randomUUID().toString()
        val payload = buildMap<String, Any> {
            put("inviteId", inviteId)
            put("fromUid", uid)
            put("fromName", myName.take(60))
            put("status", "pending")
            put("updatedAt", ServerValue.TIMESTAMP)
            if (trackTitle.isNotBlank()) put("trackTitle", trackTitle.take(200))
        }
        runCatching {
            db.getReference("pairs").child(pairId).child("invite").setValue(payload).await()
        }.onFailure { err ->
            _state.update { it.copy(error = friendlyConnectionError(err, "Couldn't send invite right now. Check your connection and try again.")) }
        }
    }

    override suspend fun respondToInvite(accept: Boolean) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val cur = _sessionInvite.value
        val inviteRef = db.getReference("pairs").child(pairId).child("invite")
        val nextStatus = if (accept) "accepted" else "declined"
        runCatching {
            if (cur != null && cur.inviteId.isNotBlank()) {
                inviteRef.child("status").setValue(nextStatus).await()
                inviteRef.child("updatedAt").setValue(ServerValue.TIMESTAMP).await()
            }
            if (accept) {
                val hostUid = cur?.fromUid?.takeIf { it.isNotBlank() } ?: uid
                db.getReference("pairs").child(pairId).child("session").updateChildren(
                    mapOf(
                        "active" to true,
                        "hostUid" to hostUid,
                        "updatedAt" to ServerValue.TIMESTAMP
                    )
                ).await()
            }
        }.onFailure { err ->
            _state.update { it.copy(error = friendlyConnectionError(err, "Couldn't join listening session right now. Try again.")) }
        }
    }

    override suspend fun leaveSession() {
        val pairId = activePairId ?: return
        val uid = activeUid
        val partnerUid = activePartnerUid
        val db = database ?: return
        val resetChannels = buildMap<String, Any> {
            if (!uid.isNullOrBlank()) put(uid, AudioChannelMode.BOTH.id)
            if (!partnerUid.isNullOrBlank()) put(partnerUid, AudioChannelMode.BOTH.id)
        }
        runCatching {
            val payload = buildMap<String, Any> {
                put("active", false)
                put("updatedAt", ServerValue.TIMESTAMP)
                if (resetChannels.isNotEmpty()) put("channels", resetChannels)
            }
            db.getReference("pairs").child(pairId).child("session").updateChildren(payload).await()
        }
    }

    override suspend fun publishChannelSplit(myChannel: AudioChannelMode, partnerChannel: AudioChannelMode?) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val channels = buildMap<String, Any> {
            put(uid, myChannel.id)
            val partnerUid = activePartnerUid
            if (partnerChannel != null && !partnerUid.isNullOrBlank()) {
                put(partnerUid, partnerChannel.id)
            }
        }
        runCatching {
            db.getReference("pairs").child(pairId).child("session").updateChildren(
                mapOf(
                    "active" to true,
                    "updatedAt" to ServerValue.TIMESTAMP,
                    "channels" to channels
                )
            ).await()
        }.onFailure { err ->
            _state.update { it.copy(error = friendlyConnectionError(err, "Could not sync audio split right now.")) }
        }
    }

    override suspend fun updateActivity(status: String, query: String, title: String, videoId: String) {
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val payload = buildMap<String, Any> {
            put("status", status.take(24))
            put("updatedAt", ServerValue.TIMESTAMP)
            if (query.isNotBlank()) put("query", query.take(120))
            if (title.isNotBlank()) put("title", title.take(200))
            if (videoId.isNotBlank()) put("videoId", videoId.take(24))
        }
        runCatching {
            db.getReference("pairs").child(pairId).child("activity").child(uid).setValue(payload)
        }
    }

    override suspend fun sendChatMessage(text: String, track: MusicTrack?) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val chatRef = db.getReference("pairs").child(pairId).child("chat")
        val msgId = chatRef.push().key ?: UUID.randomUUID().toString()
        val myName = _state.value.authUser?.displayName ?: "Partner"
        val payload = buildMap<String, Any> {
            put("msgId", msgId)
            put("senderUid", uid)
            put("senderName", myName.take(60))
            put("text", cleanText.take(1000))
            put("sentAt", ServerValue.TIMESTAMP)
            if (track != null && track.videoId.isNotBlank()) {
                put("trackVideoId", track.videoId.take(24))
                put("trackTitle", track.title.take(200))
            }
        }
        runCatching {
            chatRef.child(msgId).setValue(payload).await()
        }.onFailure { err ->
            _state.update { it.copy(error = friendlyConnectionError(err, "Couldn't send message right now. Try again.")) }
        }
    }

    override suspend fun sendReaction(emoji: String, trackVideoId: String) {
        val cleanEmoji = emoji.trim().take(16)
        if (cleanEmoji.isEmpty()) return
        val pairId = activePairId ?: return
        val uid = activeUid ?: return
        val db = database ?: return
        val myName = _state.value.authUser?.displayName ?: "Partner"
        val payload = buildMap<String, Any> {
            put("reactionId", UUID.randomUUID().toString())
            put("senderUid", uid)
            put("senderName", myName.take(60))
            put("emoji", cleanEmoji)
            put("sentAt", ServerValue.TIMESTAMP)
            if (trackVideoId.isNotBlank()) put("trackVideoId", trackVideoId.take(24))
        }
        runCatching {
            db.getReference("pairs").child(pairId).child("reaction").setValue(payload).await()
        }
    }

    override suspend fun toggleSharedFavorite(track: MusicTrack): Boolean {
        val pairId = activePairId ?: return false
        val uid = activeUid ?: return false
        val db = database ?: return false
        if (track.videoId.length != 11) return false
        val favRef = db.getReference("pairs").child(pairId).child("favorites").child(track.videoId)
        val alreadySaved = _sharedFavorites.value.any { it.videoId == track.videoId }
        return if (alreadySaved) {
            runCatching { favRef.removeValue().await() }
            false
        } else {
            val myName = _state.value.authUser?.displayName ?: "Partner"
            val payload = buildMap<String, Any> {
                put("videoId", track.videoId)
                put("title", track.title.take(200))
                put("channel", track.channel.take(120))
                put("thumbnailUrl", track.thumbnail.take(512))
                if (track.durationText.isNotBlank()) put("durationText", track.durationText.take(24))
                put("addedBy", uid)
                put("addedByName", myName.take(60))
                put("addedAt", ServerValue.TIMESTAMP)
            }
            runCatching { favRef.setValue(payload).await() }
            true
        }
    }

    override suspend fun createSharedPlaylist(name: String, initialTracks: List<MusicTrack>): String? {
        val pairId = activePairId ?: return null
        val uid = activeUid ?: return null
        val db = database ?: return null
        val cleanName = name.trim().take(48)
        if (cleanName.isEmpty()) return null
        val playlistsRef = db.getReference("pairs").child(pairId).child("playlists")
        val playlistId = playlistsRef.push().key ?: return null
        val myName = _state.value.authUser?.displayName ?: "Partner"
        val baseTime = System.currentTimeMillis()
        val tracksMap = LinkedHashMap<String, Any>()
        initialTracks.distinctBy { it.videoId }.filter { it.videoId.length == 11 }.take(250).forEachIndexed { idx, track ->
            tracksMap[track.videoId] = buildSharedTrackPayload(track, uid, myName, baseTime + idx)
        }
        val payload = buildMap<String, Any> {
            put("playlistId", playlistId)
            put("name", cleanName)
            put("createdBy", uid)
            put("createdByName", myName.take(60))
            put("createdAt", ServerValue.TIMESTAMP)
            put("updatedAt", ServerValue.TIMESTAMP)
            if (tracksMap.isNotEmpty()) put("tracks", tracksMap)
        }
        return runCatching {
            playlistsRef.child(playlistId).setValue(payload).await()
            playlistId
        }.onFailure { err ->
            _state.update { it.copy(error = friendlyConnectionError(err, "Couldn't create shared playlist right now.")) }
        }.getOrNull()
    }

    override suspend fun addTracksToSharedPlaylist(playlistId: String, tracks: List<MusicTrack>): Int {
        val pairId = activePairId ?: return 0
        val uid = activeUid ?: return 0
        val db = database ?: return 0
        val existingIds = _sharedPlaylists.value.firstOrNull { it.playlistId == playlistId }
            ?.tracks?.mapTo(HashSet()) { it.videoId }.orEmpty()
        val newTracks = tracks.distinctBy { it.videoId }
            .filter { it.videoId.length == 11 && it.videoId !in existingIds }
            .take(250)
        if (newTracks.isEmpty()) return 0
        val myName = _state.value.authUser?.displayName ?: "Partner"
        val baseTime = System.currentTimeMillis()
        val updates = LinkedHashMap<String, Any>()
        updates["updatedAt"] = ServerValue.TIMESTAMP
        newTracks.forEachIndexed { idx, track ->
            updates["tracks/${track.videoId}"] = buildSharedTrackPayload(track, uid, myName, baseTime + idx)
        }
        return runCatching {
            db.getReference("pairs").child(pairId).child("playlists").child(playlistId)
                .updateChildren(updates).await()
            newTracks.size
        }.onFailure { err ->
            _state.update { it.copy(error = friendlyConnectionError(err, "Couldn't save songs to shared playlist.")) }
        }.getOrDefault(0)
    }

    override suspend fun removeTrackFromSharedPlaylist(playlistId: String, videoId: String) {
        val pairId = activePairId ?: return
        val db = database ?: return
        if (videoId.isBlank()) return
        val updates = mapOf<String, Any?>(
            "updatedAt" to ServerValue.TIMESTAMP,
            "tracks/$videoId" to null
        )
        runCatching {
            db.getReference("pairs").child(pairId).child("playlists").child(playlistId)
                .updateChildren(updates).await()
        }
    }

    override suspend fun renameSharedPlaylist(playlistId: String, name: String) {
        val pairId = activePairId ?: return
        val db = database ?: return
        val cleanName = name.trim().take(48)
        if (cleanName.isEmpty()) return
        val updates = mapOf<String, Any>(
            "name" to cleanName,
            "updatedAt" to ServerValue.TIMESTAMP
        )
        runCatching {
            db.getReference("pairs").child(pairId).child("playlists").child(playlistId)
                .updateChildren(updates).await()
        }
    }

    override suspend fun deleteSharedPlaylist(playlistId: String) {
        val pairId = activePairId ?: return
        val db = database ?: return
        runCatching {
            db.getReference("pairs").child(pairId).child("playlists").child(playlistId)
                .removeValue().await()
        }
    }

    private fun buildSharedTrackPayload(track: MusicTrack, uid: String, userName: String, addedAtMs: Long): Map<String, Any> =
        buildMap {
            put("videoId", track.videoId)
            put("title", track.title.ifBlank { "Untitled" }.take(200))
            put("channel", track.channel.ifBlank { "Music" }.take(120))
            put("thumbnailUrl", track.thumbnail.take(512))
            if (track.durationText.isNotBlank()) put("durationText", track.durationText.take(24))
            if (track.durationSec > 0) put("durationSec", track.durationSec)
            put("addedBy", uid)
            put("addedByName", userName.take(60))
            put("addedAt", addedAtMs)
        }

    override suspend fun incrementPairStats(addMinutes: Long, addSongs: Long) {
        if (addMinutes <= 0L && addSongs <= 0L) return
        val pairId = activePairId ?: return
        val db = database ?: return
        val ref = db.getReference("pairs").child(pairId).child("stats")
        ref.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                val mins = currentData.child("minutesTogether").getValue(Long::class.java) ?: 0L
                val songs = currentData.child("songsTogether").getValue(Long::class.java) ?: 0L
                currentData.value = mapOf(
                    "minutesTogether" to (mins + addMinutes.coerceAtLeast(0L)),
                    "songsTogether" to (songs + addSongs.coerceAtLeast(0L)),
                    "updatedAt" to ServerValue.TIMESTAMP
                )
                return Transaction.success(currentData)
            }
            override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) = Unit
        })
    }

    private suspend fun ensurePairRecord(
        db: FirebaseDatabase,
        pairId: String,
        codeHash: String,
        firstUid: String,
        secondUid: String
    ) {
        val uid = activeUid ?: return
        val pairRef = db.getReference("pairs").child(pairId)
        val createAttempt = runCatching {
            pairRef.setValue(
                mapOf(
                    "codeHash" to codeHash,
                    "createdAt" to ServerValue.TIMESTAMP,
                    "members" to mapOf(firstUid to true, secondUid to true)
                )
            ).await()
        }
        if (createAttempt.isSuccess) return
        val isMember = runCatching {
            pairRef.child("members").child(uid).get().await().getValue(Boolean::class.java) == true
        }.getOrDefault(false)
        if (!isMember) {
            throw (createAttempt.exceptionOrNull() ?: IllegalStateException("Could not create pair."))
        }
    }

    private fun attachPendingCodeWatcher(codeHash: String?) {
        if (codeHash == activePendingHash) return
        pendingCodeListener?.let { (ref, l) -> ref.removeEventListener(l) }
        pendingCodeListener = null
        activePendingHash = codeHash

        val db = database ?: return
        val uid = activeUid ?: return
        if (codeHash.isNullOrBlank()) return

        val ref = db.getReference("pairingCodes").child(codeHash)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    scope.launch {
                        runCatching { db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await() }
                    }
                    _state.update { it.copy(waitingForPartner = false, pendingExpiresAtMs = 0L) }
                    return
                }
                val status = snapshot.child("status").getValue(String::class.java)
                val firstUid = snapshot.child("firstUid").getValue(String::class.java).orEmpty()
                val secondUid = snapshot.child("secondUid").getValue(String::class.java).orEmpty()
                if (status == "paired" && (firstUid == uid || secondUid == uid)) {
                    val pairId = snapshot.child("pairId").getValue(String::class.java).orEmpty()
                    if (pairId.isNotBlank()) {
                        scope.launch {
                            runCatching {
                                ensurePairRecord(db, pairId, codeHash, firstUid, secondUid)
                                db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await()
                                db.getReference("users").child(uid).child("pairId").setValue(pairId).await()
                            }.onFailure { err ->
                                _state.update { it.copy(error = friendlyConnectionError(err, "Could not finish pairing. Try again.")) }
                            }
                        }
                    }
                } else if (status == "pending" && firstUid == uid) {
                    val expiresAt = snapshot.child("expiresAt").getValue(Long::class.java) ?: 0L
                    val serverNow = System.currentTimeMillis() + _serverTimeOffsetMs.value
                    if (expiresAt > 0L && expiresAt < serverNow) {
                        scope.launch {
                            runCatching {
                                ref.removeValue().await()
                                db.getReference("users").child(uid).child("pendingCodeHash").removeValue().await()
                            }
                        }
                        _state.update { it.copy(waitingForPartner = false, pendingExpiresAtMs = 0L) }
                    } else {
                        _state.update { it.copy(waitingForPartner = true, pendingExpiresAtMs = expiresAt) }
                    }
                }
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        ref.addValueEventListener(listener)
        pendingCodeListener = ref to listener
    }

    private fun detachPairListeners() {
        pairMembersListener?.let { (ref, l) -> ref.removeEventListener(l) }
        partnerListener?.let { (ref, l) -> ref.removeEventListener(l) }
        partnerActivityListener?.let { (ref, l) -> ref.removeEventListener(l) }
        playbackListener?.let { (ref, l) -> ref.removeEventListener(l) }
        queueListener?.let { (ref, l) -> ref.removeEventListener(l) }
        inviteListener?.let { (ref, l) -> ref.removeEventListener(l) }
        sessionListener?.let { (ref, l) -> ref.removeEventListener(l) }
        chatListener?.let { (ref, l) -> ref.removeEventListener(l) }
        reactionListener?.let { (ref, l) -> ref.removeEventListener(l) }
        favoritesListener?.let { (ref, l) -> ref.removeEventListener(l) }
        playlistsListener?.let { (ref, l) -> ref.removeEventListener(l) }
        statsListener?.let { (ref, l) -> ref.removeEventListener(l) }
        pairMembersListener = null
        partnerListener = null
        partnerActivityListener = null
        playbackListener = null
        queueListener = null
        inviteListener = null
        sessionListener = null
        chatListener = null
        reactionListener = null
        favoritesListener = null
        playlistsListener = null
        statsListener = null
    }

    private fun detachAllListeners() {
        detachPairListeners()
        pendingCodeListener?.let { (ref, l) -> ref.removeEventListener(l) }
        connectedListener?.let { (ref, l) -> ref.removeEventListener(l) }
        offsetListener?.let { (ref, l) -> ref.removeEventListener(l) }
        selfUserListener?.let { (ref, l) -> ref.removeEventListener(l) }
        pendingCodeListener = null
        activePendingHash = null
        connectedListener = null
        offsetListener = null
        selfUserListener = null
    }
}
