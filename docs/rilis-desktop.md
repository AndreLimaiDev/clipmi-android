# Rilis ClipMI desktop (Windows dan Mac)

Pemasang dibuat GitHub Actions (`.github/workflows/desktop.yml`), dari kode yang sama dengan iOS (`composeApp`, JVM).

| Platform | Hasil | Runner | Catatan |
|---|---|---|---|
| Windows 10/11 x64 | `ClipMI-<versi>.msi` (±190 MB) | `windows-latest` | dipasang per pengguna di `%LOCALAPPDATA%\ClipMI`, tanpa admin |
| Mac Intel (macOS 11+) | `ClipMI-<versi>-mac-intel.dmg` | `macos-15-intel` | termasuk MacBook Pro 2011 dengan Monterey (OpenCore) |
| Mac Apple Silicon (macOS 11+) | `ClipMI-<versi>-mac-arm64.dmg` | `macos-15` | native ARM (Java, FFmpeg, OpenCV), tanpa Rosetta |

Isi paket: runtime Java (dipangkas jlink), font, `clipmi_desktop` (libass), FFmpeg/ffprobe LGPL 8.1.3 buatan sendiri,
yt-dlp, deno, OpenCV (library platformnya saja), dan `licenses/THIRD-PARTY.txt`.

## Membuat pemasang

Versi desktop terpisah dari versi Android: `MAJOR.MINOR.BUILD`, MAJOR minimal 1 (aturan MSI/DMG).

- **Dari tag** (bisa dari branch mana pun):
  ```
  git tag desktop-v1.0.0
  git push origin desktop-v1.0.0
  ```
- **Manual**: Actions › Desktop › Run workflow, isi versi (tombol ini baru muncul setelah workflow ada di `main`).

Hasilnya di halaman run: artifact `ClipMI-windows` (`.msi`), `ClipMI-mac-intel` dan `ClipMI-mac-arm64` (`.dmg`), masing-masing
dengan `.sha256`.
Build pertama ±30–60 menit (FFmpeg dan libass dibangun dari sumber); berikutnya lebih cepat karena hasil native
di-cache selama `native/build-desktop.sh` dan kode C tidak berubah.

## Menerbitkan (pembaruan dalam aplikasi)

Rilis desktop ada di repo publik `AndreLimaiDev/clipmi-desktop-releases` (bukan `clipmi-releases`: repo itu dibaca
ClipMI PC Laravel lama). Setelah run CI berhasil:

```
/d/dev/msys64/ucrt64/bin/python3.exe -I scripts/desktop-release.py <id-run> "Yang baru: ..."
```

Skrip mengunduh artifact run itu, mencocokkan SHA-256 dengan buatan CI, membuat rilis `v<versi>` berisi .msi dan .dmg
(catatan rilis memuat baris SHA-256 per file), lalu mencocokkan SHA-256 yang dihitung server GitHub untuk tiap aset.
Artifact diunduh dengan curl yang melanjutkan unduhan bila macet (penyimpanan artifact GitHub bisa lambat, ±400 KB/s).

Di aplikasi (`DesktopUpdater`): cek otomatis 8 detik setelah dibuka lalu sekali sehari (hanya aplikasi terpasang),
Pengaturan › Aplikasi › ClipMI <versi> untuk cek manual. Lembar "ClipMI x tersedia" menampilkan catatan rilis; "Unduh &
pasang" mengunduh pemasang, memeriksa SHA-256, lalu:
- Windows: ClipMI ditutup, pemasang .msi berjalan (per pengguna, tanpa admin), ClipMI dibuka lagi.
- Mac: .dmg sesuai chip dibuka (Apple Silicon juga saat ClipMI Intel berjalan lewat Rosetta); tutup ClipMI, seret ke
  Applications (Ganti), buka lagi.

Versi terpasang dibaca dari `jpackage.app-version` (diisi pemasang); saat dijalankan dari Gradle tertulis "desktop".

## Membangun di PC ini (Windows)

```
D:/dev/msys64/usr/bin/env MSYSTEM=UCRT64 CHERE_INVOKING=1 D:/dev/msys64/usr/bin/bash.exe -l native/build-desktop.sh
LOCAL=1 bash native/desktop-tools.sh windows-x64
bash scripts/gradle.sh -Pclipmi.desktop -Pclipmi.coreOnly -Pclipmi.desktopVersion=1.0.0 :composeApp:packageMsi
```

Hasil: `composeApp/build/compose/binaries/main/msi/ClipMI-1.0.0.msi`. `LOCAL=1` menyalin yt-dlp dan deno yang sudah
ada di PC (tanpa unduhan).

## Memasang

- **Windows**: buka `.msi`. Pemasang belum bertanda tangan, jadi Windows SmartScreen bisa menampilkan "Windows
  protected your PC": klik **More info › Run anyway**. Versi baru dipasang di atas versi lama (data tetap di
  `%APPDATA%\id.clipmi.desktop`).
- **Mac**: buka `.dmg`, seret ClipMI ke Applications. Aplikasi belum bertanda tangan Apple, jadi saat pertama dibuka:
  klik kanan ClipMI › **Open** › Open. Bila FFmpeg/yt-dlp di dalamnya ditolak Gatekeeper, jalankan sekali di Terminal:
  ```
  xattr -dr com.apple.quarantine /Applications/ClipMI.app
  ```
  Data di `~/Library/Application Support/id.clipmi.desktop`.

## Catatan

- Hasil render (video dan sampul) disalin ke folder hasil, per project: `<folder>/<judul project>/<judul klip>.mp4` dan
  `... - sampul.jpg`. Bawaan `~/Videos/ClipMI` (Mac `~/Movies/ClipMI`); ganti di Pengaturan › Data › Folder hasil render.
  Bila folder itu ditolak (Windows Defender "Akses folder terkontrol" memblokir aplikasi baru menulis ke Videos/
  Documents/Pictures), salinan masuk ke `~/ClipMI Desktop/...`. Agar tetap di Videos: Keamanan Windows › Perlindungan
  virus & ancaman › Perlindungan ransomware › Izinkan aplikasi. "Tampilkan di folder" dan "Buka" memakai salinan itu
  (`<data>/saved-copies.json`).
- Grafis: Windows memakai OpenGL; Mac dengan Metal memakai Metal; Mac tanpa Metal (misalnya Intel HD 3000) memakai
  render software `SOFTWARE_COMPAT` (`Main.kt`; skiko di macOS hanya menerima METAL dan SOFTWARE_COMPAT, SOFTWARE_FAST ditolak).
- Encoder video: Windows NVENC/AMF/Media Foundation (hardware, lalu software Microsoft); Mac VideoToolbox.
- yt-dlp yang diperbarui dari Pengaturan disimpan di `<data>/bin` (folder aplikasi tidak ditulis); "Reset" kembali ke
  versi bawaan paket.
