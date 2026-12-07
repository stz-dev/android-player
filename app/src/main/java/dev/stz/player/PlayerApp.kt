package dev.stz.player

import android.app.Application
import org.ostrichbat2k.usbdac.UsbAudioManager
import org.ostrichbat2k.usbdac.UsbAudioManagerImpl

class PlayerApp : Application() {
    lateinit var settings: Settings
        private set
    lateinit var usb: UsbAudioManager
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        usb = UsbAudioManagerImpl(this, settings).also { it.start() }
    }
}
