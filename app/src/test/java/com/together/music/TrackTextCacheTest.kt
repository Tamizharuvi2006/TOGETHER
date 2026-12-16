package com.together.music

import com.together.music.playback.TrackTextCache
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackTextCacheTest {
    @Test
    fun cleanDisplayTitleDecodesNamedAndNumericEntities() {
        val raw = "Arijit Singh &amp; Shreya &quot;Live&#39;s&quot; &#x27;2026&#39; &lt;Mix&gt;"
        val expected = "Arijit Singh & Shreya \"Live's\" '2026' <Mix>"
        assertEquals(expected, TrackTextCache.cleanDisplayTitle(raw))
        // Second call exercises cache hit path cleanly.
        assertEquals(expected, TrackTextCache.cleanDisplayTitle(raw))
    }

    @Test
    fun cleanShortTitleStripsVideoTagsAndReusesCache() {
        val raw = "Kesariya (Official Video) | Brahmastra &amp; Arijit Singh"
        assertEquals("Kesariya", TrackTextCache.cleanShortTitle(raw))
        assertEquals("Kesariya", TrackTextCache.cleanShortTitle(raw))
        assertEquals("", TrackTextCache.cleanShortTitle(""))
        assertEquals("", TrackTextCache.cleanDisplayTitle(""))
    }

    @Test
    fun lruEvictionDoesNotFailBeyondCapacity() {
        for (i in 0 until 400) {
            val input = "Track $i &amp; Mix"
            assertEquals("Track $i & Mix", TrackTextCache.cleanDisplayTitle(input))
            assertEquals("Track $i & Mix", TrackTextCache.cleanShortTitle(input))
        }
    }
}
