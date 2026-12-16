package com.together.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.together.music.data.*
import com.together.music.playback.*
import com.together.music.update.*
import com.together.music.viewmodel.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

private val Lavender = Color(0xFFC8B6FF)
private val Rose = Color(0xFFF1BAD6)
private val Mint = Color(0xFFB9DFA9)
private val Background = Color(0xFF080A09)
private val Panel = Color(0xFF171A18)
private val Muted = Color(0xFF9DA49E)
private val LocalPageBottomInset = staticCompositionLocalOf { 0.dp }

class MainActivity : ComponentActivity() {
    private val sharedVideoId = mutableStateOf<String?>(null)
    private val sharedPlaylistText = mutableStateOf<String?>(null)
    private val pendingInviteAction = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        InviteNotifier.ensureChannels(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 701)
        }
        handleIncomingIntent(intent)
        setContent {
            TogetherApp(
                sharedId = sharedVideoId.value,
                onConsumeSharedId = { sharedVideoId.value = null },
                sharedPlaylist = sharedPlaylistText.value,
                onConsumeSharedPlaylist = { sharedPlaylistText.value = null },
                inviteAction = pendingInviteAction.value,
                onConsumeInviteAction = { pendingInviteAction.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val rawText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val extractedUrl = extractUrlFromSharedText(rawText) ?: rawText
                if (extractJioSaavnPlaylistToken(extractedUrl) != null ||
                    isJioSaavnUrl(extractedUrl) ||
                    extractYouTubePlaylistId(extractedUrl) != null
                ) {
                    sharedPlaylistText.value = extractedUrl
                } else {
                    parseVideoId(extractedUrl)?.let {
                        sharedVideoId.value = it
                    }
                }
            }
            InviteNotifier.ACTION_ACCEPT_INVITE,
            InviteNotifier.ACTION_DECLINE_INVITE,
            InviteNotifier.ACTION_OPEN_CONNECT,
            InviteNotifier.ACTION_OPEN_UPDATES -> {
                pendingInviteAction.value = intent.action
            }
        }
    }
}

private enum class AuthMode { LOGIN, REGISTER, FORGOT_PASSWORD }

@Composable private fun TogetherApp(
    sharedId: String? = null,
    onConsumeSharedId: () -> Unit = {},
    sharedPlaylist: String? = null,
    onConsumeSharedPlaylist: () -> Unit = {},
    inviteAction: String? = null,
    onConsumeInviteAction: () -> Unit = {},
    vm: TogetherViewModel = viewModel()
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val appUpdate by vm.appUpdate.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val activityContext = LocalContext.current
    var tab by remember { mutableStateOf("Home") }
    var moodOnly by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var fullPlayer by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var playerPalette by remember { mutableStateOf(PlayerPalette()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                PlaybackEngine.setLifecycleResumed(true)
                PlaybackEngine.refreshHeadphoneStatus(activityContext)
                vm.onAppResumedForUpdate(activityContext)
            } else if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                vm.persistPlaybackState()
                PlaybackEngine.setLifecycleResumed(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(tab, settings, fullPlayer) {
        val connectVisible = tab == "Connect" && !settings && !fullPlayer
        PlaybackEngine.setConnectTabVisible(connectVisible)
        if (connectVisible) InviteNotifier.dismissChatNotification(activityContext)
    }
    val connection = state.connection

    LaunchedEffect(state.canAccessMusic) {
        if (!state.canAccessMusic) {
            tab = "Home"
            settings = false
            fullPlayer = false
            showQueueSheet = false
            vm.closeMix()
        } else {
            vm.loadHomeFeed()
        }
    }
    LaunchedEffect(sharedId, state.canAccessMusic) {
        if (sharedId != null && state.canAccessMusic) {
            vm.play(MusicTrack(sharedId, "YouTube video", "YouTube"))
            fullPlayer = true
            onConsumeSharedId()
        }
    }
    LaunchedEffect(sharedPlaylist, state.canAccessMusic) {
        if (sharedPlaylist != null && state.canAccessMusic) {
            tab = "Library"
            settings = false
            fullPlayer = false
            vm.openImportPlaylistSheet(prefill = sharedPlaylist)
            onConsumeSharedPlaylist()
        }
    }
    LaunchedEffect(inviteAction, state.canAccessMusic) {
        if (inviteAction != null && state.canAccessMusic) {
            when (inviteAction) {
                InviteNotifier.ACTION_ACCEPT_INVITE -> {
                    vm.respondToInvite(true)
                    tab = "Connect"
                }
                InviteNotifier.ACTION_DECLINE_INVITE -> vm.respondToInvite(false)
                InviteNotifier.ACTION_OPEN_CONNECT -> tab = "Connect"
                InviteNotifier.ACTION_OPEN_UPDATES -> {
                    settings = true
                    vm.checkForAppUpdate(manual = true)
                }
            }
            onConsumeInviteAction()
        }
    }
    LaunchedEffect(state.playerOpenSignal) {
        if (state.playerOpenSignal > 0 && state.current != null && !settings) {
            fullPlayer = true
        }
    }
    LaunchedEffect(state.current?.videoId) {
        if (state.current == null) playerPalette = PlayerPalette()
    }

    val hasNext = state.hasNextTrack
    val layoutDirection = LocalLayoutDirection.current
    BackHandler(enabled = state.canAccessMusic && (settings || fullPlayer || (tab == "Home" && state.activeMix != null) || tab != "Home")) {
        when {
            settings -> settings = false
            fullPlayer -> fullPlayer = false
            tab == "Home" && state.activeMix != null -> vm.closeMix()
            else -> tab = "Home"
        }
    }
    val scheme = darkColorScheme(primary = Lavender, onPrimary = Background, background = Background, surface = Panel, surfaceVariant = Color(0xFF202033), onSurface = Color(0xFFF5F3FA), onBackground = Color(0xFFF5F3FA), onSurfaceVariant = Muted)
    MaterialTheme(colorScheme = scheme) {
      Surface(color = Color.Transparent, contentColor = scheme.onBackground, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Background, Background)))) {
            when {
                !connection.configured -> {
                    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(Modifier.fillMaxWidth().glass(20).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.PeopleOutline, null, Modifier.size(44.dp), tint = Lavender)
                            Text("Connection unavailable", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text("Sync service is temporarily unavailable.", color = Muted, fontSize = 13.sp)
                        }
                    }
                }
                !connection.authChecked || (connection.authUser != null && !connection.profileLoaded) -> {
                    TogetherStartupLoading()
                }
                connection.authUser == null -> AuthScreen(connection, vm)
                !state.canAccessMusic -> PairingCodeScreen(connection, vm)
                else -> {
                    Scaffold(containerColor = Color.Transparent, contentColor = scheme.onBackground, topBar = {
                        when {
                            settings -> {
                                Row(Modifier.statusBarsPadding().fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Settings", fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { settings = false }) { Icon(Icons.Default.Close, "Close settings", tint = Muted) }
                                }
                            }
                            tab == "Home" && state.activeMix == null -> {
                                HomeTopHeader(
                                    state = state,
                                    moodOnly = moodOnly,
                                    onMoodChange = { moodOnly = it },
                                    onOpenConnect = { tab = "Connect" },
                                    onOpenSettings = { settings = true }
                                )
                            }
                            tab == "Search" || tab == "Connect" || tab == "Library" || (tab == "Home" && state.activeMix != null) -> Unit
                            else -> {
                                Row(Modifier.statusBarsPadding().fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tab, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { settings = true }) { Icon(Icons.Default.MoreHoriz, "Settings", tint = Muted) }
                                }
                            }
                        }
                    }, bottomBar = {
                        if (!settings && !fullPlayer) Box(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.24f to Background.copy(alpha = .90f),
                                        1f to Background
                                    )
                                )
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp)
                                .padding(top = 12.dp, bottom = 10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.current?.let { track ->
                                    MiniPlayerBarHost(
                                        track = track,
                                        vm = vm,
                                        accent = playerPalette.accent,
                                        hasNext = hasNext,
                                        saved = state.library.any { it.videoId == track.videoId },
                                        onOpen = { fullPlayer = true },
                                        onSave = { vm.requestSave(track) }
                                    )
                                }
                                CompactBottomNav(tab) {
                                    vm.closeMix()
                                    tab = it
                                }
                            }
                        }
                    }) { padding ->
                      CompositionLocalProvider(LocalPageBottomInset provides padding.calculateBottomPadding()) {
                        Box(Modifier.fillMaxSize().padding(start = padding.calculateStartPadding(layoutDirection), top = padding.calculateTopPadding(), end = padding.calculateEndPadding(layoutDirection))) {
                            when {
                                settings -> SettingsPage(state, vm)
                                tab == "Home" -> HomePage(
                                    state = state,
                                    moodOnly = moodOnly,
                                    vm = vm,
                                    openSearch = { tab = "Search" },
                                    listen = { fullPlayer = true }
                                )
                                tab == "Search" -> SearchPage(state, vm, { fullPlayer = true }, { settings = true })
                                tab == "Connect" -> ConnectPage(
                                    state = state,
                                    vm = vm,
                                    onSearchQuery = { q -> vm.query(q); tab = "Search" },
                                    onOpenPlayer = { fullPlayer = true },
                                    onOpenSettings = { settings = true }
                                )
                                else -> LibraryPage(state, vm, { tab = "Search" }, { fullPlayer = true })
                            }
                        }
                      }
                    }
                    val incomingInvite = state.sessionInvite?.takeIf {
                        it.status == "pending" && it.fromUid != state.connection.authUser?.uid
                    }
                    AnimatedVisibility(
                        visible = incomingInvite != null && !settings,
                        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(tween(200)),
                        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(tween(180))
                    ) {
                        incomingInvite?.let { inv ->
                            Row(
                                Modifier
                                    .statusBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Panel.copy(alpha = .97f))
                                    .border(1.dp, Lavender.copy(alpha = .5f), RoundedCornerShape(18.dp))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.NotificationsActive, null, tint = Mint, modifier = Modifier.size(22.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${inv.fromName} invited you", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFF7F5FC))
                                    Text(
                                        if (inv.trackTitle.isNotBlank()) "Listening to \"${inv.trackTitle}\""
                                        else "Tap Accept to listen & queue together",
                                        color = Muted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(onClick = { vm.respondToInvite(false) }) {
                                    Text("Decline", color = Muted, fontSize = 12.sp)
                                }
                                Button(
                                    onClick = { vm.respondToInvite(true); tab = "Connect" },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Background),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("Accept", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = fullPlayer && state.current != null && !settings,
                        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(220)),
                        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(200))
                    ) {
                        state.current?.let { track ->
                            ListenPageHost(
                                track = track,
                                state = state,
                                palette = playerPalette,
                                onPaletteExtracted = { playerPalette = it },
                                onCollapse = { fullPlayer = false },
                                onOpenSettings = { settings = true },
                                onOpenQueue = { showQueueSheet = true },
                                vm = vm,
                                search = { fullPlayer = false; tab = "Search" },
                                library = { fullPlayer = false; tab = "Library" }
                            )
                        }
                    }
                    if (showQueueSheet) {
                        QueueBottomSheet(state, vm, onDismiss = { showQueueSheet = false })
                    }
                    val tracksToSave = remember(state.saveTarget, state.bulkSaveTracks) {
                        state.saveTarget?.let(::listOf) ?: state.bulkSaveTracks
                    }
                    if (tracksToSave.isNotEmpty()) {
                        SavePlaylistSheet(state, vm, tracksToSave)
                    }
                    if (state.showImportPlaylistSheet) {
                        ImportPlaylistSheet(state, vm)
                    }
                }
            }
            val availableRelease = appUpdate.availableRelease
            if (availableRelease != null && !appUpdate.dismissed) {
                AppUpdateDialog(
                    updateState = appUpdate,
                    release = availableRelease,
                    onUpdate = { vm.startAppUpdate(activityContext) },
                    onGrantPermission = { AppUpdater.launchInstallUnknownAppsSettings(activityContext) },
                    onInstallNow = { vm.installPendingUpdate(activityContext) },
                    onOpenBrowser = {
                        runCatching {
                            activityContext.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(availableRelease.apkUrl))
                            )
                        }
                    },
                    onDismiss = vm::dismissUpdatePrompt
                )
            }
        }
      }
    }
}

@Composable private fun AppUpdateDialog(
    updateState: AppUpdateState,
    release: AppReleaseInfo,
    onUpdate: () -> Unit,
    onGrantPermission: () -> Unit,
    onInstallNow: () -> Unit,
    onOpenBrowser: () -> Unit,
    onDismiss: () -> Unit
) {
    val totalMb = (updateState.totalBytes.takeIf { it > 0L } ?: release.apkSizeBytes) / (1024.0 * 1024.0)
    val downloadedMb = updateState.downloadedBytes / (1024.0 * 1024.0)
    AlertDialog(
        onDismissRequest = {
            if (updateState.phase != UpdatePhase.DOWNLOADING) onDismiss()
        },
        containerColor = Color(0xFF171824),
        titleContentColor = Color(0xFFF5F3FA),
        textContentColor = Muted,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when (updateState.phase) {
                        UpdatePhase.DOWNLOADING -> "Downloading update"
                        UpdatePhase.NEEDS_INSTALL_PERMISSION -> "Permission needed"
                        UpdatePhase.READY_TO_INSTALL -> "Ready to install"
                        UpdatePhase.ERROR -> "Update couldn't finish"
                        else -> "Update available"
                    },
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("v${release.versionName}", color = Lavender, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (updateState.phase) {
                    UpdatePhase.DOWNLOADING -> {
                        LinearProgressIndicator(
                            progress = { (updateState.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                            color = Lavender,
                            trackColor = Background.copy(alpha = .5f)
                        )
                        val sizeText = if (totalMb > 0.1) {
                            String.format(Locale.US, "%.1f / %.1f MB · %d%%", downloadedMb, totalMb, updateState.progressPercent)
                        } else {
                            "${updateState.progressPercent}%"
                        }
                        Text(sizeText, color = Color(0xFFE7E2F7), fontSize = 13.sp)
                    }
                    UpdatePhase.NEEDS_INSTALL_PERMISSION -> {
                        Text(
                            "Allow TOGETHER to install updates on this phone once, then it will launch the installer automatically.",
                            fontSize = 13.sp
                        )
                    }
                    UpdatePhase.READY_TO_INSTALL -> {
                        Text("TOGETHER v${release.versionName} is downloaded and ready to install.", fontSize = 13.sp)
                    }
                    UpdatePhase.ERROR -> {
                        Text(updateState.error ?: "Could not download the update.", color = Rose, fontSize = 13.sp)
                    }
                    else -> {
                        Text(
                            if (release.notes.isNotBlank()) release.notes.take(260)
                            else "A newer version of TOGETHER is ready to download and install.",
                            fontSize = 13.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (updateState.phase) {
                UpdatePhase.DOWNLOADING -> TextButton(onClick = onDismiss) { Text("Hide") }
                UpdatePhase.NEEDS_INSTALL_PERMISSION -> Button(
                    onClick = onGrantPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = Lavender, contentColor = Background)
                ) { Text("Allow & Install") }
                UpdatePhase.READY_TO_INSTALL -> Button(
                    onClick = onInstallNow,
                    colors = ButtonDefaults.buttonColors(containerColor = Lavender, contentColor = Background)
                ) { Text("Install now") }
                UpdatePhase.ERROR -> Button(
                    onClick = onUpdate,
                    colors = ButtonDefaults.buttonColors(containerColor = Lavender, contentColor = Background)
                ) { Text("Retry") }
                else -> Button(
                    onClick = onUpdate,
                    colors = ButtonDefaults.buttonColors(containerColor = Lavender, contentColor = Background)
                ) { Text("Update") }
            }
        },
        dismissButton = {
            when (updateState.phase) {
                UpdatePhase.DOWNLOADING -> Unit
                UpdatePhase.ERROR -> TextButton(onClick = onOpenBrowser) { Text("Browser") }
                else -> TextButton(onClick = onDismiss) { Text("Later") }
            }
        }
    )
}

@Composable private fun TogetherStartupLoading() {
    val transition = rememberInfiniteTransition(label = "Starting TOGETHER")
    val phase by transition.animateFloat(
        0f, 6.28318f,
        infiniteRepeatable(tween(1300, easing = LinearEasing)),
        label = "Loading waveform"
    )
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Lavender.copy(alpha = .15f), Mint.copy(alpha = .05f), Background),
                    radius = 900f
                )
            )
            .background(Background.copy(alpha = .45f))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                Modifier.height(64.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(Lavender, Mint, Lavender, Rose, Lavender).forEachIndexed { index, color ->
                    val wave = kotlin.math.abs(kotlin.math.sin(phase + index * .7f))
                    Box(Modifier.width(9.dp).height((20 + 36 * wave).dp).background(color, CircleShape))
                }
            }
            Text("TOGETHER", fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.5.sp, color = Color(0xFFF7F5FC))
            Text("Opening your space…", color = Muted, fontSize = 12.sp, letterSpacing = .4.sp)
        }
        Text(
            "Music feels better together",
            color = Muted.copy(alpha = .68f),
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
        )
    }
}

@Composable private fun AuthScreen(connection: ConnectionState, vm: TogetherViewModel) {
    var mode by remember { mutableStateOf(AuthMode.LOGIN) }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var showConfirmPassword by remember { mutableStateOf(false) }
    var selectedAvatarKey by remember { mutableStateOf(BUILTIN_AVATAR_KEYS.first()) }
    var localError by remember { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current

    fun switchMode(next: AuthMode) {
        mode = next
        localError = null
        vm.clearConnectionError()
    }

    fun submitCurrent() {
        keyboard?.hide()
        when (mode) {
            AuthMode.REGISTER -> {
                val validation = validateRegistrationInput(username, email, password, confirmPassword)
                if (validation != null) {
                    localError = validation
                } else {
                    localError = null
                    vm.register(username, email, password, confirmPassword, selectedAvatarKey)
                }
            }
            AuthMode.LOGIN -> {
                val validation = validateLoginInput(email, password)
                if (validation != null) {
                    localError = validation
                } else {
                    localError = null
                    vm.login(email, password)
                }
            }
            AuthMode.FORGOT_PASSWORD -> {
                val validation = validateEmailOnly(email)
                if (validation != null) {
                    localError = validation
                } else {
                    localError = null
                    vm.sendPasswordReset(email)
                }
            }
        }
    }

    AmbientAuthCanvas {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(2.dp))
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (mode == AuthMode.REGISTER) 14.dp else 22.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                    if (mode != AuthMode.REGISTER) {
                        Box(
                            Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Lavender.copy(alpha = .28f), Color(0xFF6D28D9).copy(alpha = .24f))
                                    )
                                )
                                .border(1.dp, Lavender.copy(alpha = .42f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.MusicNote, null, tint = Lavender, modifier = Modifier.size(25.dp))
                        }
                    }
                    Text(
                        "TOGETHER",
                        color = Lavender.copy(alpha = .92f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 3.2.sp
                    )
                    Text(
                        when (mode) {
                            AuthMode.REGISTER -> "Create your account"
                            AuthMode.LOGIN -> "Welcome back"
                            AuthMode.FORGOT_PASSWORD -> "Reset password"
                        },
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        when (mode) {
                            AuthMode.REGISTER -> "Create an account to get started."
                            AuthMode.LOGIN -> "Sign in to continue."
                            AuthMode.FORGOT_PASSWORD -> "Enter your email to get a reset link."
                        },
                        color = Muted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                }

                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(if (mode == AuthMode.REGISTER) 10.dp else 14.dp)
                ) {
                    if (mode != AuthMode.FORGOT_PASSWORD) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Panel)
                                .border(1.dp, Color.White.copy(alpha = .07f), RoundedCornerShape(14.dp))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(AuthMode.LOGIN to "Log in", AuthMode.REGISTER to "Register").forEach { (item, label) ->
                                val active = mode == item
                                val bg by animateColorAsState(
                                    if (active) Color(0xFF26223A) else Color.Transparent,
                                    tween(180),
                                    label = "auth tab"
                                )
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(bg)
                                        .then(
                                            if (active) Modifier.border(1.dp, Lavender.copy(alpha = .28f), RoundedCornerShape(10.dp))
                                            else Modifier
                                        )
                                        .clickable(enabled = !connection.authBusy) { switchMode(item) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label,
                                        color = if (active) Color(0xFFF7F5FC) else Muted,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }

                    if (mode == AuthMode.REGISTER) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Choose an avatar",
                                    color = Color(0xFFB3B1C6),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 2.dp)
                                )
                                Text(
                                    avatarLabel(selectedAvatarKey),
                                    color = Lavender,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            AvatarStripSelector(
                                selectedKey = selectedAvatarKey,
                                enabled = !connection.authBusy,
                                onSelect = { selectedAvatarKey = it }
                            )
                        }

                        TogetherField(
                            value = username,
                            onValueChange = { username = it.take(30); localError = null; vm.clearConnectionError() },
                            label = "Username",
                            placeholder = "Username",
                            leadingIcon = Icons.Outlined.Person,
                            imeAction = ImeAction.Next,
                            enabled = !connection.authBusy
                        )
                    }

                    TogetherField(
                        value = email,
                        onValueChange = { email = it; localError = null; vm.clearConnectionError() },
                        label = "Email",
                        placeholder = "you@example.com",
                        leadingIcon = Icons.Outlined.Email,
                        keyboardType = KeyboardType.Email,
                        imeAction = if (mode == AuthMode.FORGOT_PASSWORD) ImeAction.Done else ImeAction.Next,
                        onDone = { if (mode == AuthMode.FORGOT_PASSWORD) submitCurrent() },
                        enabled = !connection.authBusy
                    )

                    if (mode != AuthMode.FORGOT_PASSWORD) {
                        TogetherField(
                            value = password,
                            onValueChange = { password = it; localError = null; vm.clearConnectionError() },
                            label = "Password",
                            placeholder = "••••••••",
                            leadingIcon = Icons.Outlined.Lock,
                            keyboardType = KeyboardType.Password,
                            imeAction = if (mode == AuthMode.REGISTER) ImeAction.Next else ImeAction.Done,
                            isPassword = true,
                            passwordVisible = showPassword,
                            onTogglePassword = { showPassword = !showPassword },
                            onDone = { if (mode == AuthMode.LOGIN) submitCurrent() },
                            enabled = !connection.authBusy
                        )
                    }

                    if (mode == AuthMode.REGISTER) {
                        TogetherField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it; localError = null; vm.clearConnectionError() },
                            label = "Confirm password",
                            placeholder = "Repeat your password",
                            leadingIcon = Icons.Outlined.Lock,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            isPassword = true,
                            passwordVisible = showConfirmPassword,
                            onTogglePassword = { showConfirmPassword = !showConfirmPassword },
                            onDone = ::submitCurrent,
                            enabled = !connection.authBusy
                        )
                    }

                    if (mode == AuthMode.LOGIN) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            Text(
                                "Forgot password?",
                                color = Lavender,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !connection.authBusy) { switchMode(AuthMode.FORGOT_PASSWORD) }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }

                    connection.passwordResetNotice?.let { AuthInfoBanner(it) }
                    (localError ?: connection.error)?.let { AuthErrorBanner(it) }

                    Spacer(Modifier.height(2.dp))

                    AuthPrimaryButton(
                        text = when (mode) {
                            AuthMode.LOGIN -> if (connection.authBusy) "Logging in…" else "Log in"
                            AuthMode.REGISTER -> if (connection.authBusy) "Creating account…" else "Create account"
                            AuthMode.FORGOT_PASSWORD -> if (connection.authBusy) "Sending reset link…" else "Send reset link"
                        },
                        busy = connection.authBusy,
                        enabled = !connection.authBusy,
                        onClick = ::submitCurrent
                    )

                    if (mode == AuthMode.FORGOT_PASSWORD) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { switchMode(AuthMode.LOGIN) }, enabled = !connection.authBusy) {
                                Text("Back to log in", color = Muted, fontSize = 13.sp)
                            }
                        }
                    }
                }
                }

                Row(
                    Modifier.padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (mode != AuthMode.FORGOT_PASSWORD) {
                        Text(
                            if (mode == AuthMode.LOGIN) "New to TOGETHER?" else "Already have an account?",
                            color = Muted,
                            fontSize = 13.sp
                        )
                        Text(
                            if (mode == AuthMode.LOGIN) "Create account" else "Log in",
                            color = Lavender,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !connection.authBusy) {
                                    switchMode(if (mode == AuthMode.LOGIN) AuthMode.REGISTER else AuthMode.LOGIN)
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    } else {
                        Text("TOGETHER", color = Muted.copy(alpha = .7f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable private fun PairingCodeScreen(connection: ConnectionState, vm: TogetherViewModel) {
    val authUser = connection.authUser ?: return
    val keyboard = LocalSoftwareKeyboardController.current
    var codeInput by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var showAvatarPicker by remember { mutableStateOf(false) }

    fun submitCode() {
        keyboard?.hide()
        val validation = pairingCodeValidationError(codeInput)
        if (validation != null) {
            localError = validation
        } else {
            localError = null
            vm.submitPairingCode(codeInput)
        }
    }

    AmbientAuthCanvas {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Clean user bar
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Panel)
                            .border(1.dp, Color.White.copy(alpha = .07f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !connection.authBusy) { showAvatarPicker = true }
                        ) {
                            ProfileAvatar(authUser.displayName, authUser.photoUrl, Modifier.fillMaxSize())
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(authUser.displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .background(
                                            if (connection.presenceStatus == PresenceStatus.CONNECTED) Color(0xFF4ADE80) else Muted,
                                            CircleShape
                                        )
                                )
                                Text(
                                    when (connection.presenceStatus) {
                                        PresenceStatus.CONNECTED -> "Online · Tap photo to update"
                                        PresenceStatus.CONNECTING -> "Connecting…"
                                        PresenceStatus.DISCONNECTED -> "Offline · Check internet"
                                    },
                                    color = Muted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        TextButton(onClick = vm::signOut, enabled = !connection.authBusy) {
                            Text("Log out", color = Muted, fontSize = 12.sp)
                        }
                    }

                    if (!authUser.emailVerified && authUser.email.isNotBlank()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Lavender.copy(alpha = .09f))
                                .border(1.dp, Lavender.copy(alpha = .24f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Verify your email", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Lavender)
                            Text(
                                connection.verificationNotice ?: "Check ${authUser.email} to confirm your email address.",
                                color = Muted,
                                fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "I've verified",
                                    color = Color(0xFFF5F3FA),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Lavender.copy(alpha = .22f))
                                        .clickable(enabled = !connection.authBusy) { vm.refreshAuthUser() }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                                Text(
                                    "Resend",
                                    color = Lavender,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !connection.authBusy) { vm.resendVerificationEmail() }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                Column(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("PRIVATE PAIRING", color = Lavender.copy(alpha = .92f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.6.sp)
                        Text("Connect with your person", fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                        Text("Enter the same private code on both phones.", color = Muted, fontSize = 14.sp)
                    }

                    if (connection.presenceStatus != PresenceStatus.CONNECTED) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Panel)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Connection interrupted", color = Muted, fontSize = 13.sp)
                            Text(
                                "Retry",
                                color = Lavender,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { vm.refreshConnections() }
                            )
                        }
                    }

                    if (connection.waitingForPartner) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xFF171528))
                                .border(1.dp, Lavender.copy(alpha = .30f), RoundedCornerShape(18.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.2.dp, color = Lavender)
                                Text("Waiting for your person to enter the same code.", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            }
                            Text(
                                "Once both phones submit the matching code, TOGETHER opens automatically.",
                                color = Muted,
                                fontSize = 13.sp
                            )
                        }
                        OutlinedButton(
                            onClick = vm::refreshConnections,
                            enabled = !connection.pairingBusy,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Retry") }
                    } else {
                        TogetherField(
                            value = codeInput,
                            onValueChange = {
                                codeInput = it.take(64)
                                localError = null
                                vm.clearConnectionError()
                            },
                            label = "Private code",
                            placeholder = "Enter your code",
                            supportingText = "At least 8 letters or numbers · Case-insensitive",
                            leadingIcon = Icons.Outlined.VpnKey,
                            imeAction = ImeAction.Done,
                            onDone = ::submitCode,
                            enabled = !connection.pairingBusy && !connection.authBusy
                        )

                        AuthPrimaryButton(
                            text = if (connection.pairingBusy) "Connecting…" else "Connect",
                            busy = connection.pairingBusy || connection.loading,
                            enabled = !connection.pairingBusy && !connection.authBusy,
                            onClick = ::submitCode
                        )
                    }

                    (localError ?: connection.error)?.let { AuthErrorBanner(it) }
                }

                Text(
                    "Only two people can pair per code.",
                    color = Muted.copy(alpha = .65f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                )
            }
        }
    }

    if (showAvatarPicker) {
        AvatarPickerDialog(
            currentKey = authUser.photoUrl,
            name = authUser.displayName,
            busy = connection.authBusy,
            onSelect = { key ->
                vm.updateProfilePhoto(key)
                showAvatarPicker = false
            },
            onDismiss = { showAvatarPicker = false }
        )
    }
}

@Composable private fun AmbientAuthCanvas(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF08080F))
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xFF1A122B),
                        0.38f to Color(0xFF0D0B17),
                        0.72f to Color(0xFF08080F),
                        1.0f to Color(0xFF08080F)
                    )
                )
        )
        content()
    }
}

@Composable private fun TogetherField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    label: String? = null,
    supportingText: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePassword: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val borderColor by animateColorAsState(
        if (focused) Lavender.copy(alpha = .68f) else Color.White.copy(alpha = .08f),
        tween(150),
        label = "field border"
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label != null) {
            Text(
                label,
                color = if (focused) Color(0xFFF5F3FA) else Color(0xFFB3B1C6),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 2.dp)
            )
        }
        TextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            interactionSource = interactionSource,
            placeholder = { Text(placeholder, color = Color(0xFF6B6A7E), fontSize = 15.sp) },
            leadingIcon = {
                Icon(
                    leadingIcon,
                    null,
                    tint = if (focused) Lavender else Muted.copy(alpha = .75f),
                    modifier = Modifier.size(19.dp)
                )
            },
            trailingIcon = if (isPassword && onTogglePassword != null) {
                {
                    IconButton(onClick = onTogglePassword) {
                        Icon(
                            if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            if (passwordVisible) "Hide password" else "Show password",
                            tint = Muted.copy(alpha = .8f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            } else null,
            visualTransformation = if (isPassword && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            textStyle = TextStyle(color = Color(0xFFF5F3FA), fontSize = 15.sp),
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Panel,
                unfocusedContainerColor = Panel,
                disabledContainerColor = Color(0xFF100F19),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                cursorColor = Lavender,
                focusedTextColor = Color(0xFFF5F3FA),
                unfocusedTextColor = Color(0xFFF5F3FA)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .border(1.dp, borderColor, RoundedCornerShape(14.dp))
        )
        if (supportingText != null) {
            Text(supportingText, color = Muted.copy(alpha = .75f), fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp))
        }
    }
}

@Composable private fun AuthPrimaryButton(
    text: String,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Lavender,
            contentColor = Color(0xFF0A0912),
            disabledContainerColor = Lavender.copy(alpha = .45f),
            disabledContentColor = Color(0xFF0A0912).copy(alpha = .75f)
        ),
        modifier = Modifier.fillMaxWidth().height(52.dp)
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF0A0912))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable private fun AuthErrorBanner(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFEF4444).copy(alpha = .12f))
            .border(1.dp, Color(0xFFEF4444).copy(alpha = .28f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Default.ErrorOutline, null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(17.dp))
        Text(text, color = Color(0xFFFCA5A5), fontSize = 13.sp)
    }
}

@Composable private fun AuthInfoBanner(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Lavender.copy(alpha = .12f))
            .border(1.dp, Lavender.copy(alpha = .28f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Default.CheckCircleOutline, null, tint = Lavender, modifier = Modifier.size(17.dp))
        Text(text, color = Color(0xFFE9E2FF), fontSize = 13.sp)
    }
}

@Composable private fun MiniPlayerBarHost(
    track: MusicTrack,
    vm: TogetherViewModel,
    accent: Color,
    hasNext: Boolean,
    saved: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit
) {
    val playback by vm.playback.collectAsStateWithLifecycle()
    MiniPlayerBar(
        track = track,
        playback = playback,
        accent = accent,
        hasNext = hasNext,
        saved = saved,
        onOpen = onOpen,
        onSave = onSave,
        onToggle = vm::togglePlayPause,
        onNext = vm::next
    )
}

@Composable private fun MiniPlayerBar(
    track: MusicTrack,
    playback: PlaybackSnapshot,
    accent: Color,
    hasNext: Boolean,
    saved: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit
) {
    val progress = if (playback.durationSec > 0f) (playback.positionSec / playback.durationSec).coerceIn(0f, 1f) else 0f
    val displayTitle = remember(track.videoId, track.title) { TrackTextCache.cleanShortTitle(track.title) }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1A1E1C).copy(alpha = .95f))
            .border(.8.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(20.dp))
            .clickable(onClick = onOpen)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TrackArtwork(track, Modifier.size(44.dp), cornerRadius = 11.dp, targetSizePx = 144)
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
                Text(
                    displayTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(track.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 11.sp)
            }
            IconButton(onClick = onSave, modifier = Modifier.size(38.dp)) {
                Icon(
                    if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    if (saved) "Saved" else "Save song",
                    tint = if (saved) Rose else Color.White.copy(alpha = .78f),
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(onClick = onToggle, modifier = Modifier.size(40.dp)) {
                Icon(
                    if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (playback.isPlaying) "Pause" else "Play",
                    tint = Lavender,
                    modifier = Modifier.size(24.dp)
                )
            }
            IconButton(onClick = onNext, enabled = hasNext, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Default.SkipNext,
                    "Next song",
                    tint = if (hasNext) Color.White else Color.White.copy(alpha = .30f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(2.5.dp).background(Color.White.copy(alpha = .08f))) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Brush.horizontalGradient(listOf(Lavender, accent))))
        }
    }
}

@Composable private fun CompactBottomNav(tab: String, select: (String) -> Unit) {
    val items = listOf("Home" to Icons.Default.Home, "Library" to Icons.Default.LibraryMusic, "Search" to Icons.Default.Search, "Connect" to Icons.Default.PeopleOutline)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(60.dp)
            .clip(CircleShape)
            .background(Color(0xFF151816).copy(alpha = .97f))
            .border(.8.dp, Color.White.copy(alpha = .11f), CircleShape)
            .padding(3.dp)
    ) {
        val itemWidth = maxWidth / items.size
        val offset by animateDpAsState(itemWidth * items.indexOfFirst { it.first == tab }.coerceAtLeast(0), label = "selected tab position")
        Box(Modifier.offset(x = offset).width(itemWidth).fillMaxHeight().clip(CircleShape)
            .background(Lavender))
        Row(Modifier.fillMaxSize()) {
            items.forEach { (name, icon) ->
                val selected = tab == name
                val tint by animateColorAsState(if (selected) Background else Muted, label = "tab colour")
                Column(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).selectable(selected = selected, role = Role.Tab, onClick = { select(name) }),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
                    Text(name, color = tint, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable private fun ConnectPage(
    state: UiState,
    vm: TogetherViewModel,
    onSearchQuery: (String) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val headphonesConnected by remember(vm) {
        vm.playback.map { it.headphonesConnected }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val connection = state.connection
    val partner = connection.connectedUser
    val act = state.partnerActivity
    val session = state.pairSession
    val invite = state.sessionInvite
    val myUid = connection.authUser?.uid.orEmpty()
    var confirmUnlink by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var messageInput by remember { mutableStateOf("") }
    var showSplitSheet by remember { mutableStateOf(false) }
    val chatListState = rememberLazyListState()

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            chatListState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 10.dp + LocalPageBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (connection.paired && partner != null) {
            val partnerStatusText = when {
                connection.presenceStatus != PresenceStatus.CONNECTED -> "Reconnecting…"
                partner.online -> "Online"
                partner.lastSeenMs > 0L -> "Last seen ${DateUtils.getRelativeTimeSpanString(partner.lastSeenMs)}"
                else -> "Offline"
            }
            val pendingIncoming = invite?.status == "pending" && invite.fromUid != myUid
            val pendingOutgoing = invite?.status == "pending" && invite.fromUid == myUid

            // Partner Status & Invite Top Card
            Column(Modifier.fillMaxWidth().glass(18).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box {
                        ProfileAvatar(partner.nickname, partner.photoUrl, Modifier.size(48.dp))
                        Box(
                            Modifier
                                .size(12.dp)
                                .align(Alignment.BottomEnd)
                                .background(if (partner.online) Mint else Muted, CircleShape)
                                .border(2.dp, Panel, CircleShape)
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(partner.nickname, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            partnerStatusText,
                            color = if (partner.online) Mint else Muted,
                            fontSize = 12.sp
                        )
                    }
                    when {
                        pendingIncoming -> {
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(Mint)
                                    .clickable { vm.respondToInvite(true) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Default.Check, null, tint = Background, modifier = Modifier.size(15.dp))
                                Text("Accept", color = Background, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        session.active -> {
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(Mint.copy(alpha = .18f))
                                    .border(.8.dp, Mint.copy(alpha = .45f), CircleShape)
                                    .clickable { vm.leaveSession() }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(Modifier.size(7.dp).background(Mint, CircleShape))
                                Text("Listening", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        else -> {
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (pendingOutgoing) Panel else Lavender)
                                    .border(.8.dp, if (pendingOutgoing) Lavender.copy(alpha = .4f) else Color.Transparent, CircleShape)
                                    .clickable { vm.sendSessionInvite() }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Default.NotificationsActive,
                                    null,
                                    tint = if (pendingOutgoing) Lavender else Background,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    if (pendingOutgoing) "Ring again" else "Invite",
                                    color = if (pendingOutgoing) Lavender else Background,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.MoreVert, "Options", tint = Muted, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Earbud Split (L / R / Swap)") },
                                leadingIcon = { Icon(Icons.Default.Headphones, null) },
                                onClick = { menuOpen = false; showSplitSheet = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Reconnect") },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                onClick = { menuOpen = false; vm.refreshConnections() }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                leadingIcon = { Icon(Icons.Default.Settings, null) },
                                onClick = { menuOpen = false; onOpenSettings() }
                            )
                            DropdownMenuItem(
                                text = { Text("Unlink partner", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Default.LinkOff, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; confirmUnlink = true }
                            )
                        }
                    }
                }

                // Live Partner Activity Banner (what partner is searching or listening to)
                val activityText = when {
                    act.status == "searching" && act.query.isNotBlank() ->
                        "${partner.nickname} is searching: \"${act.query}\""
                    act.status == "listening" && act.title.isNotBlank() ->
                        "${partner.nickname} listening: ${act.title}"
                    else -> ""
                }
                if (activityText.isNotBlank()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Background.copy(alpha = .55f))
                            .clickable(enabled = act.status == "searching" && act.query.isNotBlank()) {
                                onSearchQuery(act.query)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            if (act.status == "searching") Icons.Default.Search else Icons.Default.GraphicEq,
                            null,
                            tint = Lavender,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(activityText, color = Lavender, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (act.status == "searching") {
                            Text("View", color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        } else if (act.status == "listening" && act.videoId.isNotBlank()) {
                            Text(
                                "Tune in",
                                color = Background,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Mint)
                                    .clickable { vm.tuneInPartner() }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (state.pairStats.songsTogether > 0L || state.pairStats.minutesTogether > 0L) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Background.copy(alpha = .45f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Together stats",
                            color = Muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "${state.pairStats.songsTogether} songs · ${state.pairStats.minutesTogether}m listened",
                            color = Lavender,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Quick Earbud Split / Headphone Strip
                if (headphonesConnected || session.active || state.channelMode != AudioChannelMode.BOTH) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Headphones, null, tint = if (headphonesConnected) Mint else Muted, modifier = Modifier.size(15.dp))
                        val splitText = if (session.active && session.partnerChannel != null && state.channelMode != AudioChannelMode.BOTH) {
                            "You: ${state.channelMode.shortLabel} · ${partner.nickname}: ${session.partnerChannel.shortLabel}"
                        } else {
                            "Audio: ${state.channelMode.label}"
                        }
                        Text(splitText, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Random",
                            color = Lavender,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Background.copy(alpha = .55f))
                                .clickable { vm.randomizeChannelSplit() }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                        Text(
                            "Swap",
                            color = Mint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Background.copy(alpha = .55f))
                                .clickable { vm.swapChannelSplit() }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            connection.error?.let { ErrorMessage(it) }
            if (connection.loading || connection.pairingBusy) LinearProgressIndicator(Modifier.fillMaxWidth())

            // Real-time Chat Thread
            LazyColumn(
                state = chatListState,
                modifier = Modifier.weight(1f).fillMaxWidth().glass(18).padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.chatMessages.isEmpty()) {
                    item(key = "chat_empty") {
                        Box(Modifier.fillParentMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "Chat with ${partner.nickname} while you listen or share songs together.",
                                color = Muted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    items(state.chatMessages, key = { it.msgId }) { msg ->
                        val isMine = msg.senderUid == myUid
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
                        ) {
                            Column(
                                Modifier
                                    .widthIn(max = 270.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (isMine) Lavender else Background.copy(alpha = .8f))
                                    .border(
                                        .8.dp,
                                        if (isMine) Color.Transparent else Color.White.copy(alpha = .08f),
                                        RoundedCornerShape(16.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    msg.text,
                                    color = if (isMine) Background else Color(0xFFF5F3FA),
                                    fontSize = 14.sp
                                )
                                if (msg.trackVideoId.isNotBlank()) {
                                    Row(
                                        Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isMine) Background.copy(alpha = .14f) else Panel)
                                            .clickable {
                                                vm.play(MusicTrack(msg.trackVideoId, msg.trackTitle.ifBlank { "Shared song" }, msg.senderName))
                                                onOpenPlayer()
                                            }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.PlayArrow,
                                            null,
                                            tint = if (isMine) Background else Mint,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            msg.trackTitle.ifBlank { "Play song" },
                                            color = if (isMine) Background else Mint,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Quick cute message chips above input
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(listOf("Miss u ♡", "Play my song", "Come listen", "Sleepy rn 🌙", "Love this!")) { chip ->
                    Text(
                        chip,
                        color = Lavender,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Panel)
                            .border(.8.dp, Lavender.copy(alpha = .28f), CircleShape)
                            .clickable { vm.sendChatMessage(chip) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Chat Message Input Row
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.current != null) {
                    IconButton(
                        onClick = {
                            val title = state.current.title
                            vm.sendChatMessage("Listen to this: $title", shareCurrentTrack = true)
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Panel)
                            .border(.8.dp, Color.White.copy(alpha = .08f), CircleShape)
                    ) {
                        Icon(Icons.Default.MusicNote, "Share current song", tint = Mint, modifier = Modifier.size(20.dp))
                    }
                }
                OutlinedTextField(
                    value = messageInput,
                    onValueChange = { messageInput = it },
                    placeholder = { Text("Message ${partner.nickname}…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f),
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = Panel,
                        focusedContainerColor = Panel,
                        unfocusedBorderColor = Color.White.copy(alpha = .08f),
                        focusedBorderColor = Lavender,
                        cursorColor = Lavender
                    )
                )
                IconButton(
                    onClick = {
                        if (messageInput.isNotBlank()) {
                            vm.sendChatMessage(messageInput)
                            messageInput = ""
                        }
                    },
                    enabled = messageInput.isNotBlank(),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (messageInput.isNotBlank()) Lavender else Panel)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        "Send message",
                        tint = if (messageInput.isNotBlank()) Background else Muted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        } else {
            // Unpaired Connect fallback
            Column(Modifier.fillMaxWidth().glass(22).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Connect with your person", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Enter the same private code on both phones to see online status, send listening invites, share search & queue, split earbuds L/R, and chat.",
                    color = Muted,
                    fontSize = 13.sp
                )
            }
        }
    }

    if (showSplitSheet) {
        val playback by vm.playback.collectAsStateWithLifecycle()
        ChannelSplitSheet(state = state, playback = playback, vm = vm, onDismiss = { showSplitSheet = false })
    }

    if (confirmUnlink) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("Unlink partner?") },
            text = { Text("You and your partner will stop sharing playback, chat, and queue until you enter a new private code together.") },
            confirmButton = {
                TextButton(onClick = { vm.unlinkPair(); confirmUnlink = false }) { Text("Unlink") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnlink = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable private fun HomeTopHeader(state: UiState, moodOnly: Boolean, onMoodChange: (Boolean) -> Unit,
    onOpenConnect: () -> Unit, onOpenSettings: () -> Unit) {
    val partnerOnline = state.connection.connectedUser?.online == true
    Row(
        Modifier.statusBarsPadding().fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.size(38.dp)
                .clip(CircleShape)
                .border(1.dp, if (partnerOnline) Mint.copy(alpha = .65f) else Lavender.copy(alpha = .35f), CircleShape)
                .clickable(onClick = onOpenConnect)
        ) {
            ProfileAvatar(state.nickname, state.connection.authUser?.photoUrl.orEmpty(), Modifier.fillMaxSize())
        }
        listOf(false to "All", true to "Mood").forEach { (mood, label) ->
            val selected = moodOnly == mood
            Text(
                label,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) Background else Muted,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) Lavender else Panel)
                    .border(.8.dp, if (selected) Color.Transparent else Color.White.copy(alpha = .08f), CircleShape)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onMoodChange(mood) })
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier
                .clip(CircleShape)
                .background(Panel)
                .border(.8.dp, Color.White.copy(alpha = .10f), CircleShape)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.clip(CircleShape).clickable(onClick = onOpenConnect).padding(8.dp)) {
                Icon(
                    Icons.Default.PeopleOutline,
                    "Connect",
                    tint = if (partnerOnline) Mint else Rose,
                    modifier = Modifier.size(20.dp)
                )
                if (state.connection.paired) {
                    Box(
                        Modifier.size(7.dp)
                            .align(Alignment.TopEnd)
                            .background(if (partnerOnline) Mint else Rose, CircleShape)
                    )
                }
            }
            Box(Modifier.width(1.dp).height(18.dp).background(Color.White.copy(alpha = .09f)))
            Box(Modifier.clip(CircleShape).clickable(onClick = onOpenSettings).padding(8.dp)) {
                Icon(Icons.Default.Settings, "Settings", tint = Muted, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private val TRENDING_HOME_MIX = HomeMixSpec(
    id = "trending",
    title = "Global & India",
    subtitle = "Trending songs worldwide",
    query = "Latest trending hit songs 2026",
    isTrendingChart = true
)

@Composable private fun HomePage(state: UiState, moodOnly: Boolean,
    vm: TogetherViewModel, openSearch: () -> Unit, listen: () -> Unit) {
    state.activeMix?.let { HomeMixDetailView(it, state, vm, vm::closeMix, listen); return }
    val topTrending = remember(state.trendingTracks) { state.trendingTracks.take(12) }
    val recent = remember(state.history) { state.history.asReversed().distinctBy { it.videoId }.take(8) }
    val quickPicks = remember(state.trendingTracks) {
        if (state.trendingTracks.size > 12) state.trendingTracks.drop(12).take(6) else emptyList()
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp + LocalPageBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        if (!moodOnly) {
            item(key = "trending_shelf") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShelfHeading("Trending hits", "Global & India charts", openSearch)
                    when {
                        state.trendingLoading && state.trendingTracks.isEmpty() -> MusicShelfLoading()
                        topTrending.isNotEmpty() -> LazyRow(
                            Modifier.fillMaxWidth().height(216.dp),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(topTrending, key = { _, t -> t.videoId }) { idx, track ->
                                val cleanTitle = remember(track.videoId, track.title) { TrackTextCache.cleanShortTitle(track.title) }
                                Column(
                                    Modifier.width(156.dp).clickable {
                                        vm.playFromCollection(state.trendingTracks, idx)
                                        listen()
                                    },
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TrackArtwork(track, Modifier.size(156.dp), cornerRadius = 12.dp, preferHighRes = true, targetSizePx = 420)
                                    Text(cleanTitle, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.channel, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        state.trendingError != null -> Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(state.trendingError, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.loadHomeFeed(force = true) }) { Text("Retry") }
                        }
                    }
                }
            }
        }
        item(key = "mixes_shelf") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ShelfHeading(
                    title = if (moodOnly) "Find your mood" else "Made for your day",
                    subtitle = "Curated YouTube Music playlists"
                )
                val dynamicMixes = if (moodOnly) state.moodPlaylists else state.homePlaylists
                val mixes = if (dynamicMixes.isNotEmpty()) {
                    dynamicMixes
                } else if (moodOnly) {
                    HOME_MIXES.filter { it.id in listOf("love", "latenight", "focus") }
                } else {
                    HOME_MIXES
                }
                if (state.playlistsLoading && dynamicMixes.isEmpty()) {
                    MusicShelfLoading()
                } else {
                    LazyRow(
                        Modifier.fillMaxWidth().height(216.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        itemsIndexed(mixes, key = { _, m -> m.id }) { idx, mix ->
                            val fallbackAccent = listOf(Lavender, Rose, Mint)[idx % 3]
                            Column(Modifier.width(156.dp).clickable { vm.openMix(mix) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (mix.artworkUrl.isNotBlank()) {
                                    PlaylistArtwork(
                                        url = mix.artworkUrl,
                                        modifier = Modifier
                                            .size(156.dp)
                                            .border(.8.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(12.dp)),
                                        cornerRadius = 12.dp,
                                        fallbackColor = fallbackAccent,
                                        targetSizePx = 420
                                    )
                                    Text(
                                        mix.title,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Box(Modifier.size(156.dp).clip(RoundedCornerShape(14.dp)).background(fallbackAccent)) {
                                        Icon(mixThemeStyle(mix.id).icon, null, tint = Background.copy(alpha = .14f), modifier = Modifier.size(116.dp).align(Alignment.TopEnd).offset(x = 16.dp, y = (-12).dp))
                                        Text(mix.title, color = Background, fontSize = 21.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.align(Alignment.BottomStart).padding(14.dp))
                                    }
                                }
                                Text(mix.subtitle, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (moodOnly) {
            item(key = "moods_vibes") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Moods & vibes", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF5F3FA))
                    val quickMoods = remember {
                        listOf(
                            HOME_MIXES.firstOrNull { it.id == "english" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "hindi" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "tamil" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "telugu" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "love" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "latenight" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "focus" } ?: HOME_MIXES.first(),
                            HOME_MIXES.firstOrNull { it.id == "malayalam" } ?: HOME_MIXES.first()
                        ).distinctBy { it.id }
                    }
                    val moodColors = listOf(Lavender, Rose, Mint, Lavender, Rose, Mint, Lavender, Rose)
                    quickMoods.chunked(2).forEachIndexed { rowIdx, pair ->
                        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEachIndexed { colIdx, spec ->
                                val accent = moodColors[(rowIdx * 2 + colIdx) % moodColors.size]
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Panel)
                                        .border(.8.dp, accent.copy(alpha = .24f), RoundedCornerShape(14.dp))
                                        .clickable { vm.openMix(spec) }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                                    Text(spec.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "listen_again") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ShelfHeading("Listen again", "Your recent favourites")
                    LazyRow(
                        Modifier.fillMaxWidth().height(190.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(recent, key = { it.videoId }) { track ->
                            val cleanTitle = remember(track.videoId, track.title) { TrackTextCache.cleanShortTitle(track.title) }
                            Column(Modifier.width(142.dp).clickable { vm.play(track); listen() }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TrackArtwork(track, Modifier.size(142.dp), cornerRadius = 12.dp, targetSizePx = 380)
                                Text(cleanTitle, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (!moodOnly && quickPicks.isNotEmpty()) {
            item(key = "more_to_explore") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShelfHeading("More to explore", "Quick picks for right now", modifier = Modifier.padding(horizontal = 0.dp))
                    quickPicks.forEachIndexed { idx, track ->
                        val trackSub = if (track.durationText.isNotBlank()) "${track.channel} · ${track.durationText}" else track.channel
                        val queued = if (state.connection.paired) state.sharedQueue.any { it.videoId == track.videoId } else state.queue.any { it.videoId == track.videoId }
                        TrackRow(
                            track = track,
                            subtitle = trackSub,
                            play = { vm.playFromCollection(state.trendingTracks, 12 + idx); listen() },
                            save = { vm.requestSave(track) },
                            saved = state.library.any { it.videoId == track.videoId },
                            queue = { vm.addToQueue(track) },
                            queued = queued
                        )
                    }
                }
            }
        }
    }
}

@Composable private fun ShelfHeading(title: String, subtitle: String, action: (() -> Unit)? = null, modifier: Modifier = Modifier.padding(horizontal = 20.dp)) {
    Row(Modifier.fillMaxWidth().then(modifier), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(subtitle.uppercase(), color = Muted, fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium)
            Text(title, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp)
        }
        if (action != null) IconButton(onClick = action) { Icon(Icons.Default.Search, "Search music", tint = Lavender) }
    }
}

@Composable private fun MusicShelfLoading() {
    val transition = rememberInfiniteTransition(label = "Loading shelves")
    val opacity by transition.animateFloat(.32f, .68f, infiniteRepeatable(tween(950), androidx.compose.animation.core.RepeatMode.Reverse), label = "Shelf pulse")
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().height(216.dp).graphicsLayer { alpha = opacity }
    ) {
        items(3) {
            Column(Modifier.width(156.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.size(156.dp).background(Panel, RoundedCornerShape(12.dp)))
                Box(Modifier.fillMaxWidth(.82f).height(12.dp).background(Lavender.copy(alpha = .16f), CircleShape))
                Box(Modifier.fillMaxWidth(.55f).height(9.dp).background(Panel, CircleShape))
            }
        }
    }
}

private data class MixThemeStyle(
    val startColor: Color,
    val endColor: Color,
    val icon: ImageVector
)

private fun mixThemeStyle(id: String): MixThemeStyle = when (id) {
    "tamil" -> MixThemeStyle(Color(0xFF4C3575), Color(0xFF1F1833), Icons.Default.MusicNote)
    "hindi" -> MixThemeStyle(Color(0xFF5D345C), Color(0xFF211428), Icons.Default.Album)
    "english" -> MixThemeStyle(Color(0xFF2D436B), Color(0xFF121B2E), Icons.Default.GraphicEq)
    "telugu" -> MixThemeStyle(Color(0xFF3E3873), Color(0xFF181633), Icons.AutoMirrored.Filled.QueueMusic)
    "malayalam" -> MixThemeStyle(Color(0xFF234D52), Color(0xFF0E2125), Icons.Default.MusicNote)
    "kannada" -> MixThemeStyle(Color(0xFF4B3D24), Color(0xFF1D1810), Icons.Default.Album)
    "latenight" -> MixThemeStyle(Color(0xFF28355E), Color(0xFF13192D), Icons.Default.NightsStay)
    "love" -> MixThemeStyle(Color(0xFF5D2D4E), Color(0xFF241322), Icons.Default.Favorite)
    else -> MixThemeStyle(Color(0xFF1E444D), Color(0xFF102026), Icons.Default.Headphones)
}

@Composable private fun HomeVibesSection(
    onOpenMix: (HomeMixSpec) -> Unit,
    onPlayMix: (HomeMixSpec) -> Unit
) {
    val featuredMixes = remember {
        HOME_MIXES.filter { it.id in setOf("tamil", "telugu", "malayalam", "kannada", "latenight", "love") }
    }
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(28.dp)).background(Panel).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Trending mixes", fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
        featuredMixes.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { spec ->
                    val style = mixThemeStyle(spec.id)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(102.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.linearGradient(listOf(style.startColor, style.endColor)))
                            .border(1.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(18.dp))
                            .clickable { onOpenMix(spec) }
                            .padding(14.dp)
                    ) {
                        Icon(
                            style.icon,
                            null,
                            tint = Color.White.copy(alpha = .12f),
                            modifier = Modifier.size(56.dp).align(Alignment.TopEnd).offset(x = 8.dp, y = (-8).dp)
                        )
                        Column(Modifier.align(Alignment.TopStart).padding(end = 28.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(spec.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF7F5FC))
                            Text(spec.subtitle, fontSize = 11.sp, color = Color.White.copy(alpha = .68f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Lavender)
                                .clickable { onPlayMix(spec) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.PlayArrow, "Play ${spec.title}", tint = Color(0xFF0A0912), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun HomeMixDetailView(
    spec: HomeMixSpec,
    state: UiState,
    vm: TogetherViewModel,
    onBack: () -> Unit,
    onPlayListen: () -> Unit
) {
    val style = mixThemeStyle(spec.id)
    val tracks = state.mixTracks
    val heroArtUrl = remember(spec.artworkUrl, tracks) {
        spec.artworkUrl.ifBlank { tracks.firstOrNull()?.thumbnail.orEmpty() }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp + LocalPageBottomInset.current)
    ) {
        item(key = "hero") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to style.startColor.copy(alpha = .58f),
                            0.45f to style.endColor.copy(alpha = .30f),
                            1f to Background
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.fillMaxWidth()) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = .32f))
                            .align(Alignment.CenterStart)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color(0xFFF7F5FC), modifier = Modifier.size(20.dp))
                    }
                }
                if (heroArtUrl.isNotBlank()) {
                    PlaylistArtwork(
                        url = heroArtUrl,
                        modifier = Modifier
                            .size(168.dp)
                            .border(.8.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(16.dp)),
                        cornerRadius = 16.dp,
                        fallbackColor = Lavender
                    )
                } else {
                    Box(
                        Modifier
                            .size(168.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.linearGradient(listOf(style.startColor, style.endColor))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(style.icon, null, tint = Color.White.copy(alpha = .82f), modifier = Modifier.size(56.dp))
                    }
                }
                Text(
                    spec.title,
                    fontSize = 23.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF7F5FC),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (tracks.isNotEmpty()) "${spec.subtitle} · ${tracks.size} songs" else spec.subtitle,
                    color = Color.White.copy(alpha = .68f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (tracks.isNotEmpty()) {
                    Row(
                        Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                vm.playFromCollection(tracks.shuffled(), 0)
                                onPlayListen()
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Panel)
                                .border(.8.dp, Color.White.copy(alpha = .12f), CircleShape)
                        ) {
                            Icon(Icons.Default.Shuffle, "Shuffle play", tint = Color(0xFFF5F3FA), modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                vm.playFromCollection(tracks, 0)
                                onPlayListen()
                            },
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Lavender)
                        ) {
                            Icon(Icons.Default.PlayArrow, "Play all", tint = Background, modifier = Modifier.size(30.dp))
                        }
                        IconButton(
                            onClick = { vm.queueAllTracks(tracks) },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Panel)
                                .border(.8.dp, Color.White.copy(alpha = .12f), CircleShape)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Queue mix", tint = Color(0xFFF5F3FA), modifier = Modifier.size(22.dp))
                        }
                        IconButton(
                            onClick = { vm.requestSaveAll(tracks) },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Panel)
                                .border(.8.dp, Mint.copy(alpha = .35f), CircleShape)
                        ) {
                            Icon(Icons.Default.BookmarkBorder, "Save all to playlist", tint = Mint, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        when {
            state.mixLoading -> item(key = "loading") {
                Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    MusicLoading("Loading ${spec.title}")
                }
            }
            state.mixError != null -> item(key = "error") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).glass(18).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ErrorMessage(state.mixError)
                    OutlinedButton(onClick = { vm.openMix(spec) }, shape = RoundedCornerShape(12.dp)) {
                        Text("Try again")
                    }
                }
            }
            tracks.isEmpty() -> item(key = "empty") {
                Text("No tracks found for ${spec.title} right now.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
            else -> items(tracks.size, key = { idx -> "${tracks[idx].videoId}_$idx" }) { idx ->
                val track = tracks[idx]
                val queued = if (state.connection.paired) {
                    state.sharedQueue.any { it.videoId == track.videoId }
                } else {
                    state.queue.any { it.videoId == track.videoId }
                }
                val subtitle = if (track.durationText.isNotBlank()) "${track.channel} · ${track.durationText}" else track.channel
                Box(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                    TrackRow(
                        track = track,
                        subtitle = subtitle,
                        play = {
                            vm.playFromCollection(tracks, idx)
                            onPlayListen()
                        },
                        save = { vm.requestSave(track) },
                        saved = state.library.any { it.videoId == track.videoId },
                        queue = { vm.addToQueue(track) },
                        queued = queued,
                        showArtwork = true
                    )
                }
            }
        }
    }
}

@Composable private fun CategoryGrid(select: (String) -> Unit) {
    val groups = listOf(
        "Browse sounds" to listOf(
            "Pop & Global" to "Today's biggest pop hit songs",
            "Hindi" to "Hindi latest hit songs",
            "Tamil" to "Tamil latest songs",
            "Telugu" to "Telugu latest songs"
        ),
        "Moods" to listOf(
            "Chill" to "Chill music",
            "Romance" to "Romantic love songs",
            "Late night" to "Late night chill songs",
            "Focus" to "Focus lofi beats"
        )
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        groups.forEachIndexed { groupIndex, (heading, entries) ->
            Text(heading, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.3).sp)
            entries.chunked(2).forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { colIndex, (label, query) ->
                        val accent = listOf(Lavender, Mint, Rose, Lavender)[rowIndex * 2 + colIndex]
                        Box(
                            Modifier.weight(1f)
                                .height(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Panel)
                                .border(.8.dp, accent.copy(alpha = if (groupIndex == 0) .22f else .30f), RoundedCornerShape(14.dp))
                                .clickable { select(query) }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    if (groupIndex == 0) Icons.Default.Language else when (label) {
                                        "Romance" -> Icons.Default.Favorite
                                        "Late night" -> Icons.Default.NightsStay
                                        "Focus" -> Icons.Default.Headphones
                                        else -> Icons.Default.GraphicEq
                                    },
                                    null,
                                    tint = accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFF7F5FC),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ScreenIntro(eyebrow: String, title: String, subtitle: String, accent: Color) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(eyebrow, color = accent, fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold)
        Text(title, fontSize = 37.sp, lineHeight = 40.sp, letterSpacing = (-1.4).sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ListenPageHost(
    track: MusicTrack,
    state: UiState,
    palette: PlayerPalette,
    onPaletteExtracted: (PlayerPalette) -> Unit,
    onCollapse: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQueue: () -> Unit,
    vm: TogetherViewModel,
    search: () -> Unit,
    library: () -> Unit
) {
    val playback by vm.playback.collectAsStateWithLifecycle()
    ListenPage(
        track = track,
        state = state,
        playback = playback,
        palette = palette,
        onPaletteExtracted = onPaletteExtracted,
        onCollapse = onCollapse,
        onOpenSettings = onOpenSettings,
        onOpenQueue = onOpenQueue,
        vm = vm,
        search = search,
        library = library
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ListenPage(
    track: MusicTrack,
    state: UiState,
    playback: PlaybackSnapshot,
    palette: PlayerPalette,
    onPaletteExtracted: (PlayerPalette) -> Unit,
    onCollapse: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQueue: () -> Unit,
    vm: TogetherViewModel,
    search: () -> Unit,
    library: () -> Unit
) {
    var showLyrics by remember { mutableStateOf(false) }
    var soundControls by remember { mutableStateOf(false) }
    var splitSheet by remember { mutableStateOf(false) }
    var sleepSheet by remember { mutableStateOf(false) }
    if (soundControls) SoundControlsSheet(state = state, playback = playback, vm = vm) { soundControls = false }
    if (splitSheet) ChannelSplitSheet(state = state, playback = playback, vm = vm, onDismiss = { splitSheet = false })
    if (sleepSheet) SleepTimerSheet(state = state, vm = vm, onDismiss = { sleepSheet = false })
    var seeking by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    val position = if (seeking) dragPosition else playback.positionSec
    val duration = playback.durationSec
    val hasNext = state.hasNextTrack
    val hasPrev = state.history.isNotEmpty() || position > 4f
    val playlistTitle = state.playlists.firstOrNull { it.id == state.playbackPlaylistId }?.name
    val queueCount = if (state.connection.paired) state.sharedQueue.size else state.queue.size

    // Sample artwork silently for atmospheric dark-lavender palette without hiding the player.
    TrackArtwork(
        track = track,
        modifier = Modifier.size(1.dp),
        cornerRadius = 0.dp,
        preferHighRes = false,
        onPaletteExtracted = onPaletteExtracted
    )

    val topBg by animateColorAsState(palette.top, tween(650), label = "player top bg")
    val midBg by animateColorAsState(palette.middle, tween(650), label = "player mid bg")
    val accentBg by animateColorAsState(palette.accent, tween(650), label = "player accent")

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(topBg, midBg, Background)))
            .background(
                Brush.radialGradient(
                    colors = listOf(accentBg.copy(alpha = .16f), Color.Transparent),
                    radius = 950f
                )
            )
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
    ) {
        Column(
            Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 6.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(Icons.Default.KeyboardArrowDown, "Minimize player", tint = Color.White.copy(alpha = .92f))
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (state.connection.paired) "PLAYING TOGETHER" else "NOW PLAYING",
                        fontSize = 11.sp,
                        letterSpacing = 1.8.sp,
                        color = Color.White.copy(alpha = .78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val contextLabel = state.syncNotice
                        ?: playlistTitle
                        ?: state.activeMix?.title
                        ?: "${state.trendingRegion.label} Mix"
                    Text(
                        contextLabel,
                        color = if (state.syncNotice != null) Lavender else Color.White.copy(alpha = .92f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(
                            if (state.channelMode != AudioChannelMode.BOTH || playback.headphonesConnected)
                                Mint.copy(alpha = .18f) else Color.White.copy(alpha = .10f)
                        )
                        .border(
                            .8.dp,
                            if (state.channelMode != AudioChannelMode.BOTH) Mint.copy(alpha = .55f) else Color.White.copy(alpha = .16f),
                            CircleShape
                        )
                        .clickable { splitSheet = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Default.Headphones,
                        "Earbud L/R Split",
                        tint = if (playback.headphonesConnected || state.channelMode != AudioChannelMode.BOTH) Mint else Color.White.copy(alpha = .9f),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        if (state.channelMode == AudioChannelMode.BOTH) "Split" else state.channelMode.shortLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (playback.headphonesConnected || state.channelMode != AudioChannelMode.BOTH) Mint else Color.White.copy(alpha = .92f)
                    )
                }
                IconButton(onClick = { soundControls = true }) {
                    Icon(Icons.Default.MoreVert, "Sound controls", tint = Color.White)
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                if (showLyrics) {
                    LyricsPanel(track, position, duration, onSeek = vm::seekTo)
                } else {
                    val pulsePhase = if (playback.isPlaying) {
                        val visualizerTransition = rememberInfiniteTransition(label = "coverVisualizer")
                        visualizerTransition.animateFloat(
                            initialValue = 0f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(2200, easing = LinearEasing),
                                repeatMode = AnimRepeatMode.Reverse
                            ),
                            label = "pulsePhase"
                        ).value
                    } else 0f
                    val activeGlowAlpha by animateFloatAsState(
                        targetValue = if (playback.isPlaying) (.22f + pulsePhase * .22f) else .08f,
                        animationSpec = tween(420),
                        label = "glowAlpha"
                    )
                    val pulseScale by animateFloatAsState(
                        targetValue = if (playback.isPlaying) (.98f + pulsePhase * .06f) else 1f,
                        animationSpec = tween(420),
                        label = "pulseScale"
                    )
                    val isSquareCover = remember(track.videoId, track.thumbnail) {
                        track.artworkUrls(preferHighRes = true).firstOrNull()?.contains("googleusercontent.com") == true
                    }
                    val artModifier = if (isSquareCover) {
                        Modifier
                            .padding(horizontal = 28.dp)
                            .widthIn(max = 316.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                    } else {
                        Modifier
                            .padding(horizontal = 20.dp)
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.92f)
                                .aspectRatio(if (isSquareCover) 1f else 1.35f)
                                .graphicsLayer {
                                    scaleX = pulseScale
                                    scaleY = pulseScale
                                }
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            accentBg.copy(alpha = activeGlowAlpha),
                                            Lavender.copy(alpha = activeGlowAlpha * .55f),
                                            if (state.connection.paired) Mint.copy(alpha = activeGlowAlpha * .24f) else Color.Transparent,
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                        Box(
                            artModifier
                                .clip(RoundedCornerShape(18.dp))
                                .border(1.dp, Color.White.copy(alpha = if (playback.isPlaying) .20f else .12f), RoundedCornerShape(18.dp))
                        ) {
                            TrackArtwork(track, Modifier.fillMaxSize(), cornerRadius = 18.dp, preferHighRes = true, targetSizePx = 720)
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (playback.isBuffering) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = Mint, strokeWidth = 2.dp)
                    Text("Buffering · waiting for the connection", color = Mint, fontSize = 11.sp)
                }
                if (state.connection.paired) {
                    val activeReaction = state.liveReaction?.takeIf {
                        System.currentTimeMillis() - it.sentAt < 25_000L || it.sentAt == 0L
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (activeReaction != null) {
                            Text(
                                "${activeReaction.senderName.ifBlank { "Partner" }} reacted ${activeReaction.emoji}",
                                color = Rose,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("♡", "🔥", "🥹", "💃").forEach { emoji ->
                                Text(
                                    emoji,
                                    fontSize = 14.sp,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = .09f))
                                        .border(.8.dp, Color.White.copy(alpha = .14f), CircleShape)
                                        .clickable { vm.sendReaction(emoji) }
                                        .padding(horizontal = 11.dp, vertical = 5.dp)
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            val timerLabel = state.sleepTimerLabel
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (timerLabel.isNotBlank()) Mint.copy(alpha = .18f) else Color.White.copy(alpha = .09f))
                                    .border(.8.dp, if (timerLabel.isNotBlank()) Mint.copy(alpha = .5f) else Color.White.copy(alpha = .14f), CircleShape)
                                    .clickable { sleepSheet = true }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Default.Bedtime,
                                    "Sleep timer",
                                    tint = if (timerLabel.isNotBlank()) Mint else Color.White.copy(alpha = .85f),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    timerLabel.ifBlank { "Sleep" },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (timerLabel.isNotBlank()) Mint else Color.White.copy(alpha = .88f)
                                )
                            }
                        }
                    }
                } else {
                    val timerLabel = state.sleepTimerLabel
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(if (timerLabel.isNotBlank()) Mint.copy(alpha = .18f) else Color.White.copy(alpha = .09f))
                                .border(.8.dp, if (timerLabel.isNotBlank()) Mint.copy(alpha = .5f) else Color.White.copy(alpha = .14f), CircleShape)
                                .clickable { sleepSheet = true }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.Bedtime,
                                "Sleep timer",
                                tint = if (timerLabel.isNotBlank()) Mint else Color.White.copy(alpha = .85f),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                timerLabel.ifBlank { "Sleep" },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (timerLabel.isNotBlank()) Mint else Color.White.copy(alpha = .88f)
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val playerTitle = remember(track.videoId, track.title) { TrackTextCache.cleanShortTitle(track.title) }
                        Text(
                            playerTitle,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            track.channel,
                            fontSize = 15.sp,
                            color = Color.White.copy(alpha = .72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (state.connection.paired) {
                        val isDuoFav = state.sharedFavorites.any { it.videoId == track.videoId }
                        IconButton(onClick = { vm.toggleSharedFavorite(track) }) {
                            Icon(
                                if (isDuoFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                if (isDuoFav) "Remove from Our Favorites" else "Save to Our Favorites",
                                tint = if (isDuoFav) Rose else Color.White.copy(alpha = .85f)
                            )
                        }
                    }
                    val saved = state.library.any { it.videoId == track.videoId }
                    IconButton(onClick = { vm.requestSave(track) }) {
                        Icon(
                            if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            if (saved) "Save to another playlist" else "Save song to playlist",
                            tint = if (saved) Lavender else Color.White.copy(alpha = .85f)
                        )
                    }
                }

                playback.error?.let { err ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = .45f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(err, color = Color(0xFFFFB4AB), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { PlaybackEngine.play() }) { Text("Retry", color = Mint) }
                    }
                }

                Column {
                    WaveSeekBar(
                        value = position.coerceIn(0f, duration.coerceAtLeast(1f)),
                        duration = duration,
                        isPlaying = playback.isPlaying || seeking,
                        enabled = duration > 0f,
                        onSeekChange = { seeking = true; dragPosition = it },
                        onSeekFinish = { target -> vm.seekTo(target); seeking = false }
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(time(position), fontSize = 12.sp, color = Color.White.copy(alpha = .68f), style = TextStyle(fontFeatureSettings = "tnum"))
                        Text(time(duration), fontSize = 12.sp, color = Color.White.copy(alpha = .68f), style = TextStyle(fontFeatureSettings = "tnum"))
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = vm::toggleShuffle) {
                        Icon(
                            Icons.Default.Shuffle,
                            "Shuffle",
                            Modifier.size(22.dp),
                            tint = if (state.shuffle) Lavender else Color.White.copy(alpha = .72f)
                        )
                    }
                    IconButton(onClick = { PlaybackEngine.skipPrevious() }, enabled = hasPrev, modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Default.SkipPrevious, "Previous song", Modifier.size(34.dp), tint = if (hasPrev) Color.White else Color.White.copy(alpha = .35f))
                    }
                    Box(
                        Modifier.size(64.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF7F5FC))
                            .border(1.5.dp, Lavender.copy(alpha = .45f), CircleShape)
                            .clickable { vm.togglePlayPause() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (playback.isBuffering && !playback.isPlaying) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp, color = Background)
                        } else {
                            Icon(
                                if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (playback.isPlaying) "Pause" else "Play",
                                Modifier.size(34.dp),
                                tint = Background
                            )
                        }
                    }
                    IconButton(onClick = vm::next, enabled = hasNext, modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Default.SkipNext, "Next song", Modifier.size(34.dp), tint = if (hasNext) Color.White else Color.White.copy(alpha = .35f))
                    }
                    IconButton(onClick = vm::cycleRepeatMode) {
                        Icon(
                            if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            "Repeat",
                            Modifier.size(22.dp),
                            tint = if (state.repeatMode != RepeatMode.OFF) Lavender else Color.White.copy(alpha = .72f)
                        )
                    }
                }

                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(if (showLyrics) Lavender.copy(alpha = .18f) else Color.White.copy(alpha = .10f))
                            .border(.8.dp, if (showLyrics) Lavender.copy(alpha = .45f) else Color.White.copy(alpha = .14f), CircleShape)
                            .clickable { showLyrics = !showLyrics }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Notes, "Lyrics", tint = if (showLyrics) Lavender else Color.White.copy(alpha = .9f), modifier = Modifier.size(16.dp))
                        Text("Lyrics", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (showLyrics) Lavender else Color.White.copy(alpha = .9f))
                    }
                    val partnerFooter = when {
                        state.connection.paired && state.connection.connectedUser?.online == true ->
                            "Synced with ${state.connection.connectedUser.nickname}"
                        state.connection.paired && state.connection.connectedUser != null ->
                            "${state.connection.connectedUser.nickname} offline"
                        else -> "Listening solo"
                    } + if (queueCount > 0) " · $queueCount in queue" else ""
                    Text(
                        partnerFooter,
                        color = Color.White.copy(alpha = .82f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = .07f))
                            .border(.8.dp, Color.White.copy(alpha = .10f), CircleShape)
                            .clickable(onClick = onOpenQueue)
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = .10f))
                            .border(.8.dp, Color.White.copy(alpha = .14f), CircleShape)
                            .clickable(onClick = onOpenQueue)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, "Open queue", tint = Color.White.copy(alpha = .9f), modifier = Modifier.size(16.dp))
                        Text("Queue", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = .9f))
                    }
                }
            }
        }
        FloatingReactionBurst(state.liveReaction)
    }
}

@Composable private fun FloatingReactionBurst(reaction: LiveReaction?) {
    val key = reaction?.reactionId?.takeIf { it.isNotBlank() } ?: return
    val emoji = reaction.emoji.takeIf { it.isNotBlank() } ?: return
    var active by remember(key) { mutableStateOf(false) }
    val progress = remember(key) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(key) {
        if (reaction.sentAt > 0L && System.currentTimeMillis() - reaction.sentAt > 30_000L) return@LaunchedEffect
        active = true
        progress.snapTo(0f)
        progress.animateTo(1f, tween(1650))
        active = false
    }
    if (!active) return
    val p = progress.value
    Box(Modifier.fillMaxSize().padding(bottom = 140.dp), contentAlignment = Alignment.BottomCenter) {
        listOf(-58f, 0f, 64f).forEachIndexed { idx, xOff ->
            val yRise = (p * (260f + idx * 45f)).dp
            val alpha = (1f - p).coerceIn(0f, 1f)
            Text(
                emoji,
                fontSize = (28 + (idx % 2) * 8).sp,
                modifier = Modifier
                    .offset(x = xOff.dp, y = -yRise)
                    .graphicsLayer { this.alpha = alpha }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SleepTimerSheet(state: UiState, vm: TogetherViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sleep timer", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                if (state.sleepTimerLabel.isNotBlank()) "Music fades out smoothly in ${state.sleepTimerLabel}."
                else "Fade out audio gently and pause automatically.",
                color = Muted,
                fontSize = 13.sp
            )
            val options = listOf(15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour")
            options.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (mins, label) ->
                        OutlinedButton(
                            onClick = { vm.setSleepTimer(mins); onDismiss() },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(label, color = Lavender) }
                    }
                }
            }
            OutlinedButton(
                onClick = { vm.setSleepTimer(0, afterCurrentSong = true); onDismiss() },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) { Text("End of current song", color = Mint) }
            if (state.sleepTimerLabel.isNotBlank()) {
                TextButton(
                    onClick = { vm.cancelSleepTimer(); onDismiss() },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) { Text("Turn off sleep timer", color = Rose) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun QueueBottomSheet(state: UiState, vm: TogetherViewModel, onDismiss: () -> Unit) {
    val paired = state.connection.paired
    val queueSize = if (paired) state.sharedQueue.size else state.queue.size
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel, contentColor = Color(0xFFF5F3FA), tonalElevation = 0.dp) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (paired) "Shared queue" else "Up next", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (queueSize == 0) "Empty" else if (queueSize == 1) "1 song queued" else "$queueSize songs queued",
                        color = Muted,
                        fontSize = 12.sp
                    )
                }
                if (state.current != null) {
                    TextButton(onClick = { vm.suggestUpNextToQueue() }) {
                        Icon(Icons.Default.AutoAwesome, null, tint = Lavender, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Auto-fill", color = Lavender, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (queueSize > 0) {
                    TextButton(onClick = { vm.clearQueue() }) {
                        Text("Clear", color = Rose, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (paired) {
                if (state.sharedQueue.isEmpty()) {
                    Text("No songs queued yet. Search for songs or tap Auto-fill for Up Next suggestions.", color = Muted, fontSize = 14.sp)
                    if (state.current != null) {
                        OutlinedButton(
                            onClick = { vm.suggestUpNextToQueue() },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Lavender, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Auto-fill shared queue", color = Lavender)
                        }
                    }
                }
                state.sharedQueue.forEachIndexed { idx, item ->
                    val track = MusicTrack(item.videoId, item.title, item.channel, item.thumbnailUrl)
                    val addedLabel = if (item.addedByName.isNotBlank()) "Added by ${item.addedByName}" else item.channel
                    Row(
                        Modifier.fillMaxWidth().glass(14).clickable { vm.playQueuedItem(item); onDismiss() }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackArtwork(track, Modifier.size(44.dp), cornerRadius = 8.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("${item.channel} · $addedLabel", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 12.sp)
                        }
                        if (idx > 0) {
                            IconButton(onClick = { vm.moveQueueItemNext(item.itemId) }) {
                                Icon(Icons.Default.ArrowUpward, "Play next", tint = Mint, modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = { vm.removeFromQueue(item.itemId) }) {
                            Icon(Icons.Default.Close, "Remove from queue", tint = Muted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else {
                if (state.queue.isEmpty()) {
                    Text("No songs queued yet. Tap Auto-fill to generate Up Next suggestions.", color = Muted, fontSize = 14.sp)
                    if (state.current != null) {
                        OutlinedButton(
                            onClick = { vm.suggestUpNextToQueue() },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Lavender, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Auto-fill Up Next", color = Lavender)
                        }
                    }
                }
                state.queue.forEachIndexed { idx, track ->
                    Row(
                        Modifier.fillMaxWidth().glass(14).clickable { vm.playQueuedLocal(idx); onDismiss() }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackArtwork(track, Modifier.size(44.dp), cornerRadius = 8.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(track.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 12.sp)
                        }
                        if (idx > 0) {
                            IconButton(onClick = { vm.moveQueueItemNext(track.videoId) }) {
                                Icon(Icons.Default.ArrowUpward, "Play next", tint = Mint, modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = { vm.removeFromQueue(track.videoId) }) {
                            Icon(Icons.Default.Close, "Remove from queue", tint = Muted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SoundControlsSheet(
    state: UiState,
    playback: PlaybackSnapshot,
    vm: TogetherViewModel,
    dismiss: () -> Unit
) {
    val context = LocalContext.current
    var youtubeLogin by remember { mutableStateOf(false) }
    if (youtubeLogin) YouTubeSignInDialog { youtubeLogin = false }
    LaunchedEffect(Unit) { vm.refreshAudioCache() }
    val audio = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager }
    val maximum = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var volume by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    var message by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = Panel, contentColor = Color(0xFFF5F3FA), tonalElevation = 0.dp) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("SOUND & EQUALIZER", color = Mint, fontSize = 11.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold)
                    Text("Studio sound.", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Tune EQ, bass boost, playback speed & cache.", color = Muted, fontSize = 13.sp)
                }
                if (playback.speedMode != PlaybackSpeedMode.NORMAL || playback.eqPreset != EqPreset.FLAT || playback.bassBoostStrength > 0.02f) {
                    TextButton(onClick = { vm.resetAudioFx() }) {
                        Text("Reset", color = Lavender, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Column(Modifier.fillMaxWidth().glass(14).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, null, tint = Lavender, modifier = Modifier.size(18.dp))
                    Text("Playback speed & vibe", Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(playback.speedMode.shortLabel, color = Lavender, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlaybackSpeedMode.entries.forEach { mode ->
                        val selected = playback.speedMode == mode
                        Text(
                            mode.shortLabel,
                            color = if (selected) Background else Muted,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) Lavender else Background.copy(alpha = .55f))
                                .border(.8.dp, if (selected) Color.Transparent else Color.White.copy(alpha = .08f), CircleShape)
                                .clickable { vm.setSpeedMode(mode) }
                                .padding(vertical = 8.dp, horizontal = 4.dp)
                        )
                    }
                }
                Text(
                    if (state.connection.paired && playback.speedMode != PlaybackSpeedMode.NORMAL) {
                        "${playback.speedMode.detail} · Local playback speed on this phone"
                    } else playback.speedMode.detail,
                    color = Muted,
                    fontSize = 11.sp
                )
            }

            Column(Modifier.fillMaxWidth().glass(14).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Equalizer, null, tint = Mint, modifier = Modifier.size(18.dp))
                    Text("In-app 5-band Equalizer", Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        if (!playback.fxHardwareSupported) "Device limited" else playback.eqPreset.label,
                        color = if (playback.fxHardwareSupported) Mint else Rose,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(EqPreset.selectablePresets) { preset ->
                        val selected = playback.eqPreset == preset
                        Text(
                            preset.label,
                            color = if (selected) Background else Muted,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) Mint else Background.copy(alpha = .55f))
                                .border(.8.dp, if (selected) Color.Transparent else Color.White.copy(alpha = .08f), CircleShape)
                                .clickable { vm.setEqPreset(preset) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    playback.eqBands.take(5).forEachIndexed { idx, norm ->
                        val freqLabel = playback.eqBandLabels.getOrElse(idx) { EqMath.DEFAULT_BAND_LABELS[idx] }
                        EqBandVerticalControl(
                            label = freqLabel,
                            valueNormalized = norm,
                            dbLabel = EqMath.normalizedToDbLabel(norm),
                            modifier = Modifier.weight(1f),
                            onChange = { nextNorm -> vm.setEqBand(idx, nextNorm) }
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Bass boost", Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("${(playback.bassBoostStrength * 100f).toInt()}%", color = Lavender, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = playback.bassBoostStrength,
                        onValueChange = { vm.setBassBoost(it) },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(thumbColor = Lavender, activeTrackColor = Lavender, inactiveTrackColor = Background)
                    )
                }
            }

            Column(Modifier.fillMaxWidth().glass(14).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = Mint, modifier = Modifier.size(18.dp))
                    Text("Device volume", modifier = Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text("${(volume / maximum * 100).toInt()}%", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = volume,
                    onValueChange = { next ->
                        runCatching {
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, next.toInt(), 0)
                            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                        }.onFailure { message = "Use your phone's volume buttons to adjust sound." }
                    },
                    valueRange = 0f..maximum.toFloat(),
                    steps = (maximum - 1).coerceAtLeast(0),
                    colors = SliderDefaults.colors(thumbColor = Mint, activeTrackColor = Mint, inactiveTrackColor = Background)
                )
                OutlinedButton(
                    onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) }
                            .onFailure { message = "Sound settings aren't available on this phone." }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.Tune, null, Modifier.size(18.dp))
                    Text("  Open phone sound settings")
                }
            }

            Row(
                Modifier.fillMaxWidth().glass(14).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Storage, null, tint = Lavender, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Smart audio cache", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "${AudioCacheManager.formatCacheSize(playback.audioCacheBytes)} / 120 MB saved for instant replay",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
                TextButton(
                    onClick = { vm.clearAudioCache() },
                    enabled = playback.audioCacheBytes > 0L
                ) {
                    Text("Clear", color = if (playback.audioCacheBytes > 0L) Rose else Muted, fontSize = 12.sp)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Playback account", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("If a stream requires an account, sign in to YouTube on this phone. Your session stays on this device.", color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = { youtubeLogin = true }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                    Text("Sign in to YouTube")
                }
            }
            message?.let { Text(it, color = Rose, fontSize = 12.sp) }
        }
    }
}

@Composable private fun EqBandVerticalControl(
    label: String,
    valueNormalized: Float,
    dbLabel: String,
    modifier: Modifier = Modifier,
    onChange: (Float) -> Unit
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            dbLabel,
            color = if (kotlin.math.abs(valueNormalized) > 0.04f) Mint else Muted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Box(
            Modifier
                .width(42.dp)
                .height(118.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Background.copy(alpha = .7f))
                .border(.8.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val fraction = 1f - (offset.y / h).coerceIn(0f, 1f)
                        onChange((fraction * 2f - 1f).coerceIn(-1f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val fraction = 1f - (change.position.y / h).coerceIn(0f, 1f)
                        onChange((fraction * 2f - 1f).coerceIn(-1f, 1f))
                    }
                }
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val trackTop = 4f
                val trackBottom = size.height - 4f
                val trackHeight = (trackBottom - trackTop).coerceAtLeast(1f)
                val centerY = trackTop + trackHeight / 2f
                drawLine(
                    color = Color.White.copy(alpha = .14f),
                    start = Offset(centerX, trackTop),
                    end = Offset(centerX, trackBottom),
                    strokeWidth = 6f,
                    cap = StrokeCap.Round
                )
                val fraction = ((valueNormalized.coerceIn(-1f, 1f) + 1f) / 2f)
                val thumbY = trackBottom - fraction * trackHeight
                drawLine(
                    brush = Brush.verticalGradient(listOf(Lavender, Mint)),
                    start = Offset(centerX, centerY),
                    end = Offset(centerX, thumbY),
                    strokeWidth = 8f,
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = if (kotlin.math.abs(valueNormalized) > 0.04f) Mint else Lavender,
                    radius = 11f,
                    center = Offset(centerX, thumbY)
                )
            }
        }
        Text(label, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

@Composable private fun YouTubeSignInDialog(dismiss: () -> Unit) {
    var loginView by remember { mutableStateOf<android.webkit.WebView?>(null) }
    androidx.compose.ui.window.Dialog(onDismissRequest = dismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Background).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("YouTube sign-in", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { android.webkit.CookieManager.getInstance().flush(); dismiss() }) { Text("Done") }
            }
            Text("Use the page below to sign in. Then tap Done and retry your song.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
            androidx.compose.ui.viewinterop.AndroidView(factory = { ctx ->
                android.webkit.WebView(ctx).apply {
                    loginView = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                    android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                    android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                            val host = request?.url?.host.orEmpty()
                            return !(host == "youtube.com" || host.endsWith(".youtube.com") || host == "google.com" || host.endsWith(".google.com"))
                        }
                    }
                    loadUrl("https://www.youtube.com/signin")
                }
            }, modifier = Modifier.fillMaxWidth().weight(1f), onRelease = { it.stopLoading(); it.destroy(); loginView = null })
        }
    }
}

@Composable private fun MusicLoading(title: String, rows: Int = 4) {
    val transition = rememberInfiniteTransition(label = "Loading music")
    val opacity by transition.animateFloat(initialValue = .35f, targetValue = .75f,
        animationSpec = infiniteRepeatable(tween(950), androidx.compose.animation.core.RepeatMode.Reverse), label = "Loading pulse")
    Column(Modifier.fillMaxWidth().semantics { contentDescription = title }, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(Mint.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.GraphicEq, null, tint = Mint, modifier = Modifier.size(22.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Finding your next favourite…", color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            CircularProgressIndicator(Modifier.size(17.dp), color = Mint, strokeWidth = 2.dp)
        }
        repeat(rows) { index ->
            Row(Modifier.fillMaxWidth().graphicsLayer { alpha = opacity }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(64.dp).background(Panel, RoundedCornerShape(18.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.fillMaxWidth(if (index % 2 == 0) .85f else .65f).height(12.dp).background(Lavender.copy(alpha = .18f), CircleShape))
                    Box(Modifier.fillMaxWidth(.43f).height(8.dp).background(Muted.copy(alpha = .16f), CircleShape))
                }
                Box(Modifier.size(24.dp).background(Panel, CircleShape))
            }
        }
    }
}

@Composable private fun SearchNotice(title: String, message: String, icon: ImageVector, accent: Color) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Panel).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(32.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(message, color = Muted, fontSize = 13.sp, lineHeight = 20.sp)
    }
}

@Composable private fun SearchPage(state: UiState, vm: TogetherViewModel, listen: () -> Unit, openSettings: () -> Unit = {}) {
    state.activeMix?.let { HomeMixDetailView(it, state, vm, vm::closeMix, listen); return }
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { keyboard?.hide(); vm.submitSearch()?.let { vm.play(it); listen() }; Unit }
    val isNameQuery = remember(state.query) { parseMusicInput(state.query) is MusicInput.Name && state.query.trim().length >= 2 }
    val searchListState = rememberLazyListState()
    val savedIds = remember(state.library) { state.library.mapTo(HashSet()) { it.videoId } }
    val queuedIds = remember(state.connection.paired, state.sharedQueue, state.queue) {
        if (state.connection.paired) state.sharedQueue.mapTo(HashSet()) { it.videoId }
        else state.queue.mapTo(HashSet()) { it.videoId }
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.statusBarsPadding().fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                state.query,
                vm::query,
                placeholder = { Text("Search songs, artists...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Lavender) },
                trailingIcon = {
                    if (state.query.isNotBlank()) Row {
                        IconButton(onClick = { vm.query("") }) { Icon(Icons.Default.Close, "Clear search", Modifier.size(18.dp)) }
                        IconButton(onClick = submit) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Search or open video", tint = Lavender) }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                shape = CircleShape,
                modifier = Modifier.weight(1f),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = Color.White.copy(alpha = .06f),
                    unfocusedContainerColor = Panel,
                    focusedContainerColor = Panel,
                    focusedBorderColor = Lavender,
                    cursorColor = Lavender
                )
            )
            if (state.query.isBlank()) {
                IconButton(onClick = openSettings) {
                    Icon(Icons.Default.MoreHoriz, "Settings", tint = Muted)
                }
            }
        }
        if (state.connection.paired) {
            val partner = state.connection.connectedUser
            val pAct = state.partnerActivity
            val pendingIncoming = state.sessionInvite?.status == "pending" && state.sessionInvite.fromUid != state.connection.authUser?.uid
            val pendingOutgoing = state.sessionInvite?.status == "pending" && state.sessionInvite.fromUid == state.connection.authUser?.uid
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Panel)
                    .border(.8.dp, Color.White.copy(alpha = .07f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(if (partner?.online == true) Mint else Muted.copy(alpha = .5f), CircleShape)
                )
                val pLabel = when {
                    pAct.status == "searching" && pAct.query.isNotBlank() ->
                        "${partner?.nickname ?: "Partner"} searching: \"${pAct.query}\""
                    pAct.status == "listening" && pAct.title.isNotBlank() ->
                        "${partner?.nickname ?: "Partner"} listening: ${pAct.title}"
                    partner?.online == true -> "${partner.nickname} is online"
                    else -> "${partner?.nickname ?: "Partner"} is offline"
                }
                Text(
                    pLabel,
                    color = if (pAct.status == "searching") Lavender else Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = pAct.status == "searching" && pAct.query.isNotBlank()) {
                            vm.query(pAct.query)
                        }
                )
                when {
                    pendingIncoming -> {
                        Text(
                            "Accept",
                            color = Background,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Mint)
                                .clickable { vm.respondToInvite(true) }
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                    state.pairSession.active -> {
                        Text(
                            "Connected",
                            color = Mint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Mint.copy(alpha = .14f))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    else -> {
                        Text(
                            if (pendingOutgoing) "Invited" else "Invite",
                            color = if (pendingOutgoing) Lavender else Background,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (pendingOutgoing) Background else Lavender)
                                .clickable(enabled = !pendingOutgoing) { vm.sendSessionInvite() }
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
        if (isNameQuery) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(SearchMode.SONGS to "Songs", SearchMode.PLAYLISTS to "Playlists").forEach { (mode, label) ->
                    val selected = state.searchMode == mode
                    Text(
                        label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) Background else Muted,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) Lavender else Panel)
                            .border(.8.dp, if (selected) Color.Transparent else Color.White.copy(alpha = .08f), CircleShape)
                            .clickable { keyboard?.hide(); vm.setSearchMode(mode) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
        val activeEmpty = if (state.searchMode == SearchMode.PLAYLISTS) state.playlistResults.isEmpty() else state.results.isEmpty()
        if (state.loading && !activeEmpty) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp).clip(CircleShape),
                color = Lavender,
                trackColor = Color.Transparent
            )
        }
        LazyColumn(
            state = searchListState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp + LocalPageBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.loading && activeEmpty) {
                item(key = "loading") {
                    MusicLoading(if (state.searchMode == SearchMode.PLAYLISTS) "Finding playlists" else "Searching for your sound")
                }
            }
            state.error?.let { err ->
                item(key = "error") {
                    SearchNotice("Couldn't find the music", err, Icons.Default.WifiOff, Rose)
                }
            }
            if (state.searched && !state.loading && activeEmpty && state.error == null) {
                item(key = "empty") {
                    SearchNotice("A different tune?", "No matches this time. Try another song title, artist, or YouTube link.", Icons.Default.Search, Lavender)
                }
            }
            if (state.searchMode == SearchMode.PLAYLISTS) {
                if (state.playlistResults.isNotEmpty()) {
                    item(key = "playlist_header") {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Playlists", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("${state.playlistResults.size} results", color = Muted, fontSize = 11.sp)
                        }
                    }
                    itemsIndexed(state.playlistResults, key = { idx, p -> "pl_${p.browseId}_$idx" }) { _, playlist ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { keyboard?.hide(); vm.openMix(playlist) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistArtwork(
                                url = playlist.artworkUrl,
                                modifier = Modifier.size(60.dp),
                                cornerRadius = 14.dp,
                                fallbackColor = Lavender,
                                targetSizePx = 180
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(playlist.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(playlist.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 12.sp)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            } else {
                if (state.results.isNotEmpty()) {
                    item(key = "songs_header") {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Songs for you", fontSize = 23.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("${state.results.size} results", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
                state.libraryError?.let { libErr ->
                    item(key = "lib_error") { ErrorMessage(libErr) }
                }
                itemsIndexed(state.results, key = { idx, t -> "res_${t.videoId}_$idx" }) { _, track ->
                    val channelWithDuration = listOfNotNull(
                        if (track.videoId == state.current?.videoId) "Now playing" else track.channel,
                        track.durationText.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    TrackRow(
                        track = track,
                        subtitle = channelWithDuration,
                        play = { keyboard?.hide(); vm.play(track); listen() },
                        save = { keyboard?.hide(); vm.requestSave(track) },
                        saved = track.videoId in savedIds,
                        queue = { keyboard?.hide(); vm.addToQueue(track) },
                        queued = track.videoId in queuedIds,
                        showArtwork = true
                    )
                }
                if (state.loading && state.results.isNotEmpty()) {
                    item(key = "more_loading") { MusicLoading("Finding more music", rows = 2) }
                }
                if (state.nextPage != null && !state.loading) {
                    item(key = "more_btn") {
                        OutlinedButton(
                            onClick = vm::more,
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, Mint.copy(alpha = .25f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Mint)
                        ) {
                            Text("Explore more songs", modifier = Modifier.padding(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (state.query.isBlank()) {
                item(key = "search_hero") {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Everything you need", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF7F5FC))
                        Text(
                            "Search global & Indian songs, artists, or YouTube links",
                            color = Muted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Row(
                            Modifier
                                .padding(top = 2.dp)
                                .clip(CircleShape)
                                .background(Panel)
                                .border(.8.dp, Lavender.copy(alpha = .28f), CircleShape)
                                .clickable { vm.query("Latest trending hit songs 2026") }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Mint, modifier = Modifier.size(16.dp))
                            Text("Top Global & India Hits", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Lavender)
                        }
                    }
                }
                if (state.searchHistory.isNotEmpty()) {
                    item(key = "history_header") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent searches", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            TextButton(onClick = vm::clearSearchHistory) { Text("Clear", color = Muted, fontSize = 12.sp) }
                        }
                    }
                    items(state.searchHistory.take(6), key = { "hist_$it" }) { query ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { vm.query(query) }
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, null, tint = Muted, modifier = Modifier.size(19.dp))
                            Text(query, Modifier.weight(1f).padding(horizontal = 14.dp), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Muted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                val recent = if (state.searchHistory.isEmpty()) state.history.asReversed().distinctBy { it.videoId }.take(5) else emptyList()
                if (recent.isNotEmpty()) {
                    item(key = "recent_header") {
                        Text("Recently played", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    }
                    itemsIndexed(recent, key = { idx, t -> "recent_${t.videoId}_$idx" }) { _, track ->
                        val shortTitle = remember(track.videoId, track.title) { TrackTextCache.cleanShortTitle(track.title) }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { vm.query(shortTitle) }
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, null, tint = Muted, modifier = Modifier.size(19.dp))
                            Text(shortTitle, Modifier.weight(1f).padding(horizontal = 14.dp), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Muted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                item(key = "category_grid") {
                    CategoryGrid { vm.query(it) }
                }
            }
        }
    }
}

private fun Modifier.glass(radius: Int = 20): Modifier = clip(RoundedCornerShape(radius.dp))
    .background(Panel)
    .border(1.dp, Color.White.copy(alpha = .07f), RoundedCornerShape(radius.dp))

private data class PlaylistSelection(val id: String, val isShared: Boolean)

@Composable private fun PlaylistMosaicArtwork(
    tracks: List<MusicTrack>,
    modifier: Modifier,
    cornerRadius: Dp = 18.dp,
    accent: Color = Lavender,
    tileTargetPx: Int = 220
) {
    val distinctCovers = remember(tracks) { tracks.distinctBy { it.videoId }.take(4) }
    Box(
        modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(Panel)
            .border(.8.dp, Color.White.copy(alpha = .09f), RoundedCornerShape(cornerRadius)),
        contentAlignment = Alignment.Center
    ) {
        when {
            distinctCovers.size >= 4 -> {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        TrackArtwork(distinctCovers[0], Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, targetSizePx = tileTargetPx)
                        TrackArtwork(distinctCovers[1], Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, targetSizePx = tileTargetPx)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        TrackArtwork(distinctCovers[2], Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, targetSizePx = tileTargetPx)
                        TrackArtwork(distinctCovers[3], Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, targetSizePx = tileTargetPx)
                    }
                }
            }
            distinctCovers.isNotEmpty() -> {
                TrackArtwork(distinctCovers.first(), Modifier.fillMaxSize(), cornerRadius = cornerRadius, targetSizePx = tileTargetPx * 2)
            }
            else -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = .32f), Panel))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = accent, modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}

@Composable private fun LibraryPage(state: UiState, vm: TogetherViewModel, search: () -> Unit, listen: () -> Unit) {
    var selection by remember { mutableStateOf<PlaylistSelection?>(null) }
    var createSharedDefault by remember { mutableStateOf(state.connection.paired) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var playlistMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var expandDuoFavs by remember { mutableStateOf(false) }

    val selectedShared = remember(selection, state.sharedPlaylists) {
        selection?.takeIf { it.isShared }?.let { sel -> state.sharedPlaylists.firstOrNull { it.playlistId == sel.id } }
    }
    val selectedLocal = remember(selection, state.playlists) {
        selection?.takeIf { !it.isShared }?.let { sel -> state.playlists.firstOrNull { it.id == sel.id } }
    }
    val activeDetailValid = selectedShared != null || selectedLocal != null
    LaunchedEffect(activeDetailValid, selection) {
        if (selection != null && !activeDetailValid) selection = null
    }
    BackHandler(enabled = activeDetailValid) { selection = null }

    if (selectedShared != null || selectedLocal != null) {
        val isShared = selectedShared != null
        val playlistName = selectedShared?.name ?: selectedLocal?.name.orEmpty()
        val playlistId = selectedShared?.playlistId ?: selectedLocal?.id.orEmpty()
        val tracks = remember(selectedShared, selectedLocal) {
            selectedShared?.tracks?.map { it.toMusicTrack() } ?: selectedLocal?.tracks.orEmpty()
        }
        val creatorLabel = remember(selectedShared, isShared, state.connection.paired) {
            when {
                selectedShared != null && selectedShared.createdByName.isNotBlank() ->
                    "Shared · by ${selectedShared.createdByName}"
                isShared -> "Shared with partner · live sync"
                else -> "Saved on this phone"
            }
        }
        val heroTint = if (isShared) Mint else Lavender
        val savedIds = remember(state.library) { state.library.mapTo(HashSet()) { it.videoId } }
        val queuedIds = remember(state.connection.paired, state.sharedQueue, state.queue) {
            if (state.connection.paired) state.sharedQueue.mapTo(HashSet()) { it.videoId }
            else state.queue.mapTo(HashSet()) { it.videoId }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp + LocalPageBottomInset.current)
        ) {
            item(key = "detail_hero") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to heroTint.copy(alpha = .24f),
                                0.52f to Lavender.copy(alpha = .10f),
                                1f to Background
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(top = 8.dp, bottom = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { selection = null },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = .32f))
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to playlists", tint = Color(0xFFF7F5FC), modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (isShared) "SHARED · LIVE" else "PERSONAL",
                            color = if (isShared) Mint else Lavender,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Panel.copy(alpha = .85f))
                                .border(.8.dp, heroTint.copy(alpha = .35f), CircleShape)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        Box {
                            IconButton(
                                onClick = { playlistMenu = true },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = .32f))
                            ) {
                                Icon(Icons.Default.MoreHoriz, "Playlist options", tint = Color(0xFFF7F5FC))
                            }
                            DropdownMenu(expanded = playlistMenu, onDismissRequest = { playlistMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Find songs to add") },
                                    leadingIcon = { Icon(Icons.Default.Search, null) },
                                    onClick = { playlistMenu = false; search() }
                                )
                                if (!isShared && state.connection.paired && selectedLocal != null) {
                                    DropdownMenuItem(
                                        text = { Text("Share all with partner") },
                                        leadingIcon = { Icon(Icons.Default.People, null) },
                                        onClick = {
                                            playlistMenu = false
                                            vm.copyLocalPlaylistToShared(selectedLocal) { newId ->
                                                selection = PlaylistSelection(newId, isShared = true)
                                            }
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Rename playlist") },
                                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    onClick = { rename = true; playlistMenu = false }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete playlist", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { confirmDelete = true; playlistMenu = false }
                                )
                            }
                        }
                    }

                    PlaylistMosaicArtwork(
                        tracks = tracks,
                        modifier = Modifier.size(182.dp),
                        cornerRadius = 22.dp,
                        accent = heroTint,
                        tileTargetPx = 240
                    )

                    Text(
                        playlistName,
                        fontSize = 25.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF7F5FC),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${tracks.size} ${if (tracks.size == 1) "song" else "songs"} · $creatorLabel",
                        color = Color.White.copy(alpha = .70f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )

                    Row(
                        Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (tracks.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    if (isShared) vm.playSharedPlaylist(playlistId, shuffled = true)
                                    else vm.playFromCollection(tracks.shuffled(), 0)
                                    listen()
                                },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Panel)
                                    .border(.8.dp, Color.White.copy(alpha = .12f), CircleShape)
                            ) {
                                Icon(Icons.Default.Shuffle, "Shuffle play", tint = Color(0xFFF5F3FA), modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    if (isShared) vm.playSharedPlaylist(playlistId)
                                    else vm.play(tracks.first(), playlistId)
                                    listen()
                                },
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(Lavender)
                            ) {
                                Icon(Icons.Default.PlayArrow, "Play all", tint = Background, modifier = Modifier.size(30.dp))
                            }
                            IconButton(
                                onClick = {
                                    if (isShared) vm.queueSharedPlaylist(playlistId)
                                    else vm.queueAllTracks(tracks)
                                },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Panel)
                                    .border(.8.dp, Color.White.copy(alpha = .12f), CircleShape)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add all to queue", tint = Color(0xFFF5F3FA), modifier = Modifier.size(22.dp))
                            }
                        }
                        IconButton(
                            onClick = search,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Panel)
                                .border(.8.dp, Lavender.copy(alpha = .32f), CircleShape)
                        ) {
                            Icon(Icons.Default.Add, "Find songs to add", tint = Lavender, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            state.libraryError?.let { libErr ->
                item(key = "detail_error") {
                    Box(Modifier.padding(horizontal = 20.dp)) { ErrorMessage(libErr) }
                }
            }

            if (tracks.isEmpty()) {
                item(key = "detail_empty") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                            .glass(22)
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("No songs added yet", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Search for songs and bookmark them here, or import a playlist link to fill this list for both of you.",
                            color = Muted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = search, shape = CircleShape) {
                                Icon(Icons.Default.Search, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Search songs")
                            }
                            Button(
                                onClick = { vm.openImportPlaylistSheet() },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = Lavender, contentColor = Background)
                            ) {
                                Icon(Icons.Default.Link, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(tracks, key = { idx, t -> "pl_${playlistId}_${t.videoId}_$idx" }) { idx, track ->
                    val addedBy = selectedShared?.tracks?.getOrNull(idx)?.addedByName.orEmpty()
                    val subtitle = buildList {
                        add(if (track.videoId == state.current?.videoId) "Now playing" else track.channel)
                        if (track.durationText.isNotBlank()) add(track.durationText)
                        if (isShared && addedBy.isNotBlank()) add("by $addedBy")
                    }.joinToString(" · ")
                    var rowMenu by remember(playlistId, track.videoId) { mutableStateOf(false) }
                    Row(
                        Modifier.padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f)) {
                            TrackRow(
                                track = track,
                                subtitle = subtitle,
                                play = {
                                    if (isShared) vm.playSharedPlaylist(playlistId, startTrack = track)
                                    else vm.play(track, playlistId)
                                    listen()
                                },
                                queue = { vm.addToQueue(track) },
                                queued = track.videoId in queuedIds,
                                saved = track.videoId in savedIds,
                                showArtwork = true
                            )
                        }
                        Box {
                            IconButton(onClick = { rowMenu = true }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.MoreVert, "Options for ${track.title}", tint = Muted, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = rowMenu, onDismissRequest = { rowMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Save to another playlist") },
                                    onClick = { vm.requestSave(track); rowMenu = false }
                                )
                                DropdownMenuItem(
                                    text = { Text("Remove from this playlist") },
                                    onClick = {
                                        if (isShared) vm.removeFromSharedPlaylist(playlistId, track.videoId)
                                        else vm.removeSaved(playlistId, track.videoId)
                                        rowMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    } else {
        val partnerName = state.connection.connectedUser?.nickname ?: "Partner"
        LazyColumn(
            Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp + LocalPageBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item(key = "lib_header") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (state.connection.paired) "SHARED WITH ${partnerName.uppercase(Locale.ROOT)}" else "YOUR LIBRARY",
                                color = Lavender,
                                fontSize = 10.sp,
                                letterSpacing = 1.8.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text("Playlists", fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(Panel)
                                    .border(.8.dp, Mint.copy(alpha = .38f), CircleShape)
                                    .clickable { vm.openImportPlaylistSheet() }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Default.Link, null, tint = Mint, modifier = Modifier.size(15.dp))
                                Text("Import", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(Lavender)
                                    .clickable {
                                        createSharedDefault = state.connection.paired
                                        showCreateDialog = true
                                    }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Add, null, tint = Background, modifier = Modifier.size(16.dp))
                                Text("New", color = Background, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    state.libraryError?.let { ErrorMessage(it) }
                }
            }

            if (state.connection.paired) {
                item(key = "duo_favorites") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Rose.copy(alpha = .18f), Lavender.copy(alpha = .10f), Panel)
                                )
                            )
                            .border(1.dp, Rose.copy(alpha = .32f), RoundedCornerShape(22.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Rose.copy(alpha = .20f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Favorite, null, tint = Rose, modifier = Modifier.size(24.dp))
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text("Our Favorites ♡", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "${state.sharedFavorites.size} synced duo ${if (state.sharedFavorites.size == 1) "song" else "songs"}",
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }
                            if (state.sharedFavorites.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    IconButton(
                                        onClick = {
                                            val shuffled = state.sharedFavorites.shuffled().map {
                                                MusicTrack(it.videoId, it.title, it.channel, it.thumbnailUrl, durationText = it.durationText)
                                            }
                                            vm.playFromCollection(shuffled, 0)
                                            listen()
                                        },
                                        modifier = Modifier.size(36.dp).clip(CircleShape).background(Panel)
                                    ) {
                                        Icon(Icons.Default.Shuffle, "Shuffle favorites", tint = Rose, modifier = Modifier.size(17.dp))
                                    }
                                    Row(
                                        Modifier
                                            .clip(CircleShape)
                                            .background(Rose)
                                            .clickable { vm.playSharedFavorites(); listen() }
                                            .padding(horizontal = 13.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, null, tint = Background, modifier = Modifier.size(16.dp))
                                        Text("Play", color = Background, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        if (state.sharedFavorites.isEmpty()) {
                            Text("Tap ♡ on any song while playing to save it here for both of you.", color = Muted, fontSize = 12.sp)
                        } else {
                            val preview = if (expandDuoFavs) state.sharedFavorites else state.sharedFavorites.take(3)
                            preview.forEach { fav ->
                                val track = MusicTrack(fav.videoId, fav.title, fav.channel, fav.thumbnailUrl, durationText = fav.durationText)
                                val favTitle = remember(fav.videoId, fav.title) { TrackTextCache.cleanDisplayTitle(fav.title) }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Background.copy(alpha = .50f))
                                        .clickable { vm.playSharedFavorites(track); listen() }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TrackArtwork(track, Modifier.size(38.dp), cornerRadius = 8.dp, targetSizePx = 128)
                                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                        Text(favTitle, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${fav.channel}${if (fav.addedByName.isNotBlank()) " · ♡ ${fav.addedByName}" else ""}",
                                            color = Muted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { vm.toggleSharedFavorite(track) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.Close, "Remove favorite", tint = Muted, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                            if (state.sharedFavorites.size > 3) {
                                Text(
                                    if (expandDuoFavs) "Show fewer" else "See all ${state.sharedFavorites.size} favorites",
                                    color = Rose,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { expandDuoFavs = !expandDuoFavs }.padding(top = 2.dp)
                                )
                            }
                        }
                    }
                }

                item(key = "shared_playlists_header") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Shared playlists", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("Both of you see & add songs live", color = Mint, fontSize = 11.sp)
                        }
                        TextButton(onClick = { vm.openImportPlaylistSheet() }) {
                            Text("+ Import playlist", color = Lavender, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (state.sharedPlaylists.isEmpty()) {
                    item(key = "shared_empty") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(Panel)
                                .border(1.dp, Mint.copy(alpha = .24f), RoundedCornerShape(22.dp))
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.People, null, tint = Mint, modifier = Modifier.size(32.dp))
                            Text("Build a playlist for both of you", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            Text(
                                "Paste a JioSaavn / YouTube playlist link or create one from scratch — both phones update instantly.",
                                color = Muted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = { createSharedDefault = true; showCreateDialog = true },
                                    shape = CircleShape
                                ) { Text("Create blank") }
                                Button(
                                    onClick = { vm.openImportPlaylistSheet() },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Background)
                                ) { Text("Import link / songs", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                } else {
                    val sharedRows = state.sharedPlaylists.chunked(2)
                    itemsIndexed(sharedRows, key = { rIdx, row -> "sp_row_${row.firstOrNull()?.playlistId}_$rIdx" }) { rowIdx, row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEachIndexed { colIdx, sp ->
                                val accent = listOf(Mint, Lavender, Rose)[(rowIdx * 2 + colIdx) % 3]
                                val spTracks = remember(sp.tracks) { sp.tracks.map { it.toMusicTrack() } }
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(Panel)
                                        .border(.8.dp, Mint.copy(alpha = .24f), RoundedCornerShape(22.dp))
                                        .clickable { selection = PlaylistSelection(sp.playlistId, isShared = true) }
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                                        PlaylistMosaicArtwork(spTracks, Modifier.fillMaxSize(), cornerRadius = 16.dp, accent = accent, tileTargetPx = 190)
                                        Text(
                                            "SHARED",
                                            color = Background,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 0.8.sp,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(8.dp)
                                                .clip(CircleShape)
                                                .background(Mint)
                                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                        if (spTracks.isNotEmpty()) {
                                            Box(
                                                Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(8.dp)
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .background(Lavender)
                                                    .clickable { vm.playSharedPlaylist(sp.playlistId); listen() },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Default.PlayArrow, "Play ${sp.name}", tint = Background, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                    Text(sp.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append("${spTracks.size} ${if (spTracks.size == 1) "song" else "songs"}")
                                            if (sp.createdByName.isNotBlank()) append(" · ${sp.createdByName}")
                                        },
                                        color = Muted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            item(key = "local_playlists_header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (state.connection.paired) "On this phone" else "Your playlists", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (state.connection.paired) "Tap a playlist to share its songs with $partnerName" else "Saved locally on this phone",
                            color = Muted,
                            fontSize = 11.sp
                        )
                    }
                    TextButton(onClick = { createSharedDefault = false; showCreateDialog = true }) {
                        Text("+ New", color = Muted, fontSize = 12.sp)
                    }
                }
            }

            if (state.playlists.isEmpty()) {
                item(key = "local_empty") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(Panel)
                            .border(.8.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(22.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.LibraryMusic, null, Modifier.size(34.dp), tint = Lavender)
                        Text("Start a collection", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("Save songs from anywhere or import a playlist.", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        OutlinedButton(onClick = { createSharedDefault = state.connection.paired; showCreateDialog = true }, shape = CircleShape) {
                            Icon(Icons.Default.Add, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Create playlist")
                        }
                    }
                }
            } else {
                val localRows = state.playlists.chunked(2)
                itemsIndexed(localRows, key = { rIdx, row -> "loc_row_${row.firstOrNull()?.id}_$rIdx" }) { rowIdx, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEachIndexed { colIdx, playlist ->
                            val accent = listOf(Lavender, Rose, Mint)[(rowIdx * 2 + colIdx) % 3]
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Panel)
                                    .border(.8.dp, Color.White.copy(alpha = .07f), RoundedCornerShape(22.dp))
                                    .clickable { selection = PlaylistSelection(playlist.id, isShared = false) }
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                                    PlaylistMosaicArtwork(playlist.tracks, Modifier.fillMaxSize(), cornerRadius = 16.dp, accent = accent, tileTargetPx = 190)
                                    if (playlist.tracks.isNotEmpty()) {
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(8.dp)
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(Lavender)
                                                .clickable { vm.play(playlist.tracks.first(), playlist.id); listen() },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Default.PlayArrow, "Play ${playlist.name}", tint = Background, modifier = Modifier.size(20.dp))
                                        }
                                    }
                                }
                                Text(playlist.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${playlist.tracks.size} ${if (playlist.tracks.size == 1) "song" else "songs"}", color = Muted, fontSize = 11.sp)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var shareChoice by remember(createSharedDefault, state.connection.paired) {
            mutableStateOf(createSharedDefault && state.connection.paired)
        }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = Panel,
            title = { Text("New playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        name,
                        { name = it.take(40) },
                        label = { Text("Playlist name") },
                        placeholder = { Text("Our late night mix") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (state.connection.paired) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Background.copy(alpha = .5f))
                                .clickable { shareChoice = !shareChoice }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Shared playlist", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Both of you can view & add songs", color = Muted, fontSize = 11.sp)
                            }
                            Switch(
                                checked = shareChoice,
                                onCheckedChange = { shareChoice = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = Background, checkedTrackColor = Mint)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = name.trim()
                        showCreateDialog = false
                        if (shareChoice && state.connection.paired) {
                            vm.createSharedPlaylist(trimmed) { newId ->
                                selection = PlaylistSelection(newId, isShared = true)
                            }
                        } else {
                            vm.createPlaylist(trimmed)
                        }
                    },
                    enabled = name.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") } }
        )
    }

    if (rename && (selectedShared != null || selectedLocal != null)) {
        val currentName = selectedShared?.name ?: selectedLocal?.name.orEmpty()
        PlaylistNameDialog("Rename playlist", currentName, { rename = false }) { newName ->
            if (selectedShared != null) vm.renameSharedPlaylist(selectedShared.playlistId, newName)
            else if (selectedLocal != null) vm.renamePlaylist(selectedLocal.id, newName)
            rename = false
        }
    }

    if (confirmDelete && (selectedShared != null || selectedLocal != null)) {
        val currentName = selectedShared?.name ?: selectedLocal?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Panel,
            title = { Text("Delete \"$currentName\"?") },
            text = {
                Text(
                    if (selectedShared != null) "This deletes the shared playlist for both of you."
                    else "Songs saved in other playlists will stay there."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (selectedShared != null) vm.deleteSharedPlaylist(selectedShared.playlistId)
                    else if (selectedLocal != null) vm.deletePlaylist(selectedLocal.id)
                    selection = null
                    confirmDelete = false
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable private fun PlaylistNameDialog(title: String, initialName: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        OutlinedTextField(name, { name = it.take(40) }, label = { Text("Playlist name") }, placeholder = { Text("Our favourites") }, singleLine = true, shape = RoundedCornerShape(14.dp))
    }, confirmButton = { TextButton(onClick = { save(name.trim()) }, enabled = name.isNotBlank()) { Text(if (initialName.isBlank()) "Create" else "Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SavePlaylistSheet(state: UiState, vm: TogetherViewModel, tracks: List<MusicTrack>) {
    val isBulk = tracks.size > 1
    var creating by remember(state.playlists.size, state.sharedPlaylists.size) {
        mutableStateOf(state.playlists.isEmpty() && (!state.connection.paired || state.sharedPlaylists.isEmpty()))
    }
    var name by remember { mutableStateOf("") }
    var createShared by remember(state.connection.paired) { mutableStateOf(state.connection.paired) }
    val trackIds = remember(tracks) { tracks.mapTo(HashSet()) { it.videoId } }
    ModalBottomSheet(onDismissRequest = vm::dismissSave, containerColor = Panel, contentColor = Color(0xFFF5F3FA), tonalElevation = 0.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                if (isBulk) "Add ${tracks.size} songs to playlist" else "Save to playlist",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                if (isBulk) "${TrackTextCache.cleanDisplayTitle(tracks.first().title)} and ${tracks.size - 1} more"
                else TrackTextCache.cleanDisplayTitle(tracks.first().title),
                color = Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp
            )
            state.libraryError?.let { ErrorMessage(it) }

            if (state.connection.paired) {
                Text("Shared with partner (Both phones)", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                state.sharedPlaylists.forEach { sp ->
                    val spIds = remember(sp.tracks) { sp.tracks.mapTo(HashSet()) { it.videoId } }
                    val allSaved = trackIds.isNotEmpty() && trackIds.all { it in spIds }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .glass(16)
                            .border(.8.dp, Mint.copy(alpha = .24f), RoundedCornerShape(16.dp))
                            .clickable(enabled = !allSaved && !state.playlistBusy) {
                                vm.saveToSharedPlaylist(sp.playlistId, tracks)
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.People, null, tint = Mint)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(sp.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (allSaved) "Already added" else "${sp.tracks.size} ${if (sp.tracks.size == 1) "song" else "songs"} · Syncs live",
                                fontSize = 12.sp,
                                color = Muted
                            )
                        }
                        Icon(if (allSaved) Icons.Default.Check else Icons.Default.Add, null, tint = Mint)
                    }
                }
            }

            if (state.playlists.isNotEmpty()) {
                Text(if (state.connection.paired) "On this phone" else "Your playlists", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                state.playlists.forEach { playlist ->
                    val localIds = remember(playlist.tracks) { playlist.tracks.mapTo(HashSet()) { it.videoId } }
                    val allSaved = trackIds.isNotEmpty() && trackIds.all { it in localIds }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .glass(16)
                            .clickable(enabled = !allSaved && !state.playlistBusy) {
                                if (isBulk) vm.saveAllToLocalPlaylist(playlist.id, tracks)
                                else vm.saveTo(playlist.id, tracks.first())
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.LibraryMusic, null, tint = Lavender)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(playlist.name, fontWeight = FontWeight.Medium)
                            Text(
                                if (allSaved) "Already saved" else "${playlist.tracks.size} ${if (playlist.tracks.size == 1) "song" else "songs"}",
                                fontSize = 12.sp,
                                color = Muted
                            )
                        }
                        Icon(if (allSaved) Icons.Default.Check else Icons.Default.Add, null, tint = Lavender)
                    }
                }
            }

            if (creating) {
                OutlinedTextField(
                    name,
                    { name = it.take(40) },
                    label = { Text("New playlist name") },
                    placeholder = { Text("Our favourites") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
                if (state.connection.paired) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Background.copy(alpha = .5f))
                            .clickable { createShared = !createShared }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Make Shared Playlist", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Both users can view, play, and add songs", color = Muted, fontSize = 11.sp)
                        }
                        Switch(
                            checked = createShared,
                            onCheckedChange = { createShared = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Background, checkedTrackColor = Mint)
                        )
                    }
                }
                Primary(
                    if (state.playlistBusy) "Saving…" else if (isBulk) "Create & add ${tracks.size} songs" else "Create & save",
                    Icons.Default.Add,
                    name.isNotBlank() && !state.playlistBusy
                ) {
                    if (createShared && state.connection.paired) {
                        vm.createSharedPlaylist(name.trim(), tracks)
                    } else {
                        vm.createPlaylist(name.trim(), initialTracks = tracks)
                    }
                }
            } else {
                TextButton(onClick = { creating = true }) {
                    Icon(Icons.Default.Add, null)
                    Text(" Create new playlist")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ImportPlaylistSheet(state: UiState, vm: TogetherViewModel) {
    var linkOrSongs by remember(state.importPrefillText) { mutableStateOf(state.importPrefillText) }
    var customName by remember { mutableStateOf("") }
    var shareWithPartner by remember(state.connection.paired) { mutableStateOf(state.connection.paired) }
    val partnerName = state.connection.connectedUser?.nickname ?: "partner"

    ModalBottomSheet(
        onDismissRequest = vm::dismissImportPlaylistSheet,
        containerColor = Panel,
        contentColor = Color(0xFFF5F3FA),
        tonalElevation = 0.dp
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Link, null, tint = Mint, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("Import Playlist", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("JioSaavn link, YouTube playlist, or paste songs", color = Muted, fontSize = 12.sp)
                }
            }

            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it.take(48) },
                enabled = !state.playlistImporting,
                label = { Text("Playlist name (optional)") },
                placeholder = { Text("e.g. my") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = linkOrSongs,
                onValueChange = { linkOrSongs = it },
                enabled = !state.playlistImporting,
                label = { Text("Playlist URL or song list") },
                placeholder = { Text("https://www.saavn.com/s/playlist/...\nor paste song titles, one per line") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (state.connection.paired) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Background.copy(alpha = .5f))
                        .clickable(enabled = !state.playlistImporting) { shareWithPartner = !shareWithPartner }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Shared with $partnerName", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("Both phones see & edit every song", color = Muted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = shareWithPartner,
                        enabled = !state.playlistImporting,
                        onCheckedChange = { shareWithPartner = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Background, checkedTrackColor = Mint)
                    )
                }
            }

            if (state.playlistImporting) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .glass(14)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = Mint,
                        trackColor = Background
                    )
                    Text(
                        state.playlistImportProgress.ifBlank { "Fetching & matching songs..." },
                        color = Mint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            state.playlistImportError?.let { ErrorMessage(it) }

            Primary(
                text = if (state.playlistImporting) "Importing songs…" else "Import & Add All Songs",
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                enabled = linkOrSongs.isNotBlank() && !state.playlistImporting
            ) {
                vm.importPlaylist(
                    rawInput = linkOrSongs,
                    customName = customName,
                    sharedWithPartner = shareWithPartner
                )
            }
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
        Text("Pairing", fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Text("Use Connect to view your partner's status, invite, chat, or unlink.", color = Muted, fontSize = 14.sp)
        Text(
            when {
                state.connection.paired && state.connection.connectedUser != null ->
                    "Paired with ${state.connection.connectedUser.nickname}"
                state.connection.authUser != null ->
                    "Signed in · Not paired yet"
                else -> "Connection status"
            },
            color = Lavender,
            fontSize = 14.sp
        )
        val pb by vm.playback.collectAsStateWithLifecycle()
        val ctx = LocalContext.current
        var notifEnabled by remember { mutableStateOf(InviteNotifier.areNotificationsActive(ctx)) }
        val lifeOwner = LocalLifecycleOwner.current
        DisposableEffect(lifeOwner) {
            val obs = LifecycleEventObserver { _, ev ->
                if (ev == Lifecycle.Event.ON_RESUME) {
                    notifEnabled = InviteNotifier.areNotificationsActive(ctx)
                }
            }
            lifeOwner.lifecycle.addObserver(obs)
            onDispose { lifeOwner.lifecycle.removeObserver(obs) }
        }
        Column(
            Modifier.fillMaxWidth().glass(16).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Keep playing when closed", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "Continue background music even after closing the app",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = state.keepPlayingOnClose,
                    onCheckedChange = vm::setKeepPlayingOnClose,
                    colors = SwitchDefaults.colors(checkedThumbColor = Background, checkedTrackColor = Mint)
                )
            }
            HorizontalDivider(color = Color.White.copy(alpha = .08f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Notifications", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (notifEnabled) "Enabled · Listening invites, chat & media controls"
                        else "Turned off · Enable to receive invites & controls",
                        color = if (notifEnabled) Mint else Muted,
                        fontSize = 11.sp
                    )
                }
                if (!notifEnabled) {
                    Text(
                        "Turn on",
                        color = Background,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Lavender)
                            .clickable {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                }
                                runCatching { ctx.startActivity(intent) }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                } else {
                    Text(
                        "Active",
                        color = Mint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Mint.copy(alpha = .16f))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
        val caps = remember(ctx) { PlaybackEngine.detectAudioCapabilities(ctx) }
        val eqIntent = remember(ctx, pb.audioSessionId) {
            Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, pb.audioSessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, ctx.packageName)
                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            }
        }
        val canOpenSystemEq = remember(ctx, eqIntent) {
            eqIntent.resolveActivity(ctx.packageManager) != null
        }
        Column(
            Modifier.fillMaxWidth().glass(16).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Audio quality", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(state.audioQuality.detail, color = Muted, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AudioQualityPreset.entries.forEach { preset ->
                    val selected = state.audioQuality == preset
                    Text(
                        preset.label,
                        color = if (selected) Background else Muted,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (selected) Lavender else Background.copy(alpha = .5f))
                            .border(.8.dp, if (selected) Color.Transparent else Color.White.copy(alpha = .10f), CircleShape)
                            .clickable { vm.setAudioQuality(preset) }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                "Note: YouTube serves up to ~160–256 kbps Opus/AAC (384 kbps surround where offered). Studio mode uses highest non-DRC masters with 32-bit float DAC output.",
                color = Muted.copy(alpha = .82f),
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
            HorizontalDivider(color = Color.White.copy(alpha = .08f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Dolby & Spatial Audio", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        when {
                            caps.dolbyHardwareSupported && caps.spatialEnabled -> "Dolby / Spatializer active on this device"
                            caps.dolbyHardwareSupported -> "Dolby / Spatial audio supported by hardware"
                            else -> "Multi-channel surround when supported"
                        },
                        color = if (caps.dolbyHardwareSupported) Mint else Muted,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = state.dolbyEnabled,
                    onCheckedChange = vm::setDolbyEnabled,
                    colors = SwitchDefaults.colors(checkedThumbColor = Background, checkedTrackColor = Mint)
                )
            }
            if (canOpenSystemEq) {
                OutlinedButton(
                    onClick = { runCatching { ctx.startActivity(eqIntent) } },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open System Dolby & Equalizer", fontSize = 13.sp, color = Lavender)
                }
            }
            if (pb.bitrateKbps > 0) {
                val codecName = pb.audioMime.substringAfter('/').uppercase().ifBlank { "AUDIO" }
                val channelLabel = if (pb.isSurround) "Surround" else if (state.audioQuality == AudioQualityPreset.STUDIO) "32-bit Float" else "Stereo"
                Text("Now streaming: $codecName · ${pb.bitrateKbps} kbps · $channelLabel", color = Lavender, fontSize = 12.sp)
            }
            HorizontalDivider(color = Color.White.copy(alpha = .08f))
            var openSoundSheet by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { vm.refreshAudioCache() }
            if (openSoundSheet) SoundControlsSheet(state = state, playback = pb, vm = vm) { openSoundSheet = false }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Equalizer & Speed", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "${pb.eqPreset.label} · ${pb.speedMode.shortLabel} · Bass ${(pb.bassBoostStrength * 100f).toInt()}%",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
                OutlinedButton(
                    onClick = { openSoundSheet = true },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Customize", fontSize = 12.sp, color = Lavender)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Smart audio cache", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "${AudioCacheManager.formatCacheSize(pb.audioCacheBytes)} / 120 MB",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
                TextButton(
                    onClick = { vm.clearAudioCache() },
                    enabled = pb.audioCacheBytes > 0L
                ) {
                    Text("Clear", fontSize = 12.sp, color = if (pb.audioCacheBytes > 0L) Rose else Muted)
                }
            }
        }
        Text("Playback uses audio-only streams with artwork and lyrics. Restores your last song and position on reopen.", color = Muted, fontSize = 14.sp)
        val appUpdate by vm.appUpdate.collectAsStateWithLifecycle()
        Column(
            Modifier.fillMaxWidth().glass(16).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("App updates", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when (appUpdate.phase) {
                            UpdatePhase.CHECKING -> "Checking GitHub releases…"
                            UpdatePhase.UP_TO_DATE -> "You're on the latest version (v${appUpdate.currentVersion})"
                            UpdatePhase.AVAILABLE -> "Update available: v${appUpdate.availableRelease?.versionName.orEmpty()}"
                            UpdatePhase.DOWNLOADING -> "Downloading update (${appUpdate.progressPercent}%)"
                            UpdatePhase.NEEDS_INSTALL_PERMISSION -> "Allow installing updates on this phone"
                            UpdatePhase.READY_TO_INSTALL -> "Update ready to install (v${appUpdate.availableRelease?.versionName.orEmpty()})"
                            UpdatePhase.ERROR -> appUpdate.error ?: "Could not check for updates."
                            UpdatePhase.IDLE -> "Current version: v${appUpdate.currentVersion}"
                        },
                        color = when (appUpdate.phase) {
                            UpdatePhase.AVAILABLE, UpdatePhase.READY_TO_INSTALL -> Mint
                            UpdatePhase.ERROR -> Rose
                            else -> Muted
                        },
                        fontSize = 12.sp
                    )
                }
            }
            if (appUpdate.phase == UpdatePhase.DOWNLOADING) {
                LinearProgressIndicator(
                    progress = { (appUpdate.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = Lavender,
                    trackColor = Background.copy(alpha = .5f)
                )
            }
            OutlinedButton(
                onClick = {
                    when (appUpdate.phase) {
                        UpdatePhase.AVAILABLE -> vm.startAppUpdate(ctx)
                        UpdatePhase.NEEDS_INSTALL_PERMISSION -> {
                            AppUpdater.launchInstallUnknownAppsSettings(ctx)
                        }
                        UpdatePhase.READY_TO_INSTALL -> vm.installPendingUpdate(ctx)
                        UpdatePhase.DOWNLOADING -> Unit
                        else -> vm.checkForAppUpdate(manual = true)
                    }
                },
                enabled = appUpdate.phase != UpdatePhase.CHECKING && appUpdate.phase != UpdatePhase.DOWNLOADING,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    when (appUpdate.phase) {
                        UpdatePhase.CHECKING -> "Checking…"
                        UpdatePhase.AVAILABLE -> "Update to v${appUpdate.availableRelease?.versionName.orEmpty()}"
                        UpdatePhase.DOWNLOADING -> "Downloading ${appUpdate.progressPercent}%…"
                        UpdatePhase.NEEDS_INSTALL_PERMISSION -> "Allow & Install"
                        UpdatePhase.READY_TO_INSTALL -> "Install update"
                        else -> "Check for updates"
                    },
                    color = Lavender,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        state.connection.authUser?.let {
            OutlinedButton(onClick = vm::signOut, shape = RoundedCornerShape(14.dp)) {
                Text("Log out")
            }
        }
        TextButton(onClick = { vm.clearPreferences(); nickname = "You"; saved = false }) { Text("Reset preferences") }
        Text("Together · ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 12.sp)
    }
}

@DrawableRes private fun builtInAvatarDrawable(key: String): Int? = when (key) {
    "avatar:male_1" -> R.drawable.avatar_male_1
    "avatar:male_2" -> R.drawable.avatar_male_2
    "avatar:male_3" -> R.drawable.avatar_male_3
    "avatar:female_1" -> R.drawable.avatar_female_1
    "avatar:female_2" -> R.drawable.avatar_female_2
    "avatar:female_3" -> R.drawable.avatar_female_3
    else -> null
}

private fun avatarLabel(key: String): String = when (key) {
    "avatar:male_1" -> "Milo"
    "avatar:male_2" -> "Leo"
    "avatar:male_3" -> "Kai"
    "avatar:female_1" -> "Aria"
    "avatar:female_2" -> "Luna"
    "avatar:female_3" -> "Nora"
    else -> "Initial"
}

@Composable private fun AvatarStripSelector(
    selectedKey: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BUILTIN_AVATAR_KEYS.forEach { key ->
            val selected = selectedKey == key
            val resId = builtInAvatarDrawable(key) ?: return@forEach
            val borderColor by animateColorAsState(
                if (selected) Lavender else Color.White.copy(alpha = .12f),
                tween(150),
                label = "avatar border"
            )
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .border(if (selected) 2.2.dp else 1.dp, borderColor, CircleShape)
                    .clickable(enabled = enabled) { onSelect(key) }
                    .padding(if (selected) 2.dp else 0.dp)
            ) {
                Image(
                    painter = painterResource(resId),
                    contentDescription = avatarLabel(key),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            }
        }
    }
}

@Composable private fun AvatarPickerDialog(
    currentKey: String,
    name: String,
    busy: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = Color(0xFFF5F3FA),
        textContentColor = Muted,
        title = { Text("Choose your avatar", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Pick a look your partner will see across TOGETHER.", fontSize = 13.sp, color = Muted)
                BUILTIN_AVATAR_KEYS.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { key ->
                            val selected = currentKey == key
                            val resId = builtInAvatarDrawable(key) ?: return@forEach
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) Lavender.copy(alpha = .16f) else Color.Transparent)
                                    .clickable(enabled = !busy) { onSelect(key) }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Image(
                                    painter = painterResource(resId),
                                    contentDescription = avatarLabel(key),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .border(if (selected) 2.dp else 1.dp, if (selected) Lavender else Color.White.copy(alpha = .12f), CircleShape)
                                )
                                Text(avatarLabel(key), fontSize = 12.sp, color = if (selected) Color(0xFFF5F3FA) else Muted, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }
                TextButton(
                    onClick = { onSelect("") },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Use letter initial (${name.take(1).uppercase().ifBlank { "T" }})", color = Muted, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable private fun ProfileAvatar(name: String, photoUrl: String, modifier: Modifier) {
    val builtIn = builtInAvatarDrawable(photoUrl)
    when {
        builtIn != null -> {
            Image(
                painter = painterResource(builtIn),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier.clip(CircleShape).background(Lavender.copy(alpha = .16f))
            )
        }
        photoUrl.isNotBlank() -> {
            AsyncImage(
                model = photoUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier.clip(CircleShape).background(Lavender.copy(alpha = .16f))
            )
        }
        else -> {
            Box(modifier.background(Lavender.copy(alpha = .16f), CircleShape), contentAlignment = Alignment.Center) {
                Text(name.take(1).uppercase().ifBlank { "T" }, color = Lavender, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 20.dp + LocalPageBottomInset.current), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
}
@Composable private fun ErrorMessage(text: String) { Text(text, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp)) }
@Composable private fun Primary(text: String, icon: ImageVector, enabled: Boolean = true, action: () -> Unit) {
    Button(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text(text, fontWeight = FontWeight.SemiBold) }
}
@Composable private fun TrackRow(
    track: MusicTrack,
    subtitle: String,
    play: () -> Unit,
    save: (() -> Unit)? = null,
    saved: Boolean = false,
    queue: (() -> Unit)? = null,
    queued: Boolean = false,
    showArtwork: Boolean = true
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = play)
            .padding(horizontal = 4.dp, vertical = if (showArtwork) 7.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArtwork) {
            TrackArtwork(track, Modifier.size(52.dp), cornerRadius = 10.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val decodedTitle = remember(track.videoId, track.title) { TrackTextCache.cleanDisplayTitle(track.title) }
            Text(
                decodedTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFF5F3FA)
            )
            Text(
                subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Muted,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.width(4.dp))
        if (queue != null) {
            IconButton(onClick = queue, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (queued) Icons.AutoMirrored.Filled.PlaylistAddCheck else Icons.AutoMirrored.Filled.PlaylistAdd,
                    if (queued) "Added to queue" else "Add ${track.title} to queue",
                    tint = if (queued) Lavender else Muted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        if (save != null) {
            IconButton(onClick = save, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    if (saved) "Save to another playlist" else "Save ${track.title} to playlist",
                    tint = if (saved) Lavender else Muted,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}
@Composable private fun PlaylistArtwork(
    url: String,
    modifier: Modifier,
    cornerRadius: Dp = 12.dp,
    fallbackColor: Color = Lavender,
    targetSizePx: Int = 420
) {
    val context = LocalContext.current
    val request = remember(context, url, targetSizePx) {
        ImageRequest.Builder(context)
            .data(url)
            .size(targetSizePx)
            .crossfade(120)
            .build()
    }
    Box(modifier.clip(RoundedCornerShape(cornerRadius)).background(Panel), contentAlignment = Alignment.Center) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = fallbackColor)
        }
    }
}

@Composable private fun TrackArtwork(
    track: MusicTrack,
    modifier: Modifier,
    cornerRadius: Dp = 10.dp,
    preferHighRes: Boolean = false,
    targetSizePx: Int = 180,
    onPaletteExtracted: ((PlayerPalette) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val urls = remember(track.videoId, track.thumbnail, preferHighRes) { track.artworkUrls(preferHighRes) }
    var urlIndex by remember(track.videoId, track.thumbnail, preferHighRes) { mutableIntStateOf(0) }
    val activeUrl = urls.getOrNull(urlIndex)
    val cropLetterbox = remember(activeUrl) { isLetterboxedYouTubeThumb(activeUrl) }
    val decodeSizePx = if (onPaletteExtracted != null) 160 else targetSizePx
    val request = remember(context, activeUrl, decodeSizePx, onPaletteExtracted != null) {
        activeUrl?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .size(decodeSizePx)
                .allowHardware(onPaletteExtracted == null)
                .crossfade(120)
                .build()
        }
    }
    Box(modifier.clip(RoundedCornerShape(cornerRadius)).background(Panel), contentAlignment = Alignment.Center) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    if (cropLetterbox) {
                        scaleX = 1.34f
                        scaleY = 1.34f
                    }
                },
                onError = {
                    if (urlIndex + 1 < urls.size) urlIndex++
                },
                onSuccess = { success ->
                    if (onPaletteExtracted != null) {
                        val bmp = (success.result.drawable as? BitmapDrawable)?.bitmap
                        if (bmp != null) {
                            scope.launch(Dispatchers.Default) {
                                val extracted = extractPlayerPalette(bmp)
                                withContext(Dispatchers.Main) {
                                    onPaletteExtracted(extracted)
                                }
                            }
                        }
                    }
                }
            )
        } else {
            Icon(Icons.Default.MusicNote, null, tint = Lavender)
        }
    }
}
private fun time(seconds: Float): String { val value = seconds.toInt().coerceAtLeast(0); return "%d:%02d".format(value / 60, value % 60) }

@Composable
private fun WaveSeekBar(
    value: Float,
    duration: Float,
    isPlaying: Boolean,
    enabled: Boolean,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: (Float) -> Unit
) {
    val safeDuration = duration.coerceAtLeast(1f)
    val fraction = (value / safeDuration).coerceIn(0f, 1f)
    val amplitudeScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.16f,
        animationSpec = tween(280),
        label = "Wave seekbar amplitude"
    )
    var wavePhase by remember { mutableFloatStateOf(0f) }
    var activeDragSec by remember { mutableFloatStateOf(value) }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var lastNs = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - lastNs).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
            lastNs = now
            wavePhase = (wavePhase + dt * 5.2f) % (2f * kotlin.math.PI.toFloat())
        }
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(duration, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val target = ((offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) * safeDuration
                    activeDragSec = target
                    onSeekChange(target)
                    onSeekFinish(target)
                }
            }
            .pointerInput(duration, enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val target = ((offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) * safeDuration
                        activeDragSec = target
                        onSeekChange(target)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val target = ((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) * safeDuration
                        activeDragSec = target
                        onSeekChange(target)
                    },
                    onDragEnd = { onSeekFinish(activeDragSec) },
                    onDragCancel = { onSeekFinish(activeDragSec) }
                )
            }
    ) {
        val w = size.width
        val cy = size.height / 2f
        val activeX = (w * fraction).coerceIn(0f, w)
        val strokePx = 3.2.dp.toPx()
        val unplayedStrokePx = 2.6.dp.toPx()

        if (activeX < w) {
            drawLine(
                color = Color.White.copy(alpha = .22f),
                start = Offset(activeX, cy),
                end = Offset(w, cy),
                strokeWidth = unplayedStrokePx,
                cap = StrokeCap.Round
            )
        }

        if (activeX > 1f) {
            val playedBrush = Brush.horizontalGradient(
                colors = listOf(Lavender, Rose, Mint),
                startX = 0f,
                endX = activeX.coerceAtLeast(1f)
            )
            // Keep only the trailing ~3-4 seconds (up to ~64dp behind the playhead) as a flowing wave;
            // keep earlier played history as a crisp straight line in the same color gradient.
            val windowSec = 4f
            val secTailPx = (windowSec / safeDuration) * w
            val waveWidthPx = secTailPx.coerceIn(52.dp.toPx(), 72.dp.toPx()).coerceAtMost(activeX)
            val waveStartX = (activeX - waveWidthPx).coerceAtLeast(0f)

            if (waveStartX > 0.5f) {
                drawLine(
                    brush = playedBrush,
                    start = Offset(0f, cy),
                    end = Offset(waveStartX, cy),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
            }

            val maxAmpPx = 4.4.dp.toPx() * amplitudeScale
            val wavelengthPx = 22.dp.toPx()
            val taperPx = 9.dp.toPx().coerceAtMost((activeX - waveStartX) * 0.45f).coerceAtLeast(1f)
            val stepPx = 2f
            val wavePath = Path()
            var x = waveStartX
            while (x <= activeX) {
                val env = minOf((x - waveStartX) / taperPx, (activeX - x) / taperPx, 1f).coerceIn(0f, 1f)
                val angle = ((x - waveStartX) / wavelengthPx) * (2f * kotlin.math.PI.toFloat()) - wavePhase
                val y = cy + kotlin.math.sin(angle) * maxAmpPx * env
                if (x == waveStartX) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                x += stepPx
            }
            wavePath.lineTo(activeX, cy)
            drawPath(
                path = wavePath,
                brush = playedBrush,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelSplitSheet(
    state: UiState,
    playback: PlaybackSnapshot,
    vm: TogetherViewModel,
    onDismiss: () -> Unit
) {
    val partnerName = state.connection.connectedUser?.nickname ?: "Partner"
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.refreshAudioRouting() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        contentColor = Color(0xFFF5F3FA),
        tonalElevation = 0.dp
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Headphones, null, tint = if (playback.headphonesConnected) Mint else Lavender)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Earbud Split & Swap", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (playback.headphonesConnected) "Headphones connected · split audio L/R between ears"
                        else "Route Left, Right, Both, or Swap audio channels",
                        color = if (playback.headphonesConnected) Mint else Muted,
                        fontSize = 12.sp
                    )
                }
            }

            if (playback.systemMonoAudio) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Rose.copy(alpha = .14f))
                        .border(.8.dp, Rose.copy(alpha = .4f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Phone 'Mono audio' setting is ON — Android is merging Left and Right channels together.",
                        color = Color(0xFFFFD8DF),
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    OutlinedButton(
                        onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Turn off Mono audio in Accessibility", color = Rose, fontSize = 12.sp)
                    }
                }
            }

            if (state.channelMode != AudioChannelMode.BOTH && state.dolbyEnabled) {
                Text(
                    "Spatial / Dolby crossfeed is paused during L/R split so only the selected earbud receives audio.",
                    color = Mint.copy(alpha = .88f),
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }

            if (state.connection.paired && state.pairSession.active && state.pairSession.partnerChannel != null && state.channelMode != AudioChannelMode.BOTH) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Background.copy(alpha = .55f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "You: ${state.channelMode.label}  ·  $partnerName: ${state.pairSession.partnerChannel.label}",
                        color = Lavender,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    AudioChannelMode.BOTH to "Both",
                    AudioChannelMode.LEFT to "Left Ear",
                    AudioChannelMode.RIGHT to "Right Ear",
                    AudioChannelMode.SWAP to "Flip Stereo"
                ).forEach { (mode, label) ->
                    val selected = state.channelMode == mode
                    Text(
                        label,
                        color = if (selected) Background else Muted,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (selected) Lavender else Background.copy(alpha = .6f))
                            .border(.8.dp, if (selected) Color.Transparent else Color.White.copy(alpha = .10f), CircleShape)
                            .clickable { vm.setChannelMode(mode) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = vm::swapChannelSplit,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.SwapHoriz, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.connection.paired) "Swap Partner L/R" else "Swap Ear L/R")
                }
                Button(
                    onClick = vm::randomizeChannelSplit,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Background)
                ) {
                    Icon(Icons.Default.Shuffle, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.connection.paired) "Random Split" else "Random L/R", fontWeight = FontWeight.Bold)
                }
            }

            if (state.channelMode != AudioChannelMode.BOTH) {
                TextButton(
                    onClick = vm::resetBothChannels,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Reset to Normal Stereo (Both)", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
