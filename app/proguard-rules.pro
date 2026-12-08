# The USB driver (module usbaudio) brings its own keep rules.

# The FFmpeg decoder is called from native code by name.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
