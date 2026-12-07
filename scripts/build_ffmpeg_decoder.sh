#!/usr/bin/env bash
# Builds Media3's own FFmpeg decoder extension (not published by Google as a binary)
# with the FLAC decoder only, for arm64, and puts the AAR into app/libs.
# Follows libraries/decoder_ffmpeg/README.md of androidx/media.
set -euo pipefail

MEDIA3_VERSION=1.11.1   # must match app/build.gradle.kts
FFMPEG_BRANCH=release/6.0
API=26

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${RUNNER_TEMP:-/tmp}/ffmpeg-decoder"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}}"
TOOLS="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"

rm -rf "$WORK"
mkdir -p "$WORK" "$ROOT/app/libs"
git clone --depth 1 --branch "$MEDIA3_VERSION" https://github.com/androidx/media.git "$WORK/media"
MODULE="$WORK/media/libraries/decoder_ffmpeg"
git clone --depth 1 --branch "$FFMPEG_BRANCH" https://github.com/FFmpeg/FFmpeg.git "$MODULE/src/main/jni/ffmpeg"

cd "$MODULE/src/main/jni/ffmpeg"
./configure \
    --libdir=android-libs/arm64-v8a \
    --arch=aarch64 \
    --cpu=armv8-a \
    --cross-prefix="$TOOLS/aarch64-linux-android$API-" \
    --nm="$TOOLS/llvm-nm" \
    --ar="$TOOLS/llvm-ar" \
    --ranlib="$TOOLS/llvm-ranlib" \
    --strip="$TOOLS/llvm-strip" \
    --target-os=android \
    --enable-static \
    --disable-shared \
    --disable-doc \
    --disable-programs \
    --disable-everything \
    --disable-avdevice \
    --disable-avformat \
    --disable-swscale \
    --disable-postproc \
    --disable-avfilter \
    --disable-symver \
    --enable-swresample \
    --extra-ldexeflags=-pie \
    --disable-v4l2-m2m \
    --disable-vulkan \
    --enable-decoder=flac
make -j"$(nproc)"
make install-libs

printf '\nandroid { defaultConfig { ndk { abiFilters += "arm64-v8a" } } }\n' >> "$MODULE/build.gradle.kts"
cd "$WORK/media"
./gradlew :lib-decoder-ffmpeg:assembleRelease --no-daemon

AAR="$(find "$WORK/media" -name 'lib-decoder-ffmpeg-release.aar' | head -n 1)"
# Without the native library the module still builds, so check that it is inside.
unzip -l "$AAR" | grep 'jni/arm64-v8a/libffmpegJNI.so'
cp "$AAR" "$ROOT/app/libs/ffmpeg-decoder.aar"
