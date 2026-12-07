package dev.stz.player.playback

import androidx.media3.common.util.Util
import androidx.media3.session.DefaultMediaNotificationProvider
import dev.stz.player.R
import kotlinx.coroutines.flow.combine
import org.ostrichbat2k.usbdac.UsbAudioManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.stz.player.OutputMode
import dev.stz.player.PlayerApp
import dev.stz.player.Transition
import dev.stz.player.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ostrichbat2k.usbdac.streaming.RoutingAudioSink

private const val FADE_MS = 2_000f
private const val TRACK_PAUSE_MS = 2_000L

class PlaybackService : MediaSessionService() {
    private val app get() = application as PlayerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private lateinit var systemBitPerfect: SystemBitPerfect
    private var session: MediaSession? = null
    private var resumeJob: Job? = null
    private var tickJob: Job? = null

    // Statistics for the item that is playing now.
    private var listenedId = -1L
    private var listenedMs = 0L
    private var playCounted = false

    private val deviceCallback = object : AudioDeviceCallback() {
        // The first call only lists what is already connected.
        private var primed = false

        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (!primed) {
                primed = true
                return
            }
            onDevicesChanged()
            val prefs = app.settings.prefs
            // The USB driver removes and returns the device itself, which is not a plug-in.
            if (prefs.resumeOnConnect && prefs.outputMode != OutputMode.USB_DRIVER &&
                added.any { it.isSink && it.type in HEADPHONES } && player.mediaItemCount > 0
            ) {
                player.prepare()
                player.play()
            }
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onDevicesChanged()
    }

    private fun onDevicesChanged() {
        if (app.settings.prefs.outputMode == OutputMode.SYSTEM_BIT_PERFECT) restartOutput()
    }

    override fun onCreate() {
        super.onCreate()
        systemBitPerfect = SystemBitPerfect(this)

        // The logo in the status bar and in Samsung's now-playing chip.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_lucen) }
        )

        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParameters: Boolean,
            ): AudioSink {
                // Float output carries 24-bit files into Android's mixer instead of cutting
                // them to 16. DecoderChoice keeps it away from system bit-perfect.
                val android = DefaultAudioSink.Builder(context).setEnableFloatOutput(true).build()
                val standard = object : ForwardingAudioSink(android) {
                    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
                        prepareSystemOutput(audioSinkConfig.format)
                        super.configure(audioSinkConfig)
                    }
                }
                // Uses the USB driver when it is switched on and able, otherwise the sink above.
                return DecoderChoice(RoutingAudioSink(app.usb, standard))
            }
        }

        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(app.settings.prefs.pauseOnUnplug)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) {
                OutputStatus.flow.update {
                    it.copy(
                        sourceBits = bitsOf(format.pcmEncoding),
                        sampleRateHz = format.sampleRate.takeIf { rate -> rate > 0 },
                    )
                }
            }
        })

        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                resumeJob?.cancel()
                // Hand the DAC back at once when another app takes audio focus.
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                    app.usb.releaseClaim(delayMs = 0)
                }
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) onTrackEnded()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                listenedId = -1
                saveProgress()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                saveProgress()
                if (isPlaying) ensureTicking() else app.userData.save()
            }
        })

        session = MediaSession.Builder(this, player)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }
                )
            })
            .build()

        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceCallback, null)

        scope.launch {
            app.settings.flow.map { it.outputMode }.distinctUntilChanged().drop(1).collect { mode ->
                if (mode != OutputMode.SYSTEM_BIT_PERFECT) {
                    systemBitPerfect.clear()
                    OutputStatus.flow.update { it.copy(systemMessage = "", systemBitPerfect = false) }
                }
                restartOutput()
            }
        }
        scope.launch {
            app.settings.flow.map { it.pauseOnUnplug }.distinctUntilChanged().collect {
                player.setHandleAudioBecomingNoisy(it)
            }
        }
        scope.launch { SleepTimer.flow.collect { ensureTicking() } }
        scope.launch {
            combine(app.usb.playbackRoute, OutputStatus.flow) { route, status -> route to status }
                .collect { (route, status) -> retryDirect(route, status) }
        }
    }

    /**
     * What the decoder is asked to produce is decided here, once per track and before the
     * output exists: more than 16 bits wherever the way out can carry it.
     */
    private inner class DecoderChoice(sink: AudioSink) : ForwardingAudioSink(sink) {
        override fun getFormatSupport(format: Format): Int {
            if (format.pcmEncoding != C.ENCODING_PCM_FLOAT) return super.getFormatSupport(format)
            return when (app.settings.prefs.outputMode) {
                // The system bit-perfect mixer is matched against 16-bit.
                OutputMode.SYSTEM_BIT_PERFECT -> AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
                // A running DAC answers for itself: one without 24-bit must get 16.
                OutputMode.USB_DRIVER -> app.usb.resolveActiveSink(trigger = false)?.getFormatSupport(format)
                    ?: super.getFormatSupport(format)
                OutputMode.STANDARD -> super.getFormatSupport(format)
            }
        }

        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
            val encoding = audioSinkConfig.format.pcmEncoding
            OutputStatus.flow.update {
                it.copy(decodedHighRes = encoding != C.ENCODING_PCM_16BIT && encoding != Format.NO_VALUE)
            }
            super.configure(audioSinkConfig)
        }
    }

    private var retriedItem: String? = null

    /**
     * The DAC may come up after the decoder has already chosen its format. If the DAC then
     * cannot take that format, the track would stay on the ordinary output: start it again.
     */
    private fun retryDirect(route: UsbAudioManager.PlaybackRoute, status: OutputStatus) {
        if (app.settings.prefs.outputMode != OutputMode.USB_DRIVER) return
        val item = player.currentMediaItem?.mediaId ?: return
        if (item == retriedItem || route !is UsbAudioManager.PlaybackRoute.Fallback) return
        val usb = app.usb.resolveActiveSink(trigger = false) ?: return
        val format = player.audioFormat ?: return
        val asFloat = Util.getPcmFormat(C.ENCODING_PCM_FLOAT, format.channelCount, format.sampleRate)
        if (status.decodedHighRes && usb.getFormatSupport(asFloat) == AudioSink.SINK_FORMAT_UNSUPPORTED) {
            retriedItem = item
            restartOutput()
        }
    }

    private fun ensureTicking() {
        if (tickJob?.isActive != true) tickJob = scope.launch { tickWhileNeeded() }
    }

    /** Runs only during playback or a running sleep timer, so an idle player costs nothing. */
    private suspend fun tickWhileNeeded() {
        var previous = SystemClock.elapsedRealtime()
        var sinceSave = 0L
        do {
            val fading = applyFade()
            delay(if (fading) 100 else 500)
            val now = SystemClock.elapsedRealtime()
            val passed = (now - previous).coerceAtMost(1_000)
            previous = now

            val sleep = SleepTimer.flow.value
            if (sleep is Sleep.At && now >= sleep.deadlineMs) {
                player.pause()
                SleepTimer.flow.value = null
            }
            player.pauseAtEndOfMediaItems =
                SleepTimer.flow.value == Sleep.EndOfTrack || app.settings.prefs.transition == Transition.PAUSE

            if (player.isPlaying) {
                countListening(passed)
                sinceSave += passed
                if (sinceSave >= 5_000) {
                    sinceSave = 0
                    saveProgress()
                    app.userData.save()
                }
            }
        } while (player.isPlaying || SleepTimer.flow.value is Sleep.At)
    }

    /** Fading changes the samples, so it is limited to the ordinary output. */
    private fun applyFade(): Boolean {
        val prefs = app.settings.prefs
        val active = prefs.transition == Transition.FADE && prefs.outputMode == OutputMode.STANDARD &&
            player.isPlaying && player.duration != C.TIME_UNSET
        val volume = if (active) {
            val edge = minOf(player.currentPosition, player.duration - player.currentPosition)
            (edge / FADE_MS).coerceIn(0f, 1f)
        } else {
            1f
        }
        if (player.volume != volume) player.volume = volume
        return active
    }

    private fun onTrackEnded() {
        if (SleepTimer.flow.value == Sleep.EndOfTrack) {
            SleepTimer.flow.value = null
            return
        }
        if (app.settings.prefs.transition != Transition.PAUSE || !player.hasNextMediaItem()) return
        // The player drops its wake lock while paused; keep the CPU up for the gap.
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "player:gap")
            .acquire(TRACK_PAUSE_MS + 1_000)
        resumeJob = scope.launch {
            delay(TRACK_PAUSE_MS)
            player.play()
        }
    }

    private fun countListening(passedMs: Long) {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (id != listenedId) {
            listenedId = id
            listenedMs = 0
            playCounted = false
        }
        listenedMs += passedMs
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 60_000
        val countNow = !playCounted && listenedMs >= minOf(30_000, duration / 2)
        if (countNow) playCounted = true
        app.userData.addListening(id, passedMs, countNow)
    }

    /** Called on the playback thread, before the audio track is created. */
    private fun prepareSystemOutput(format: Format) {
        if (app.settings.prefs.outputMode != OutputMode.SYSTEM_BIT_PERFECT) return
        // Only uncompressed files can arrive here with more than 16 bits.
        if (format.pcmEncoding != C.ENCODING_PCM_16BIT && format.pcmEncoding != Format.NO_VALUE) {
            systemBitPerfect.clear()
            OutputStatus.flow.update {
                it.copy(systemMessage = "Файл больше 16 бит: идёт обычным путём", systemBitPerfect = false)
            }
            return
        }
        val (ok, message) = systemBitPerfect.apply(
            format.sampleRate, format.channelCount, AudioFormat.ENCODING_PCM_16BIT,
        )
        OutputStatus.flow.update { it.copy(systemMessage = message, systemBitPerfect = ok) }
    }

    /** Rebuilds the audio output so a mode or device change applies to the current track. */
    private fun restartOutput() {
        if (player.playbackState == Player.STATE_IDLE || player.mediaItemCount == 0) return
        val position = player.currentPosition
        player.stop()
        player.seekTo(position)
        player.prepare()
    }

    private fun saveProgress() {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        app.settings.lastTrackId = id
        app.settings.lastPositionMs = player.currentPosition
    }

    private fun bitsOf(pcmEncoding: Int): Int? = when (pcmEncoding) {
        C.ENCODING_PCM_16BIT -> 16
        C.ENCODING_PCM_24BIT -> 24
        C.ENCODING_PCM_32BIT -> 32
        else -> null
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        saveProgress()
        app.userData.save()
        scope.cancel()
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceCallback)
        systemBitPerfect.clear()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    private companion object {
        val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    }
}
