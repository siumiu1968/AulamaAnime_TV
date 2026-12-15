#!/usr/bin/env bash
# Build the optional Realtek renderer. No media, signing material or target device required.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/app/build/tvSr"
src="$root/app/src/main/cpp/sr"
case "$(uname -s)" in
  Darwin) os=darwin-x86_64 ;;
  Linux) os=linux-x86_64 ;;
  *) echo "Use a Linux or macOS Android NDK host" >&2; exit 1 ;;
esac
bin="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to NDK r27d}/toolchains/llvm/prebuilt/$os/bin"
test -x "$bin/llvm-strip"
mkdir -p "$out"
cd "$out"
version=9.1
sha=1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433
archive=${TV_FFMPEG_ARCHIVE:-"$out/ffmpeg-$version.tar.xz"}
if ! test -s "$archive"; then
    curl --retry 2 -fsSL "https://ffmpeg.org/releases/ffmpeg-$version.tar.xz" -o "$out/source.tmp"
    echo "$sha  $out/source.tmp" | shasum -a 256 -c -
    mv "$out/source.tmp" "$archive"
fi
echo "$sha  $archive" | shasum -a 256 -c -
ff="$out/ffmpeg-$version"
if ! test -f "$ff/configure"; then tar xf "$archive"; fi
export LC_ALL=C
export PATH="$bin:$PATH"
build() (
    abi=$1
    cc="$bin/$2"31-clang
    arch=$3
    shift 3
    target="$out/jniLibs/$abi"
    mkdir -p "$abi" "$target"
    cd "$abi"
    # No GPL, nonfree, network, URL handling, demuxers or file access. Media3 owns input.
    if ! test -f ffbuild/config.mak || test "$root/scripts/build-tv-sr.sh" -nt ffbuild/config.mak; then
        "$ff/configure" --target-os=android --arch="$arch" --enable-cross-compile \
            --cc="$cc" --as="$cc" --ar=llvm-ar --nm=llvm-nm --ranlib=llvm-ranlib --strip=llvm-strip \
            --disable-everything --disable-network --disable-autodetect --disable-programs \
            --disable-doc --disable-avdevice --disable-avformat --disable-avfilter --disable-swscale \
            --disable-swresample --disable-hwaccels --disable-debug --disable-static --enable-shared \
            --enable-pic --enable-pthreads --enable-asm --enable-neon --enable-decoder=h264 \
            --extra-cflags="-O3 -fno-math-errno -ffunction-sections -fdata-sections $*" \
            --extra-ldflags="-Wl,-z,max-page-size=16384,--gc-sections" >configure.log
    fi
    make -j 6 libavcodec/libavcodec.so libavutil/libavutil.so >compile.log
    for name in avcodec avutil; do
        llvm-strip --strip-unneeded -o "$target/lib$name.so" "lib$name/lib$name.so"
    done
    "$cc" -std=c11 -O3 -fPIC -fvisibility=hidden -fstack-protector-strong -Werror -Wall "$@" \
        -I. -I"$ff" -shared -Wl,-z,max-page-size=16384,--no-undefined,-soname,libaulama_sr.so \
        "$src/stream.c" -o "$target/libaulama_sr.so" -L"$target" -lavcodec -lavutil -lGLESv3 -lEGL -landroid -lm
    llvm-strip --strip-unneeded "$target/libaulama_sr.so"
)
build armeabi-v7a armv7a-linux-androideabi arm -march=armv7-a -mfpu=neon -mfloat-abi=softfp
build arm64-v8a aarch64-linux-android aarch64
