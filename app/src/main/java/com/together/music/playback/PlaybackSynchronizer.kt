package com.together.music.playback

data class PlaybackState(val playing: Boolean = false, val positionMs: Long = 0, val updatedAt: Long = 0, val revision: Long = 0)
object PlaybackSynchronizer {
    fun expectedPosition(state: PlaybackState, serverNow: Long): Long = state.positionMs.coerceAtLeast(0) + if (state.playing) (serverNow - state.updatedAt).coerceAtLeast(0) else 0
    fun shouldCorrect(localMs: Long, expectedMs: Long) = kotlin.math.abs(localMs - expectedMs) > 2000
    fun accept(current: PlaybackState, incoming: PlaybackState) = if (incoming.revision > current.revision) incoming else current
}
