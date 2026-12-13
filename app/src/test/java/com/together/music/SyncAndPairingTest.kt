package com.together.music

import com.together.music.data.*
import com.together.music.playback.PlaybackState
import com.together.music.playback.PlaybackSynchronizer
import com.together.music.viewmodel.UiState
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SyncAndPairingTest {
    @Test fun normalizesAndValidatesSharedPairingCodes() {
        assertEquals("SUNSET2026", normalizePairingCode("sunset2026"))
        assertEquals("SUNSET2026", normalizePairingCode("  SUNSET2026  "))
        assertEquals("SUNSET2026", normalizePairingCode("SunSet2026"))
        assertNull(pairingCodeValidationError("sunset2026"))

        assertNull(normalizePairingCode("short"))
        assertNotNull(pairingCodeValidationError("short"))

        assertNull(normalizePairingCode("sunset 2026"))
        assertNotNull(pairingCodeValidationError("sunset 2026"))

        assertNull(normalizePairingCode("sunset-2026!"))
        assertNotNull(pairingCodeValidationError("sunset-2026!"))

        val hashA = hashPairingCode(normalizePairingCode("sunset2026")!!)
        val hashB = hashPairingCode(normalizePairingCode("SUNSET2026")!!)
        assertEquals(64, hashA.length)
        assertEquals(hashA, hashB)
        assertFalse(hashA.contains("SUNSET2026", ignoreCase = true))
        assertFalse(isAllowedPairingCodeHash(hashA))

        val lockedHash = hashPairingCode(normalizePairingCode("dumbdeeps")!!)
        assertEquals(LOCKED_PAIRING_CODE_HASH, lockedHash)
        assertEquals(lockedHash, hashPairingCode(normalizePairingCode("  DumbDeeps ")!!))
        assertTrue(isAllowedPairingCodeHash(lockedHash))
    }

    @Test fun validatesEmailRegistrationAndLoginInputs() {
        assertNull(validateRegistrationInput("Aarav", "aarav@example.com", "secret123", "secret123"))
        assertNotNull(validateRegistrationInput("A", "aarav@example.com", "secret123", "secret123"))
        assertNotNull(validateRegistrationInput("Aarav", "not-an-email", "secret123", "secret123"))
        assertNotNull(validateRegistrationInput("Aarav", "aarav@example.com", "123", "123"))
        assertNotNull(validateRegistrationInput("Aarav", "aarav@example.com", "secret123", "mismatch"))

        assertNull(validateLoginInput("aarav@example.com", "secret123"))
        assertNotNull(validateLoginInput("bad-email", "secret123"))
        assertNotNull(validateLoginInput("aarav@example.com", ""))
        assertNull(validateEmailOnly("aarav@example.com"))
        assertNotNull(validateEmailOnly(""))

        assertEquals(6, BUILTIN_AVATAR_KEYS.size)
        assertEquals("avatar:male_1", normalizeAvatarSelection(" avatar:male_1 "))
        assertEquals("avatar:female_3", normalizeAvatarSelection("avatar:female_3"))
        assertEquals("", normalizeAvatarSelection("https://evil.example/a.jpg"))
    }

    @Test fun serverOffsetAndDriftCorrectionSyncRemotePlayPauseSeek() {
        val localNow = 10_000L
        val serverOffset = 1_500L
        val serverNow = PlaybackSynchronizer.estimatedServerNow(localNow, serverOffset)
        assertEquals(11_500L, serverNow)

        val remotePlay = PlaybackState(playing = true, positionMs = 30_000L, updatedAt = 9_500L, revision = 3L)
        val expected = PlaybackSynchronizer.expectedPosition(remotePlay, serverNow)
        assertEquals(32_000L, expected)
        assertTrue(PlaybackSynchronizer.shouldCorrect(localMs = 29_000L, expectedMs = expected))
        assertFalse(PlaybackSynchronizer.shouldCorrect(localMs = 31_000L, expectedMs = expected))

        val remotePause = PlaybackState(playing = false, positionMs = 45_000L, updatedAt = 12_000L, revision = 4L)
        val accepted = PlaybackSynchronizer.accept(remotePlay, remotePause)
        assertFalse(accepted.playing)
        assertEquals(45_000L, PlaybackSynchronizer.expectedPosition(accepted, 20_000L))
    }

    @Test fun rejectsSelfEchoAndStaleSimultaneousRevisions() {
        assertTrue(PlaybackSynchronizer.isSelfEcho("uidA", "uidA", "cmd-1", "cmd-1"))
        assertFalse(PlaybackSynchronizer.isSelfEcho("uidB", "uidA", "cmd-1", "cmd-1"))
        assertFalse(PlaybackSynchronizer.isSelfEcho("uidA", "uidA", "cmd-2", "cmd-1"))

        val current = PlaybackState(playing = true, positionMs = 10_000L, updatedAt = 5_000L, revision = 7L)
        val stale = PlaybackState(playing = false, positionMs = 0L, updatedAt = 6_000L, revision = 6L)
        val duplicate = PlaybackState(playing = false, positionMs = 0L, updatedAt = 6_000L, revision = 7L)
        assertEquals(current, PlaybackSynchronizer.accept(current, stale))
        assertEquals(current, PlaybackSynchronizer.accept(current, duplicate))
    }

    @Test fun pairedStateUsesSharedQueueOverLocalQueue() {
        val trackA = MusicTrack("abcdefghijk", "Song A", "Artist A")
        val sharedItem = SharedQueueItem("item-1", "lmnopqrstuv", "Song B", "Artist B", addedBy = "uidB", addedByName = "Partner")
        val pairedState = UiState(
            connection = ConnectionState(configured = true, paired = true, pairId = "pair_1"),
            current = trackA,
            queue = listOf(MusicTrack("zzzzzzzzzzz", "Local Only", "Local")),
            sharedQueue = listOf(sharedItem)
        )
        assertTrue(pairedState.hasNextTrack)
        assertFalse(pairedState.copy(sharedQueue = emptyList()).hasNextTrack)
    }

    @Test fun realtimeDatabaseRulesEnforcePrivateTwoUserSecurity() {
        val rulesFile = listOf(File("database.rules.json"), File("../database.rules.json")).firstOrNull { it.isFile }
        assertNotNull("database.rules.json must exist at repository root", rulesFile)
        val rules = JSONObject(rulesFile!!.readText()).getJSONObject("rules")

        assertEquals(false, rules.getBoolean(".read"))
        assertEquals(false, rules.getBoolean(".write"))

        val pairingCodeEntry = rules.getJSONObject("pairingCodes").getJSONObject("\$codeHash")
        assertTrue(pairingCodeEntry.getString(".read").contains("auth != null"))
        assertTrue(pairingCodeEntry.getString(".read").contains(LOCKED_PAIRING_CODE_HASH))
        assertTrue(pairingCodeEntry.getString(".write").contains(LOCKED_PAIRING_CODE_HASH))
        assertTrue(pairingCodeEntry.getString(".validate").contains("'paired'"))
        assertTrue(pairingCodeEntry.getString(".validate").contains("'pending'"))
        assertTrue(pairingCodeEntry.getString(".validate").contains("jxrTVAYzETYB7NzOdHJ7uIje3X92"))
        assertTrue(pairingCodeEntry.getString(".validate").contains("5Tme1xNsZBUFVnKHtRXvnDqcxRo2"))

        val userNode = rules.getJSONObject("users").getJSONObject("\$uid")
        assertTrue(userNode.getJSONObject("pairId").getString(".validate").contains("members"))
        assertTrue(userNode.getJSONObject("pendingCodeHash").getString(".write").contains("auth.uid === \$uid"))
        assertTrue(userNode.getJSONObject("pendingCodeHash").getString(".validate").contains(LOCKED_PAIRING_CODE_HASH))
        assertTrue(userNode.getString(".read").contains("pairId"))

        val pairNode = rules.getJSONObject("pairs").getJSONObject("\$pairId")
        assertTrue(pairNode.getString(".read").contains("members"))
        assertTrue(pairNode.getString(".write").contains("!data.exists()"))
        assertTrue(pairNode.getString(".write").contains(LOCKED_PAIRING_CODE_HASH))
        assertTrue(pairNode.getString(".write").contains("5Tme1xNsZBUFVnKHtRXvnDqcxRo2"))
        assertTrue(pairNode.getJSONObject("members").getJSONObject("\$memberUid").getString(".validate").contains("firstUid"))
        assertTrue(pairNode.getJSONObject("playback").getString(".validate").contains("updatedBy"))
        assertTrue(pairNode.getJSONObject("playback").getString(".validate").contains("revision"))
        assertTrue(pairNode.getJSONObject("invite").getString(".validate").contains("'pending'"))
        assertTrue(pairNode.getJSONObject("session").getString(".validate").contains("'active'"))
        assertTrue(pairNode.getJSONObject("activity").getJSONObject("\$memberUid").getString(".write").contains("auth.uid === \$memberUid"))
        assertTrue(pairNode.getJSONObject("chat").getJSONObject("\$msgId").getString(".validate").contains("senderUid"))
        assertTrue(pairNode.getJSONObject("reaction").getString(".validate").contains("emoji"))
        assertTrue(pairNode.getJSONObject("favorites").getJSONObject("\$videoId").getString(".validate").contains("addedBy"))
        assertTrue(pairNode.getJSONObject("stats").getString(".validate").contains("minutesTogether"))
    }

    @Test fun globalAndRegionalTrendingFilterSupportsGlobalAndRegionalTracks() {
        val tamilTrack = MusicTrack("abcdefghijk", "Vaa Vaathi Full Video Song", "Think Music India")
        val teluguTrack = MusicTrack("lmnopqrstuv", "Devara Fear Song", "Aditya Music")
        val popTrack = MusicTrack("ppppppppppp", "Blinding Lights Official Audio", "The Weeknd")
        val bollywoodTrack = MusicTrack("yyyyyyyyyyy", "Kesariya Hindi Full Video Song", "T-Series")

        assertTrue(isLikelySouthMusic(tamilTrack, TrendingRegion.GLOBAL_AND_INDIA))
        assertTrue(isLikelySouthMusic(tamilTrack, TrendingRegion.TAMIL))
        assertTrue(isLikelySouthMusic(teluguTrack, TrendingRegion.GLOBAL_AND_INDIA))
        assertTrue(isLikelySouthMusic(teluguTrack, TrendingRegion.TELUGU))
        assertTrue(isLikelySouthMusic(popTrack, TrendingRegion.GLOBAL_AND_INDIA))
        assertTrue(isLikelySouthMusic(bollywoodTrack, TrendingRegion.GLOBAL_AND_INDIA))
        assertFalse(isLikelySouthMusic(bollywoodTrack, TrendingRegion.TAMIL))
    }

    @Test fun backgroundQueueAndKeepAliveSurvivesTaskRemovalOnlyWhenActive() {
        val t1 = MusicTrack("aaaaaaaaaaa", "Track One", "Artist A")
        val t2 = MusicTrack("bbbbbbbbbbb", "Track Two", "Artist B")
        val t3 = MusicTrack("ccccccccccc", "Track Three", "Artist C")

        assertTrue(PlaybackSynchronizer.shouldKeepAliveOnTaskRemoved(true, isPlaying = true, isBuffering = false, wantsPlay = true))
        assertTrue(PlaybackSynchronizer.shouldKeepAliveOnTaskRemoved(true, isPlaying = false, isBuffering = true, wantsPlay = true))
        assertFalse(PlaybackSynchronizer.shouldKeepAliveOnTaskRemoved(true, isPlaying = false, isBuffering = false, wantsPlay = false))
        assertFalse(PlaybackSynchronizer.shouldKeepAliveOnTaskRemoved(false, isPlaying = true, isBuffering = false, wantsPlay = true))

        val next = PlaybackSynchronizer.advanceNext(t1, listOf(t2, t3), emptyList())
        assertNotNull(next)
        assertEquals("bbbbbbbbbbb", next!!.current?.videoId)
        assertEquals(listOf(t3), next.queue)
        assertEquals(listOf(t1), next.history)

        val prev = PlaybackSynchronizer.rewindPrevious(next.current, next.queue, next.history)
        assertNotNull(prev)
        assertEquals("aaaaaaaaaaa", prev!!.current?.videoId)
        assertEquals(listOf(t2, t3), prev.queue)
        assertTrue(prev.history.isEmpty())
    }

    @Test fun friendlyConnectionErrorHidesTechnicalDatabaseJargon() {
        val fallback = "Couldn't connect right now. Try again shortly."
        assertEquals(fallback, friendlyConnectionError(IllegalStateException("Permission denied"), fallback))
        assertEquals(fallback, friendlyConnectionError(IllegalStateException("FirebaseDatabase write failed"), fallback))
        assertEquals(fallback, friendlyConnectionError(IllegalStateException("Deploy database.rules.json"), fallback))
        assertEquals("This code has already been used.", friendlyConnectionError(IllegalStateException("This code has already been used."), fallback))
    }
}
