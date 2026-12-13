package com.together.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.together.music.data.MusicTrack
import com.together.music.playback.PlaybackEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Device/network acceptance: proves a progressing audio-only source and native transport. */
@RunWith(AndroidJUnit4::class)
class NativePlaybackTest {
    @Test fun artworkLoadsAudioWithoutVideoAndSupportsTransport() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
        val activity = instrumentation.startActivitySync(android.content.Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        main {
            PlaybackEngine.init(instrumentation.targetContext)
            PlaybackEngine.setLifecycleResumed(true)
            PlaybackEngine.loadAndPlay(instrumentation.targetContext, MusicTrack("ZbeZy804aIc", "Playback acceptance", "YouTube"))
        }
        try {
            val deadline = System.currentTimeMillis() + 90000
            while (System.currentTimeMillis() < deadline) {
                val snap = PlaybackEngine.snapshot.value
                if (snap.error != null || (snap.isPlaying && snap.positionSec > 2)) break
                Thread.sleep(500)
            }
            val snap = PlaybackEngine.snapshot.value
            assertNull(snap.error, snap.error)
            assertTrue("Native playback never started", snap.isPlaying)
            assertTrue("Expected audio MIME, got ${snap.audioMime}", snap.audioMime.startsWith("audio/"))
            assertEquals("Artwork loaded video tracks", 0, snap.videoTrackCount)
            val first = snap.positionSec
            Thread.sleep(2500)
            assertTrue("Position did not advance", PlaybackEngine.snapshot.value.positionSec > first + 1)
            main { PlaybackEngine.pause() }
            Thread.sleep(700)
            val paused = PlaybackEngine.snapshot.value.positionSec
            Thread.sleep(1500)
            assertEquals(paused, PlaybackEngine.snapshot.value.positionSec, .3f)
            main { PlaybackEngine.seekTo(20f); PlaybackEngine.play() }
            Thread.sleep(4000)
            assertTrue("Seek/resume failed", PlaybackEngine.snapshot.value.positionSec >= 20f)
            assertEquals(0, PlaybackEngine.snapshot.value.videoTrackCount)
            android.util.Log.i("TogetherAcceptance", "PASS audioOnly mime=${snap.audioMime} videoTracks=0 progressing=true pauseSeekResume=true")
        } finally { main { activity.finish(); PlaybackEngine.releaseWebView() } }
    }
    @Test fun currentCatalogTrackUsesNativeAudioOnly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(android.content.Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        try {
            val track = kotlinx.coroutines.runBlocking {
                com.together.music.data.MusicRepository(instrumentation.targetContext).search("Gehra Hua Arijit Singh").tracks.first()
            }
            instrumentation.runOnMainSync {
                PlaybackEngine.init(instrumentation.targetContext)
                PlaybackEngine.setLifecycleResumed(true)
                PlaybackEngine.loadAndPlay(instrumentation.targetContext, track)
            }
            val deadline = System.currentTimeMillis() + 90000
            while (System.currentTimeMillis() < deadline) {
                val snap = PlaybackEngine.snapshot.value
                if (snap.error != null || (snap.isPlaying && snap.positionSec > 2)) break
                Thread.sleep(500)
            }
            val snap = PlaybackEngine.snapshot.value
            assertNull(snap.error, snap.error)
            assertTrue("Recent catalog track didn't start", snap.isPlaying && snap.positionSec > 2)
            assertTrue(snap.audioMime.startsWith("audio/"))
            assertEquals(0, snap.videoTrackCount)
            android.util.Log.i("TogetherAcceptance", "PASS recentCatalog audioOnly=true videoTracks=0")
        } finally { instrumentation.runOnMainSync { activity.finish(); PlaybackEngine.releaseWebView() } }
    }

}
