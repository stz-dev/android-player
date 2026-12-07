# The USB driver calls into native code and caches descriptors with Room; keep it whole.
-keep class org.ostrichbat2k.usbdac.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# The FFmpeg decoder is called from native code by name.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
