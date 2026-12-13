package com.together.music.data

import org.json.JSONArray
import org.json.JSONObject

fun encodeLibrary(tracks: List<MusicTrack>): String = JSONArray().apply {
    tracks.distinctBy { it.videoId }.forEach { track -> put(JSONObject().apply {
        put("videoId", track.videoId); put("title", track.title); put("channel", track.channel)
        put("thumbnail", track.thumbnail); put("publishedAt", track.publishedAt)
        if (track.durationSec > 0) put("durationSec", track.durationSec)
        if (track.durationText.isNotEmpty()) put("durationText", track.durationText)
    }) }
}.toString()

fun decodeLibrary(value: String?): List<MusicTrack> {
    if (value.isNullOrBlank()) return emptyList()
    val array = JSONArray(value)
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        MusicTrack(
            item.getString("videoId"),
            item.getString("title"),
            item.getString("channel"),
            item.optString("thumbnail"),
            item.optString("publishedAt"),
            item.optInt("durationSec", 0),
            item.optString("durationText")
        )
    }.distinctBy { it.videoId }
}

fun saveToLibrary(tracks: List<MusicTrack>, track: MusicTrack): List<MusicTrack> =
    if (tracks.any { it.videoId == track.videoId }) tracks else tracks + track

fun nextLibraryTrack(tracks: List<MusicTrack>, currentId: String?): MusicTrack? {
    val index = tracks.indexOfFirst { it.videoId == currentId }
    return tracks.getOrNull(index + 1)
}
