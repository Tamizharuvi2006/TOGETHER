package com.together.music.playback

import com.together.music.data.MusicTrack
import com.together.music.data.SharedQueueItem
import kotlin.random.Random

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

object QueueMath {
    fun appendFifo(queue: List<MusicTrack>, track: MusicTrack): List<MusicTrack> {
        if (queue.any { it.videoId == track.videoId }) return queue
        return queue + track
    }

    fun appendAllFifo(queue: List<MusicTrack>, additions: List<MusicTrack>): List<MusicTrack> {
        val seen = queue.mapTo(HashSet()) { it.videoId }
        val filtered = additions.filter { seen.add(it.videoId) }
        return if (filtered.isEmpty()) queue else queue + filtered
    }

    fun insertNext(queue: List<MusicTrack>, track: MusicTrack): List<MusicTrack> =
        listOf(track) + queue.filterNot { it.videoId == track.videoId }

    fun moveToFront(queue: List<MusicTrack>, videoId: String): List<MusicTrack> {
        val target = queue.firstOrNull { it.videoId == videoId } ?: return queue
        return listOf(target) + queue.filterNot { it.videoId == videoId }
    }

    fun pickNextLocalIndex(queue: List<MusicTrack>, shuffle: Boolean, random: Random = Random.Default): Int? {
        if (queue.isEmpty()) return null
        if (!shuffle || queue.size == 1) return 0
        return random.nextInt(queue.size)
    }

    fun pickNextSharedItem(
        sharedQueue: List<SharedQueueItem>,
        shuffle: Boolean,
        random: Random = Random.Default
    ): SharedQueueItem? {
        if (sharedQueue.isEmpty()) return null
        if (!shuffle || sharedQueue.size == 1) return sharedQueue.first()
        return sharedQueue[random.nextInt(sharedQueue.size)]
    }
}
