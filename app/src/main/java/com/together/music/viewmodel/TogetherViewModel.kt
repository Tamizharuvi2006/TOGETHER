package com.together.music.viewmodel

import android.app.Application
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.together.music.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val android.content.Context.preferences by preferencesDataStore("together")
data class UiState(
    val nickname: String = "You",
    val roomCode: String = "together-private", val playlists: List<Playlist> = emptyList(), val history: List<MusicTrack> = emptyList(),
    val playbackPlaylistId: String? = null, val saveTarget: MusicTrack? = null, val playlistBusy: Boolean = false,
    val libraryError: String? = null,
    val connection: ConnectionState = ConnectionState(),
    val current: MusicTrack? = null, val query: String = "", val results: List<MusicTrack> = emptyList(),
    val loading: Boolean = false, val searched: Boolean = false, val nextPage: String? = null, val error: String? = null
) {
    val library: List<MusicTrack> get() = playlists.flatMap { it.tracks }.distinctBy { it.videoId }
    val playbackTracks: List<MusicTrack> get() = playlists.firstOrNull { it.id == playbackPlaylistId }?.tracks.orEmpty()
}
class TogetherViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = MusicRepository(app)
    private val connections: ConnectionRepository = UnconfiguredConnectionRepository()
    private val mutable = MutableStateFlow(UiState())
    val state = mutable.asStateFlow()
    private var searchJob: Job? = null
    init { viewModelScope.launch { connections.state.collect { connection -> mutable.update { it.copy(connection = connection) } } } }
    fun refreshConnections() { viewModelScope.launch { connections.refresh() } }
    fun connectTo(userId: String) { viewModelScope.launch { connections.connect(userId) } }
    init { viewModelScope.launch { app.preferences.data.catch {
        mutable.update { it.copy(libraryError = "Saved songs could not be loaded. Please reopen the app to try again.") }
    }.collect { prefs ->
        val saved = runCatching { decodePlaylists(prefs[stringPreferencesKey("playlists")], prefs[stringPreferencesKey("library")]) }
        mutable.update { it.copy(nickname = prefs[stringPreferencesKey("nickname")] ?: "You", playlists = saved.getOrDefault(it.playlists), libraryError = if (saved.isFailure) "Playlists could not be read. Your stored songs have been preserved." else null) }
    } } }
    fun preference(name: String, value: String) { viewModelScope.launch { getApplication<Application>().preferences.edit { it[stringPreferencesKey(name)] = value } } }
    fun clearPreferences() { viewModelScope.launch { getApplication<Application>().preferences.edit { it.remove(stringPreferencesKey("nickname")) } } }
    fun message(message: String?) { mutable.update { it.copy(error = message) } }
    fun query(value: String) {
        searchJob?.cancel()
        mutable.update { it.copy(query = value, loading = false, results = emptyList(), searched = false, nextPage = null, error = null) }
        when (val input = parseMusicInput(value)) {
            is MusicInput.Video -> {
                mutable.update { it.copy(results = listOf(MusicTrack(input.videoId, "YouTube video", "YouTube")), searched = true) }
                return
            }
            MusicInput.InvalidLink -> {
                mutable.update { it.copy(error = "Use a YouTube video link, or search by song or artist.", searched = true) }
                return
            }
            is MusicInput.Name -> if (input.query.length < 2) return
        }
        searchJob = viewModelScope.launch { delay(500); search(false) }
    }
    fun submitSearch(): MusicTrack? {
        val input = parseMusicInput(state.value.query)
        if (input is MusicInput.Video) return MusicTrack(input.videoId, "YouTube video", "YouTube")
        if (input is MusicInput.Name && input.query.length >= 2 && !state.value.loading && !state.value.searched) {
            searchJob?.cancel()
            searchJob = viewModelScope.launch { search(false) }
        }
        return null
    }
    fun more() { if (!state.value.loading) { searchJob = viewModelScope.launch { search(true) } } }
    private suspend fun search(more: Boolean) {
        val snapshot = state.value
        mutable.update { it.copy(loading = true, error = null) }
        try {
            val page = repository.search(snapshot.query, if (more) snapshot.nextPage else null)
            currentCoroutineContext().ensureActive()
            mutable.update { it.copy(loading = false, searched = true, results = if (more) (it.results + page.tracks).distinctBy { t -> t.videoId } else page.tracks, nextPage = page.nextPage) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { mutable.update { it.copy(loading = false, searched = true, error = e.message ?: "Search failed. Check your connection.") } }
    }
    private fun editPlaylists(closeSave: Boolean = false, transform: (List<Playlist>) -> List<Playlist>) {
      if (state.value.playlistBusy) return
      mutable.update { it.copy(playlistBusy = true) }
      viewModelScope.launch {
        try {
            getApplication<Application>().preferences.edit { prefs ->
                val key = stringPreferencesKey("playlists")
                prefs[key] = encodePlaylists(transform(decodePlaylists(prefs[key], prefs[stringPreferencesKey("library")])) )
            }
            mutable.update { it.copy(saveTarget = if (closeSave) null else it.saveTarget, libraryError = null) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { mutable.update { it.copy(libraryError = "Could not update playlists. Please try again.") } }
        finally { mutable.update { it.copy(playlistBusy = false) } }
    } }
    fun requestSave(track: MusicTrack) { mutable.update { it.copy(saveTarget = track, libraryError = null) } }
    fun dismissSave() { mutable.update { it.copy(saveTarget = null) } }
    fun saveTo(playlistId: String, track: MusicTrack) = editPlaylists(closeSave = true) { addToPlaylist(it, playlistId, track) }
    fun createPlaylist(name: String, track: MusicTrack? = null) = editPlaylists(closeSave = track != null) { com.together.music.data.createPlaylist(it, java.util.UUID.randomUUID().toString(), name, track) }
    fun removeSaved(playlistId: String, videoId: String) = editPlaylists { it.map { p -> if (p.id == playlistId) p.copy(tracks = p.tracks.filterNot { track -> track.videoId == videoId }) else p } }
    fun renamePlaylist(playlistId: String, name: String) = editPlaylists { require(name.trim().isNotEmpty() && name.trim().length <= 40); it.map { p -> if (p.id == playlistId) p.copy(name = name.trim()) else p } }
    fun deletePlaylist(playlistId: String) = editPlaylists { it.filterNot { p -> p.id == playlistId } }
    fun play(track: MusicTrack, playlistId: String? = null) { mutable.update { it.copy(current = track, playbackPlaylistId = playlistId, history = if (it.playbackPlaylistId == playlistId) it.history + listOfNotNull(it.current) else emptyList()) } }
    fun metadata(videoId: String, title: String, author: String) { mutable.update { state ->
        val current = state.current
        if (current?.videoId == videoId && title.isNotBlank()) state.copy(current = current.copy(title = title, channel = author.ifBlank { current.channel })) else state
    }
        if (title.isNotBlank() && state.value.library.any { it.videoId == videoId && (it.title != title || (author.isNotBlank() && it.channel != author)) }) {
            editPlaylists { playlists -> playlists.map { p -> p.copy(tracks = p.tracks.map { if (it.videoId == videoId) it.copy(title = title, channel = author.ifBlank { it.channel }) else it }) } }
        }
    }
    fun next() { mutable.update { state -> nextLibraryTrack(state.playbackTracks, state.current?.videoId)?.let { state.copy(current = it, history = state.history + listOfNotNull(state.current)) } ?: state } }
    fun previous() { mutable.update { if (it.history.isEmpty()) it else it.copy(current = it.history.last(), history = it.history.dropLast(1)) } }
}
