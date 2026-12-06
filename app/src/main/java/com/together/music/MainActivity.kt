package com.together.music

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.together.music.data.*
import com.together.music.playback.*
import com.together.music.viewmodel.*

private val Lavender = Color(0xFFA78BFA)
private val Background = Color(0xFF0B0B12)
private val Panel = Color(0xFF151522)
private val Muted = Color(0xFFA1A1B5)
private val LocalPageBottomInset = staticCompositionLocalOf { 0.dp }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val sharedId = if (intent.action == android.content.Intent.ACTION_SEND) parseVideoId(intent.getStringExtra(android.content.Intent.EXTRA_TEXT).orEmpty()) else null
        setContent { TogetherApp(sharedId) }
    }
}

@Composable private fun TogetherApp(sharedId: String? = null, vm: TogetherViewModel = viewModel()) {
    LaunchedEffect(sharedId) { sharedId?.let { vm.play(MusicTrack(it, "YouTube video", "YouTube")) } }
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf("Home") }
    var settings by remember { mutableStateOf(false) }
    var fullPlayer by remember { mutableStateOf(sharedId != null) }
    val hasNext = nextLibraryTrack(state.playbackTracks, state.current?.videoId) != null
    val layoutDirection = LocalLayoutDirection.current
    BackHandler(enabled = settings || fullPlayer || tab != "Home") {
        when { settings -> settings = false; fullPlayer -> fullPlayer = false; else -> tab = "Home" }
    }
    val scheme = darkColorScheme(primary = Lavender, onPrimary = Background, background = Background, surface = Panel, surfaceVariant = Color(0xFF202033), onSurface = Color(0xFFF5F3FA), onBackground = Color(0xFFF5F3FA), onSurfaceVariant = Muted)
    MaterialTheme(colorScheme = scheme) {
      Box(Modifier.fillMaxSize().background(Brush.verticalGradient(if (fullPlayer && !settings) listOf(Color(0xFF302443), Color(0xFF171321), Background) else listOf(Color(0xFF181122), Background, Color(0xFF130D20))))) {
        Scaffold(containerColor = Color.Transparent, contentColor = scheme.onBackground, topBar = {
            Row(Modifier.statusBarsPadding().fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (fullPlayer && !settings) {
                    IconButton(onClick = { fullPlayer = false }) { Icon(Icons.Default.KeyboardArrowDown, "Minimize player", tint = Lavender) }
                    Text("TOGETHER", fontSize = 11.sp, letterSpacing = 2.sp, color = Lavender, modifier = Modifier.weight(1f))
                } else Text(if (settings) "Settings" else tab, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { settings = !settings }) { Icon(if (settings) Icons.Default.Close else Icons.Default.MoreHoriz, if (settings) "Close settings" else "Settings", tint = Muted) }
            }
        }, bottomBar = {
            if (!settings && !fullPlayer) Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.current?.let { track ->
                    Row(Modifier.fillMaxWidth().glass(24).clickable { fullPlayer = true }.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(track, Modifier.size(40.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) { Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp); Text(track.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 11.sp) }
                        IconButton(onClick = { fullPlayer = true }) { Icon(Icons.Default.PlayArrow, "Open player", tint = Color.White) }
                        IconButton(onClick = { vm.next(); if (hasNext) fullPlayer = true }, enabled = hasNext) { Icon(Icons.Default.FastForward, "Next saved song") }
                    }
                }
                CompactBottomNav(tab) { tab = it }
            }
        }) { padding ->
          CompositionLocalProvider(LocalPageBottomInset provides padding.calculateBottomPadding()) {
            Box(Modifier.fillMaxSize().padding(start = padding.calculateStartPadding(layoutDirection), top = padding.calculateTopPadding(), end = padding.calculateEndPadding(layoutDirection))) {
                when {
                    settings -> SettingsPage(state, vm)
                    fullPlayer && state.current != null -> ListenPage(state, vm, { fullPlayer = false; tab = "Search" }, { fullPlayer = false; tab = "Library" })
                    tab == "Home" -> HomePage(state, vm, { query -> tab = "Search"; vm.query(query) }, { fullPlayer = true })
                    tab == "Search" -> SearchPage(state, vm, { fullPlayer = true })
                    tab == "Connect" -> ConnectPage(state, vm, { settings = true })
                    else -> LibraryPage(state, vm, { tab = "Search" }, { fullPlayer = true })
                }
            }
          }
        }
        state.saveTarget?.let { track -> SavePlaylistSheet(state, vm, track) }
      }
    }
}

@Composable private fun CompactBottomNav(tab: String, select: (String) -> Unit) {
    val items = listOf("Home" to Icons.Default.Home, "Library" to Icons.Default.LibraryMusic, "Search" to Icons.Default.Search, "Connect" to Icons.Default.PeopleOutline)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(54.dp)
            .clip(CircleShape)
            .background(Color(0xFF251C30))
            .border(.5.dp, Color(0xFF695478).copy(alpha = .55f), CircleShape)
            .padding(3.dp)
    ) {
        val itemWidth = maxWidth / items.size
        val offset by animateDpAsState(itemWidth * items.indexOfFirst { it.first == tab }.coerceAtLeast(0), label = "selected tab position")
        Box(Modifier.offset(x = offset).width(itemWidth).fillMaxHeight().clip(CircleShape)
            .background(Color(0xFF4B355F))
            .border(.5.dp, Color(0xFFA67FC5).copy(alpha = .65f), CircleShape))
        Row(Modifier.fillMaxSize()) {
            items.forEach { (name, icon) ->
                val selected = tab == name
                val tint by animateColorAsState(if (selected) Color(0xFFF0E5FF) else Color(0xFFA49AAF), label = "tab colour")
                Column(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).selectable(selected = selected, role = Role.Tab, onClick = { select(name) }),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
                    Text(name, color = tint, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable private fun ConnectPage(state: UiState, vm: TogetherViewModel, details: () -> Unit) {
    val connection = state.connection
    Page {
        Text("Listen with your person.", fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        Text("One private space for the two of you.", color = Muted, fontSize = 14.sp)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).background(Lavender.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) { Text(state.nickname.take(1).uppercase(), color = Lavender) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(state.nickname, fontWeight = FontWeight.Medium); Text("This phone", color = Muted, fontSize = 12.sp) }
            Text(if (connection.connectedUser != null) "Connected" else "Not connected", fontSize = 12.sp, color = if (connection.connectedUser != null) Lavender else Muted)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Available users", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = vm::refreshConnections, enabled = connection.configured && !connection.loading) { Icon(Icons.Default.Refresh, "Refresh available users", tint = if (connection.configured) Lavender else Muted.copy(alpha = .5f)) }
        }
        if (connection.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        connection.error?.let { ErrorMessage(it) }
        connection.connectedUser?.let { user ->
            Row(Modifier.fillMaxWidth().glass(20).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.People, null, tint = Lavender)
                Column(Modifier.padding(start = 12.dp)) { Text(user.nickname, fontWeight = FontWeight.SemiBold); Text("Connected to your space", color = Muted, fontSize = 12.sp) }
            }
        }
        if (!connection.configured) {
            Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Default.PeopleOutline, null, Modifier.size(48.dp), tint = Lavender)
                Text("Your person will appear here", fontSize = 19.sp, fontWeight = FontWeight.Medium)
                Text(if (BuildConfig.FIREBASE_CONFIGURED) "Firebase configuration is added. Live user connections still need to be enabled." else "Live connections need Firebase setup before available users can appear.", color = Muted, fontSize = 14.sp)
                TextButton(onClick = details) { Text("Connection details") }
            }
        } else if (connection.availableUsers.isEmpty() && !connection.loading && connection.connectedUser == null) {
            Text("Your person is offline. Ask them to open TOGETHER, then refresh.", color = Muted, fontSize = 14.sp)
        }
        connection.availableUsers.filterNot { it.id == connection.connectedUser?.id }.forEach { user ->
            Row(Modifier.fillMaxWidth().glass(20).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(Lavender.copy(alpha = .15f), CircleShape), contentAlignment = Alignment.Center) { Text(user.nickname.take(1).uppercase(), color = Lavender) }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(user.nickname, fontWeight = FontWeight.Medium); Text("Available", color = Lavender, fontSize = 12.sp) }
                Button(onClick = { vm.connectTo(user.id) }, enabled = connection.configured && connection.connectingUserId == null && connection.connectedUser == null, shape = CircleShape) { Text(if (connection.connectingUserId == user.id) "Connecting…" else "Connect", fontSize = 12.sp) }
            }
        }
    }
}

@Composable private fun HomePage(state: UiState, vm: TogetherViewModel, search: (String) -> Unit, listen: () -> Unit) {
    Page {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).background(Lavender.copy(alpha = .16f), CircleShape), contentAlignment = Alignment.Center) { Text(state.nickname.take(1), color = Lavender, fontSize = 12.sp) }
            Column(Modifier.padding(start = 10.dp).weight(1f)) { Text("You & your person", fontSize = 14.sp, fontWeight = FontWeight.Medium); Text("Local preview · partner offline", color = Muted, fontSize = 11.sp) }
            Icon(Icons.Default.PeopleOutline, null, tint = Lavender, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text("Made for two", fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(Color(0xFF514172), Color(0xFF251D3A)))).clickable { search("") }) {
            Icon(Icons.Default.GraphicEq, null, tint = Lavender.copy(alpha = .18f), modifier = Modifier.size(160.dp).align(Alignment.CenterEnd).padding(end = 12.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your song.\nYour person.", fontSize = 27.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold)
                Text("Find your next song", color = Color(0xFFD8C9F6), fontSize = 13.sp)
            }
        }
        CategoryGrid { search(it) }
        if (state.history.isNotEmpty()) {
            Text("Recently played", fontSize = 23.sp, fontWeight = FontWeight.Bold)
            state.history.takeLast(6).reversed().forEach { track -> TrackRow(track, track.channel, { vm.play(track); listen() }) }
        }
    }
}

@Composable private fun CategoryGrid(select: (String) -> Unit) {
    val groups = listOf(
        "Languages" to listOf("Tamil" to "Tamil songs", "Telugu" to "Telugu songs", "Malayalam" to "Malayalam songs", "English" to "English music"),
        "Find your mood" to listOf("Chill" to "Chill music", "Love songs" to "Love songs", "Late night" to "Late night music", "Focus" to "Focus music")
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      groups.forEach { (heading, items) ->
        Text(heading, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        items.chunked(2).forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEachIndexed { columnIndex, (label, query) ->
                    val shades = listOf(Color(0xFF67528E), Color(0xFF493A6D), Color(0xFF775A90), Color(0xFF55417B), Color(0xFF413664), Color(0xFF312842))
                    Box(Modifier.weight(1f).height(100.dp).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(shades[rowIndex * 2 + columnIndex].copy(alpha = .8f), Color(0xFF292138).copy(alpha = .7f)))).border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .2f), Lavender.copy(alpha = .05f))), RoundedCornerShape(16.dp)).clickable { select(query) }) {
                        Icon(if (columnIndex == 0) Icons.Default.Album else Icons.Default.GraphicEq, null, tint = Color.White.copy(alpha = .1f), modifier = Modifier.size(90.dp).align(Alignment.TopEnd).offset(x = 12.dp, y = (-12).dp))
                        Text(label, Modifier.align(Alignment.BottomStart).padding(14.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
      }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ListenPage(state: UiState, vm: TogetherViewModel, search: () -> Unit, library: () -> Unit) {
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    val controller = remember { PlayerController() }
    val hasNext = nextLibraryTrack(state.playbackTracks, state.current?.videoId) != null
    LaunchedEffect(state.current?.videoId) { playerError = null; position = 0f; duration = 0f; playing = false }
    Page {
        Spacer(Modifier.height(16.dp))
        val track = state.current
        if (track == null) {
            Column(Modifier.fillMaxWidth().heightIn(min = 270.dp).background(Panel, RoundedCornerShape(24.dp)).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Row(Modifier.height(76.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(18, 36, 58, 76, 44, 64, 28).forEach { height -> Box(Modifier.width(6.dp).height(height.dp).background(Lavender.copy(alpha = .8f), CircleShape)) }
                }
                Spacer(Modifier.height(28.dp))
                Text("Music, together.", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text("Start with a song you both love.", color = Muted, fontSize = 14.sp)
            }
            Primary("Find a song", Icons.Default.Search, action = search)
        } else {
            YouTubePlayer(track.videoId, controller, Modifier.fillMaxWidth().aspectRatio(1f), { p, d -> if (!seeking) position = p; duration = d }, { value -> playing = value == 1; if (value == 0 && hasNext) vm.next() }, { playerError = it }, { title, author -> vm.metadata(track.videoId, title, author) })
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(track.title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.channel, fontSize = 17.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val saved = state.library.any { it.videoId == track.videoId }
                IconButton(onClick = { vm.requestSave(track) }) { Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (saved) "Save to another playlist" else "Save song to playlist", tint = Lavender) }
            }
            playerError?.let { ErrorMessage(it) }
            Column {
                Slider(position.coerceIn(0f, duration.coerceAtLeast(1f)), { seeking = true; position = it }, onValueChangeFinished = { controller.seek(position); seeking = false }, valueRange = 0f..duration.coerceAtLeast(1f), enabled = duration > 0,
                    thumb = { Box(Modifier.size(6.dp).background(Lavender, CircleShape)) },
                    track = { Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Lavender.copy(alpha = .2f))) { Box(Modifier.fillMaxWidth((position / duration.coerceAtLeast(1f)).coerceIn(0f, 1f)).fillMaxHeight().background(Lavender)) } })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(time(position), fontSize = 12.sp, color = Muted); Text("-${time((duration - position).coerceAtLeast(0f))}", fontSize = 12.sp, color = Muted) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::previous, enabled = state.history.isNotEmpty(), modifier = Modifier.size(64.dp)) { Icon(Icons.Default.FastRewind, "Previous song", Modifier.size(42.dp)) }
                IconButton(onClick = { if (playing) controller.pause() else controller.play() }, modifier = Modifier.size(80.dp)) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(68.dp), tint = Color.White) }
                IconButton(onClick = vm::next, enabled = hasNext, modifier = Modifier.size(64.dp)) { Icon(Icons.Default.FastForward, "Next saved song", Modifier.size(42.dp)) }
            }
            if (!playing && position == 0f) Text("Tap the YouTube player to start.", fontSize = 12.sp, color = Muted, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = search) { Icon(Icons.Default.Search, "Find a song", tint = Lavender) }
            IconButton(onClick = library) { Icon(Icons.Default.LibraryMusic, "Show library", tint = Lavender) }
        }
        Text("You · Partner offline", color = Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable private fun SearchPage(state: UiState, vm: TogetherViewModel, listen: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { keyboard?.hide(); vm.submitSearch()?.let { vm.play(it); listen() }; Unit }
    Page {
        OutlinedTextField(state.query, vm::query, placeholder = { Text("Song, artist or YouTube link") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (state.query.isNotBlank()) Row { IconButton(onClick = { vm.query("") }) { Icon(Icons.Default.Close, "Clear search", Modifier.size(18.dp)) }; IconButton(onClick = submit) { Icon(Icons.Default.ArrowForward, "Search or open video", tint = Lavender) } } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }),
            shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent, unfocusedContainerColor = Color(0xFF20202B)))
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let { ErrorMessage(it) }
        if (state.searched && !state.loading && state.results.isEmpty() && state.error == null) Text("No songs found. Try another search.", color = Muted)
        state.libraryError?.let { ErrorMessage(it) }
        state.results.forEach { track -> TrackRow(track, if (track.videoId == state.current?.videoId) "Now selected" else track.channel, { keyboard?.hide(); vm.play(track); listen() }, { keyboard?.hide(); vm.requestSave(track) }, state.library.any { it.videoId == track.videoId }) }
        if (state.nextPage != null) TextButton(onClick = vm::more, enabled = !state.loading) { Text("Load more") }
        if (state.query.isBlank()) {
            Text("Search for a song or artist, or paste a YouTube video link.", color = Muted, fontSize = 13.sp)
            CategoryGrid { vm.query(it) }
        }
    }
}

private fun Modifier.glass(radius: Int = 20): Modifier = clip(RoundedCornerShape(radius.dp))
    .background(Brush.linearGradient(listOf(Color(0xFF786296).copy(alpha = .33f), Color(0xFF282032).copy(alpha = .88f))))
    .border(1.dp, Brush.linearGradient(listOf(Color(0xFFE9DDFF).copy(alpha = .3f), Lavender.copy(alpha = .08f), Lavender.copy(alpha = .2f))), RoundedCornerShape(radius.dp))

@Composable private fun LibraryPage(state: UiState, vm: TogetherViewModel, search: () -> Unit, listen: () -> Unit) {
    var selectedId by remember { mutableStateOf<String?>(null) }
    var create by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var playlistMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selected = state.playlists.firstOrNull { it.id == selectedId }
    BackHandler(enabled = selected != null) { selectedId = null }
    Page {
        if (selected == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Your playlists", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { create = true }) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(" New") }
            }
            Text("Saved on this phone · sharing setup pending", color = Muted, fontSize = 12.sp)
            state.libraryError?.let { ErrorMessage(it) }
            if (state.playlists.isEmpty()) {
                Column(Modifier.fillMaxWidth().glass().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(Icons.Default.LibraryMusic, null, Modifier.size(44.dp), tint = Lavender)
                    Text("A place for your favourites", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("Make a playlist for every mood.", color = Muted, fontSize = 14.sp)
                    Primary("Create playlist", Icons.Default.Add) { create = true }
                }
            }
            state.playlists.forEach { playlist ->
                Row(Modifier.fillMaxWidth().glass().clickable { selectedId = playlist.id }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(62.dp).background(Brush.linearGradient(listOf(Color(0xFF8263B6), Color(0xFF46305F))), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Default.LibraryMusic, null, tint = Color(0xFFEADFFF), modifier = Modifier.size(30.dp)) }
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(playlist.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${playlist.tracks.size} ${if (playlist.tracks.size == 1) "song" else "songs"}", fontSize = 12.sp, color = Muted)
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = Lavender)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selectedId = null }) { Icon(Icons.Default.ChevronLeft, "Back to playlists", tint = Lavender) }
                Text("Playlists", Modifier.weight(1f), color = Muted)
                Box {
                    IconButton(onClick = { playlistMenu = true }) { Icon(Icons.Default.MoreHoriz, "Playlist options", tint = Lavender) }
                    DropdownMenu(expanded = playlistMenu, onDismissRequest = { playlistMenu = false }) {
                        DropdownMenuItem(text = { Text("Rename playlist") }, onClick = { rename = true; playlistMenu = false })
                        DropdownMenuItem(text = { Text("Delete playlist") }, onClick = { confirmDelete = true; playlistMenu = false })
                    }
                }
            }
            Column(Modifier.fillMaxWidth().glass(24).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.LibraryMusic, null, Modifier.size(64.dp), tint = Lavender)
                Text(selected.name, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("${selected.tracks.size} saved ${if (selected.tracks.size == 1) "song" else "songs"}", color = Muted, fontSize = 13.sp)
                if (selected.tracks.isNotEmpty()) Primary("Play all", Icons.Default.PlayArrow) { vm.play(selected.tracks.first(), selected.id); listen() }
            }
            state.libraryError?.let { ErrorMessage(it) }
            OutlinedButton(onClick = search, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(" Find songs to add") }
            if (selected.tracks.isEmpty()) Text("Search for a song, tap its bookmark, and choose this playlist.", fontSize = 14.sp, color = Muted)
            selected.tracks.forEach { track ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TrackRow(track, track.channel, { vm.play(track, selected.id); listen() }) }
                    var menu by remember(selected.id, track.videoId) { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreHoriz, "Options for ${track.title}", tint = Muted) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Save to another playlist") }, onClick = { vm.requestSave(track); menu = false })
                            DropdownMenuItem(text = { Text("Remove from this playlist") }, onClick = { vm.removeSaved(selected.id, track.videoId); menu = false })
                        }
                    }
                }
            }
        }
    }
    if (create) PlaylistNameDialog("New playlist", "", { create = false }) { name -> vm.createPlaylist(name); create = false }
    if (rename && selected != null) PlaylistNameDialog("Rename playlist", selected.name, { rename = false }) { name -> vm.renamePlaylist(selected.id, name); rename = false }
    if (confirmDelete && selected != null) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${selected.name}?") }, text = { Text("Songs saved in other playlists will stay there.") }, confirmButton = { TextButton(onClick = { vm.deletePlaylist(selected.id); selectedId = null; confirmDelete = false }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

@Composable private fun PlaylistNameDialog(title: String, initialName: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        OutlinedTextField(name, { name = it.take(40) }, label = { Text("Playlist name") }, placeholder = { Text("Our favourites") }, singleLine = true, shape = RoundedCornerShape(14.dp))
    }, confirmButton = { TextButton(onClick = { save(name.trim()) }, enabled = name.isNotBlank()) { Text(if (initialName.isBlank()) "Create" else "Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SavePlaylistSheet(state: UiState, vm: TogetherViewModel, track: MusicTrack) {
    var creating by remember { mutableStateOf(state.playlists.isEmpty()) }
    var name by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = vm::dismissSave, containerColor = Color(0xFF21182F), contentColor = Color(0xFFF5F3FA), tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Save to playlist", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(track.title, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            state.libraryError?.let { ErrorMessage(it) }
            state.playlists.forEach { playlist ->
                val saved = playlist.tracks.any { it.videoId == track.videoId }
                Row(Modifier.fillMaxWidth().glass(16).clickable(enabled = !saved && !state.playlistBusy) { vm.saveTo(playlist.id, track) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LibraryMusic, null, tint = Lavender)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Text(playlist.name, fontWeight = FontWeight.Medium); Text(if (saved) "Already saved" else "${playlist.tracks.size} ${if (playlist.tracks.size == 1) "song" else "songs"}", fontSize = 12.sp, color = Muted) }
                    Icon(if (saved) Icons.Default.Check else Icons.Default.Add, null, tint = Lavender)
                }
            }
            if (creating) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("New playlist name") }, placeholder = { Text("Our favourites") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                Primary(if (state.playlistBusy) "Saving…" else "Create & save", Icons.Default.Add, name.isNotBlank() && !state.playlistBusy) { vm.createPlaylist(name.trim(), track) }
            } else TextButton(onClick = { creating = true }) { Icon(Icons.Default.Add, null); Text(" Create new playlist") }
        }
    }
}

@Composable private fun SettingsPage(state: UiState, vm: TogetherViewModel) {
    var nickname by remember(state.nickname) { mutableStateOf(state.nickname) }
    var saved by remember { mutableStateOf(false) }
    Page {
        Text("Your name", fontSize = 16.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(nickname, { nickname = it.take(24); saved = false }, placeholder = { Text("What should we call you?") }, shape = RoundedCornerShape(16.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
        Primary(if (saved) "Saved" else "Save", Icons.Default.Check, nickname.isNotBlank()) { vm.preference("nickname", nickname.trim()); saved = true }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = Color(0xFF252431))
        Text("One space. Two people.", fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Text("Use Connect to find your person and listen in your shared space. There are no room codes.", color = Muted, fontSize = 14.sp)
        Text("Local preview", color = Lavender, fontSize = 14.sp)
        Text(if (BuildConfig.FIREBASE_CONFIGURED) "Firebase configuration is added. Partner connections and shared playlists still need to be enabled. Search needs a YouTube API key." else "Partner connection needs Firebase setup. Search needs a YouTube API key. Neither is configured yet.", color = Muted, fontSize = 14.sp)
        Text("YouTube playback stays visible and pauses when you leave the app.", color = Muted, fontSize = 14.sp)
        TextButton(onClick = { vm.clearPreferences(); nickname = "You"; saved = false }) { Text("Reset preferences") }
        Text("Together · 0.1.0", color = Muted, fontSize = 12.sp)
    }
}

@Composable private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 20.dp + LocalPageBottomInset.current), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
}
@Composable private fun ErrorMessage(text: String) { Text(text, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp)) }
@Composable private fun Primary(text: String, icon: ImageVector, enabled: Boolean = true, action: () -> Unit) {
    Button(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(16.dp)) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text(text, fontWeight = FontWeight.SemiBold) }
}
@Composable private fun TrackRow(track: MusicTrack, subtitle: String, play: () -> Unit, save: (() -> Unit)? = null, saved: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = play).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(track, Modifier.size(48.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(android.text.Html.fromHtml(track.title, 0).toString(), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium); Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 12.sp) }
        if (save != null) IconButton(onClick = save) { Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (saved) "Save to another playlist" else "Save ${track.title} to playlist", tint = Lavender) }
    }
}
@Composable private fun Artwork(track: MusicTrack, modifier: Modifier) {
    if (track.thumbnail.isNotEmpty()) AsyncImage(track.thumbnail, null, modifier.clip(RoundedCornerShape(8.dp)))
    else Box(modifier.background(Panel, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Default.MusicNote, null, tint = Lavender) }
}
private fun time(seconds: Float): String { val value = seconds.toInt().coerceAtLeast(0); return "%d:%02d".format(value / 60, value % 60) }
