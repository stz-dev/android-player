package dev.stz.player.ui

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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

class MainActivity : ComponentActivity() {
    private val model: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            MaterialTheme(colorScheme = dynamicDarkColorScheme(LocalContext.current)) {
                Root(model)
            }
        }
    }
}

private enum class Page(val label: String, val icon: ImageVector) {
    HOME("Главная", Icons.Rounded.Home),
    LIBRARY("Библиотека", Icons.Rounded.LibraryMusic),
    OUTPUT("Вывод", Icons.Rounded.GraphicEq),
}

@Composable
private fun Root(model: PlayerViewModel) {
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
    val state by model.state.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val haze = rememberHazeState()

    Box(Modifier.fillMaxSize()) {
        Scaffold(bottomBar = { BottomPanel(model, state, haze, page, { page = it }) { playerOpen = true } }) { padding ->
            // Content runs under the bottom panel so the panel has something to blur.
            Box(Modifier.fillMaxSize().hazeSource(haze)) {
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
                    when (page) {
                        Page.HOME -> HomeScreen(model, tracks, state, padding) { page = Page.OUTPUT }
                        Page.LIBRARY -> LibraryScreen(model, tracks, state, padding)
                        Page.OUTPUT -> OutputScreen(model, padding)
                    }
                }
            }
        }
        AnimatedVisibility(
            playerOpen,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            BackHandler { playerOpen = false }
            NowPlayingScreen(model, state) { playerOpen = false }
        }
    }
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
    val glass = MaterialTheme.colorScheme.surfaceContainer
    Column(
        Modifier.hazeEffect(haze) {
            blurRadius = 28.dp
            backgroundColor = glass
            tints = listOf(HazeTint(glass.copy(alpha = 0.55f)))
            noiseFactor = 0.08f
        }
    ) {
        state.current?.let { track ->
            LinearProgressIndicator(
                progress = { state.positionMs.toFloat() / state.durationMs.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            Row(
                Modifier.clickable(onClick = onOpenPlayer).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(track, Modifier.size(52.dp), 14.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                FilledIconButton(model::togglePlay, Modifier.size(52.dp)) {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Играть или пауза")
                }
                FilledTonalIconButton(model::next, Modifier.padding(start = 8.dp)) {
                    Icon(Icons.Rounded.SkipNext, "Вперёд")
                }
            }
        }
        NavigationBar(containerColor = Color.Transparent) {
            Page.entries.forEach {
                NavigationBarItem(
                    selected = page == it,
                    onClick = { onPage(it) },
                    icon = { Icon(it.icon, null) },
                    label = { Text(it.label) },
                )
            }
        }
    }
}
