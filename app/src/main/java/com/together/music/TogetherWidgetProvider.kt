package com.together.music

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.together.music.data.TogetherConnectionHub
import com.together.music.playback.PlaybackEngine
import com.together.music.playback.PlaybackService
import com.together.music.playback.PlaybackSnapshot
import com.together.music.playback.decodeSavedTrack

class TogetherWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateWidgets(context, appWidgetManager, appWidgetIds, PlaybackEngine.snapshot.value)
    }

    companion object {
        fun refresh(context: Context, snapshot: PlaybackSnapshot = PlaybackEngine.snapshot.value) {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(appCtx, TogetherWidgetProvider::class.java))
            if (ids.isEmpty()) return
            updateWidgets(appCtx, manager, ids, snapshot)
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            snapshot: PlaybackSnapshot
        ) {
            val prefs = context.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
            val fallbackTrack = snapshot.track ?: decodeSavedTrack(prefs.getString("last_track_json", null))
            val title = fallbackTrack?.title?.takeIf { it.isNotBlank() } ?: "Tap to play music"
            val artist = fallbackTrack?.channel?.takeIf { it.isNotBlank() } ?: "TOGETHER"

            val conn = runCatching { TogetherConnectionHub.get(context).state.value }.getOrNull()
            val partner = conn?.connectedUser
            val partnerBadge = when {
                conn?.paired == true && partner != null ->
                    if (partner.online) "${partner.nickname} · Online" else "${partner.nickname} · Offline"
                else -> "TOGETHER"
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                501,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val togglePending = serviceActionPending(context, PlaybackService.ACTION_TOGGLE, 502)
            val nextPending = serviceActionPending(context, PlaybackService.ACTION_NEXT, 503)

            val views = RemoteViews(context.packageName, R.layout.widget_together).apply {
                setTextViewText(R.id.widget_partner_badge, partnerBadge)
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_artist, artist)
                setImageViewResource(
                    R.id.widget_toggle_btn,
                    if (snapshot.isPlaying || snapshot.isBuffering) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
                )
                setOnClickPendingIntent(R.id.widget_root, openPending)
                setOnClickPendingIntent(R.id.widget_toggle_btn, togglePending)
                setOnClickPendingIntent(R.id.widget_next_btn, nextPending)
            }

            appWidgetIds.forEach { id ->
                runCatching { manager.updateAppWidget(id, views) }
            }
        }

        private fun serviceActionPending(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, PlaybackService::class.java).apply { this.action = action }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(context, reqCode, intent, flags)
            } else {
                PendingIntent.getService(context, reqCode, intent, flags)
            }
        }
    }
}
