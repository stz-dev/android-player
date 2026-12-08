package dev.stz.player.ui

import kotlin.math.roundToInt
import dev.stz.player.library.Lyrics
import dev.stz.player.library.OnlineLyrics
import dev.stz.player.library.parseLyrics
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
import dev.stz.player.library.TagInfo
import dev.stz.player.library.TagReader
import dev.stz.player.library.Track
import dev.stz.player.library.scanMusic
import dev.stz.player.playback.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/** Changes rarely; screens recompose when it does. */
data class PlayerUiState(
    val current: Track? = null,
    val isPlaying: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val format: String = "",
    val queueIndex: Int = -1,
)

/** Changes several times a second; read only by the bars that show it. */
data class Progress(val positionMs: Long = 0, val durationMs: Long = 0, val volume: Float = 0f)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as PlayerApp
    private val audioManager = application.getSystemService(AudioManager::class.java)

    /** Everything found on the phone. */
    private val _allTracks = MutableStateFlow<List<Track>>(emptyList())
    val allTracks = _allTracks.asStateFlow()

    /** What the library shows: without hidden folders and too short files. */
    val tracks = combine(_allTracks, app.settings.flow) { all, prefs ->
        all.filter { it.folder !in prefs.hiddenFolders && it.durationMs >= prefs.minDurationSec * 1000L }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _state = MutableStateFlow(PlayerUiState())
    val state = _state.asStateFlow()

    private val _progress = MutableStateFlow(Progress())
    val progress = _progress.asStateFlow()

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue = _queue.asStateFlow()

    private var byId: Map<Long, Track> = emptyMap()
    private val tagCache = ConcurrentHashMap<Long, TagInfo>()

    private var shuffle = false
    // The order before shuffling, to return to.
    private var originalOrder: List<Long> = emptyList()

    private var controller: MediaController? = null
    private val controllerFuture = MediaController.Builder(
        application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)),
    ).buildAsync()

    init {
        controllerFuture.addListener({
            if (controllerFuture.isCancelled) return@addListener
            controller = controllerFuture.get().also {
                it.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) refreshQueue()
                        refresh()
                    }
                })
            }
            refreshQueue()
            refresh()
        }, ContextCompat.getMainExecutor(application))
    }

    /** Run by the activity while it is on screen. */
    suspend fun poll() {
        while (true) {
            refresh()
            delay(250)
        }
    }

    fun scan() {
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { scanMusic(app) }
            byId = found.associateBy { it.id }
            tagCache.clear()
            forgetMissingArtwork()
            _allTracks.value = found
            refreshQueue()
            refresh()
        }
    }

    /** Called after files were deleted from the phone. */
    fun forget(ids: Set<Long>) {
        controller?.let { player ->
            for (index in player.mediaItemCount - 1 downTo 0) {
                if (player.getMediaItemAt(index).mediaId.toLongOrNull() in ids) player.removeMediaItem(index)
            }
        }
        scan()
    }

    suspend fun tags(track: Track): TagInfo = tagCache[track.id] ?: withContext(Dispatchers.IO) {
        val info = try {
            app.contentResolver.openInputStream(track.uri)?.use(TagReader::read) ?: TagInfo()
        } catch (e: FileNotFoundException) {
            TagInfo()
        }
        tagCache[track.id] = info
        info
    }

    private val onlineLyrics = OnlineLyrics(application)

    /** Words from the file first; online only when the file has none with time marks. */
    suspend fun lyrics(track: Track): Pair<Lyrics?, String> {
        val own = parseLyrics(tags(track).lyrics)
        if (own?.synced == true) return own to ""
        if (!app.settings.prefs.onlineLyrics) {
            return own to if (own == null) "В этом файле нет текста песни" else ""
        }
        return when (val result = withContext(Dispatchers.IO) { onlineLyrics.find(track) }) {
            is OnlineLyrics.Result.Found -> {
                val found = parseLyrics(result.text)
                if (own != null && found?.synced != true) own to "" else found to "lrclib.net"
            }
            OnlineLyrics.Result.Missing -> own to if (own == null) "Текст этой песни не нашёлся" else ""
            OnlineLyrics.Result.Offline -> own to if (own == null) "Нет связи с lrclib.net" else ""
        }
    }

    private fun refreshQueue() {
        val player = controller ?: return
        _queue.value = (0 until player.mediaItemCount).mapNotNull {
            byId[player.getMediaItemAt(it).mediaId.toLongOrNull()]
        }
    }

    private fun refresh() {
        val player = controller
        val id = player?.currentMediaItem?.mediaId?.toLongOrNull()
        // Nothing loaded yet: offer the track from the previous session.
        val track = byId[id ?: app.settings.lastTrackId]
        val restored = if (app.settings.prefs.restorePosition) app.settings.lastPositionMs else 0
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        _state.value = PlayerUiState(
            current = track,
            isPlaying = player?.isPlaying == true,
            shuffle = shuffle,
            repeatMode = player?.repeatMode ?: Player.REPEAT_MODE_OFF,
            format = formatLabel(player),
            queueIndex = if (id != null) player.currentMediaItemIndex else -1,
        )
        _progress.value = Progress(
            positionMs = if (id != null) player.currentPosition else restored,
            durationMs = player?.duration?.takeIf { it != C.TIME_UNSET && id != null } ?: track?.durationMs ?: 0,
            volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat(),
        )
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

    private fun load(list: List<Track>, index: Int, positionMs: Long) {
        val player = controller ?: return
        player.setMediaItems(list.map { it.toMediaItem() }, index, positionMs)
        player.prepare()
        player.play()
        refresh()
    }

    /** Starts [list] at [index], keeping the shuffle choice. */
    fun play(list: List<Track>, index: Int, positionMs: Long = 0) {
        val chosen = list.getOrNull(index) ?: return
        originalOrder = list.map { it.id }
        if (shuffle) {
            load(listOf(chosen) + (list - chosen).shuffled(), 0, positionMs)
        } else {
            load(list, index, positionMs)
        }
    }

    fun shuffleAll(list: List<Track> = tracks.value) {
        if (list.isEmpty()) return
        shuffle = true
        play(list, list.indices.random())
    }

    fun togglePlay() {
        val player = controller ?: return
        if (player.mediaItemCount == 0) {
            val list = tracks.value
            val index = list.indexOfFirst { it.id == app.settings.lastTrackId }
            val restored = if (app.settings.prefs.restorePosition) app.settings.lastPositionMs else 0
            if (index >= 0) play(list, index, restored) else play(list, 0)
        } else if (player.isPlaying) {
            player.pause()
        } else {
            // After the last song the player waits at its end; start the queue again.
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(0)
            player.prepare()
            player.play()
        }
        refresh()
    }

    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    /** Always the previous track, unlike [previous], which may restart the current one. */
    fun previousTrack() { controller?.seekToPreviousMediaItem() }
    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs) }

    /** Reorders the upcoming part of the queue, so the queue screen is always the play order. */
    fun toggleShuffle() {
        shuffle = !shuffle
        val player = controller
        if (player != null && player.mediaItemCount > 0) {
            val items = _queue.value
            val at = player.currentMediaItemIndex
            if (shuffle) originalOrder = items.map { it.id }
            val upcoming = items.drop(at + 1)
            val reordered = if (shuffle) {
                upcoming.shuffled()
            } else {
                upcoming.sortedBy { originalOrder.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }
            }
            player.replaceMediaItems(at + 1, player.mediaItemCount, reordered.map { it.toMediaItem() })
        }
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

    fun playNext(list: List<Track>) {
        val player = controller ?: return
        if (list.isEmpty()) return
        if (player.mediaItemCount == 0) load(list, 0, 0)
        else player.addMediaItems(player.currentMediaItemIndex + 1, list.map { it.toMediaItem() })
    }

    fun addToQueue(list: List<Track>) {
        val player = controller ?: return
        if (list.isEmpty()) return
        if (player.mediaItemCount == 0) load(list, 0, 0) else player.addMediaItems(list.map { it.toMediaItem() })
    }

    fun jumpTo(index: Int) {
        controller?.let {
            it.seekTo(index, 0)
            it.prepare()
            it.play()
        }
    }

    fun moveInQueue(from: Int, to: Int) {
        val player = controller ?: return
        if (to in 0 until player.mediaItemCount) player.moveMediaItem(from, to)
    }

    fun removeFromQueue(index: Int) { controller?.removeMediaItem(index) }

    fun setVolume(fraction: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (fraction * max).roundToInt(), 0)
        refresh()
    }

    override fun onCleared() {
        MediaController.releaseFuture(controllerFuture)
    }
}
