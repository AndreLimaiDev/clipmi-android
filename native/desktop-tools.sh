#!/usr/bin/env bash
# yt-dlp dan deno untuk paket ClipMI desktop, ke native/out/desktop-tools/<target>/bin (tidak di-commit).
#
#   native/desktop-tools.sh windows-x64|macos-x64|macos-arm64           unduh dari rilis resmi GitHub + cek SHA-256
#   LOCAL=1 native/desktop-tools.sh windows-x64                         salin dari PC ini (PATH / folder data ClipMI)
#
# yt-dlp: rilis terbaru (diperbarui pengguna dari Pengaturan). deno: versi tetap (runtime JavaScript untuk tantangan
# YouTube di yt-dlp).
set -euo pipefail

TARGET="${1:?target: windows-x64, macos-x64, atau macos-arm64}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/native/out/desktop-tools/$TARGET/bin"
DENO_VERSION="${DENO_VERSION:-v2.9.8}"
mkdir -p "$OUT"

case "$TARGET" in
    windows-x64) YTDLP_ASSET=yt-dlp.exe; YTDLP_NAME=yt-dlp.exe; DENO_ASSET=deno-x86_64-pc-windows-msvc.zip; DENO_NAME=deno.exe ;;
    macos-x64) YTDLP_ASSET=yt-dlp_macos; YTDLP_NAME=yt-dlp; DENO_ASSET=deno-x86_64-apple-darwin.zip; DENO_NAME=deno ;;
    macos-arm64) YTDLP_ASSET=yt-dlp_macos; YTDLP_NAME=yt-dlp; DENO_ASSET=deno-aarch64-apple-darwin.zip; DENO_NAME=deno ;;
    *) echo "Target tidak dikenal: $TARGET" >&2; exit 1 ;;
esac

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

if [ "${LOCAL:-}" = 1 ]; then
    # Pengembangan di PC ini: alat yang sudah terpasang (tanpa unduhan).
    cp "$(command -v "${YTDLP_NAME%.exe}")" "$OUT/$YTDLP_NAME"
    data="${APPDATA:-$HOME/Library/Application Support}/id.clipmi.desktop/bin"
    if [ -f "$data/$DENO_NAME" ]; then cp "$data/$DENO_NAME" "$OUT/$DENO_NAME"; else cp "$(command -v deno)" "$OUT/$DENO_NAME"; fi
else
    tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' EXIT

    curl -fsSL -o "$tmp/$YTDLP_ASSET" "https://github.com/yt-dlp/yt-dlp/releases/latest/download/$YTDLP_ASSET"
    curl -fsSL -o "$tmp/SHA2-256SUMS" "https://github.com/yt-dlp/yt-dlp/releases/latest/download/SHA2-256SUMS"
    expected="$(awk -v f="$YTDLP_ASSET" '$2 == f { print $1 }' "$tmp/SHA2-256SUMS")"
    [ -n "$expected" ] && [ "$(sha256 "$tmp/$YTDLP_ASSET")" = "$expected" ] || { echo "SHA-256 yt-dlp tidak cocok" >&2; exit 1; }
    cp "$tmp/$YTDLP_ASSET" "$OUT/$YTDLP_NAME"

    base="https://github.com/denoland/deno/releases/download/$DENO_VERSION"
    curl -fsSL -o "$tmp/$DENO_ASSET" "$base/$DENO_ASSET"
    curl -fsSL -o "$tmp/$DENO_ASSET.sha256sum" "$base/$DENO_ASSET.sha256sum"
    expected="$(grep -oiE '[0-9a-f]{64}' "$tmp/$DENO_ASSET.sha256sum" | head -1 | tr 'A-F' 'a-f')"
    [ -n "$expected" ] && [ "$(sha256 "$tmp/$DENO_ASSET")" = "$expected" ] || { echo "SHA-256 deno tidak cocok" >&2; exit 1; }
    # unzip tidak selalu ada di Git Bash (runner Windows): cadangan lewat Python.
    if command -v unzip >/dev/null; then unzip -o -q "$tmp/$DENO_ASSET" -d "$tmp/deno"; else python -m zipfile -e "$tmp/$DENO_ASSET" "$tmp/deno"; fi
    cp "$tmp/deno/$DENO_NAME" "$OUT/$DENO_NAME"
fi

chmod +x "$OUT"/* 2>/dev/null || true
ls -la "$OUT"
