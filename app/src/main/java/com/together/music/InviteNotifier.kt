package com.together.music

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.together.music.data.SessionInvite

object InviteNotifier {
    const val PLAYBACK_CHANNEL_ID = "together_playback"
    const val CHANNEL_ID = "together_invites"
    const val CHAT_CHANNEL_ID = "together_chat"
    const val NOTIFICATION_ID = 9012
    const val CHAT_NOTIFICATION_ID = 9013
    const val ACTION_OPEN_CONNECT = "com.together.music.ACTION_OPEN_CONNECT"
    const val ACTION_ACCEPT_INVITE = "com.together.music.ACTION_ACCEPT_INVITE"
    const val ACTION_DECLINE_INVITE = "com.together.music.ACTION_DECLINE_INVITE"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(PLAYBACK_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        PLAYBACK_CHANNEL_ID,
                        "Now Playing",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Media controls while music plays in the background"
                        setShowBadge(false)
                        lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    }
                )
            }
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Listening invites",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Alerts when your partner invites you to listen together"
                        enableVibration(true)
                    }
                )
            }
            if (nm.getNotificationChannel(CHAT_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHAT_CHANNEL_ID,
                        "Messages",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Chat messages and shared songs from your partner"
                        enableVibration(true)
                    }
                )
            }
        }
    }

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun areNotificationsActive(context: Context): Boolean {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return true
            val inviteImportance = nm.getNotificationChannel(CHANNEL_ID)?.importance ?: NotificationManager.IMPORTANCE_HIGH
            val chatImportance = nm.getNotificationChannel(CHAT_CHANNEL_ID)?.importance ?: NotificationManager.IMPORTANCE_HIGH
            if (inviteImportance == NotificationManager.IMPORTANCE_NONE && chatImportance == NotificationManager.IMPORTANCE_NONE) {
                return false
            }
        }
        return true
    }

    @Volatile private var lastInviteId: String? = null
    @Volatile private var lastChatMsgId: String? = null
    private var initialChatSynced = false

    fun showInviteNotification(context: Context, invite: SessionInvite) {
        if (invite.inviteId.isBlank() || invite.inviteId == lastInviteId) return
        lastInviteId = invite.inviteId
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_CONNECT
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val acceptIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_ACCEPT_INVITE
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val declineIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_DECLINE_INVITE
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPending = PendingIntent.getActivity(context, 101, openIntent, flags)
        val acceptPending = PendingIntent.getActivity(context, 102, acceptIntent, flags)
        val declinePending = PendingIntent.getActivity(context, 103, declineIntent, flags)

        val bodyText = if (invite.trackTitle.isNotBlank()) {
            "${invite.fromName} is listening to \"${invite.trackTitle}\" — tap to join"
        } else {
            "${invite.fromName} invited you to listen together"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_wave)
            .setContentTitle("${invite.fromName} invited you")
            .setContentText(bodyText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "Accept", acceptPending)
            .addAction(0, "Decline", declinePending)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun syncLatestChatId(latestMsgId: String?) {
        if (!initialChatSynced) {
            initialChatSynced = true
            lastChatMsgId = latestMsgId
        }
    }

    fun showChatNotificationIfNew(context: Context, msgId: String, senderName: String, messageText: String) {
        if (!initialChatSynced) {
            initialChatSynced = true
            lastChatMsgId = msgId
            return
        }
        if (msgId.isBlank() || msgId == lastChatMsgId) return
        lastChatMsgId = msgId
        showChatNotification(context, senderName, messageText)
    }

    fun resetSessionTracking() {
        lastInviteId = null
        lastChatMsgId = null
        initialChatSynced = false
    }

    fun showChatNotification(context: Context, senderName: String, messageText: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_CONNECT
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            104,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHAT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_wave)
            .setContentTitle(senderName.ifBlank { "Partner" })
            .setContentText(messageText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(CHAT_NOTIFICATION_ID, notification) }
    }

    fun dismissInviteNotification(context: Context, resetId: Boolean = false) {
        if (resetId) lastInviteId = null
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }

    fun dismissChatNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(CHAT_NOTIFICATION_ID) }
    }
}
