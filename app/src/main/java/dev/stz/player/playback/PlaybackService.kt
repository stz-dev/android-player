package dev.stz.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.stz.player.PlayerApp
import dev.stz.player.R
import dev.stz.player.Transition
import dev.stz.player.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TRACK_PAUSE_MS = 2_000L

/**
 * Two ways out:
 *  - a USB DAC gets the samples from Lucen's own driver, past Android's mixer, at the file's
 *    rate and with all its bits;
 *  - the phone and Bluetooth get them from Android, FLAC decoded by FFmpeg as float at the
 *    file's rate, so 24-bit files keep their 24 bits.
 * The phone's own decoders (MP3) are never asked for float: build 6 did, and the sound came out
 * sped up and very loud.
 */
class PlaybackService : MediaSessionService() {
    private val app get() = application as PlayerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private var resumeJob: Job? = null
    private var tickJob: Job? = null
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

    // Statistics for the item that is playing now.
    private var listenedId = -1L
    private var listenedMs = 0L
    private var playCounted = false

    private val deviceCallback = object : AudioDeviceCallback() {
        // The first call only lists what is already connected.
        private var primed = false

        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            app.usb.scan()
            if (!primed) {
                primed = true
                return
            }
            // A DAC that the driver gives back to Android is no plug-in.
            if (app.settings.prefs.resumeOnConnect && app.usb.state.value.device == null &&
                added.any { it.isSink && it.type in HEADPHONES } && player.mediaItemCount > 0
            ) {
                player.prepare()
                player.play()
            }
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = app.usb.scan()
    }

    // Volume keys and the slider change Android's music volume; under the driver the player
    // applies it to the samples (the DAC's own control is left alone).
    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = applyDacVolume()
    }

    // Android announces a volume change at once; the settings write above comes later.
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = applyDacVolume()
    }

    private fun applyDacVolume() {
        val untouched = app.usb.applyVolume() ?: return
        OutputStatus.flow.update { status -> status.copy(usb = status.usb?.copy(untouched = untouched)) }
    }

    override fun onCreate() {
        super.onCreate()

        // The logo in the status bar and in Samsung's now-playing chip.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_lucen) }
        )

        val renderers = object : DefaultRenderersFactory(this) {
            // For the phone's own decoders: never float.
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParameters: Boolean,
            ): AudioSink = Logged(sink(context, float = false), float = false)

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>,
            ) {
                // First in the list, so FLAC goes to FFmpeg; it takes no other format.
                if (FfmpegLibrary.isAvailable()) {
                    out.add(FfmpegAudioRenderer(eventHandler, eventListener, Logged(sink(context, float = true), float = true)))
                }
                super.buildAudioRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    audioSink, eventHandler, eventListener, out,
                )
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
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                OutputStatus.flow.update { it.copy(decoder = decoderName) }
            }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) {
                OutputStatus.flow.update {
                    it.copy(
                        fileBits = bitsOf(format.pcmEncoding),
                        sampleRateHz = format.sampleRate.takeIf { rate -> rate > 0 },
                    )
                }
            }
        })

        player.addAnalyticsListener(Journal())

        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                resumeJob?.cancel()
                // Calls and other apps take the audio focus, which pauses the player; the USB
                // output gives the DAC back to Android on any pause.
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
                if (SleepTimer.plan.value == SleepTimer.Plan.EndOfSong) {
                    PlaybackLog.add("таймер сна: песня кончилась, пауза")
                    SleepTimer.done()
                } else {
                    onTrackEnded()
                }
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
                // Who asks the player to jump or stop: the app itself, the notification shade,
                // a headset or another app. Written into the log to find unexpected requests.
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    playerCommand: Int,
                ): Int {
                    commandName(playerCommand)?.let { name ->
                        val who = if (controller.packageName == packageName) "Lucen" else controller.packageName
                        PlaybackLog.add("команда «$name» от $who")
                    }
                    return super.onPlayerCommandRequest(session, controller, playerCommand)
                }

                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }
                )
            })
            .build()

        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        contentResolver.registerContentObserver(SystemSettings.System.CONTENT_URI, true, volumeObserver)
        ContextCompat.registerReceiver(
            this, volumeReceiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_EXPORTED,
        )

        scope.launch {
            // A DAC that becomes usable or stops being usable changes where the music goes.
            var hadDevice = app.usb.state.value.device != null
            app.usb.state.map { Triple(it.device != null, app.usb.usable(), it.dac != null) }
                .distinctUntilChanged()
                .collect { (device, usable, _) ->
                    if (hadDevice && !device && app.settings.prefs.pauseOnUnplug && player.isPlaying) {
                        PlaybackLog.add("ЦАП вынут: пауза")
                        player.pause()
                    }
                    hadDevice = device
                    if (usable != lastUsable) {
                        lastUsable = usable
                        restartOutput(if (usable) "ЦАП доступен" else "ЦАП недоступен")
                    }
                    applyDacVolume()
                }
        }
        scope.launch {
            app.settings.flow.map { it.usbDirect }.distinctUntilChanged().drop(1).collect { on ->
                if (on) app.usb.scan() else app.usb.release("прямой вывод выключен")
            }
        }
        scope.launch {
            SleepTimer.plan.collectLatest { plan ->
                when (plan) {
                    is SleepTimer.Plan.At -> {
                        // Checked against the real clock: the coroutine clock stops in deep sleep.
                        while (SystemClock.elapsedRealtime() < plan.atMs) {
                            delay((plan.atMs - SystemClock.elapsedRealtime()).coerceIn(1, 5_000))
                        }
                        PlaybackLog.add("таймер сна: время вышло, пауза")
                        player.pause()
                        SleepTimer.done()
                    }
                    // Takes effect at once, not at the next tick.
                    SleepTimer.Plan.EndOfSong -> player.pauseAtEndOfMediaItems = true
                    null -> player.pauseAtEndOfMediaItems = app.settings.prefs.transition == Transition.PAUSE
                }
            }
        }
        scope.launch {
            app.settings.flow.map { it.maxVolumePercent }.distinctUntilChanged().drop(1).collect { applyDacVolume() }
        }
        scope.launch {
            app.settings.flow.map { it.pauseOnUnplug }.distinctUntilChanged().collect {
                player.setHandleAudioBecomingNoisy(it)
            }
        }
    }

    private var lastUsable = false

    /** Android's output for this decoder, or the USB driver when a DAC is there. */
    private fun sink(context: Context, float: Boolean): AudioSink {
        val android = AudioTrackAudioOutputProvider.Builder(context).build()
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(float)
            // Converts the rate only when the DAC cannot take the file's; what the DAC takes is
            // remembered, so the DAC is not claimed for this.
            .setAudioProcessors(arrayOf(ResamplingProcessor { rate -> app.usb.profile()?.fitRate(rate) ?: rate }))
            .setAudioOutputProvider(UsbAudioOutputProvider(app.usb, android))
            .build()
    }

    /** Writes what happens at the output into the playback log. */
    private inner class Logged(sink: AudioSink, private val float: Boolean) : ForwardingAudioSink(sink) {
        override fun flush() {
            PlaybackLog.add("выход: очистка")
            super.flush()
        }

        override fun play() {
            PlaybackLog.add("выход: старт")
            super.play()
        }

        override fun pause() {
            PlaybackLog.add("выход: пауза")
            super.pause()
        }

        override fun getFormatSupport(format: Format): Int {
            // The phone's decoders must hear that float would have to be converted.
            if (!float && format.pcmEncoding == C.ENCODING_PCM_FLOAT) return AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
            return super.getFormatSupport(format)
        }

        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
            val format = audioSinkConfig.format
            PlaybackLog.add("выход: ${format.sampleRate} Гц, ${sourceBits(format.pcmEncoding)}")
            super.configure(audioSinkConfig)
        }
    }

    private fun ensureTicking() {
        if (tickJob?.isActive != true) tickJob = scope.launch { tickWhileNeeded() }
    }

    /** Runs only during playback, so an idle player costs nothing. */
    private suspend fun tickWhileNeeded() {
        var previous = SystemClock.elapsedRealtime()
        var sinceSave = 0L
        do {
            delay(500)
            val now = SystemClock.elapsedRealtime()
            val passed = (now - previous).coerceAtMost(1_000)
            previous = now
            player.pauseAtEndOfMediaItems = app.settings.prefs.transition == Transition.PAUSE ||
                SleepTimer.plan.value == SleepTimer.Plan.EndOfSong

            if (player.isPlaying) {
                countListening(passed)
                sinceSave += passed
                if (sinceSave >= 5_000) {
                    sinceSave = 0
                    saveProgress()
                    app.userData.save()
                }
            }
        } while (player.isPlaying)
    }

    private inner class Journal : AnalyticsListener {
        override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: MediaItem?, reason: Int) =
            PlaybackLog.add("трек ${mediaItem?.mediaId} причина $reason")

        override fun onPositionDiscontinuity(
            eventTime: AnalyticsListener.EventTime,
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) = PlaybackLog.add(
            "скачок ${oldPosition.mediaItemIndex}:${oldPosition.positionMs} -> " +
                "${newPosition.mediaItemIndex}:${newPosition.positionMs} причина $reason"
        )

        override fun onPlayWhenReadyChanged(eventTime: AnalyticsListener.EventTime, playWhenReady: Boolean, reason: Int) =
            PlaybackLog.add(
                (if (playWhenReady) "играть" else "пауза") + ": " + when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "нажато"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "звук забрало другое приложение"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "наушники отключены"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "конец песни"
                    else -> "причина $reason"
                }
            )

        override fun onPlaybackSuppressionReasonChanged(eventTime: AnalyticsListener.EventTime, reason: Int) =
            PlaybackLog.add(if (reason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) "звук снова наш" else "звук временно у другого приложения ($reason)")

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) =
            PlaybackLog.add("состояние " + when (state) { 1 -> "нет файла"; 2 -> "загрузка"; 3 -> "готов"; else -> "конец" })

        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig,
        ) {
            PlaybackLog.add("выход открыт ${audioTrackConfig.sampleRate} Гц, ${sourceBits(audioTrackConfig.encoding)}")
            OutputStatus.flow.update {
                it.copy(androidRate = audioTrackConfig.sampleRate, androidFormat = sourceBits(audioTrackConfig.encoding))
            }
        }

        override fun onAudioTrackReleased(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig,
        ) = PlaybackLog.add("выход закрыт")

        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long,
        ) = PlaybackLog.add("опустел буфер, $elapsedSinceLastFeedMs мс без данных")

        override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) =
            PlaybackLog.add("ошибка вывода: ${audioSinkError.message}")

        override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) =
            PlaybackLog.add("ошибка плеера: ${error.errorCodeName} ${error.cause?.message.orEmpty().take(200)}")
    }

    private fun onTrackEnded() {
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

    /** Rebuilds the audio output so that a new way out applies to the current track. */
    private fun restartOutput(why: String) {
        if (player.playbackState == Player.STATE_IDLE || player.mediaItemCount == 0) return
        PlaybackLog.add("перезапуск вывода: $why")
        val position = player.currentPosition
        player.stop()
        player.seekTo(position)
        player.prepare()
    }

    private fun commandName(command: Int): String? = when (command) {
        Player.COMMAND_PLAY_PAUSE -> "играть/пауза"
        Player.COMMAND_STOP -> "стоп"
        Player.COMMAND_PREPARE -> "подготовить"
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> "перемотка"
        Player.COMMAND_SEEK_TO_PREVIOUS -> "назад"
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> "прошлая песня"
        Player.COMMAND_SEEK_TO_NEXT -> "вперёд"
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> "следующая песня"
        Player.COMMAND_SEEK_TO_DEFAULT_POSITION -> "в начало"
        Player.COMMAND_SEEK_TO_MEDIA_ITEM -> "к песне"
        else -> null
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
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        contentResolver.unregisterContentObserver(volumeObserver)
        unregisterReceiver(volumeReceiver)
        session?.release()
        session = null
        player.release()
        app.usb.release("плеер закрыт")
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
