# ClipMI desktop (Windows dan Mac) dari kode HP

Keputusan 28 November 2026: ClipMI PC versi Laravel (repo `D:\laragon\www\clip-mi`) **dihentikan**. Versi desktop baru
dibuat dari kode Compose Multiplatform yang sama dengan iOS (`composeApp`), supaya satu kode melayani iPhone, iPad,
Windows, dan Mac. Android tetap memakai layarnya sendiri (`app`) untuk sementara.

## Cara kerja

- Target JVM `desktop` di `shared` (Room + BundledSQLiteDriver), `ui`, dan `composeApp`; aktif dengan `-Pclipmi.desktop`.
- Layar, logika, dan database sama dengan iOS. Bagian platform lewat `expect`/`actual` dan antarmuka `MediaEngine`:
  - iOS: Swift (`iosApp/Sources`), desktop: Kotlin (`composeApp/src/desktopMain`, `DesktopMediaEngine`).
  - FFmpeg, ffprobe, dan yt-dlp dijalankan sebagai proses (desktop boleh, tidak seperti iOS).
- Data: Windows `%APPDATA%\id.clipmi.desktop`, Mac `~/Library/Application Support/id.clipmi.desktop`.
  Folder `ClipMI` milik ClipMI PC lama, jangan dipakai.
- API key disimpan di preferensi pengguna sistem (bukan di folder data).
- Encoder video: hardware bila ada (Quick Sync/NVENC/AMF di Windows, VideoToolbox di Mac), lalu `libx264`.

## Menjalankan (pengembangan)

```
bash scripts/gradle.sh -Pclipmi.desktop -Pclipmi.coreOnly :composeApp:run
```

Alat dicari di: folder `bin` paket aplikasi, `<data>/bin`, lalu PATH sistem (`ffmpeg`, `ffprobe`, `yt-dlp`).

## Tahapan

1. **Fondasi (selesai, 28 Nov 2026)**: aplikasi desktop terbuka di Windows; navigasi samping; Project, Jadwal,
   Statistik, Pengaturan; impor video lokal dan YouTube (yt-dlp + FFmpeg), transkrip (subtitle YouTube, API, SRT/VTT),
   analisis AI, daftar klip, Paket Tim, pembaruan yt-dlp. Pratinjau gaya subtitle awalnya gambar diam dari FFmpeg.
2. **Editor dan render (dikerjakan 28 Nov 2026, belum diuji penuh)**: editor iOS dipindah ke kode bersama
   (`composeApp/commonMain/ClipEditorScreen.kt`, `EditorPreview.kt`); bagian platform = `PreviewPlayer`, `VideoLayer`,
   `AssOverlay`, `decodeImage` (iOS: AVPlayer; desktop: FFmpeg ke gambar + Java Sound sebagai jam). libass dan lebar
   teks FreeType lewat JNI `clipmi_desktop.dll` (`native/build-desktop.sh`, `native/desktop/desktop_jni.c`, kode C
   yang sama dengan Android/iOS; hanya bergantung DLL bawaan Windows). Render memakai jalur FFmpeg yang sama dengan
   iOS, encoder desktop (`videoEncoders`).
3. **Lengkapi (selesai, 28 Nov 2026, belum diuji penuh)**:
   - Selesai: pemutar video sumber di dalam aplikasi (FFmpeg + Java Sound, bukan pemutar luar); panel bawah HP menjadi
     dialog di tengah jendela; cadangkan & pulihkan (`Backup.desktop.kt`, ZIP sama dengan Android/iOS, disimpan lewat
     dialog Simpan, pemulihan diterapkan saat aplikasi dibuka lagi; folder `bin` dan `cache` tidak ikut); notifikasi
     pengingat jadwal lewat ikon system tray selama aplikasi terbuka (`DesktopReminders.kt`); ikuti pembicara
     (`DesktopFaces.kt`): model MediaPipe yang sama dengan Android (`desktopMain/resources/models`) dijalankan modul dnn
     OpenCV (`org.openpnp:opencv` 4.9.0, jar 110 MB berisi library semua platform; library native diekstrak sekali ke
     `<data>/cache/opencv`). Uji cepat: `java -cp … id.clipmi.desktop.MainKt --faces gambar.jpg`.
   - Pratinjau gaya subtitle beranimasi per kata lewat libass (`clipmi_desktop.dll`), seperti HP; gambar diam FFmpeg
     hanya bila library native tidak ada.
   - Risiko Mac 2011: library OpenCV Mac di jar mungkin butuh macOS lebih baru dari High Sierra; bila gagal dimuat,
     ikuti pembicara mati tanpa crash. Paket rilis (tahap 4) cukup membawa library platformnya saja.
4. **Paket dan rilis (sebagian, 28 Nov 2026)**:
   - Selesai (Windows, lokal): `:composeApp:packageMsi` menghasilkan `ClipMI-<versi>.msi` (±190 MB), dipasang per
     pengguna di `%LOCALAPPDATA%\ClipMI` tanpa admin; `upgradeUuid` tetap supaya versi baru menggantikan versi lama.
     Versi: `-Pclipmi.desktopVersion=1.0.1`. Isi paket disiapkan `prepareDesktopResources`: font, lisensi
     (`native/desktop/licenses`), `clipmi_desktop.dll`, ffmpeg/ffprobe LGPL 8.1.3 statis buatan sendiri
     (`native/build-desktop.sh ffmpeg`, 34 MB per file, encoder H.264 = NVENC/AMF/Media Foundation, tanpa libx264),
     yt-dlp dan deno (`native/desktop-tools.sh`, `LOCAL=1` menyalin dari PC). OpenCV dipangkas ke library platformnya
     saja (`opencvSlim`, 20 MB). yt-dlp yang diperbarui pengguna disalin ke `<data>/bin` (folder paket tidak ditulis).
   - GitHub Actions `.github/workflows/desktop.yml` (tag `desktop-v<versi>` atau manual): .msi di `windows-latest`,
     .dmg Mac Intel (min. macOS 11) di `macos-15-intel`; `native/build-desktop.sh` sekarang juga untuk Mac (dylib,
     FFmpeg dengan VideoToolbox) dan bisa mengunduh tarball resmi (`DOWNLOAD=1`, SHA-256 dicek). Mac tanpa Metal
     (MacBook Pro 2011, Intel HD 3000) memakai render software SOFTWARE_FAST (Skia macOS tanpa OpenGL). Panduan: `docs/rilis-desktop.md`. Run pertama berhasil
     (Windows + Mac, 28 Nov 2026).
   - Pembaruan dalam aplikasi (`DesktopUpdater`): rilis di repo publik `AndreLimaiDev/clipmi-desktop-releases`,
     diterbitkan `scripts/desktop-release.py <id-run>`; Pengaturan › Aplikasi menampilkan versi dan cek pembaruan.
   - Rencana awal: pemasang Windows (.msi) dan Mac (.dmg) lewat GitHub Actions, FFmpeg/yt-dlp/deno ikut di paket,
   pembaruan dalam aplikasi seperti Android. Uji di MacBook Pro 2011 (Intel, tanpa Metal: Compose bisa memakai
   mode perangkat lunak).
5. **Pindah dari ClipMI PC lama**: alat impor data Laravel (project, klip, gaya) bila dibutuhkan tim.

## Catatan

- Pratinjau video: FFmpeg mengirim gambar mentah lewat TCP lokal (127.0.0.1), bukan pipe stdout (di Windows pipe proses
  Java hanya ±15 MB/s); ukuran dekode mengikuti tinggi tampilan (anak tangga 360–1080) dan fps asli video. Kelancaran
  bisa dicatat ke `<data>/cache/preview.log` untuk diagnosis (`-Pclipmi.previewLog`; di aplikasi terpasang tambahkan
  `java-options=-Dclipmi.previewLog=1` di `app/ClipMI.cfg`), bawaannya mati.
- Windows memakai Skia lewat OpenGL (`Main.kt`): dengan DirectX gambar pratinjau sesekali berkedip hijau/biru. Uji
  backend lain: `-Pclipmi.renderApi=DIRECT3D|SOFTWARE`.
- yt-dlp sekarang butuh runtime JavaScript (deno) untuk tantangan YouTube; di desktop deno perlu ikut dipasang
  (tahap 4), selama pengembangan bila unduhan YouTube gagal, cek `youtube.log` di folder project.
- Ukuran teks hook di tahap 1 memakai pengukuran AWT (pendekatan); tahap 2 memakai FreeType yang sama dengan render.
