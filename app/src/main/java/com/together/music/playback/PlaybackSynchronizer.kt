package com.together.music.playback

import com.together.music.data.MusicTrack

data class PlaybackState(
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val updatedAt: Long = 0,
    val revision: Long = 0
)

data class BackgroundQueueTransition(
    val current: MusicTrack?,
    val queue: List<MusicTrack>,
    val history: List<MusicTrack>
)

object PlaybackSynchronizer {
    fun expectedPosition(state: PlaybackState, serverNow: Long): Long =
        state.positionMs.coerceAtLeast(0) + if (state.playing) (serverNow - state.updatedAt).coerceAtLeast(0) else 0

    fun shouldCorrect(localMs: Long, expectedMs: Long): Boolean =
        kotlin.math.abs(localMs - expectedMs) > 2000

    fun accept(current: PlaybackState, incoming: PlaybackState): PlaybackState =
        if (incoming.revision > current.revision) incoming else current

    fun estimatedServerNow(localNowMs: Long, serverTimeOffsetMs: Long): Long =
        localNowMs + serverTimeOffsetMs

    fun isSelfEcho(updatedBy: String, localUid: String?, commandId: String, lastLocalCommandId: String?): Boolean =
        !localUid.isNullOrBlank() && updatedBy == localUid && commandId.isNotBlank() && commandId == lastLocalCommandId

    fun shouldKeepAliveOnTaskRemoved(
        keepPlayingOnClose: Boolean,
        isPlaying: Boolean,
        isBuffering: Boolean,
        wantsPlay: Boolean
    ): Boolean = keepPlayingOnClose && (isPlaying || isBuffering || wantsPlay)

    fun advanceNext(
        current: MusicTrack?,
        queue: List<MusicTrack>,
        history: List<MusicTrack>
    ): BackgroundQueueTransition? {
        if (queue.isEmpty()) return null
        val next = queue.first()
        val updatedHistory = if (current != null) (history + current).takeLast(30) else history
        return BackgroundQueueTransition(
            current = next,
            queue = queue.drop(1),
            history = updatedHistory
        )
    }

    fun rewindPrevious(
        current: MusicTrack?,
        queue: List<MusicTrack>,
        history: List<MusicTrack>
    ): BackgroundQueueTransition? {
        if (history.isEmpty()) return null
        val prev = history.last()
        val updatedQueue = if (current != null) listOf(current) + queue.filterNot { it.videoId == current.videoId } else queue
        return BackgroundQueueTransition(
            current = prev,
            queue = updatedQueue,
            history = history.dropLast(1)
        )
    }
}
