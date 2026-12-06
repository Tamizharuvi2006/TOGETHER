package com.together.music

import com.together.music.data.*
import com.together.music.playback.*
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun libraryRoundTripPreservesSongDetailsAndUnicode() {
        val track = MusicTrack("abcdefghijk", "Song \"One\" · தமிழ்", "Artist", "https://example.com/thumb", "2026-12-06")
        assertEquals(listOf(track), decodeLibrary(encodeLibrary(listOf(track))))
        assertTrue(decodeLibrary(null).isEmpty())
    }
    @Test fun savingTwiceDoesNotDuplicateOrOverwriteKnownMetadata() {
        val track = MusicTrack("abcdefghijk", "Actual title", "Artist")
        assertEquals(listOf(track), saveToLibrary(listOf(track), track.copy(title = "YouTube video")))
    }
    @Test fun libraryPlaybackDoesNotConsumeSavedSongs() {
        val first = MusicTrack("abcdefghijk", "First", "Artist")
        val second = MusicTrack("lmnopqrstuv", "Second", "Artist")
        val saved = decodeLibrary(encodeLibrary(listOf(first, second)))
        assertEquals(second, nextLibraryTrack(saved, first.videoId))
        assertNull(nextLibraryTrack(saved, second.videoId))
        assertEquals(first, nextLibraryTrack(saved, "not-in-library"))
        assertEquals(listOf(first, second), saved)
    }
    @Test fun unifiedSearchDistinguishesSongNamesFromVideoLinks() {
        assertEquals(MusicInput.Name("HelloWorld1"), parseMusicInput("HelloWorld1"))
        assertEquals(MusicInput.Name("A. R. Rahman"), parseMusicInput("  A. R. Rahman  "))
        assertEquals(MusicInput.Video("abcdefghijk"), parseMusicInput("youtu.be/abcdefghijk?si=123"))
        assertEquals(MusicInput.Video("abcdefghijk"), parseMusicInput("https://music.youtube.com/watch?v=abcdefghijk"))
        assertEquals(MusicInput.Video("abcdefghijk"), parseMusicInput("www.youtube.com/live/abcdefghijk"))
        assertEquals(MusicInput.InvalidLink, parseMusicInput("https://evil.example/watch?v=abcdefghijk"))
        assertEquals(MusicInput.InvalidLink, parseMusicInput("https://youtube.com/playlist?list=123"))
        assertEquals(MusicInput.InvalidLink, parseMusicInput("ftp://youtube.com/watch?v=abcdefghijk"))
    }
    @Test fun parsesSearchAndPagination() {
        val page = parseSearch("""{"items":[{"id":{"videoId":"abcdefghijk"},"snippet":{"title":"Real title","channelTitle":"Artist","publishedAt":"2026-01-01","thumbnails":{"default":{"url":"https://example.com/thumb.jpg"}}}}],"nextPageToken":"next"}""")
        assertEquals("abcdefghijk", page.tracks.single().videoId)
        assertEquals("Artist", page.tracks.single().channel)
        assertEquals("next", page.nextPage)
    }
    @Test fun acceptsOnlyYouTubeLinks() {
        assertEquals("abcdefghijk", parseVideoId("https://youtu.be/abcdefghijk?si=123"))
        assertEquals("abcdefghijk", parseVideoId("https://www.youtube.com/watch?v=abcdefghijk&t=1"))
        assertEquals("abcdefghijk", parseVideoId("https://youtube.com/shorts/abcdefghijk"))
        assertNull(parseVideoId("https://evil.example/watch?v=abcdefghijk"))
        assertNull(parseVideoId("short"))
    }
    @Test fun playingPositionUsesElapsedServerTime() { assertEquals(6000, PlaybackSynchronizer.expectedPosition(PlaybackState(true, 1000, 5000), 10000)) }
    @Test fun pausedPositionAndFutureTimestampDoNotAdvance() {
        assertEquals(1000, PlaybackSynchronizer.expectedPosition(PlaybackState(false, 1000, 5000), 10000))
        assertEquals(1000, PlaybackSynchronizer.expectedPosition(PlaybackState(true, 1000, 10000), 5000))
    }
    @Test fun staleAndDuplicateRevisionsAreRejected() {
        val current = PlaybackState(revision = 4)
        assertEquals(current, PlaybackSynchronizer.accept(current, PlaybackState(true, revision = 3)))
        assertEquals(current, PlaybackSynchronizer.accept(current, PlaybackState(true, revision = 4)))
        assertTrue(PlaybackSynchronizer.accept(current, PlaybackState(true, revision = 5)).playing)
    }
    @Test fun driftHasTolerance() { assertFalse(PlaybackSynchronizer.shouldCorrect(1000, 2500)); assertTrue(PlaybackSynchronizer.shouldCorrect(1000, 4000)) }
}
