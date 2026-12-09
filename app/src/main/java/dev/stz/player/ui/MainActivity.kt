package dev.stz.player.ui

import dev.stz.player.ArtShape
import android.app.Activity
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import dev.stz.player.library.Track
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

class MainActivity : ComponentActivity() {
    private val model: PlayerViewModel by viewModels()

    // Opened by plugging in a DAC: the access given in that dialog is news to the driver.
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        model.app.usb.scan()
    }

    override fun onResume() {
        super.onResume()
        model.app.usb.scan()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.poll() }
        }
        setContent {
            val prefs by model.app.settings.flow.collectAsState()
            val state by model.state.collectAsState()
            val dark = isDark(prefs.theme)
            LaunchedEffect(dark) {
                val clear = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            AppTheme(prefs, dark, state.current) {
                val overlay = remember { Overlay() }
                CompositionLocalProvider(LocalBlur provides if (prefs.simple) 0 else prefs.blur, LocalOverlay provides overlay) {
                    Root(model, state, overlay)
                }
            }
        }
    }
}

private enum class Page(val label: String, val icon: ImageVector) {
    HOME("Главная", Icons.Rounded.Home),
    LIBRARY("Библиотека", Icons.Rounded.LibraryMusic),
    SETTINGS("Настройки", Icons.Rounded.Settings),
}

@Composable
private fun Root(model: PlayerViewModel, state: PlayerUiState, overlay: Overlay) {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var granted by rememberSaveable {
        mutableStateOf(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(granted) {
        if (granted) model.scan() else ask.launch(permission)
    }

    val tracks by model.tracks.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var sub by rememberSaveable { mutableStateOf<SubPage?>(null) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var libraryTab by rememberSaveable { mutableStateOf(LibraryTab.SONGS) }
    val selection = remember { Selection() }
    // Picked songs belong to the list they were picked in.
    LaunchedEffect(page, sub, libraryTab, playerOpen) { selection.clear() }
    val barHaze = rememberHazeState()
    val dialogHaze = rememberHazeState()
    // Keeps scroll positions and search text of the screens while moving between them.
    val screens = rememberSaveableStateHolder()

    val player = remember { MutableTransitionState(playerOpen) }
    player.targetState = playerOpen
    var pulled by remember { mutableStateOf(false) }
    // What lies under a fully open player is not drawn at all: no blur, no overdraw.
    val covered = player.currentState && player.targetState && player.isIdle && !pulled

    // Deleting a file goes through a system dialog that must be started from the activity.
    var deleting by rememberSaveable { mutableStateOf<LongArray?>(null) }
    val confirmDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        val ids = deleting
        if (it.resultCode == Activity.RESULT_OK && ids != null) model.forget(ids.toSet())
        deleting = null
    }
    val delete: (List<Track>) -> Unit = remember(context, confirmDelete) {
        { tracks ->
            if (tracks.isNotEmpty()) {
                deleting = tracks.map { it.id }.toLongArray()
                val request = MediaStore.createDeleteRequest(context.contentResolver, tracks.map { it.uri })
                confirmDelete.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }
        }
    }

    CompositionLocalProvider(LocalDelete provides delete, LocalSelection provides selection) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box {
            // Everything a dialog may blur.
            Box(Modifier.fillMaxSize().hazeSource(dialogHaze)) {
                Scaffold(
                    modifier = Modifier.drawWithContent { if (!covered) drawContent() },
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    bottomBar = {
                        BottomPanel(model, state, barHaze, page, { page = it; sub = null }) { playerOpen = true }
                    },
                ) { padding ->
                    // Content runs under the bottom panel so the panel has something to blur.
                    Box(Modifier.fillMaxSize().hazeSource(barHaze)) {
                        Backdrop(state.current, player = false)
                        if (!granted) {
                            Column(
                                Modifier.fillMaxSize().padding(32.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("Нужен доступ к музыке на телефоне")
                                Button(onClick = { ask.launch(permission) }) { Text("Разрешить") }
                            }
                        } else {
                            val back = { sub = sub?.parent }
                            BackHandler(sub != null) { back() }
                            AnimatedContent(
                                targetState = page to sub,
                                transitionSpec = {
                                    val (fromPage, fromSub) = initialState
                                    val (toPage, toSub) = targetState
                                    // Going deeper or to a tab on the right moves forward.
                                    val forward = if (fromPage != toPage) {
                                        toPage > fromPage
                                    } else {
                                        depth(toSub) > depth(fromSub)
                                    }
                                    val sign = if (forward) 1 else -1
                                    (slideInHorizontally(tween(380, easing = FastOutSlowInEasing)) { sign * it / 5 } +
                                        fadeIn(tween(280, delayMillis = 70))) togetherWith
                                        (slideOutHorizontally(tween(380, easing = FastOutSlowInEasing)) { -sign * it / 5 } +
                                            fadeOut(tween(140)))
                                },
                                label = "screen",
                            ) { (shownPage, shownSub) ->
                                screens.SaveableStateProvider("$shownPage/$shownSub") {
                                    when (shownSub) {
                                        SubPage.OUTPUT -> OutputScreen(model, padding, back)
                                        SubPage.STATS -> StatsScreen(model, padding, back)
                                        SubPage.FOLDERS -> FoldersScreen(model, padding, back)
                                        SubPage.APPEARANCE -> AppearanceScreen(model, padding, back)
                                        SubPage.PLAYER -> PlayerSettingsScreen(model, padding, back)
                                        SubPage.TEXT -> TextSettingsScreen(model, padding, back)
                                        SubPage.PLAYBACK -> PlaybackScreen(model, padding, back)
                                        SubPage.LIBRARY -> LibrarySettingsScreen(model, padding, { sub = SubPage.FOLDERS }, back)
                                        SubPage.UPDATES -> UpdatesScreen(model, padding, back)
                                        null -> when (shownPage) {
                                            Page.HOME -> HomeScreen(
                                                model, tracks, state, padding,
                                                onFavorites = {
                                                    libraryTab = LibraryTab.FAVORITES
                                                    page = Page.LIBRARY
                                                },
                                                onPlayer = { playerOpen = true },
                                            ) { sub = it }
                                            Page.LIBRARY -> LibraryScreen(model, tracks, state, padding, libraryTab) { libraryTab = it }
                                            Page.SETTINGS -> SettingsScreen(model, padding) { sub = it }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AnimatedVisibility(
                    player,
                    enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 350f)) { it } + fadeIn(tween(200)),
                    exit = slideOutVertically(tween(320, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(320)),
                ) {
                    NowPlayingScreen(model, state, onPulled = { pulled = it }) { playerOpen = false }
                }
            }
            SelectionBar(model, selection, dialogHaze)
            OverlayHost(overlay, dialogHaze)
            UpdateDialog(model.app.updater)
        }
    }
    }
}

private fun depth(page: SubPage?) = when {
    page == null -> 0
    page.parent == null -> 1
    else -> 2
}

@Composable
private fun BottomPanel(
    model: PlayerViewModel,
    state: PlayerUiState,
    haze: HazeState,
    page: Page,
    onPage: (Page) -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val progress = model.progress.collectAsState()
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Column(
        Modifier
            .softShadow(28.dp, blur = 22.dp, offsetY = (-4).dp, alpha = 0.3f)
            .clip(shape)
            .frosted(haze)
            .animateContentSize(),
    ) {
        state.current?.let { track ->
            LinearProgressIndicator(
                // Read inside the lambda: only the line redraws.
                progress = { progress.value.positionMs.toFloat() / progress.value.durationMs.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 10.dp),
            )
            Row(
                Modifier
                    // Swipe up to open the player.
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { _, delta -> if (delta < -12) onOpenPlayer() }
                    }
                    .clickable(onClick = onOpenPlayer)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val shape = LocalPrefs.current.artShape
                val plain = shape == ArtShape.ROUNDED || shape == ArtShape.SQUARE
                Artwork(
                    track,
                    Modifier.size(52.dp),
                    14.dp,
                    lift = 8.dp,
                    outlineShape = if (plain) null else coverShape(shape, 14.dp),
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                FilledIconButton(model::togglePlay, Modifier.size(52.dp).lifted(26.dp)) {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Играть или пауза")
                }
                FilledTonalIconButton(model::next, Modifier.padding(start = 8.dp)) {
                    Icon(Icons.Rounded.SkipNext, "Вперёд")
                }
            }
        }
        val tap = rememberTap()
        NavigationBar(containerColor = Color.Transparent) {
            Page.entries.forEach {
                NavigationBarItem(
                    selected = page == it,
                    onClick = tap { onPage(it) },
                    icon = { Icon(it.icon, null) },
                    label = { Text(it.label) },
                )
            }
        }
    }
}
