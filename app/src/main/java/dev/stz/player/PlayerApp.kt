package dev.stz.player

import android.app.Application
import android.media.AudioManager
import dev.stz.player.playback.DacVolume
import dev.stz.usbaudio.UsbDacManager

class PlayerApp : Application() {
    lateinit var settings: Settings
        private set
    lateinit var userData: UserData
        private set
    lateinit var usb: UsbDacManager
        private set
    lateinit var updater: Updater
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        userData = UserData(this)
        updater = Updater(this)
        val audio = getSystemService(AudioManager::class.java)
        usb = UsbDacManager(
            this,
            enabled = { settings.prefs.usbDirect },
            volumeDb = { DacVolume.current(audio, settings.prefs.maxVolumePercent) },
        ).also { it.start() }
    }
}
