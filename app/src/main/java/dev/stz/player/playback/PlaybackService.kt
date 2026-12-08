package dev.stz.player.playback

import java.nio.ByteBuffer
import android.media.AudioTrack
import androidx.media3.common.ForwardingPlayer
import dev.stz.usbdac.UsbAudioManager
import androidx.media3.session.DefaultMediaNotificationProvider
import dev.stz.player.R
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
import androidx.media3.common.PlaybackException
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
import android.os.Handler
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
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
import dev.stz.usbdac.streaming.RoutingAudioSink

private const val FADE_MS = 2_000f
private const val TRACK_PAUSE_MS = 2_000L

// Short enough to feel instant, long enough that a cut in the wave is not heard as a click.
private const val SKIP_OUT_MS = 60L
private const val SKIP_IN_MS = 120L
private const val PAUSE_FADE_MS = 350L
private const val RAMP_STEP_MS = 10L

class PlaybackService : MediaSessionService() {
    private val app get() = application as PlayerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private lateinit var systemBitPerfect: SystemBitPerfect
    private var session: MediaSession? = null
    private var resumeJob: Job? = null
    private var tickJob: Job? = null
    private var rampJob: Job? = null
    // A skip that waits for the fade out to finish.
    private var pendingJump: (() -> Unit)? = null
    // A pause that waits for the same.
    private var pausing = false
    private var resampleRate = 0
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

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
        // The driver takes the DAC away from Android and gives it back itself; that is no new
        // device, and rebuilding the output for it only broke into the music.
        if (app.settings.prefs.outputMode == OutputMode.USB_DRIVER) {
            PlaybackLog.add("устройства изменились: выход не трогаю, ЦАП у драйвера")
            return
        }
        val rate = targetRate()
        if (app.settings.prefs.outputMode == OutputMode.SYSTEM_BIT_PERFECT || rate != resampleRate) restartOutput("устройства")
        resampleRate = rate
    }

    /** The rate to convert to, or 0 to leave the samples as they are. */
    private fun targetRate(): Int {
        val prefs = app.settings.prefs
        val route = currentRoute(audioManager)
        val wanted = when (route) {
            Route.PHONE -> prefs.resamplePhone
            Route.BLUETOOTH -> prefs.resampleBluetooth
            Route.USB -> prefs.resampleUsb && prefs.outputMode == OutputMode.STANDARD
        }
        return if (wanted) AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC) else 0
    }

    /** Whether the samples go to the DAC untouched, so that the volume must not be moved. */
    private fun directPath(): Boolean = when (app.settings.prefs.outputMode) {
        OutputMode.STANDARD -> false
        OutputMode.SYSTEM_BIT_PERFECT -> currentRoute(audioManager) == Route.USB
        OutputMode.USB_DRIVER -> app.usb.playbackRoute.value is UsbAudioManager.PlaybackRoute.Direct
    }

    override fun onCreate() {
        super.onCreate()
        systemBitPerfect = SystemBitPerfect(this)

        // The logo in the status bar and in Samsung's now-playing chip.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_lucen) }
        )

        val renderers = object : DefaultRenderersFactory(this) {
            // The phone's own decoders: never asked for float.
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParameters: Boolean,
            ): AudioSink = DecoderChoice(outputChain(context, float = false)) { false }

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
                    val wanted = {
                        val prefs = app.settings.prefs
                        prefs.hiRes && prefs.outputMode != OutputMode.SYSTEM_BIT_PERFECT
                    }
                    val sink = object : DecoderChoice(outputChain(context, float = true), wanted) {
                        // Refusing everything here sends FLAC to the phone's decoder.
                        override fun supportsFormat(format: Format) = wanted() && super.supportsFormat(format)

                        override fun getFormatSupport(format: Format) =
                            if (wanted()) super.getFormatSupport(format) else AudioSink.SINK_FORMAT_UNSUPPORTED
                    }
                    out.add(FfmpegAudioRenderer(eventHandler, eventListener, sink))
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
                        sourceBits = bitsOf(format.pcmEncoding),
                        sampleRateHz = format.sampleRate.takeIf { rate -> rate > 0 },
                    )
                }
            }
        })

        player.addAnalyticsListener(Journal())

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

        session = MediaSession.Builder(this, SmoothPlayer(player))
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

        resampleRate = targetRate()
        audioManager.registerAudioDeviceCallback(deviceCallback, null)

        scope.launch {
            // The decoder chooses its sample format when it starts, so restart it on either change.
            app.settings.flow.map {
                listOf(it.outputMode, it.hiRes, it.resamplePhone, it.resampleBluetooth, it.resampleUsb)
            }.distinctUntilChanged().drop(1).collect {
                resampleRate = targetRate()
                if (app.settings.prefs.outputMode != OutputMode.SYSTEM_BIT_PERFECT) {
                    systemBitPerfect.clear()
                    OutputStatus.flow.update { it.copy(systemMessage = "", systemBitPerfect = false) }
                }
                restartOutput("настройки")
            }
        }
        scope.launch {
            app.settings.flow.map { it.pauseOnUnplug }.distinctUntilChanged().collect {
                player.setHandleAudioBecomingNoisy(it)
            }
        }
    }

    /** The USB driver when it is switched on and able, otherwise Android's own output. */
    private fun outputChain(context: Context, float: Boolean): AudioSink {
        val android = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(float)
            .setAudioProcessors(arrayOf(ResamplingProcessor(::targetRate)))
            .build()
        val standard = object : ForwardingAudioSink(android) {
            override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
                prepareSystemOutput(audioSinkConfig.format)
                super.configure(audioSinkConfig)
            }
        }
        return RoutingAudioSink(app.usb, standard)
    }

    /**
     * Decides whether a decoder is asked for float samples (needed for 24-bit).
     * The phone's decoders never are: build 6 asked, and the sound came out sped up and very
     * loud, most likely 16-bit data labelled as float (not confirmed on the device). FFmpeg
     * writes the samples itself, so it may be asked, but only when the user switches it on.
     */
    private open inner class DecoderChoice(
        sink: AudioSink,
        private val allowFloat: () -> Boolean,
    ) : ForwardingAudioSink(sink) {
        private val probe = FeedProbe()

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            probe.offer(buffer, presentationTimeUs)
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount).also(probe::taken)
        }

        override fun flush() {
            PlaybackLog.add("выход: очистка")
            probe.restart()
            super.flush()
        }

        override fun reset() {
            probe.restart()
            super.reset()
        }

        override fun play() {
            PlaybackLog.add("выход: старт")
            super.play()
        }

        override fun pause() {
            PlaybackLog.add("выход: пауза")
            super.pause()
        }

        override fun handleDiscontinuity() {
            PlaybackLog.add("выход: разрыв во времени")
            super.handleDiscontinuity()
        }

        override fun setVolume(volume: Float) {
            // Only the ends of a ramp, or the log would be all volume steps.
            if (volume == 0f || volume == 1f) PlaybackLog.add("громкость плеера ${volume.toInt()}")
            super.setVolume(volume)
        }

        override fun getFormatSupport(format: Format): Int {
            if (format.pcmEncoding != C.ENCODING_PCM_FLOAT) return super.getFormatSupport(format)
            if (!allowFloat()) return AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
            // A running DAC answers for itself: one that cannot take float gets 16-bit.
            if (app.settings.prefs.outputMode == OutputMode.USB_DRIVER) {
                app.usb.resolveActiveSink(trigger = false)?.let { return it.getFormatSupport(format) }
            }
            return super.getFormatSupport(format)
        }

        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
            val encoding = audioSinkConfig.format.pcmEncoding
            OutputStatus.flow.update {
                it.copy(decodedHighRes = encoding != C.ENCODING_PCM_16BIT && encoding != Format.NO_VALUE)
            }
            PlaybackLog.add("выход: настройка ${audioSinkConfig.format.sampleRate} Гц")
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
            val fading = applyFade()
            delay(if (fading) 100 else 500)
            val now = SystemClock.elapsedRealtime()
            val passed = (now - previous).coerceAtMost(1_000)
            previous = now
            player.pauseAtEndOfMediaItems = app.settings.prefs.transition == Transition.PAUSE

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

    private fun fadesBetweenTracks(): Boolean =
        app.settings.prefs.transition == Transition.FADE && !directPath() &&
            player.isPlaying && player.duration != C.TIME_UNSET

    /** The volume that the place in the track asks for: below 1 only near its ends. */
    private fun trackVolume(): Float {
        if (!fadesBetweenTracks()) return 1f
        val edge = minOf(player.currentPosition, player.duration - player.currentPosition)
        return (edge / FADE_MS).coerceIn(0f, 1f)
    }

    /** Fading changes the samples, so it is limited to the ordinary output. */
    private fun applyFade(): Boolean {
        // A running ramp owns the volume.
        if (rampJob?.isActive == true) return fadesBetweenTracks()
        val volume = trackVolume()
        if (player.volume != volume) player.volume = volume
        return fadesBetweenTracks()
    }

    private suspend fun ramp(to: Float, durationMs: Long) {
        val from = player.volume
        val steps = (durationMs / RAMP_STEP_MS).toInt()
        for (step in 1..steps) {
            delay(RAMP_STEP_MS)
            player.volume = from + (to - from) * step / steps
        }
    }

    /** Does a waiting skip now, so that quick presses are all counted. */
    private fun settle() {
        rampJob?.cancel()
        if (pausing) {
            pausing = false
            player.pause()
        }
        val jump = pendingJump
        pendingJump = null
        jump?.invoke()
    }

    /** Fades out, changes the place in the music, fades back in: no click at the cut. */
    private fun smoothJump(command: String, jump: () -> Unit) {
        PlaybackLog.add("команда: $command")
        settle()
        if (!player.isPlaying || directPath()) {
            player.volume = 1f
            jump()
            return
        }
        pendingJump = jump
        rampJob = scope.launch {
            ramp(0f, SKIP_OUT_MS)
            pendingJump = null
            jump()
            // Wait until sound is coming again, but not for ever.
            var waited = 0L
            while (player.playbackState == Player.STATE_BUFFERING && waited < 1_000) {
                delay(RAMP_STEP_MS)
                waited += RAMP_STEP_MS
            }
            ramp(1f, SKIP_IN_MS)
        }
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

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) =
            PlaybackLog.add("состояние $state")

        override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) =
            PlaybackLog.add("играет $isPlaying")

        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig,
        ) = PlaybackLog.add("выход открыт ${audioTrackConfig.sampleRate} Гц")

        override fun onAudioTrackReleased(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig,
        ) = PlaybackLog.add("выход закрыт")

        override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) =
            PlaybackLog.add("звук пошёл")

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

    /** What the notification, headset buttons and the app talk to. */
    private inner class SmoothPlayer(wrapped: Player) : ForwardingPlayer(wrapped) {
        private fun soft() = app.settings.prefs.fadeOnPause && !directPath()

        override fun play() {
            // Already meant to play: leave a running skip alone.
            if (player.playWhenReady && pendingJump != null) return super.play()
            // Pressed again while still fading out: just come back up.
            if (pausing) {
                pausing = false
                rampJob?.cancel()
            }
            val resuming = !player.playWhenReady || player.volume < 1f
            settle()
            if (soft() && resuming) {
                if (!player.playWhenReady) player.volume = 0f
                super.play()
                rampJob = scope.launch { ramp(1f, PAUSE_FADE_MS) }
            } else {
                player.volume = 1f
                super.play()
            }
        }

        override fun pause() {
            settle()
            if (soft() && player.isPlaying) {
                pausing = true
                rampJob = scope.launch {
                    ramp(0f, PAUSE_FADE_MS)
                    pausing = false
                    super@SmoothPlayer.pause()
                }
            } else {
                super.pause()
            }
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) play() else pause()
        }

        override fun seekTo(positionMs: Long) = smoothJump("перемотка") { super.seekTo(positionMs) }
        override fun seekTo(mediaItemIndex: Int, positionMs: Long) =
            smoothJump("трек из очереди") { super.seekTo(mediaItemIndex, positionMs) }
        override fun seekToNext() = smoothJump("вперёд") { super.seekToNext() }
        override fun seekToPrevious() = smoothJump("назад") { super.seekToPrevious() }
        override fun seekToNextMediaItem() = smoothJump("следующий") { super.seekToNextMediaItem() }
        override fun seekToPreviousMediaItem() = smoothJump("предыдущий") { super.seekToPreviousMediaItem() }
        override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) =
            smoothJump("новый список") { super.setMediaItems(mediaItems, startIndex, startPositionMs) }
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
    private fun restartOutput(why: String) {
        if (player.playbackState == Player.STATE_IDLE || player.mediaItemCount == 0) return
        PlaybackLog.add("перезапуск вывода: $why")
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
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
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
