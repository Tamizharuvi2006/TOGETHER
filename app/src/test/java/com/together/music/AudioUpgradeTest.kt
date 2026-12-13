package com.together.music

import com.together.music.data.MusicTrack
import com.together.music.data.SharedQueueItem
import com.together.music.playback.AudioCacheManager
import com.together.music.playback.AudioQualityPreset
import com.together.music.playback.EqMath
import com.together.music.playback.EqPreset
import com.together.music.playback.PlaybackSpeedMode
import com.together.music.playback.QueueMath
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AudioUpgradeTest {
    @Test fun eqPresetAndMathResamplingClampAndRoundTrip() {
        assertEquals(EqPreset.FLAT, EqPreset.fromId(null))
        assertEquals(EqPreset.FLAT, EqPreset.fromId("unknown"))
        assertEquals(EqPreset.BASS_BOOST, EqPreset.fromId("bass_boost"))
        assertEquals(5, EqPreset.selectablePresets.size)

        val curve = EqPreset.BASS_BOOST.normalizedBands
        assertEquals(curve, EqMath.resampleBandCurve(curve, 5))

        val sevenBands = EqMath.resampleBandCurve(curve, 7)
        assertEquals(7, sevenBands.size)
        assertEquals(curve.first(), sevenBands.first(), 0.001f)
        assertEquals(curve.last(), sevenBands.last(), 0.001f)

        assertEquals((-1500).toShort(), EqMath.normalizedToMillibels(-1.5f, -1500, 1500))
        assertEquals(1500.toShort(), EqMath.normalizedToMillibels(2.0f, -1500, 1500))
        assertEquals(0.toShort(), EqMath.normalizedToMillibels(0f, -1500, 1500))

        assertEquals(0.toShort(), EqMath.bassNormalizedToStrength(-0.2f))
        assertEquals(650.toShort(), EqMath.bassNormalizedToStrength(0.65f))
        assertEquals(1000.toShort(), EqMath.bassNormalizedToStrength(1.5f))

        assertEquals("+6dB", EqMath.normalizedToDbLabel(0.4f))
        assertEquals("-6dB", EqMath.normalizedToDbLabel(-0.4f))
        assertEquals("60 Hz", EqMath.formatCenterFrequency(60_000))
        assertEquals("3.6 kHz", EqMath.formatCenterFrequency(3_600_000))

        val encoded = EqMath.encodeBandsCsv(listOf(0.5f, -0.25f, 0f, 0.75f, -0.9f))
        val decoded = EqMath.decodeBandsCsv(encoded)
        assertEquals(5, decoded.size)
        assertEquals(0.5f, decoded[0], 0.01f)
        assertEquals(-0.9f, decoded[4], 0.01f)
    }

    @Test fun playbackSpeedModesAndCacheKeysWork() {
        assertEquals(PlaybackSpeedMode.NORMAL, PlaybackSpeedMode.fromId(null))
        assertEquals(PlaybackSpeedMode.SLOWED, PlaybackSpeedMode.fromId("slowed"))
        assertEquals(0.85f, PlaybackSpeedMode.SLOWED.speed, 0.001f)
        assertEquals(0.92f, PlaybackSpeedMode.CHILL.speed, 0.001f)
        assertEquals(1.0f, PlaybackSpeedMode.NORMAL.speed, 0.001f)
        assertEquals(1.15f, PlaybackSpeedMode.SPED_UP.speed, 0.001f)

        val studioKey = AudioCacheManager.buildAudioCacheKey("abc12345678", AudioQualityPreset.STUDIO)
        val saverKey = AudioCacheManager.buildAudioCacheKey("abc12345678", AudioQualityPreset.SAVER)
        assertEquals("yt_abc12345678_studio", studioKey)
        assertEquals("yt_abc12345678_saver", saverKey)
        assertNotEquals(studioKey, saverKey)

        assertEquals("0 MB", AudioCacheManager.formatCacheSize(0L))
        assertEquals("512 KB", AudioCacheManager.formatCacheSize(512L * 1024L))
        assertEquals("12.5 MB", AudioCacheManager.formatCacheSize((12.5 * 1024.0 * 1024.0).toLong()))
    }

    @Test fun queueMathPreservesFifoPlayNextAndShuffleSelection() {
        val a = MusicTrack("aaaaaaaaaaa", "Track A", "Artist A")
        val b = MusicTrack("bbbbbbbbbbb", "Track B", "Artist B")
        val c = MusicTrack("ccccccccccc", "Track C", "Artist C")

        var queue = emptyList<MusicTrack>()
        queue = QueueMath.appendFifo(queue, a)
        queue = QueueMath.appendFifo(queue, b)
        queue = QueueMath.appendFifo(queue, b) // duplicate ignored
        assertEquals(listOf(a, b), queue)

        queue = QueueMath.appendAllFifo(queue, listOf(b, c))
        assertEquals(listOf(a, b, c), queue)

        queue = QueueMath.moveToFront(queue, c.videoId)
        assertEquals(listOf(c, a, b), queue)

        queue = QueueMath.insertNext(queue, b)
        assertEquals(listOf(b, c, a), queue)

        assertEquals(0, QueueMath.pickNextLocalIndex(queue, shuffle = false))
        val randomIdx = QueueMath.pickNextLocalIndex(queue, shuffle = true, random = Random(42))
        assertNotNull(randomIdx)
        assertTrue(randomIdx!! in queue.indices)

        val shared = listOf(
            SharedQueueItem("i1", "aaaaaaaaaaa", "Track A", "Artist A"),
            SharedQueueItem("i2", "bbbbbbbbbbb", "Track B", "Artist B"),
            SharedQueueItem("i3", "ccccccccccc", "Track C", "Artist C")
        )
        assertEquals("i1", QueueMath.pickNextSharedItem(shared, shuffle = false)?.itemId)
        val pickedShared = QueueMath.pickNextSharedItem(shared, shuffle = true, random = Random(7))
        assertNotNull(pickedShared)
        assertTrue(pickedShared in shared)
    }
}
