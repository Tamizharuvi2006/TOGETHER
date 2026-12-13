package com.together.music

import com.together.music.data.*
import org.junit.Assert.*
import org.junit.Test

class LyricsTest {
    @Test fun parsesFractionsAndRepeatedTimestamps() {
        val lines = parseLrc("[00:01.2][00:03.045]Line\n[00:02]Middle")
        assertEquals(listOf(1200L, 2000L, 3045L), lines.map { it.timeMs })
        assertEquals(listOf("Line", "Middle", "Line"), lines.map { it.text })
    }
    @Test fun offsetAndMetadataDoNotBecomeLyrics() {
        val lines = parseLrc("[ar:Artist]\n[offset:-500]\n[00:00.20]Start\n[01:02.30]Later")
        assertEquals(listOf(0L, 61800L), lines.map { it.timeMs })
    }
    @Test fun seekSelectsCorrectLineAndHandlesBeforeStart() {
        val lines = parseLrc("[00:02]First\n[00:05]Second")
        assertEquals(-1, lyricIndexAt(lines, 1000))
        assertEquals(0, lyricIndexAt(lines, 2000))
        assertEquals(1, lyricIndexAt(lines, 5000))
    }
    @Test fun wrongSongAndWrongDurationAreNotAutoSelected() {
        val track = MusicTrack("abcdefghijk", "Artist - Our Song (Official Video)", "Artist")
        val lines = listOf(LyricLine(0, "Line"))
        val candidates = listOf(SongLyrics(1, "Another Song", "Artist", 180.0, lines), SongLyrics(2, "Our Song", "Artist", 250.0, lines))
        assertNull(chooseLyrics(track, candidates, 180f))
    }
    @Test fun sameTitleFromUnrelatedArtistRequiresManualChoice() {
        val track = MusicTrack("abcdefghijk", "Love Birds - Music Video | Hiphop Tamizha", "Saregama Tamil")
        val unrelated = SongLyrics(3, "Love Birds", "Unrelated Artist", 180.0, listOf(LyricLine(0, "Line")))
        assertNull(chooseLyrics(track, listOf(unrelated), 180f))
    }
    @Test fun selectsMatchingTimedVersion() {
        val track = MusicTrack("abcdefghijk", "Artist - Our Song (Official Video)", "Artist")
        val candidates = listOf(SongLyrics(1, "Our Song", "Artist", 180.0, listOf(LyricLine(null, "Plain"))),
            SongLyrics(2, "Our Song", "Artist", 180.0, listOf(LyricLine(0, "Timed"))))
        assertEquals(2L, chooseLyrics(track, candidates, 180f)?.id)
    }
}
