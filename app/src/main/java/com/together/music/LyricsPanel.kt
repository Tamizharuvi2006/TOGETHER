package com.together.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.together.music.data.*
import kotlinx.coroutines.CancellationException

private val sharedLyricsRepository by lazy { LyricsRepository() }
private val selectedLyrics = mutableMapOf<String, SongLyrics>()

@Composable
fun LyricsPanel(track: MusicTrack, position: Float, duration: Float, onSeek: (Float) -> Unit) {
    val repository = remember { sharedLyricsRepository }
    var query by remember(track.videoId, track.title) { mutableStateOf(cleanLyricsQuery(track.title)) }
    var submitted by remember(track.videoId, track.title) { mutableStateOf(query) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember(track.videoId) { mutableStateOf(true) }
    var error by remember(track.videoId) { mutableStateOf<String?>(null) }
    var candidates by remember(track.videoId) { mutableStateOf(emptyList<SongLyrics>()) }
    var lyrics by remember(track.videoId) { mutableStateOf<SongLyrics?>(null) }
    var choose by remember(track.videoId) { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    LaunchedEffect(track.videoId, submitted, retry) {
        loading = true; error = null; lyrics = null; candidates = emptyList()
        try {
            candidates = repository.search(submitted)
            lyrics = selectedLyrics[track.videoId] ?: chooseLyrics(track, candidates, duration)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Couldn't load lyrics. Please retry." }
        finally { loading = false }
    }
    val active = lyrics?.takeIf { it.synced }?.let { lyricIndexAt(it.lines, (position * 1000).toLong()) } ?: -1
    LaunchedEffect(active, follow, lyrics?.id) {
        if (follow && active >= 0) listState.animateScrollToItem((active - 1).coerceAtLeast(0))
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text("LYRICS", color = Color(0xFFC8B6FF), fontSize = 11.sp, letterSpacing = 2.sp, modifier = Modifier.weight(1f))
            if (lyrics?.synced == true) Text(if (follow) "Following · tap to unlock" else "Tap to follow", color = Color(0xFFB9DFA9), fontSize = 10.sp,
                modifier = Modifier.clickable { follow = !follow })
        }
        when {
            loading -> {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFFC8B6FF))
                Text("Finding the words…", color = Color(0xFF9DA49E), fontSize = 14.sp)
            }
            lyrics != null && !choose -> {
                val song = lyrics!!
                Text("${if (song.synced) "Synced" else "Plain lyrics"} · LRCLIB", color = Color(0xFF9DA49E), fontSize = 11.sp)
                if (song.instrumental) Text("Instrumental · no lyrics", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                else LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = 20.dp, bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    itemsIndexed(song.lines) { index, line ->
                        Text(line.text.ifBlank { "♪" }, fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold,
                            color = if (!song.synced || index == active) Color(0xFFF1BAD6) else Color(0xFF9DA49E).copy(alpha = .6f),
                            modifier = Modifier.fillMaxWidth().clickable(enabled = line.timeMs != null) { line.timeMs?.let { onSeek(it / 1000f) } })
                    }
                }
                TextButton(onClick = { choose = true }) { Text("Different lyrics?") }
            }
            else -> {
                Text(if (error != null) "Lyrics couldn't load" else "Find the right words", fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Text(error ?: "No confident match for this version. Search by song title and artist, then choose a match.", color = Color(0xFF9DA49E), fontSize = 12.sp)
                OutlinedTextField(query, { query = it }, placeholder = { Text("Song title and artist") }, singleLine = true, shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) { submitted = query; retry++ } }))
                TextButton(onClick = { if (query.isNotBlank()) { submitted = query; retry++ } }) { Text("Search lyrics") }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(candidates) { _, candidate ->
                        Column(Modifier.fillMaxWidth().clickable { lyrics = candidate; selectedLyrics[track.videoId] = candidate; choose = false; follow = true }.padding(vertical = 8.dp)) {
                            Text(candidate.title, fontWeight = FontWeight.SemiBold)
                            Text("${candidate.artist} · ${if (candidate.synced) "Synced" else "Plain"}", color = Color(0xFF9DA49E), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
