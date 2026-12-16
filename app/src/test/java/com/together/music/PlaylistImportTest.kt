package com.together.music

import com.together.music.data.SharedPlaylist
import com.together.music.data.SharedPlaylistTrack
import com.together.music.data.extractJioSaavnPlaylistToken
import com.together.music.data.extractUrlFromSharedText
import com.together.music.data.extractYouTubePlaylistId
import com.together.music.data.parseJioSaavnHtmlInitialData
import com.together.music.data.parseJioSaavnPlaylistJson
import com.together.music.data.parseSongLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistImportTest {
    @Test
    fun extractsJioSaavnTokenFromShareTextAndUrl() {
        val shareText = "Check out my playlist, my, on JioSaavn. - https://www.saavn.com/s/playlist/8dc55c121c0400562fcc4677564a937f/my/MqZd4315IlkV3Xpvr9dnYw__?referrer=svn_source=share"
        val url = extractUrlFromSharedText(shareText)
        assertEquals(
            "https://www.saavn.com/s/playlist/8dc55c121c0400562fcc4677564a937f/my/MqZd4315IlkV3Xpvr9dnYw__?referrer=svn_source=share",
            url
        )
        assertEquals("MqZd4315IlkV3Xpvr9dnYw__", extractJioSaavnPlaylistToken(url!!))
    }

    @Test
    fun extractsYouTubePlaylistBrowseId() {
        assertEquals(
            "VLPL1234567890abcd",
            extractYouTubePlaylistId("https://music.youtube.com/playlist?list=PL1234567890abcd&si=xyz")
        )
        assertNull(extractYouTubePlaylistId("https://www.saavn.com/s/playlist/abc/my/MqZd4315IlkV3Xpvr9dnYw__"))
    }

    @Test
    fun parsesJioSaavnV4AndLegacyPlaylistPayloads() {
        val v4Json = """
            {
              "title": "my &amp; more",
              "list": [
                {
                  "title": "Kanmani Anbodu",
                  "more_info": {
                    "artistMap": {
                      "primary_artists": [{"name": "Ilaiyaraaja"}, {"name": "S. Janaki"}]
                    }
                  }
                },
                {
                  "title": "Vaseegara",
                  "more_info": { "singers": "Bombay Jayashri" }
                }
              ]
            }
        """.trimIndent()
        val (title, entries) = parseJioSaavnPlaylistJson(v4Json)
        assertEquals("my & more", title)
        assertEquals(listOf("Kanmani Anbodu" to "Ilaiyaraaja, S. Janaki", "Vaseegara" to "Bombay Jayashri"), entries)

        val html = """<html><script>window.__INITIAL_DATA__ = {"playlist":{"listname":"Late Night","songs":[{"song":"Kesariya","primary_artists":"Arijit Singh"}]}};</script></html>"""
        val htmlParsed = parseJioSaavnHtmlInitialData(html)
        assertNotNull(htmlParsed)
        assertEquals("Late Night", htmlParsed!!.first)
        assertEquals(listOf("Kesariya" to "Arijit Singh"), htmlParsed.second)
    }

    @Test
    fun parsesMultilineSongListAndSharedPlaylistConversion() {
        val lines = parseSongLines("1. Munbe Vaa - A.R. Rahman\n• Nenjukkul Peidhidum\n\nhttps://example.com\nVaseegara")
        assertEquals(listOf("Munbe Vaa - A.R. Rahman", "Nenjukkul Peidhidum", "Vaseegara"), lines)

        val shared = SharedPlaylist(
            playlistId = "pl_1",
            name = "my",
            tracks = listOf(SharedPlaylistTrack(videoId = "abcdefghijk", title = "Song", channel = "Artist"))
        )
        val localView = shared.toPlaylist()
        assertEquals("pl_1", localView.id)
        assertEquals(1, localView.tracks.size)
        assertEquals("abcdefghijk", localView.tracks.first().videoId)
    }
}
