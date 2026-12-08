package dev.stz.player

import android.util.Log
import dev.stz.player.playback.PlaybackLog
import timber.log.Timber
import android.app.Application
import dev.stz.usbdac.UsbAudioManager
import dev.stz.usbdac.UsbAudioManagerImpl

class PlayerApp : Application() {
    lateinit var settings: Settings
        private set
    lateinit var userData: UserData
        private set
    lateinit var usb: UsbAudioManager
        private set

    override fun onCreate() {
        super.onCreate()
        // The USB driver writes its problems through Timber; they belong in the report.
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                if (priority >= Log.WARN) PlaybackLog.add("драйвер: ${message.take(300)}")
            }
        })
        settings = Settings(this)
        userData = UserData(this)
        usb = UsbAudioManagerImpl(this, settings).also { it.start() }
    }
}
