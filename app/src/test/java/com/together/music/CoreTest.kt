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
    @Test fun artworkFallbackOrderAndLetterboxDetection() {
        val pasted = MusicTrack("abcdefghijk", "YouTube video", "YouTube")
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg",
                "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"
            ),
            pasted.artworkUrls()
        )
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/abcdefghijk/mqdefault.jpg",
                "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"
            ),
            pasted.artworkUrls(preferHighRes = false)
        )
        assertTrue(isLetterboxedYouTubeThumb("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"))
        assertFalse(isLetterboxedYouTubeThumb("https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg"))
    }
    @Test fun parsesIsoDurationsAndFiltersMusicRelevance() {
        assertEquals(253, parseIsoDurationSeconds("PT4M13S"))
        assertEquals("4:13", formatDuration(253))
        assertEquals(3665, parseIsoDurationSeconds("PT1H1M5S"))
        assertEquals("1:01:05", formatDuration(3665))

        val candidates = listOf(
            MusicTrack("vlog1234567", "My Daily Vlog in Chennai", "Random Vlogger"),
            MusicTrack("short123456", "Song #shorts", "Clips"),
            MusicTrack("tut12345678", "Munbe Vaa Guitar Tutorial Chords Lesson", "Guitar Teacher"),
            MusicTrack("song1234567", "Munbe Vaa", "Shreya Ghoshal - Topic"),
            MusicTrack("nonemb12345", "Blocked Song", "Label"),
            MusicTrack("indie123456", "Amsham", "Aksomaniac")
        )
        val details = mapOf(
            "vlog1234567" to VideoDetails("vlog1234567", 620, "10:20", "22", true, "none"),
            "short123456" to VideoDetails("short123456", 28, "0:28", "10", true, "none"),
            "tut12345678" to VideoDetails("tut12345678", 480, "8:00", "27", true, "none"),
            "song1234567" to VideoDetails("song1234567", 358, "5:58", "10", true, "none"),
            "nonemb12345" to VideoDetails("nonemb12345", 240, "4:00", "10", false, "none"),
            "indie123456" to VideoDetails("indie123456", 281, "4:41", "10", true, "none")
        )
        val ranked = filterAndRankMusicResults("Munbe Vaa", candidates, details)
        assertEquals(listOf("song1234567", "indie123456"), ranked.map { it.videoId })
        assertEquals("5:58", ranked.first().durationText)
    }

    @Test fun rejectsLongJukeboxesAndParsesYouTubeMusicSongsAndPlaylists() {
        val longJukebox = MusicTrack("juke1234567", "Best of 2025 - Malayalam Jukebox", "Sony Music")
        val ranked = filterAndRankMusicResults(
            "Malayalam hits",
            listOf(longJukebox),
            mapOf("juke1234567" to VideoDetails("juke1234567", 3600, "1:00:00", "10", true, "none"))
        )
        assertTrue(ranked.isEmpty())

        val ytmTrack = MusicTrack(
            "tOaizzQG8Cw",
            "Pavazha Malli",
            "Sai Abhyankkar",
            "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj",
            ytmTrack.artworkUrls(preferHighRes = true).first()
        )

        val searchJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": {"videoId": "song1111111"},
                                    "flexColumns": [
                                      {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Hey Minnale"}]}}},
                                      {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Haricharan • 33M views • 3:49"}]}}}
                                    ],
                                    "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/art=w120-h120-l90-rj"}]}}}
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": {"videoId": "long2222222"},
                                    "flexColumns": [
                                      {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "1 Hour Mix"}]}}},
                                      {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Mix Channel • 1:05:00"}]}}}
                                    ]
                                  }
                                }
                              ],
                              "continuations": [{"nextContinuationData": {"continuation": "tok123"}}]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val page = parseYtmSongsSearch(searchJson)
        assertEquals(listOf("song1111111"), page.tracks.map { it.videoId })
        assertEquals("Haricharan", page.tracks.single().channel)
        assertEquals("3:49", page.tracks.single().durationText)
        assertEquals("https://lh3.googleusercontent.com/art=w544-h544-l90-rj", page.tracks.single().thumbnail)
        assertEquals("ytm:tok123", page.nextPage)

        val playlistJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicPlaylistShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": {"videoId": "trk11111111"},
                              "flexColumns": [
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Veezha Veera"}]}}},
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Tippu & Sai Abhyankkar"}]}}}
                              ],
                              "fixedColumns": [
                                {"musicResponsiveListItemFixedColumnRenderer": {"text": {"runs": [{"text": "3:59"}]}}}
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val plTracks = parseYtmPlaylistTracks(playlistJson)
        assertEquals(listOf("trk11111111"), plTracks.map { it.videoId })
        assertEquals(239, plTracks.single().durationSec)
    }
}
