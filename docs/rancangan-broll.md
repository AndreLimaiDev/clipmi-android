# Rancangan B-roll & motion graphic

Status: rancangan final, belum dikerjakan (30 November 2026). Menggantikan rancangan 19 November (B-roll Pexels saja).
Disusun dari diskusi dengan pengguna.

## Prinsip

- **Bawaan mati.** Sakelar "B-roll & motion graphic" di Pengaturan › Render; bisa ikut Paket Standar Tim (koordinator
  menyalakan untuk semua anggota). Selama mati: AI tidak diminta saran B-roll (kuota aman), panel B-roll di editor
  tersembunyi, render sama persis seperti sekarang.
- **Gratis.** Tanpa layanan berbayar. Layanan "auto B-roll" (Submagic, OpusClip, Vizard, Descript, VEED) dan AI pembuat
  video (Kling, Luma, Pika, Hailuo, Veo, Runway) berbayar atau hanya kredit gratis kecil/watermark, jadi tidak dipakai.
- **AI menyarankan, manusia memutuskan.** AI memilih momen dan jenisnya; setiap momen disetujui pengguna sebelum render.
- **Dirender ClipMI sendiri** (FFmpeg + libass + Skia yang sudah ada), bisa tanpa internet setelah aset siap.
- **Adab konten kajian**: sumber utama aset buatan/pilihan tim; teks ayat tidak pernah ditulis AI.

## Jenis B-roll

| Jenis | Isi | Dibuat oleh |
|---|---|---|
| **Kartu ayat** | Teks Arab (rasm Utsmani) + terjemahan + "QS Nama Surah: ayat" | Data Al-Qur'an terverifikasi di aplikasi (lihat bawah) |
| **Kinetic text** | Kalimat kunci ustadz dari transkrip, animasi per kata/baris | libass (mesin subtitle/hook yang sudah ada) |
| **Poin / angka** | Mis. "3 tanda orang sabar", penanda topik | libass, gaya tim |
| **Video pustaka tim** | Video pendek milik tim (masjid, langit, mushaf, alam, kota), bertag | Pustaka B-roll Tim (ikut Paket Standar Tim) |
| **Video Pexels** (nanti) | Pencarian video tegak dengan key gratis pengguna (200/jam); "Simpan ke pustaka" | Pexels API |
| **Template Lottie** (nanti) | Animasi desain tim (Jitter / LottieFiles Creator, gratis), teks bisa diganti per klip | Skottie (pemutar Lottie bawaan Skia) |

Video motion graphic jadi (MP4 dari Canva/CapCut) masuk Pustaka B-roll Tim sebagai video biasa. Alat lain yang dibahas:
DaVinci Resolve (Fusion), Blender, Motion Canvas, Manim, Remotion (gratis hanya untuk tim ≤ 3 orang).

## Alur "Sarankan B-roll" (pola sama dengan Analisis AI)

1. Editor klip › tombol **Sarankan B-roll** (hanya bila sakelar menyala).
2. ClipMI menyusun **prompt B-roll** dari transkrip klip. Prompt terpisah dari prompt analisis (analisis klip yang sudah
   stabil tidak berubah; kuota hanya terpakai untuk klip yang memang diberi B-roll). Prompt bisa diedit dan ikut Paket Tim.
3. Jalur gratis: **Mode API** (mis. key Gemini gratis) atau **Lewat chat AI** (salin prompt ke ChatGPT/Gemini/Claude
   gratis, tempel balasan JSON), sama dengan analisis.
4. Balasan JSON: daftar momen `{start, end, type, ...}`; jenis kartu ayat hanya berisi **rujukan** (`QS 2:153` atau
   `QS 2:153-154`), kinetic text berisi kutipan persis dari transkrip, video berisi tag/kata kunci.
5. Editor menampilkan daftar momen; pengguna menerima, mengubah (waktu, isi, gaya, video), atau membuang. Render memakai
   yang diterima.

Batas: total B-roll ±30% durasi klip; saran otomatis tidak di 3 detik pertama (waktu hook); tiap momen 2–5 detik.

## Data Al-Qur'an terverifikasi

- **Teks Arab**: Tanzil (rasm Utsmani), lisensi CC BY 3.0: wajib atribusi, **teks tidak boleh diubah**.
- **Terjemahan**: Kemenag RI (data dari Tanzil). Cek ulang syarat lisensi terjemahan sebelum dimasukkan (Tanzil umumnya
  untuk pemakaian non-komersial; ClipMI alat internal tim, tidak dijual).
- **Font**: Amiri Quran (OFL), dibuat untuk teks Utsmani; libass + HarfBuzz + FriBidi sudah mendukung Arab kanan-ke-kiri.
- Ukuran ±3–5 MB termasuk font, terkompresi di aplikasi; tanpa internet.
- **Penjaga keaslian**: berkas dikunci SHA-256 di repo; tes memastikan 6.236 ayat dan isi sama persis dengan Tanzil;
  rujukan dari AI divalidasi (surah dan ayat harus ada); kartu selalu menampilkan sumber; pengguna menyetujui sebelum
  render. Atribusi Tanzil dan Kemenag di `licenses`.
- Nanti: cari ayat dari kata kunci (mis. ustadz hanya menyebut "ayat tentang sabar").
- Hadits: AI tidak menulis teks hadits; yang tampil kalimat ustadz dari transkrip (kecuali nanti ada sumber hadits
  terpercaya).

## Tampilan di video

B-roll menutupi **area video pembicara** (`Composition.video.rect`, sudut membulat sama); suara ustadz tetap; subtitle,
hook, logo, watermark, dan bingkai tetap di atasnya. Transisi potong atau pudar 0,2 dtk. Kartu ayat dan kinetic text
memakai gaya tim (warna, font, latar gelap atau blur video).

## Data (usulan)

Kolom baru `clips.broll` (JSON) di skema bersama:

```json
{"items": [
  {"at": 12.4, "length": 3.0, "type": "ayah", "ref": "2:153-154", "style": "ayah-dark"},
  {"at": 31.0, "length": 2.5, "type": "text", "text": "Sabar itu di benturan pertama", "style": "kinetic"},
  {"at": 44.2, "length": 3.0, "type": "video", "file": "broll/masjid-01.mp4", "offset": 0.0, "source": "library"}
 ],
 "transition": "cut"}
```

`at` = detik di video sumber (seperti `cuts`), sehingga ikut bergeser bila klip dipotong; item di luar rentang klip
diabaikan.

## Render (usulan)

Setelah komposisi bingkai: kartu ayat, kinetic text, dan poin dibuat sebagai trek ASS tambahan (libass) di atas latar
area video; video B-roll menjadi input tambahan (`-ss offset -t length`), di-scale/crop ke area video lalu `overlay`
dengan `enable='between(t,a,b)'` (waktu hasil, setelah bagian yang dibuang). Subtitle dan lapisan atas digambar sesudahnya.

## Tahapan

1. Sakelar Pengaturan + data Al-Qur'an terverifikasi + kartu ayat (manual: pilih rujukan di editor).
2. Prompt "Sarankan B-roll" (API dan lewat chat) + kinetic text + poin.
3. Pustaka B-roll Tim (impor video, tag, ikut Paket Tim).
4. Pexels, lalu template Lottie.

Kode bersama (`core` untuk render, `composeApp` untuk editor): iPhone, Windows, dan Mac sekaligus; Android menyusul
karena layarnya masih terpisah.
