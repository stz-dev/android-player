package dev.stz.player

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
        settings = Settings(this)
        userData = UserData(this)
        usb = UsbAudioManagerImpl(this, settings).also { it.start() }
    }
}
