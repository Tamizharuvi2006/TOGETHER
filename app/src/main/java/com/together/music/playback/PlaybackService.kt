package com.together.music.playback

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.together.music.InviteNotifier
import com.together.music.MainActivity
import com.together.music.R
import com.together.music.TogetherWidgetProvider
import com.together.music.data.MusicTrack
import com.together.music.data.TogetherConnectionHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class PlaybackService : Service() {

    companion object {
        const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.together.music.action.START"
        const val ACTION_PLAY = "com.together.music.action.PLAY"
        const val ACTION_PAUSE = "com.together.music.action.PAUSE"
        const val ACTION_TOGGLE = "com.together.music.action.TOGGLE"
        const val ACTION_NEXT = "com.together.music.action.NEXT"
        const val ACTION_PREV = "com.together.music.action.PREV"
        const val ACTION_STOP = "com.together.music.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, PlaybackService::class.java).apply { action = ACTION_START }
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mediaSession: MediaSessionCompat
    private var artworkJob: Job? = null
    private var currentArtVideoId: String? = null
    private var currentArtBitmap: Bitmap? = null
    private var lastNotificationTrackId: String? = null
    private var lastNotificationPlaying: Boolean? = null
    private var lastNotificationHasNext: Boolean? = null
    private var lastNotificationHasPrev: Boolean? = null
    private var lastNotificationTitle: String? = null
    private var lastNotificationChannel: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        InviteNotifier.ensureChannels(this)
        PlaybackEngine.init(applicationContext)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            200,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSessionCompat(this, "TogetherMediaSession").apply {
            setSessionActivity(sessionActivity)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = PlaybackEngine.playFromExternalControl()
                override fun onPause() = PlaybackEngine.pauseFromExternalControl()
                override fun onSkipToNext() = PlaybackEngine.skipNext()
                override fun onSkipToPrevious() = PlaybackEngine.skipPrevious()
                override fun onSeekTo(pos: Long) = PlaybackEngine.seekFromExternalControl(pos / 1000f)
                override fun onStop() = stopPlaybackAndService()
            })
            isActive = true
        }

        val initialSnap = PlaybackEngine.snapshot.value
        updateMediaSession(initialSnap)
        startInForeground(buildNotification(initialSnap))

        scope.launch {
            PlaybackEngine.snapshot.collectLatest { snap ->
                val track = snap.track
                if (track != null && track.videoId != currentArtVideoId) {
                    loadArtwork(track)
                } else if (track == null) {
                    currentArtVideoId = null
                    currentArtBitmap = null
                }
                updateMediaSession(snap)
                refreshNotificationIfChanged(snap)
                TogetherWidgetProvider.refresh(applicationContext, snap)
            }
        }

        // Keep invite and chat notifications working when MainActivity is backgrounded or closed during playback.
        val connectionRepo = TogetherConnectionHub.get(applicationContext)
        scope.launch {
            connectionRepo.sessionInvite.collectLatest { invite ->
                val myUid = connectionRepo.state.value.authUser?.uid
                if (invite != null && invite.status == "pending" && invite.fromUid != myUid) {
                    InviteNotifier.showInviteNotification(applicationContext, invite)
                } else {
                    InviteNotifier.dismissInviteNotification(applicationContext)
                }
            }
        }
        scope.launch {
            connectionRepo.chatMessages.collectLatest { messages ->
                val latest = messages.lastOrNull()
                val myUid = connectionRepo.state.value.authUser?.uid
                if (latest == null) {
                    InviteNotifier.syncLatestChatId(null)
                    return@collectLatest
                }
                if (latest.senderUid == myUid || PlaybackEngine.isConnectTabVisible()) {
                    InviteNotifier.syncLatestChatId(latest.msgId)
                    return@collectLatest
                }
                val partnerName = connectionRepo.state.value.connectedUser?.nickname
                    ?: latest.senderName.ifBlank { "Partner" }
                InviteNotifier.showChatNotificationIfNew(
                    context = applicationContext,
                    msgId = latest.msgId,
                    senderName = partnerName,
                    messageText = latest.text
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        when (intent?.action) {
            ACTION_PLAY -> PlaybackEngine.playFromExternalControl()
            ACTION_PAUSE -> PlaybackEngine.pauseFromExternalControl()
            ACTION_TOGGLE -> {
                if (PlaybackEngine.snapshot.value.isPlaying) PlaybackEngine.pauseFromExternalControl()
                else PlaybackEngine.playFromExternalControl()
            }
            ACTION_NEXT -> PlaybackEngine.skipNext()
            ACTION_PREV -> PlaybackEngine.skipPrevious()
            ACTION_STOP -> {
                stopPlaybackAndService()
                return START_NOT_STICKY
            }
        }
        val snap = PlaybackEngine.snapshot.value
        updateMediaSession(snap)
        startInForeground(buildNotification(snap))
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!PlaybackEngine.shouldKeepAliveOnTaskRemoved()) {
            stopPlaybackAndService()
        } else {
            PlaybackEngine.saveBackgroundCheckpoint()
            startInForeground(buildNotification(PlaybackEngine.snapshot.value))
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        artworkJob?.cancel()
        scope.cancel()
        runCatching {
            mediaSession.isActive = false
            mediaSession.release()
        }
        super.onDestroy()
    }

    private fun stopPlaybackAndService() {
        PlaybackEngine.stopFromService()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun startInForeground(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun refreshNotificationIfChanged(snap: PlaybackSnapshot) {
        val track = snap.track
        val title = track?.title
        val ch = snap.channelMode.id
        if (lastNotificationTrackId != track?.videoId ||
            lastNotificationPlaying != snap.isPlaying ||
            lastNotificationHasNext != snap.hasNext ||
            lastNotificationHasPrev != snap.hasPrevious ||
            lastNotificationTitle != title ||
            lastNotificationChannel != ch
        ) {
            lastNotificationTrackId = track?.videoId
            lastNotificationPlaying = snap.isPlaying
            lastNotificationHasNext = snap.hasNext
            lastNotificationHasPrev = snap.hasPrevious
            lastNotificationTitle = title
            lastNotificationChannel = ch
            startInForeground(buildNotification(snap))
        }
    }

    private fun loadArtwork(track: MusicTrack) {
        currentArtVideoId = track.videoId
        artworkJob?.cancel()
        artworkJob = scope.launch {
            var loaded: Bitmap? = null
            for (url in track.artworkUrls(preferHighRes = false)) {
                val req = ImageRequest.Builder(applicationContext)
                    .data(url)
                    .size(512)
                    .allowHardware(false)
                    .build()
                val res = runCatching { applicationContext.imageLoader.execute(req) }.getOrNull()
                val bmp = (res as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
                if (bmp != null) {
                    loaded = bmp
                    break
                }
            }
            if (currentArtVideoId == track.videoId && loaded != null) {
                currentArtBitmap = loaded
                val snap = PlaybackEngine.snapshot.value
                updateMediaSession(snap)
                startInForeground(buildNotification(snap))
            }
        }
    }

    private fun updateMediaSession(snap: PlaybackSnapshot) {
        val track = snap.track
        val durationMs = (snap.durationSec.takeIf { it > 0f } ?: track?.durationSec?.toFloat() ?: 0f)
            .times(1000f)
            .toLong()
        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, track?.title ?: "TOGETHER")
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track?.channel ?: "Listening in background")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))
            .apply {
                currentArtBitmap?.let { bmp ->
                    putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp)
                    putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, bmp)
                }
            }
            .build()
        mediaSession.setMetadata(metadata)

        val pbState = when {
            snap.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            snap.isBuffering -> PlaybackStateCompat.STATE_BUFFERING
            track != null -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_NONE
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(pbState, (snap.positionSec * 1000f).toLong().coerceAtLeast(0L), if (snap.isPlaying) 1.0f else 0f)
                .build()
        )
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(snap: PlaybackSnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            201,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val track = snap.track
        val subtitle = buildString {
            append(track?.channel?.takeIf { it.isNotBlank() } ?: "TOGETHER")
            if (snap.channelMode != AudioChannelMode.BOTH) {
                append(" · ${snap.channelMode.shortLabel}")
            }
        }

        val toggleIcon = if (snap.isPlaying || snap.isBuffering) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val toggleLabel = if (snap.isPlaying || snap.isBuffering) "Pause" else "Play"

        return NotificationCompat.Builder(this, InviteNotifier.PLAYBACK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_wave)
            .setContentTitle(track?.title ?: "TOGETHER")
            .setContentText(subtitle)
            .setLargeIcon(currentArtBitmap)
            .setContentIntent(contentIntent)
            .setDeleteIntent(servicePendingIntent(ACTION_STOP, 214))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(snap.isPlaying || snap.isBuffering)
            .addAction(R.drawable.ic_notif_prev, "Previous", servicePendingIntent(ACTION_PREV, 210))
            .addAction(toggleIcon, toggleLabel, servicePendingIntent(ACTION_TOGGLE, 211))
            .addAction(R.drawable.ic_notif_next, "Next", servicePendingIntent(ACTION_NEXT, 212))
            .addAction(R.drawable.ic_notif_close, "Stop", servicePendingIntent(ACTION_STOP, 213))
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }
}
