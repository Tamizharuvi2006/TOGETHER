package com.together.music

import com.together.music.data.*
import com.together.music.viewmodel.RepeatMode
import com.together.music.viewmodel.UiState
import org.junit.Assert.*
import org.junit.Test

class PlaylistTest {
    private val song = MusicTrack("abcdefghijk", "Our song · తెలుగు", "Artist")
    private val other = MusicTrack("lmnopqrstuv", "Second", "Artist")

    @Test fun playlistsPersistNamesIdsMembershipAndOrder() {
        val lists = createPlaylist(createPlaylist(emptyList(), "one", "  Night drives  ", song), "two", "Slow mornings", other)
        assertEquals("Night drives", lists.first().name)
        assertEquals(lists, decodePlaylists(encodePlaylists(lists)))
    }
    @Test fun legacySavedSongsMigrateWithoutLoss() {
        val migrated = decodePlaylists(null, encodeLibrary(listOf(song, other)))
        assertEquals("Saved songs", migrated.single().name)
        assertEquals(listOf(song, other), migrated.single().tracks)
        assertTrue(decodePlaylists("[]", encodeLibrary(listOf(song))).isEmpty())
    }
    @Test fun sameSongCanBeSavedInTwoPlaylistsWithoutDuplicatesWithinEither() {
        val initial = listOf(Playlist("one", "One"), Playlist("two", "Two"))
        val saved = addToPlaylist(addToPlaylist(addToPlaylist(initial, "one", song), "one", song), "two", song)
        assertEquals(listOf(song), saved[0].tracks)
        assertEquals(listOf(song), saved[1].tracks)
    }
    @Test fun playbackUsesOnlyActivePlaylistAndNeverGlobalLibrary() {
        val lists = listOf(Playlist("one", "One", listOf(song)), Playlist("two", "Two", listOf(other)))
        assertTrue(UiState(playlists = lists).playbackTracks.isEmpty())
        val state = UiState(playlists = lists, playbackPlaylistId = "one")
        assertEquals(listOf(song), state.playbackTracks)
        assertNull(nextLibraryTrack(state.playbackTracks, song.videoId))
        assertEquals(2, state.library.size)
    }
    @Test(expected = IllegalArgumentException::class) fun blankPlaylistNameIsRejected() { createPlaylist(emptyList(), "id", "   ") }
    @Test(expected = IllegalArgumentException::class) fun savingToMissingPlaylistIsRejected() { addToPlaylist(emptyList(), "gone", song) }
    @Test fun shuffleAndRepeatAllEnableNextAtEndOfPlaylist() {
        val lists = listOf(Playlist("one", "One", listOf(song, other)))
        val atEnd = UiState(playlists = lists, playbackPlaylistId = "one", current = other)
        assertFalse(atEnd.hasNextTrack)
        assertTrue(atEnd.copy(repeatMode = RepeatMode.ALL).hasNextTrack)
        assertTrue(atEnd.copy(shuffle = true).hasNextTrack)
        assertTrue(UiState(current = song, queue = listOf(other)).hasNextTrack)
    }
}
