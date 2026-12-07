package dev.stz.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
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
import dev.stz.player.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ostrichbat2k.usbdac.streaming.RoutingAudioSink

class PlaybackService : MediaSessionService() {
    private val app get() = application as PlayerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private lateinit var systemBitPerfect: SystemBitPerfect
    private var session: MediaSession? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onDevicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onDevicesChanged()
    }

    private fun onDevicesChanged() {
        if (app.settings.outputMode == OutputMode.SYSTEM_BIT_PERFECT) restartOutput()
    }

    override fun onCreate() {
        super.onCreate()
        systemBitPerfect = SystemBitPerfect(this)

        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParameters: Boolean,
            ): AudioSink {
                // Float output stays off here: system bit-perfect needs integer PCM.
                val standard = object : ForwardingAudioSink(DefaultAudioSink.Builder(context).build()) {
                    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
                        prepareSystemOutput(audioSinkConfig.format)
                        super.configure(audioSinkConfig)
                    }
                }
                // Uses the USB driver when it is switched on and able, otherwise the sink above.
                return RoutingAudioSink(app.usb, standard)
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
            .setHandleAudioBecomingNoisy(true)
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
                // Hand the DAC back at once when another app takes audio focus.
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                    app.usb.releaseClaim(delayMs = 0)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = saveProgress()
            override fun onIsPlayingChanged(isPlaying: Boolean) = saveProgress()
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
            app.settings.outputModeFlow.drop(1).collect { mode ->
                if (mode != OutputMode.SYSTEM_BIT_PERFECT) {
                    systemBitPerfect.clear()
                    OutputStatus.flow.update { it.copy(systemMessage = "", systemBitPerfect = false) }
                }
                restartOutput()
            }
        }
        scope.launch {
            while (true) {
                delay(5_000)
                if (player.isPlaying) saveProgress()
            }
        }
    }

    /** Called on the playback thread, before the audio track is created. */
    private fun prepareSystemOutput(format: Format) {
        if (app.settings.outputMode != OutputMode.SYSTEM_BIT_PERFECT) return
        // The standard sink hands the system 16-bit PCM, whatever it receives.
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
        scope.cancel()
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceCallback)
        systemBitPerfect.clear()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }
}
