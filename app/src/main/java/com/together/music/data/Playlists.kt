package com.together.music.data

import org.json.JSONArray
import org.json.JSONObject

data class Playlist(val id: String, val name: String, val tracks: List<MusicTrack> = emptyList())

fun encodePlaylists(playlists: List<Playlist>): String = JSONArray().apply {
    playlists.forEach { playlist -> put(JSONObject().apply {
        put("id", playlist.id); put("name", playlist.name); put("tracks", JSONArray(encodeLibrary(playlist.tracks)))
    }) }
}.toString()

fun decodePlaylists(value: String?, legacyLibrary: String? = null): List<Playlist> {
    if (value == null) return decodeLibrary(legacyLibrary).takeIf { it.isNotEmpty() }?.let { listOf(Playlist("saved-songs", "Saved songs", it)) }.orEmpty()
    val array = JSONArray(value)
    return (0 until array.length()).map { index -> array.getJSONObject(index).let {
        Playlist(it.getString("id"), it.getString("name"), decodeLibrary(it.getJSONArray("tracks").toString()))
    } }
}

fun addToPlaylist(playlists: List<Playlist>, playlistId: String, track: MusicTrack): List<Playlist> {
    require(playlists.any { it.id == playlistId }) { "This playlist no longer exists." }
    return playlists.map { if (it.id == playlistId) it.copy(tracks = saveToLibrary(it.tracks, track)) else it }
}

fun createPlaylist(playlists: List<Playlist>, id: String, name: String, track: MusicTrack? = null): List<Playlist> {
    val cleaned = name.trim()
    require(cleaned.isNotEmpty() && cleaned.length <= 40) { "Choose a playlist name between 1 and 40 characters." }
    require(playlists.none { it.id == id })
    return playlists + Playlist(id, cleaned, listOfNotNull(track))
}
