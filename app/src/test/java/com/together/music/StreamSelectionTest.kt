package com.together.music
import com.together.music.data.parseYtmWatchNextRadio
import com.together.music.playback.AudioChannelMode
import com.together.music.playback.AudioQualityPreset
import com.together.music.playback.audioQualityTierRank
import com.together.music.playback.effectiveBitrateKbps
import com.together.music.playback.isSurroundStream
import com.together.music.playback.originalAudioRank
import com.together.music.playback.routeStereoFloat
import com.together.music.playback.routeStereoShort
import org.junit.Assert.*
import org.junit.Test
class StreamSelectionTest {
    @Test fun channelRoutingHandlesLeftRightBothAndSwap() {
        val (bl, br) = routeStereoShort(1000, -500, AudioChannelMode.BOTH)
        assertEquals(1000.toShort(), bl)
        assertEquals((-500).toShort(), br)

        val (sl, sr) = routeStereoShort(1000, -500, AudioChannelMode.SWAP)
        assertEquals((-500).toShort(), sl)
        assertEquals(1000.toShort(), sr)

        val (ll, lr) = routeStereoShort(1000, 1000, AudioChannelMode.LEFT)
        assertTrue(ll > 0)
        assertEquals(0.toShort(), lr)

        val (rl, rr) = routeStereoShort(1000, 1000, AudioChannelMode.RIGHT)
        assertEquals(0.toShort(), rl)
        assertTrue(rr > 0)

        val (fl, fr) = routeStereoFloat(0.6f, -0.2f, AudioChannelMode.SWAP)
        assertEquals(-0.2f, fl, 0.0001f)
        assertEquals(0.6f, fr, 0.0001f)

        assertEquals(AudioChannelMode.RIGHT, AudioChannelMode.LEFT.swapped())
        assertEquals(AudioChannelMode.LEFT, AudioChannelMode.RIGHT.swapped())
    }
    @Test fun prefersOriginalToAutomaticDub() {
        assertTrue(originalAudioRank("https://example.com/audio?xtags=acont%3Doriginal%3Alang%3Den") <
            originalAudioRank("https://example.com/audio?xtags=acont%3Ddubbed-auto%3Alang%3Dhi"))
    }
    @Test fun regularSingleTrackIsOriginal() { assertEquals(0, originalAudioRank("https://example.com/audio?id=1")) }
    @Test fun descriptiveTrackIsNotOriginal() { assertEquals(1, originalAudioRank("https://example.com/audio?xtags=acont%3Ddescriptive%3Alang%3Den")) }
    @Test fun highQualityPrefers256AndOpusOverLowerStreams() {
        assertTrue(audioQualityTierRank(774, 256, AudioQualityPreset.STUDIO, preferDolby = false) < audioQualityTierRank(251, 160, AudioQualityPreset.STUDIO, preferDolby = false))
        assertTrue(audioQualityTierRank(251, 160, AudioQualityPreset.HIGH, preferDolby = false) < audioQualityTierRank(140, 128, AudioQualityPreset.HIGH, preferDolby = false))
        assertTrue(audioQualityTierRank(328, 384, AudioQualityPreset.STUDIO, preferDolby = true) < audioQualityTierRank(251, 160, AudioQualityPreset.STUDIO, preferDolby = true))
        assertTrue(audioQualityTierRank(249, 50, lowData = true) < audioQualityTierRank(251, 160, lowData = true))
        assertEquals(256, effectiveBitrateKbps(0, 256_000, 774))
        assertEquals(160, effectiveBitrateKbps(0, 0, 251))
        assertTrue(isSurroundStream(328, "audio/mp4"))
        assertFalse(isSurroundStream(251, "audio/webm"))
    }
    @Test fun parsesWatchNextUpNextRadioTracksCleanly() {
        val sampleJson = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "musicQueueRenderer": {
                            "content": {
                              "playlistPanelRenderer": {
                                "contents": [
                                  {
                                    "playlistPanelVideoRenderer": {
                                      "videoId": "34Na4j8AVgA",
                                      "title": { "runs": [{ "text": "Starboy ft. Daft Punk" }] },
                                      "longBylineText": { "runs": [{ "text": "The Weeknd" }, { "text": " • " }, { "text": "2.8B views" }, { "text": " • " }, { "text": "13M likes" }] },
                                      "lengthText": { "runs": [{ "text": "4:34" }] },
                                      "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/starboy=w544-h544" }] }
                                    }
                                  },
                                  {
                                    "playlistPanelVideoRenderer": {
                                      "videoId": "longmix1234",
                                      "title": { "runs": [{ "text": "1 Hour Study Mix" }] },
                                      "longBylineText": { "runs": [{ "text": "Mixed Radio" }] },
                                      "lengthText": { "runs": [{ "text": "58:00" }] }
                                    }
                                  }
                                ]
                              }
                            }
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
          }
        }
        """.trimIndent()
        val parsed = parseYtmWatchNextRadio(sampleJson)
        assertEquals(1, parsed.size)
        assertEquals("34Na4j8AVgA", parsed[0].videoId)
        assertEquals("Starboy ft. Daft Punk", parsed[0].title)
        assertEquals("The Weeknd", parsed[0].channel)
        assertEquals(274, parsed[0].durationSec)
    }
}
