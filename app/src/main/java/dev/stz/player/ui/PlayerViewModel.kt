package dev.stz.player.ui

import android.app.Application
import android.content.ComponentName
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.stz.player.PlayerApp
import dev.stz.player.library.Track
import dev.stz.player.library.scanMusic
import dev.stz.player.playback.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlayerUiState(
    val current: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val format: String = "",
    val volume: Float = 0f,
)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as PlayerApp
    private val audioManager = application.getSystemService(AudioManager::class.java)

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks = _tracks.asStateFlow()
    private val _state = MutableStateFlow(PlayerUiState())
    val state = _state.asStateFlow()

    private var controller: MediaController? = null
    private val controllerFuture = MediaController.Builder(
        application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)),
    ).buildAsync()

    init {
        controllerFuture.addListener({
            if (controllerFuture.isCancelled) return@addListener
            controller = controllerFuture.get()
            refresh()
        }, ContextCompat.getMainExecutor(application))

        viewModelScope.launch {
            while (true) {
                refresh()
                delay(500)
            }
        }
    }

    fun scan() {
        viewModelScope.launch {
            _tracks.value = withContext(Dispatchers.IO) { scanMusic(app) }
            refresh()
        }
    }

    private fun refresh() {
        val player = controller
        val id = player?.currentMediaItem?.mediaId?.toLongOrNull()
        val list = _tracks.value
        // Nothing loaded yet: offer the track from the previous session.
        val shownId = id ?: app.settings.lastTrackId
        val track = list.firstOrNull { it.id == shownId }
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        _state.update {
            PlayerUiState(
                current = track,
                isPlaying = player?.isPlaying == true,
                positionMs = if (id != null) player.currentPosition else app.settings.lastPositionMs,
                durationMs = player?.duration?.takeIf { d -> d != C.TIME_UNSET && id != null }
                    ?: track?.durationMs ?: 0,
                shuffle = player?.shuffleModeEnabled == true,
                repeatMode = player?.repeatMode ?: Player.REPEAT_MODE_OFF,
                format = formatLabel(player),
                volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat(),
            )
        }
    }

    private fun formatLabel(player: Player?): String {
        val format = player?.currentTracks?.groups
            ?.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.getTrackFormat(0) ?: return ""
        return listOfNotNull(
            format.sampleMimeType?.substringAfter('/')?.uppercase()?.replace("MPEG", "MP3"),
            format.sampleRate.takeIf { it > 0 }?.let { "${it / 1000.0} кГц" },
            format.bitrate.takeIf { it > 0 }?.let { "${it / 1000} кбит/с" },
        ).joinToString(" · ")
    }

    fun play(list: List<Track>, index: Int, positionMs: Long = 0) {
        val player = controller ?: return
        player.setMediaItems(list.map { it.toMediaItem() }, index, positionMs)
        player.prepare()
        player.play()
        refresh()
    }

    fun shuffleAll() {
        val list = _tracks.value
        if (list.isEmpty()) return
        controller?.shuffleModeEnabled = true
        play(list, list.indices.random())
    }

    fun togglePlay() {
        val player = controller ?: return
        if (player.mediaItemCount == 0) {
            val list = _tracks.value
            val index = list.indexOfFirst { it.id == app.settings.lastTrackId }
            if (index >= 0) play(list, index, app.settings.lastPositionMs)
            else if (list.isNotEmpty()) play(list, 0)
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.prepare()
            player.play()
        }
        refresh()
    }

    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs) }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
        refresh()
    }

    fun cycleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
        refresh()
    }

    fun setVolume(fraction: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (fraction * max).toInt(), 0)
        refresh()
    }

    override fun onCleared() {
        MediaController.releaseFuture(controllerFuture)
    }
}
