# Rancangan Sinkron perangkat

Status: versi pertama dikerjakan 2 Desember 2026 (lihat "Status pengerjaan" di bawah). Disusun dari diskusi dengan
pengguna.

## Status pengerjaan

Sudah ada:
- **Fondasi data** (`shared/.../data/sync`): `SyncSchema` (tabel `sync_rows`, `sync_deleted`, `sync_state`, `sync_meta`
  dan trigger SQLite, dipasang tiap database dibuka di Android, iPhone, desktop; tanpa menaikkan versi Room),
  `SyncStore` (ekspor perubahan, gabung per baris, kunci alami gaya/kamus, transkrip utuh, hapusan, berkas project
  per uid). Trigger tidak memakai `OR IGNORE`/`OR REPLACE`: di dalam trigger klausa itu diganti aturan pernyataan luar
  (Room memakai `OR ABORT`).
- **Protokol** (`SyncProtocol`, `SyncCrypto`): pemasangan lewat QR atau kode 8 huruf, pesan ChaCha20 + HMAC-SHA256
  dengan kunci grup, kirim/ambil perubahan, tukar berkas aset (beda isi di path sama disimpan ke `sync/<sha>/<nama>`).
- **Peran** (3 Desember 2026): perangkat utama hanya **HP/iPad** (Android, iPhone, iPad: perlu kamera untuk memindai QR
  dan selalu dibawa pemiliknya); desktop selalu pengikut. Android dan iPhone/iPad juga bisa menjadi pengikut.
  Setiap orang punya grup sendiri; di satu Wi-Fi kantor, laptop hanya diterima HP yang memindai QR-nya.
- **Inti bersama** `DeviceSyncService`: platform hanya menyediakan jaringan (`post`, `localIpv4`) dan server.
  - Android: server `ServerSocket` (16 utas), klien HTTP lewat soket biasa (tanpa larangan cleartext).
  - iPhone/iPad: server Network.framework dan pemindai QR AVFoundation (`iosApp/Sources/DeviceSync.swift`); melayani
    selama ClipMI terbuka (iOS menghentikan aplikasi di latar).
  - Desktop: pengikut (HttpClient JDK).
- **Sinkron langsung**: pengikut menahan permintaan `wait` (long-poll, ±25 detik) sehingga perubahan dari perangkat
  utama tiba ±1 detik; perubahan di pengikut dikirim 2 detik setelah berhenti mengedit (tes: HP→laptop 0,8 dtk,
  laptop→HP 3,1 dtk). Saat diam: satu koneksi per pengikut, satu permintaan kecil tiap ±25 detik. Perangkat utama
  tidak terjangkau: "halo" gagal dalam 8 detik, dicoba lagi dengan jeda 10–60 detik, alamat dicari ulang (grup sama).
  Perangkat utama versi lama (tanpa `wait`): pengikut sinkron tiap menit.
- **Sinkron di lingkup aplikasi**, bukan layar (pindah halaman tidak membatalkan sinkron); pembatalan tidak dicatat
  sebagai galat. Status per langkah ("Mengirim 120 perubahan…", "Mengunduh berkas 2/5…").
- **Layar** (modul `ui`): perangkat utama menampilkan perangkat terpasang dengan titik hijau "Terhubung" atau abu-abu
  "Tidak terhubung · sinkron 5 menit lalu"; layar dijaga menyala di halaman itu. Pengikut menampilkan QR, daftar
  perangkat utama yang ditemukan, dan status tersambung.
- **Editor**: klip yang sedang dibuka lalu diubah dari perangkat lain memunculkan "Klip ini baru diubah di perangkat
  lain" (tutup lalu buka lagi, atau lanjut: yang disimpan terakhir menang).
- Project baru dari perangkat lain tampil "Video dihapus": unduh ulang/pilih file memakai alur yang sudah ada.
- Uji desktop dengan data terpisah: `APPDATA` dan `CLIPMI_SECRETS_NODE` (simpul registri lain) saat `:composeApp:run`.

Belum:
- Pilihan "Ganti dengan data perangkat utama" saat bergabung (sekarang selalu digabung).
- Kirim project per berkas `.clipmi` (fondasinya sudah: `SyncStore.changes(projects = …)`).
- "Ambil video sumber dari perangkat utama" dan cek durasi video yang dipilih ulang.

## Prinsip

- **Tanpa server, tanpa login.** Alurnya meniru CapCut (perangkat utama di HP, desktop "ikut"), tetapi peran akun
  diganti **pemasangan perangkat** lewat QR. Data tidak pernah lewat server mana pun.
- **Bawaan Mandiri.** Pengguna yang tidak menyalakan sinkron tidak melihat perbedaan apa pun.
- **Lewat jaringan lokal saja**: Wi-Fi yang sama, hotspot HP, atau tethering USB. Lalu lintas sinkron tidak keluar ke
  internet sehingga tidak memakai kuota.
- **Video sumber tidak ikut sinkron.** Pengguna sendiri yang memilih kapan dan dari mana video diambil (lihat bawah).
- **Satu pusat.** HP utama memegang data induk; perangkat lain menyamakan diri ke HP utama, tidak satu sama lain.
  Ini jauh lebih sederhana daripada sinkron antarperangkat sejajar.
- Format dan aturan sama di Android (`app`), iPhone/iPad dan desktop (`composeApp`); logika gabung di `core`/`shared`.

## Pengaturan › Sinkron perangkat

| Mode | Arti |
|---|---|
| **Mandiri** (bawaan) | Seperti sekarang; perangkat berdiri sendiri. |
| **Perangkat utama** | Membuat kunci grup, menampilkan QR/kode pemasangan, melayani perangkat pengikut. Biasanya HP. |
| **Ikut perangkat utama** | Pindai QR atau ketik kode dari perangkat utama. Biasanya desktop atau HP/tablet kedua. |

- Satu perangkat utama bisa punya beberapa pengikut. Daftar pengikut terlihat di perangkat utama (nama perangkat,
  terakhir sinkron) dan bisa dicabut.
- **Putuskan sinkron**: perangkat kembali Mandiri; data yang sudah ada tetap tersimpan di perangkat itu.
- **Sinkronkan sekarang** (tombol) + otomatis saat pengikut dibuka dan saat perangkat utama terlihat di jaringan.
- Status singkat: "Tersinkron 2 menit lalu", "Perangkat utama tidak terlihat di jaringan ini", "3 perubahan menunggu".
- Bergabung ke grup saat perangkat pengikut sudah punya project: ditawarkan **Gabungkan** (project lokal ikut dikirim
  ke perangkat utama) atau **Ganti dengan data perangkat utama**. Sebelum memilih, cadangan otomatis dibuat.

## Pemasangan (QR)

QR/kode dari perangkat utama berisi: id grup, rahasia grup (32 byte acak), nama perangkat utama, dan alamat IP + port
saat itu (cadangan bila pencarian otomatis gagal). Rahasia disimpan di penyimpanan rahasia tiap perangkat (seperti
API key) dan **tidak ikut cadangan ZIP**.

Desktop tidak punya kamera di semua perangkat: selain memindai, bisa **mengetik kode** pendek yang tampil di HP
(kode sekali pakai, berlaku beberapa menit, ditukar dengan rahasia grup setelah tersambung).

## Jaringan

- **Pencarian**: DNS-SD/mDNS, layanan `_clipmi-sync._tcp` (Android NSD, iOS Bonjour, desktop JmDNS atau setara).
  Bila tidak ketemu (sebagian hotspot HP membatasi multicast), pakai alamat terakhir yang diketahui / alamat dari QR.
- **Perangkat utama mendengarkan** di satu port TCP; pengikut hanya menyambung keluar (Windows Firewall tidak perlu
  diubah di desktop pengikut).
- **Keamanan**: setiap pesan dienkripsi AES-GCM dengan kunci turunan rahasia grup (HKDF), plus nonce/penghitung agar
  tidak bisa diputar ulang. Perangkat di jaringan yang sama tanpa rahasia grup tidak bisa membaca atau mengirim apa pun.
- **Hotspot HP** = jaringan yang sama: laptop yang memakai internet dari hotspot HP utama bisa langsung sinkron.
  Kasus "satu-satunya internet dari HP" tercakup tanpa langkah tambahan.

### Batasan per platform

- **Android** sebagai perangkat utama bisa melayani dari latar (layanan latar singkat saat ada pengikut tersambung).
- **iPhone** sebagai perangkat utama harus sedang membuka ClipMI (iOS menghentikan aplikasi di latar). Butuh izin
  Jaringan Lokal (`NSLocalNetworkUsageDescription`, `NSBonjourServices`).
- **Harus bertemu di jaringan yang sama.** Edit di kantor tidak muncul di HP yang ada di rumah sampai keduanya satu
  jaringan lagi. Perubahan disimpan dan digabung saat bertemu.

## Yang disinkronkan

| Ikut | Tidak ikut |
|---|---|
| Project (judul, link YouTube, metadata) | **Video sumber** (lihat bawah) |
| Transkrip (satu kesatuan per project) | **Hasil render** (berkas MP4) |
| Klip + editan (potongan, subtitle, hook, crop, gaya) | Status render/unduh per perangkat |
| Seri klip | API key dan rahasia lain |
| Gaya subtitle, gaya bingkai, kamus koreksi | Pemakaian AI (`ai_usages`), log |
| Bumper intro/outro, logo, template bingkai (berkas kecil ikut dikirim) | Pengaturan khusus perangkat (folder hasil, encoder) |
| Akun sosial, jadwal, statistik, laporan performa | |

Data yang dikirim biasanya ratusan KB sampai beberapa MB per sinkron, jadi cepat walau lewat hotspot.

**Pengingat jadwal**: tiap perangkat memasang pengingatnya sendiri dari jadwal yang tersinkron, jadi pengingat muncul
di **semua perangkat** (boleh ganda; diputuskan pengguna 1 Desember 2026 agar tidak ada yang terlewat). Status "sudah
diposting" ikut sinkron, sehingga pengingat di perangkat lain berhenti setelah sinkron berikutnya. Jadwal yang diubah
atau dihapus memasang ulang/membatalkan pengingat di perangkat penerima.

## Video sumber: diambil manual

Setelah sinkron, project tampil lengkap di pengikut tetapi dengan keterangan **"Video sumber belum ada di perangkat
ini"** dan tiga pilihan:

1. **Unduh dari YouTube**: perkiraan ukuran ditampilkan dulu (mis. "±1,4 GB"); peringatan bila tersambung lewat
   hotspot/jaringan berkuota.
2. **Ambil dari perangkat utama**: hanya muncul bila perangkat utama tersambung dan menyimpan videonya. Lewat jaringan
   lokal, tanpa kuota. Bisa dilanjutkan bila terputus.
3. **Pilih file**: video yang sudah ada di perangkat ini (mis. disalin lewat flashdisk).

Tanpa video tetap bisa: membaca/merapikan transkrip, analisis dan memilih klip, mengubah judul/caption/hashtag/seri,
mengatur jadwal. Pratinjau, editor, dan render membutuhkan video dan menampilkan tiga pilihan di atas.

**Pengaman**: video hasil unduh ulang/pilih file dicek **durasinya** terhadap project asli; selisih lebih dari ±2 detik
memunculkan peringatan "Sepertinya bukan video yang sama" (potongan klip dan subtitle bisa meleset).

Kasus tepi: video YouTube sudah dihapus/privat → tinggal pilihan 2 dan 3. Video impor dari galeri (bukan YouTube) →
tidak ada pilihan 1.

## Fondasi data (wajib sebelum cara sinkron apa pun)

1. **ID global.** ID sekarang angka urut per perangkat (project #5 di HP ≠ #5 di laptop). Tambah kolom `uid` (UUID)
   di tabel yang disinkronkan; relasi antarperangkat memakai `uid`, ID angka tetap dipakai di dalam perangkat.
   Migrasi: isi `uid` untuk semua baris yang ada. Cadangan ZIP ikut membawa `uid`.
2. **Waktu ubah per baris.** `updated_at` sudah ada di sebagian besar tabel; pastikan semua tabel yang disinkronkan
   punya dan selalu diperbarui saat ada perubahan dari pengguna (bukan dari proses render/unduh).
3. **Catatan hapus** (tombstone): tabel `sync_deletions(table, uid, deleted_at)` agar project/klip yang dihapus di satu
   perangkat tidak hidup lagi setelah sinkron.
4. **Aturan gabung**: per baris, `updated_at` terbaru menang (seri: urutan id perangkat). Edit klip berbeda di dua
   perangkat tetap tersimpan semua; bentrok hanya bila klip yang sama diedit di dua tempat. Transkrip satu project
   diperlakukan sebagai satu kesatuan (versi terbaru menang utuh), karena transkrip diganti seluruhnya saat
   ditranskrip ulang atau dirapikan.
5. **Kolom lokal** tidak pernah dikirim/ditimpa: path video sumber, status unduh, status/progres render, path hasil
   render, waktu render. Klip yang sudah dirender di perangkat lain boleh ditandai "dirender di perangkat lain".
6. **Path berkas aset** (logo, template, bumper) dipetakan ulang ke folder data perangkat penerima.
7. **Jam perangkat**: aturan gabung mengandalkan jam; ClipMI memperingatkan bila jam pengikut dan perangkat utama
   berselisih jauh (> 2 menit) dan menyarankan "Atur waktu otomatis".

### Protokol (garis besar)

- Perangkat utama memberi setiap perubahan nomor urut naik (`change_seq`). Pengikut menyimpan nomor terakhir yang
  sudah diterima.
- Satu putaran sinkron: pengikut mengirim perubahan lokalnya sejak sinkron terakhir → perangkat utama menggabung →
  pengikut meminta semua perubahan setelah nomor terakhirnya → pengikut menggabung dan menyimpan nomor baru.
- Pesan dalam JSON terenkripsi; berkas aset dikirim terpisah dan dicek SHA-256.

## Tahapan

1. **Fondasi data**: `uid`, `updated_at` lengkap, catatan hapus, aturan gabung di `core` + tes gabung (dua perangkat
   mengedit klip berbeda, klip sama, hapus vs edit, transkrip ulang).
2. **Kirim project per berkas** (`.clipmi`): ekspor satu project, impor dengan **digabung** (bukan menimpa). Berguna
   sendiri (lewat WhatsApp/Drive/AirDrop/flashdisk) dan menguji fondasi tanpa urusan jaringan.
3. **Sinkron perangkat**: mode di Pengaturan, pemasangan QR/kode, pencarian jaringan, protokol, status.
4. **Video sumber manual**: keterangan di project, tiga pilihan, ambil dari perangkat utama, cek durasi.

## Yang tidak dikerjakan

- Sinkron lewat cloud (Google Drive/OneDrive/iCloud): butuh login/OAuth, verifikasi Google, dan iCloud tidak tersedia
  untuk aplikasi sideload dengan Apple ID gratis; hasilnya tidak merata antarplatform.
- Sinkron antarperangkat sejajar tanpa pusat dan sinkron jarak jauh (beda jaringan).
- Sinkron otomatis video sumber dan hasil render.

## Pertanyaan terbuka

- Memindahkan peran perangkat utama (mis. HP ganti baru): cukup lewat cadangan ZIP lalu pasangkan ulang, atau perlu
  "Jadikan perangkat ini utama"?
- Apakah Paket Standar Tim yang diimpor di satu perangkat otomatis berlaku di perangkat lain milik orang yang sama
  (ikut sinkron gaya), atau tetap diimpor per perangkat?
