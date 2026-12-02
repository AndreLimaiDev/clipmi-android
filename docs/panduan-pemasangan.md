# Panduan pemasangan ClipMI

Untuk anggota tim. ClipMI tersedia untuk Android, iPhone/iPad, Windows, dan Mac. Semua data tersimpan di perangkat
masing-masing (tanpa server, tanpa login). Cadangan bisa dipindah antarperangkat (lihat bagian akhir).

| Perangkat | Minimal | Unduh dari |
|---|---|---|
| Android | Android 10 | [clipmi-android-releases](https://github.com/AndreLimaiDev/clipmi-android-releases/releases/latest) (`.apk`) |
| iPhone / iPad | iOS 16 | SideStore, source di bawah |
| Windows | Windows 10/11 64-bit | [clipmi-desktop-releases](https://github.com/AndreLimaiDev/clipmi-desktop-releases/releases/latest) (`.msi`) |
| Mac | macOS 11; Apple Silicon (M1–M4) atau Intel | [clipmi-desktop-releases](https://github.com/AndreLimaiDev/clipmi-desktop-releases/releases/latest) (`.dmg`) |

Semua yang dibutuhkan sudah ada di dalam aplikasi (FFmpeg, yt-dlp, font): tidak perlu memasang program lain.

Siapkan ruang: video sumber 1–3 GB per jam kajian (bisa dihapus setelah klip selesai dirender), klip hasil 10–40 MB.

---

## Android

1. Buka tautan rilis Android di HP, unduh `ClipMI-<versi>.apk`.
2. Buka file itu. Bila diminta, izinkan **Pasang aplikasi tidak dikenal** untuk browser/aplikasi berkas yang dipakai,
   lalu kembali dan ketuk **Pasang**.
3. Buka ClipMI.

**Pembaruan**: otomatis dari aplikasi. Versi baru diunduh lewat Wi-Fi, lalu muncul "Pembaruan siap dipasang"; ketuk
**Pasang**. Bisa juga dicek di Pengaturan › Pembaruan aplikasi.

## iPhone / iPad

ClipMI iOS dipasang lewat **SideStore** (tanpa App Store). Pemasangan pertama SideStore butuh komputer; minta bantuan
koordinator tim.

1. Pasang SideStore di iPhone (sekali, dibantu koordinator).
2. Di SideStore: **Sources › +**, masukkan
   `https://raw.githubusercontent.com/AndreLimaiDev/clipmi-ios-releases/main/source.json`.
3. Buka source ClipMI, ketuk **Get / Install**.
4. Aplikasi sideload perlu diperbarui tanda tangannya tiap 7 hari: buka SideStore dan **Refresh All** secara berkala
   (SideStore bisa melakukannya otomatis di latar).

**Pembaruan**: SideStore menampilkan versi baru di tab Updates; ketuk **Update**.

**Pengaturan iPhone** (sebelum memasang SideStore): kode sandi aktif, iOS 16 ke atas, Pengaturan › Umum › Tanggal &
Waktu › Atur Secara Otomatis, dan ketuk **Percayai** saat disambungkan ke komputer. Setelah SideStore terpasang:

- Pengaturan › Umum › VPN & Manajemen Perangkat › email Apple ID › **Percayai**.
- Pengaturan › Privasi & Keamanan › **Mode Pengembang** › nyalakan › Mulai Ulang, lalu ketuk **Nyalakan** (menu ini
  baru muncul setelah SideStore terpasang).
- Aplikasi VPN lokal yang diminta SideStore (**StosVPN** atau **LocalDevVPN** dari App Store), nyalakan sebelum
  Install/Refresh.
- **Refresh Aplikasi di Latar** (Background App Refresh) menyala, termasuk untuk SideStore.
- Pengaturan › App Store › matikan **Hapus App yang Tidak Digunakan** (Offload Unused Apps).
- Pengaturan › ClipMI: **Foto › Akses Penuh** dan **Notifikasi** diizinkan.

## Windows

1. Unduh `ClipMI-<versi>.msi` dari rilis desktop.
2. Buka file itu. Pemasang belum bertanda tangan digital, jadi Windows bisa menampilkan
   **"Windows protected your PC"**: klik **More info › Run anyway**.
3. ClipMI terpasang untuk pengguna yang sedang login (tanpa hak administrator) dan muncul di menu Start.

**Pembaruan**: otomatis dari aplikasi. Saat ada versi baru muncul "ClipMI x tersedia"; klik **Unduh & pasang**. ClipMI
tertutup sebentar, pemasang berjalan, lalu ClipMI terbuka lagi. Cek manual: Pengaturan › Aplikasi › ClipMI.
Versi 1.0.0 dan 1.0.1 belum bisa memperbarui diri: pasang versi terbaru dari tautan rilis sekali saja.

**Hasil render** tersimpan di `Videos\ClipMI\<judul project>\` (ganti di Pengaturan › Data › Folder hasil render).
Bila Windows Security "Akses folder terkontrol" (perlindungan ransomware) aktif, Windows memblokir aplikasi baru
menulis ke Videos; ClipMI lalu menyimpan ke `ClipMI Desktop` di folder pengguna. Agar tetap di Videos: Keamanan
Windows › Perlindungan virus & ancaman › Perlindungan ransomware › Izinkan aplikasi melalui Akses folder terkontrol ›
tambahkan `%LOCALAPPDATA%\ClipMI\ClipMI.exe`.

## Mac

Ada dua file; pilih sesuai chip Mac (menu Apple › **Tentang Mac Ini**, baris "Chip" atau "Prosesor"):

| Tertulis | Unduh |
|---|---|
| Chip Apple M1, M2, M3, M4 (Apple Silicon) | `ClipMI-<versi>-mac-arm64.dmg` |
| Prosesor Intel | `ClipMI-<versi>-mac-intel.dmg` |

File Intel juga bisa dibuka di Mac Apple Silicon (lewat Rosetta 2, macOS menawarkan memasangnya), tetapi lebih lambat;
pembaruan berikutnya otomatis berpindah ke versi Apple Silicon.

1. Unduh file `.dmg` yang sesuai, buka, lalu seret **ClipMI** ke **Applications**.
2. ClipMI belum bertanda tangan Apple, jadi pertama kali dibuka macOS menolaknya:
   - **macOS 14 Sonoma ke bawah**: klik kanan ClipMI di Applications › **Open** › **Open**.
   - **macOS 15 Sequoia ke atas** (klik kanan › Open tidak lagi berlaku): buka ClipMI sekali sampai muncul peringatan,
     klik **Done**, lalu buka **Pengaturan Sistem › Privasi & Keamanan**, gulir ke bawah, klik **Tetap Buka**
     (Open Anyway) di samping pesan tentang ClipMI, masukkan kata sandi Mac, lalu **Buka**.
3. Bila unduhan YouTube, transkrip, atau render ditolak macOS ("cannot be opened" / "is damaged"), buka **Terminal**
   dan jalankan sekali:

   ```
   xattr -dr com.apple.quarantine /Applications/ClipMI.app
   ```

   Perintah ini menghapus tanda "diunduh dari internet" pada ClipMI dan alat di dalamnya (FFmpeg, yt-dlp, deno).

**Pembaruan**: ClipMI menampilkan "ClipMI x tersedia"; klik **Unduh & pasang**, `.dmg` terbuka, tutup ClipMI, seret
ClipMI ke Applications (pilih **Ganti**), lalu buka lagi.

**Hasil render** tersimpan di `Movies/ClipMI/<judul project>/` (ganti di Pengaturan › Data).

---

## Setelah memasang

Nama menu di bawah sesuai iPhone, Windows, dan Mac; di Android letaknya sedikit berbeda (cari di Pengaturan).

1. **API key** (untuk transkrip dan analisis otomatis): Pengaturan › AI & transkrip › Transkripsi API / Analisis AI.
   Key tersimpan di perangkat dan tidak ikut cadangan, jadi isi ulang di tiap perangkat.
2. **Paket Standar Tim** (gaya subtitle, bingkai, prompt, intro/outro, kamus): bila koordinator membagikan file
   `.json`, impor di Pengaturan › Data › Paket Standar Tim.
3. Coba satu project pendek: tempel link YouTube, tunggu video dan transkrip siap, analisis, lalu render satu klip.

## Pindah perangkat

Pengaturan › Data › Cadangkan & pulihkan (Android: Pengaturan › Data & penyimpanan) membuat satu file ZIP berisi
project, transkrip, klip, gaya, kamus, dan jadwal.
Formatnya sama di Android, iPhone, Windows, dan Mac. Pulihkan di perangkat baru, lalu tutup dan buka ClipMI lagi.
API key dan video sumber tidak ikut (video sumber diunduh ulang dari project).

ClipMI PC versi lama (Laravel) tidak dikembangkan lagi. Datanya tidak otomatis pindah; keduanya boleh terpasang
bersamaan.

## Masalah yang sering muncul

- **Unduhan YouTube gagal**: YouTube sering berubah. Pengaturan › Aplikasi › Pengunduh YouTube › **Perbarui**.
- **Antivirus mengkarantina yt-dlp atau deno** (Windows): kembalikan dari karantina dan kecualikan folder
  `%LOCALAPPDATA%\ClipMI`.
- **Render lambat**: render memakai encoder video kartu grafis bila ada (Intel/AMD/NVIDIA di Windows, VideoToolbox di
  Mac); tanpa itu tetap berjalan, hanya lebih lama. Biarkan ClipMI terbuka sampai render selesai.
- **Lokasi data** (untuk koordinator): Windows `%APPDATA%\id.clipmi.desktop`, Mac
  `~/Library/Application Support/id.clipmi.desktop`. Mencopot aplikasi tidak menghapus data.
