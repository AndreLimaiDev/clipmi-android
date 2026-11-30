#!/usr/bin/env bash
# Library native ClipMI desktop (Windows x64 dan Mac): libass (+ FreeType, FriBidi, HarfBuzz) statis, library JNI
# clipmi_desktop (ass_core.c dan text_measure_core.c, kode C yang sama dengan Android dan iOS), serta ffmpeg/ffprobe
# LGPL (step_ffmpeg). Satu langkah saja: tambahkan namanya, misalnya `native/build-desktop.sh ffmpeg`.
#
# Windows, dari root repo di MSYS2 UCRT64 (paket: make pkgconf mingw-w64-ucrt-x86_64-{gcc,meson,ninja,nasm,
# ffnvcodec-headers,amf-headers}):
#   D:/dev/msys64/usr/bin/env MSYSTEM=UCRT64 CHERE_INVOKING=1 D:/dev/msys64/usr/bin/bash.exe -l native/build-desktop.sh
# Mac (Xcode Command Line Tools + brew install meson ninja nasm pkgconf): bash native/build-desktop.sh
#   Target minimum macOS 11 (MacBook Pro 2011 dengan Monterey lewat OpenCore ikut).
#
# Sumber: $SRC (bawaan PC ini D:/dev/native/src). DOWNLOAD=1 mengunduh tarball yang belum ada dari situs resmi dan
# mencocokkan SHA-256-nya (dipakai CI).
# Hasil (tidak di-commit): native/out/desktop-<windows-x64|mac-x64|mac-arm64>/{clipmi_desktop.dll|libclipmi_desktop.dylib, bin/}
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
case "$(uname -s)" in
    Darwin) OS=mac ;;
    MINGW* | MSYS* | CYGWIN*) OS=windows ;;
    *) echo "Platform tidak didukung: $(uname -s)" >&2; exit 1 ;;
esac

if [ "$OS" = mac ]; then
    ARCH="$([ "$(uname -m)" = arm64 ] && echo arm64 || echo x64)"
    OUT="$ROOT/native/out/desktop-mac-$ARCH"
    SRC="${SRC:-$ROOT/native/out/src}"
    BUILD="${BUILD:-$ROOT/native/out/build-mac-$ARCH}"
    JDK="${JDK:-${JAVA_HOME:?JAVA_HOME belum diatur}}"
    export MACOSX_DEPLOYMENT_TARGET="${MACOSX_DEPLOYMENT_TARGET:-11.0}"
    JOBS="$(sysctl -n hw.ncpu)"
else
    OUT="$ROOT/native/out/desktop-windows-x64"
    SRC="${SRC:-/d/dev/native/src}"
    BUILD="${BUILD:-/d/dev/native/build}"
    JDK="${JDK:-/d/dev/jdk-21}"
    JOBS="$(nproc)"
fi
PREFIX="$OUT/prefix"
# Meson dan configure FFmpeg di Windows butuh path gaya D:/...
PREFIX_NATIVE="$([ "$OS" = windows ] && cygpath -m "$PREFIX" || echo "$PREFIX")"

FREETYPE=freetype-2.15.0
FRIBIDI=fribidi-1.0.18
HARFBUZZ=harfbuzz-15.1.0
LIBASS=libass-0.17.5
FFMPEG=ffmpeg-8.1.3

# Sumber resmi dan SHA-256 tarball (sama dengan yang dipakai build Android). Fungsi biasa, bukan array asosiatif:
# bash bawaan macOS masih 3.2.
source_url() {
    case "$1" in
        # Savannah sering 502/504 di runner CI: cermin resmi lain dicoba berurutan (SHA-256 tetap dicek).
        $FREETYPE) echo "https://download.savannah.gnu.org/releases/freetype/$FREETYPE.tar.xz" \
            "https://downloads.sourceforge.net/project/freetype/freetype2/2.15.0/$FREETYPE.tar.xz" \
            "https://download-mirror.savannah.gnu.org/releases/freetype/$FREETYPE.tar.xz" ;;
        $FRIBIDI) echo "https://github.com/fribidi/fribidi/releases/download/v1.0.18/$FRIBIDI.tar.xz" ;;
        $HARFBUZZ) echo "https://github.com/harfbuzz/harfbuzz/releases/download/15.1.0/$HARFBUZZ.tar.xz" ;;
        $LIBASS) echo "https://github.com/libass/libass/releases/download/0.17.5/$LIBASS.tar.xz" ;;
        $FFMPEG) echo "https://ffmpeg.org/releases/$FFMPEG.tar.xz" ;;
    esac
}
source_sha() {
    case "$1" in
        $FREETYPE) echo 93cd47eb719c325107f2d3cf087d06299e944c3b48a40b55537302304dea1dd5 ;;
        $FRIBIDI) echo 1de5e8073d035388b71d0b2d452b1da1f8caeea8a7702997b401fe1b6250727f ;;
        $HARFBUZZ) echo 0fc7c565443a5f4be7da65ac5ee5bd737d9b158dc908708b7689a0a5796b0c8d ;;
        $LIBASS) echo 2dca25c0e0c837ddf00b52011b3f82cac1e4ddd3ad018227806b0c2288864acc ;;
        $FFMPEG) echo 7138d28c96d9d3e3af4ee3d8cad72741f8ffb40da90c1112235dea3ecd3178a3 ;;
    esac
}

mkdir -p "$OUT" "$BUILD" "$SRC"
export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
export PKG_CONFIG_SYSROOT_DIR=""

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

unpack() {
    local name=$1 file="$SRC/$1.tar.xz"
    if [ ! -f "$file" ]; then
        [ "${DOWNLOAD:-}" = 1 ] || { echo "Tidak ada $file (DOWNLOAD=1 untuk mengunduh)" >&2; exit 1; }
        local url ok=""
        # shellcheck disable=SC2046
        for url in $(source_url "$name"); do
            if curl -fsSL --retry 2 --connect-timeout 30 -o "$file.part" "$url" &&
                [ "$(sha256 "$file.part")" = "$(source_sha "$name")" ]; then
                ok=1
                break
            fi
            echo "Gagal dari $url, coba cermin berikutnya" >&2
        done
        [ -n "$ok" ] || { echo "Tidak bisa mengunduh $name" >&2; exit 1; }
        mv "$file.part" "$file"
    fi
    [ "$(sha256 "$file")" = "$(source_sha "$name")" ] || { echo "SHA-256 $name tidak cocok" >&2; exit 1; }
    [ -d "$BUILD/$name" ] || tar -xf "$file" -C "$BUILD"
}

meson_build() { # meson_build <nama> <opsi meson...>
    local name=$1; shift
    unpack "$name"
    rm -rf "$BUILD/$name/_desktop"
    MSYS2_ARG_CONV_EXCL="--prefix=" meson setup "$BUILD/$name/_desktop" "$BUILD/$name" --prefix="$PREFIX_NATIVE" \
        --libdir lib --includedir include --buildtype release --default-library static -Db_ndebug=true "$@"
    meson compile -C "$BUILD/$name/_desktop"
    meson install -C "$BUILD/$name/_desktop"
}

step_freetype() {
    meson_build $FREETYPE -Dbrotli=disabled -Dbzip2=disabled -Dharfbuzz=disabled -Dpng=disabled -Dzlib=disabled -Dtests=disabled
}

step_fribidi() {
    unpack $FRIBIDI
    local dir="$BUILD/$FRIBIDI-desktop"
    rm -rf "$dir"
    # -p: waktu file tetap, supaya make tidak menjalankan ulang autoconf (configure tampak lebih tua dari configure.ac).
    cp -Rp "$BUILD/$FRIBIDI" "$dir"
    (
        cd "$dir"
        make distclean >/dev/null 2>&1 || true
        ./configure --prefix="$PREFIX" --enable-static --disable-shared --disable-docs --disable-deprecated CFLAGS="-O2 -DNDEBUG"
        make -C lib
        make -C lib install
        make install-pkgconfigDATA
    )
}

step_harfbuzz() {
    meson_build $HARFBUZZ -Dfreetype=enabled -Dglib=disabled -Dgobject=disabled -Dcairo=disabled \
        -Dchafa=disabled -Dpng=disabled -Dzlib=disabled -Dicu=disabled -Dgraphite=disabled \
        -Dfontations=disabled -Dgdi=disabled -Ddirectwrite=disabled -Dcoretext=disabled -Dharfrust=disabled \
        -Dkbts=disabled -Dwasm=disabled -Draster=disabled -Dvector=disabled -Dgpu=disabled -Dgpu_demo=disabled \
        -Dsubset=disabled -Dtests=disabled -Dintrospection=disabled -Ddocs=disabled -Ddoc_tests=false \
        -Dutilities=disabled -Dbenchmark=disabled
}

step_libass() {
    meson_build $LIBASS -Dfontconfig=disabled -Ddirectwrite=disabled -Dcoretext=disabled \
        -Drequire-system-font-provider=false -Dlibunibreak=disabled -Dasm=disabled \
        -Dtest=disabled -Dcompare=disabled -Dprofile=disabled -Dfuzz=disabled -Dcheckasm=disabled
}

step_jni() {
    local cpp="$ROOT/app/src/main/cpp"
    local sources=("$ROOT/native/desktop/desktop_jni.c" "$cpp/ass_core.c" "$cpp/text_measure_core.c")
    if [ "$OS" = mac ]; then
        # shellcheck disable=SC2046
        clang -O2 -dynamiclib -o "$OUT/libclipmi_desktop.dylib" "${sources[@]}" \
            -I"$cpp" -I"$JDK/include" -I"$JDK/include/darwin" \
            $(pkg-config --cflags --static libass freetype2) \
            $(pkg-config --libs --static libass) -lc++ \
            -Wl,-undefined,error -install_name @rpath/libclipmi_desktop.dylib
        strip -x "$OUT/libclipmi_desktop.dylib"
    else
        # shellcheck disable=SC2046
        gcc -O2 -shared -o "$OUT/clipmi_desktop.dll" "${sources[@]}" \
            -I"$cpp" -I"$JDK/include" -I"$JDK/include/win32" \
            $(pkg-config --cflags --static libass freetype2) \
            $(pkg-config --libs --static libass) \
            -static -static-libgcc -Wl,--no-undefined
        strip "$OUT/clipmi_desktop.dll"
    fi
}

# FFmpeg dan ffprobe desktop: versi yang sama dengan HP (8.1.3), LGPL (tanpa x264 dan filter GPL), library statis
# (tanpa DLL/dylib tambahan). Semua decoder/demuxer/filter LGPL bawaan ikut (video impor bisa berformat apa saja);
# encoder hanya yang dipakai: H.264 lewat encoder hardware sistem (Windows: Media Foundation, NVENC, AMF; Mac:
# VideoToolbox), plus AAC/PNG/JPEG. Protokol jaringan hanya tcp (pratinjau: gambar mentah ke 127.0.0.1).
step_ffmpeg() {
    unpack $FFMPEG
    local dir="$BUILD/$FFMPEG/_desktop"
    rm -rf "$dir"
    mkdir -p "$dir" "$OUT/bin"
    local common=(
        --prefix="$PREFIX_NATIVE"
        --pkg-config=pkg-config --pkg-config-flags=--static
        --enable-static --disable-shared
        --disable-debug --disable-doc --disable-htmlpages --disable-manpages --disable-podpages --disable-txtpages
        --disable-autodetect --disable-ffplay --enable-ffmpeg --enable-ffprobe --disable-avdevice --disable-devices
        --enable-zlib
        --enable-libass --enable-libfreetype --enable-libharfbuzz --enable-libfribidi
        --enable-network --disable-protocols --enable-protocol=file,pipe,tcp
        --disable-encoders
    )
    local platform=() exe=""
    if [ "$OS" = mac ]; then
        platform=(
            --enable-pthreads --enable-videotoolbox --enable-audiotoolbox
            --extra-cflags="-mmacosx-version-min=$MACOSX_DEPLOYMENT_TARGET"
            --extra-ldflags="-mmacosx-version-min=$MACOSX_DEPLOYMENT_TARGET"
            --extra-libs="-lc++"
            --enable-encoder=h264_videotoolbox,aac,png,mjpeg,pcm_s16le,rawvideo,wrapped_avframe,ass,srt,webvtt
        )
    else
        exe=.exe
        platform=(
            --extra-ldflags="-static -static-libgcc"
            --enable-w32threads
            --enable-mediafoundation --enable-ffnvcodec --enable-nvenc --enable-amf --enable-d3d11va --enable-dxva2
            --enable-encoder=h264_mf,h264_nvenc,h264_amf,aac,png,mjpeg,pcm_s16le,rawvideo,wrapped_avframe,ass,srt,webvtt
        )
    fi
    (
        cd "$dir"
        MSYS2_ARG_CONV_EXCL="--prefix=" "$BUILD/$FFMPEG/configure" "${common[@]}" "${platform[@]}"
        make -j"$JOBS"
        if [ "$OS" = mac ]; then
            cp ffmpeg ffprobe "$OUT/bin/"
            strip -x "$OUT/bin/ffmpeg" "$OUT/bin/ffprobe"
        else
            strip -o "$OUT/bin/ffmpeg$exe" "ffmpeg$exe"
            strip -o "$OUT/bin/ffprobe$exe" "ffprobe$exe"
        fi
    )
    ls -la "$OUT/bin"
}

STEPS=("$@")
[ ${#STEPS[@]} -gt 0 ] || STEPS=(freetype fribidi harfbuzz libass jni ffmpeg)
for s in "${STEPS[@]}"; do
    echo "=== $s ==="
    "step_$s"
done
echo "Selesai: $OUT"
