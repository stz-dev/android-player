package dev.stz.usbaudio

import java.nio.ByteBuffer

/** The C++ driver in usb_dac.cpp. A handle is one claimed DAC. */
internal object NativeDac {
    val loaded: Boolean = runCatching { System.loadLibrary("lucenusb") }.isSuccess

    external fun open(fd: Int): Long
    external fun close(handle: Long)
    external fun info(handle: Long): String
    external fun rates(handle: Long): IntArray
    external fun bitsFor(handle: Long, rate: Int, channels: Int): Int
    external fun start(handle: Long, rate: Int, channels: Int): Int
    external fun resume(handle: Long): Boolean
    /** [channels] 0 means the DAC's own channel count, as takeUnplayed() gives. */
    external fun write(handle: Long, buffer: ByteBuffer, offset: Int, length: Int, format: Int, channels: Int): Int
    external fun setPlaying(handle: Long, playing: Boolean)
    external fun drop(handle: Long)
    external fun position(handle: Long): Long
    external fun bufferFrames(handle: Long): Int
    external fun takeUnplayed(handle: Long): IntArray
    external fun setVolume(handle: Long, db: Double): Int
    external fun setPlayerGain(handle: Long, gain: Float)
    external fun state(handle: Long): Int
    external fun underruns(handle: Long): Int
    external fun stats(handle: Long): String
    external fun log(): String

    // Sample formats understood by write().
    const val FORMAT_8 = 0
    const val FORMAT_16 = 1
    const val FORMAT_24 = 2
    const val FORMAT_32 = 3
    const val FORMAT_FLOAT = 4

    const val STATE_STREAMING = 1
    const val STATE_DEAD = 2
    const val STATE_UNTOUCHED = 4
    const val STATE_FEEDBACK = 8
}
