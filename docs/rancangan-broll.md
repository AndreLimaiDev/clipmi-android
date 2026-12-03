# Rancangan B-roll & motion graphic

Status: rancangan final, belum dikerjakan. Ditulis 30 November 2026 (menggantikan rancangan 19 November, B-roll Pexels
saja), lalu diperbarui 2 Desember 2026 dengan hasil prototipe motion graphic (lihat [Hasil prototipe](#hasil-prototipe-2-desember-2026)).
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
- **Waktu dari ucapan, bukan tebakan.** AI tidak menulis detik; AI menunjuk *kata pemicu* di transkrip, dan waktunya
  diambil dari timestamp kata. Elemen yang kata pemicunya tidak ditemukan dibuang, tidak pernah diberi waktu karangan.

## Jenis B-roll

Motion graphic (enam templat, semuanya dipakai; keputusan pengguna 2 Desember 2026), digambar libass sebagai trek ASS:

| Templat | Isi | Muncul |
|---|---|---|
| **Kartu ayat** (`ayah`) | Ornamen bintang delapan, teks Arab (rasm Utsmani), garis pemisah, terjemahan, "QS Nama Surah [no]: ayat" | Arab tersapu dari kanan saat adegan mulai; terjemahan per potong di kata pemicunya |
| **Kutipan** (`quote`) | Kalimat ustadz (mis. hadits yang beliau ucapkan), tanpa teks Arab | Per potong di kata pemicu |
| **Kartu poin** (`cards`) | Label + 2–4 kartu (ikon, teks, centang) | Tiap kartu di kata pemicunya; centang terisi berurutan |
| **Angka besar** (`number`) | Label, angka yang menghitung naik, satuan | Di kata angka diucapkan |
| **Perbandingan** (`compare`) | Label + dua kartu (ikon, judul, keterangan) + lencana VS | Kiri lalu kanan, sesuai ucapan |
| **Kata kinetik** (`kinetic`) | 1–4 kata/frasa kunci besar yang saling menggantikan, kata terakhir beraksen | Tiap frasa di kata pemicunya, di atas lapisan gelap transparan (video tetap terlihat) |
| **Pil** (`pill`) | Label pendek berikon di atas kepala pembicara | Di kata pemicu, menutupi video sedikit saja |

Video dan animasi lain:

| Jenis | Isi | Dibuat oleh |
|---|---|---|
| **Video pustaka tim** | Video pendek milik tim (masjid, langit, mushaf, alam, kota), bertag | Pustaka B-roll Tim (ikut Paket Standar Tim) |
| **Video Pexels** (nanti) | Pencarian video tegak dengan key gratis pengguna (200/jam); "Simpan ke pustaka" | Pexels API |
| **Template Lottie** (nanti) | Animasi desain tim (Jitter / LottieFiles Creator, gratis), teks bisa diganti per klip | Skottie (pemutar Lottie bawaan Skia) |

Video motion graphic jadi (MP4 dari Canva/CapCut) masuk Pustaka B-roll Tim sebagai video biasa. Alat lain yang dibahas:
DaVinci Resolve (Fusion), Blender, Motion Canvas, Manim, Remotion (gratis hanya untuk tim ≤ 3 orang).

### Isi teks: siapa yang menulis

- **Ayat**: AI hanya memberi rujukan (`21:30`); teks Arab dan terjemahan dari data terverifikasi di aplikasi. Bila AI
  memecah terjemahan untuk muncul bertahap, gabungan potongannya harus sama persis dengan terjemahan resmi; bila tidak,
  terjemahan tampil utuh sekaligus.
- **Kutipan dan kata kinetik**: frasa dari transkrip. Divalidasi: kata-katanya (dinormalkan) harus ada di sekitar kata
  pemicunya; bila tidak, elemen ditandai "bukan kutipan" di editor dan perlu disetujui manual.
- **Label, judul kartu, keterangan, satuan**: ringkasan pendek oleh AI (bukan kutipan), terlihat dan bisa diedit
  sebelum render.
- **Hadits**: AI tidak menulis teks hadits; yang tampil kalimat ustadz dari transkrip (kecuali nanti ada sumber hadits
  terpercaya).
- **Ikon**: nama dari daftar ikon vektor bawaan (15 ikon + `rub` bintang delapan); nama tidak dikenal menjadi titik.

## Tampilan

- **Cakupan** (pilihan per klip, bawaan dari Pengaturan/Paket Tim):
  - *Area video* (bawaan): menutupi `Composition.video.rect` dengan sudut membulat yang sama; bingkai tetap terlihat.
  - *Penuh layar*: menutupi seluruh kanvas; isi diletakkan di atas area subtitle supaya subtitle tetap terbaca.
  - Pil dan kata kinetik tidak menutup video (pil di atas kepala, kinetik di atas lapisan gelap transparan).
- **Tema**: *terang* (latar krem berkisi, kartu putih, bayangan lembut) atau *gelap* (latar hitam kebiruan berpola
  bintang delapan bergaris tipis, cahaya aksen, kartu abu tua bergaris tepi). Tema = pengaturan sendiri di
  Pengaturan › B-roll (ikut Paket Standar Tim), bisa diubah per klip. Warna aksen = warna sorotan subtitle, font = font
  subtitle; jadi B-roll selalu serasi dengan gaya tim.
- **Urutan lapisan**: video → bingkai → **B-roll** → logo → watermark → subtitle & hook. Suara ustadz tetap.
- **Transisi**: latar memudar 0,2–0,3 dtk; isi masuk dengan pop/geser/sapuan (lihat prototipe). Adegan tidak pernah
  saling menimpa (adegan sebelumnya dipotong sampai adegan berikutnya mulai).

## Alur "Sarankan B-roll" (pola sama dengan Analisis AI)

1. Editor klip › tombol **Sarankan B-roll** (hanya bila sakelar menyala).
2. ClipMI menyusun **prompt B-roll** dari transkrip klip (setelah potongan `cuts`). Prompt terpisah dari prompt analisis
   (analisis klip yang sudah stabil tidak berubah; kuota hanya terpakai untuk klip yang memang diberi B-roll). Prompt bisa
   diedit dan ikut Paket Tim. Prompt memuat daftar templat, contoh JSON, daftar ikon, aturan kata pemicu (kata persis
   dari transkrip, urut sesuai ucapan), dan batas jumlah/durasi.
3. Jalur gratis: **Mode API** (mis. key Gemini gratis) atau **Lewat chat AI** (salin prompt ke ChatGPT/Gemini/Claude
   gratis, tempel balasan JSON), sama dengan analisis.
4. Balasan JSON = **naskah adegan** (format di bawah). ClipMI mencocokkan kata pemicu (`TriggerMatcher`), memvalidasi
   rujukan ayat dan kutipan, dan membuang yang tidak cocok (dengan catatan kenapa).
5. Editor menampilkan daftar adegan di linimasa; pengguna menerima, mengubah (waktu, isi, ikon, templat), atau membuang.
   Render memakai yang diterima.

Naskah adegan dari AI (contoh):

```json
{"scenes": [
  {"type": "compare", "label": "Diselaraskan?", "from": "menselaraskan", "items": [
    {"icon": "orbit", "text": "Teori Big Bang", "note": "Sains modern", "on": "teori"},
    {"icon": "book", "text": "Al-Qur'an", "note": "Wahyu Allah", "on": "alquran"}]},
  {"type": "ayah", "ref": "21:30", "from": "bilang", "to": "mereka",
   "split": [{"on": "kafir"}, {"on": "satu"}, {"on": "pisahkan"}]},
  {"type": "number", "label": "Usia alam semesta", "value": "13,8", "unit": "miliar tahun", "on": "13,8"},
  {"type": "kinetic", "label": "Hati-hati", "items": [
    {"text": "Cocoklogi", "on": "cocok"}, {"text": "Agak berbahaya", "on": "berbahaya"}]}
]}
```

`from`/`to` = kata awal/akhir adegan (opsional), `on` = kata pemicu elemen. Pencocokan berjalan maju (urut bicara),
cocok persis dulu lalu awalan kata (≥ 4 huruf, untuk imbuhan -nya/-lah/-kan).

**Batas** (bisa diatur di prompt): saran otomatis tidak di 3 detik pertama (waktu hook); video B-roll 2–5 dtk per momen;
motion graphic mengikuti ucapan, paling lama ±12 dtk per adegan; total tutupan paling banyak 40% durasi klip (pil tidak
dihitung).

## Data Al-Qur'an terverifikasi

- **Teks Arab**: Tanzil (rasm Utsmani), lisensi CC BY 3.0: wajib atribusi, **teks tidak boleh diubah**.
- **Terjemahan**: Kemenag RI (data dari Tanzil), dengan atribusi (diputuskan 2 Desember 2026). Cek ulang syarat lisensi
  terjemahan di Tahap 1 sebelum dimasukkan (Tanzil umumnya untuk pemakaian non-komersial; ClipMI alat internal tim,
  tidak dijual).
- **Font**: Amiri Quran (OFL), dibuat untuk teks Utsmani. Terbukti di prototipe: libass di build kita (HarfBuzz 15.1 +
  FriBidi 1.0.18) membentuk huruf Arab dan harakat dengan benar, kanan-ke-kiri benar. Unduh font hanya setelah
  disetujui pengguna.
- Ukuran ±3–5 MB termasuk font, terkompresi di aplikasi; tanpa internet.
- **Penjaga keaslian**: berkas dikunci SHA-256 di repo; tes memastikan 6.236 ayat dan isi sama persis dengan Tanzil;
  rujukan dari AI divalidasi (surah dan ayat harus ada); kartu selalu menampilkan sumber; pengguna menyetujui sebelum
  render. Atribusi Tanzil dan Kemenag di `licenses`.
- Ayat panjang: ukuran huruf mengecil bertahap sampai kartu muat; bila masih tidak muat (mis. > 2 ayat panjang),
  editor meminta rentang ayat dipersempit.
- Nanti: cari ayat dari kata kunci (mis. ustadz hanya menyebut "ayat tentang sabar").

## Data

Kolom baru `clips.broll` (JSON, null = tanpa B-roll) di `ClipEntity` (skema Room bersama, migrasi versi 12 → 13).
Kolom ini ikut sinkron perangkat otomatis (trigger `SyncSchema` dibuat dari kolom tabel; tanpa berkas). Waktu disimpan
dalam **detik video sumber** (seperti `cuts`), sudah hasil pencocokan, sehingga editor bisa menggeser waktu tanpa AI dan
B-roll ikut bergeser bila klip dipotong; adegan di luar rentang klip atau di bagian yang dibuang diabaikan. Kata pemicu
asli disimpan untuk keterangan.

```json
{"theme": "dark", "coverage": "area", "scenes": [
  {"type": "compare", "label": "Diselaraskan?", "start": 1362.9, "end": 1369.0, "items": [
    {"icon": "orbit", "text": "Teori Big Bang", "note": "Sains modern", "at": 1364.9, "on": "teori"},
    {"icon": "book", "text": "Al-Qur'an", "note": "Wahyu Allah", "at": 1366.1, "on": "alquran"}]},
  {"type": "ayah", "ref": "21:30", "start": 1369.1, "end": 1379.3, "split": [
    {"at": 1371.9, "words": 6}, {"at": 1374.6, "words": 7}, {"at": 1377.8, "words": 4}]},
  {"type": "video", "start": 1384.2, "end": 1387.2, "file": "broll/masjid-01.mp4", "offset": 0.0, "source": "library"}
]}
```

`theme`/`coverage` null = ikut Pengaturan (atau Paket Tim). Perangkat dengan versi aplikasi lama mengabaikan kolom yang
belum dikenalnya; sinkron dengan versi lama perlu dicek saat migrasi.

## Render

- `core`: `BrollAss` (prototipe) menjadi bagian `ClipRender`: `brollTrack(clip, composition, style, broll)` menulis
  `broll.ass` dengan waktu hasil (detik sumber dipetakan lewat `ClipCuts.map`, sama seperti subtitle).
- `RenderGraph.filter` mendapat parameter `broll`: `ass=broll.ass:fontsdir=fonts` disisipkan setelah `select` potongan
  dan **sebelum** logo/watermark (di prototipe sementara diletakkan tepat sebelum subtitle).
- Video B-roll: input tambahan (`-ss offset -t length`), di-scale/crop ke area cakupan (sudut membulat lewat mask yang
  sama dengan bingkai), lalu `overlay` dengan `enable='between(t,a,b)'` (waktu hasil) di bawah trek `broll.ass`.
- Satu kode untuk semua platform: Android (`domain/Renderer.kt`), iPhone dan desktop (`IosRenderer.kt`) hanya menulis
  `broll.ass` dan memanggil filter yang sama. Font tambahan (Instrument Serif, Anton sudah dibundel; Amiri Quran baru)
  disalin ke `fonts/` seperti font subtitle.
- **Pratinjau editor**: trek `broll.ass` digambar libass per frame sebagai lapisan ketiga di bawah subtitle dan hook
  (Android: `AssRenderer` di `EditorPreview.kt`; iPhone/desktop: `MediaEngine`). Hasilnya sama dengan render karena
  ASS-nya sama.
- **Tes**: `BrollAss` dikunci dengan tes ASS emas di `core` (tidak ada padanan PHP desktop). Alat render PC
  `BrollPrototypeRender` (jvmTest, dilewati tanpa `CLIPMI_BROLL_WORK`) tetap dipakai untuk meninjau visual.

## Editor

- Panel **B-roll** (tersembunyi bila sakelar mati): tombol Sarankan B-roll, pilihan tema dan cakupan, daftar adegan
  bertanda waktu di linimasa klip.
- Per adegan: setujui/buang, ubah templat, ubah teks/ikon/angka, geser awal-akhir dan waktu tiap elemen (diambil dari
  kata transkrip terdekat), pilih rujukan ayat (dengan pencarian surah:ayat).
- Tambah adegan manual: pilih kata di transkrip sebagai pemicu, pilih templat.
- Kode editor bersama di `composeApp` (iPhone, Windows, Mac); Android menyusul karena layarnya masih terpisah.

## Hasil prototipe (2 Desember 2026)

Cabang `claude/broll-proto-c1c765`, commit `1acae0d`; kode di `core/src/commonMain/kotlin/id/clipmi/core/broll/`
(`SceneScript`, `TriggerMatcher`, `AssPath` + `BrollIcons`, `BrollAss`). Dua video contoh dari podcast
"Penciptaan Alam Semesta" dinilai pengguna; keputusan: **semua templat, kedua tema, kedua cakupan dipakai**.

Temuan libass (FFmpeg 8.1.3 di `native/out`):

- Gambar vektor `\p` memakai aturan isi nonzero: lubang harus digambar berlawanan arah.
- `\an5` menengahkan memakai lebar/tinggi bentuk tetapi tetap dari titik asal gambar: bentuk harus mulai di (0,0).
- `\fscx/\fscy` menskala dari titik jangkar event, sehingga kartu berbagian banyak tidak bisa di-pop sebagai satu
  kesatuan; kartu dan bayangan pop dari tengah, teks masuk terpisah (`\move` + alpha).
- Tanpa font yang ditemukan, event gambar pun tidak digambar: `fontsdir` wajib.
- `\clip` vektor dan `\t(\clip(...))` berjalan (potongan sudut membulat, sapuan centang, ketik label, sapuan Arab).
- Isi teks tidak bisa dianimasikan: hitung naik = satu event per ±45 ms.
- `\blur` pada gambar tanpa garis tepi memberi bayangan lembut; `\1a&HFF&` + `\bord` memberi pola garis tanpa isi.
- Arab + harakat dibentuk HarfBuzz dengan benar.

Belum diuji: kecepatan render dan pratinjau di HP (Mi 8 Lite); `\blur` besar dan banyak event hitung naik bisa
memperlambat libass. Uji lewat Lab Fase 0 sebelum Tahap 1 selesai.

## Keputusan (2 Desember 2026)

1. **Batas tutupan: 40%** durasi klip (setelah potongan). Pil tidak dihitung karena tidak menutup video. Saran AI yang
   melebihi batas dipotong dari adegan bernilai terendah; pengguna tetap boleh menambah manual melewati batas (editor
   memberi peringatan).
2. **Cakupan bawaan: area video**; penuh layar tetap bisa dipilih per klip atau di Pengaturan.
3. **Terjemahan: Kemenag via Tanzil**, dengan atribusi; syarat lisensinya dicek ulang di Tahap 1 sebelum data
   dimasukkan.
4. **Tema: pengaturan sendiri** di Pengaturan › B-roll (ikut Paket Tim), bisa diubah per klip; warna aksen dan font
   tetap ikut gaya subtitle klip.

## Tahapan

1. **Fondasi**: sakelar Pengaturan + kolom `clips.broll` + `BrollAss` masuk `ClipRender`/`RenderGraph` + lapisan
   pratinjau + data Al-Qur'an terverifikasi + kartu ayat manual (pilih rujukan di editor).
2. **Saran AI + motion graphic**: prompt "Sarankan B-roll" (API dan lewat chat) dengan kata pemicu, kelima templat
   lain, panel B-roll di editor (setujui/ubah/buang, tema, cakupan).
3. Pustaka B-roll Tim (impor video, tag, ikut Paket Tim).
4. Pexels, lalu template Lottie.

Kode bersama (`core` untuk render, `composeApp` untuk editor): iPhone, Windows, dan Mac sekaligus; Android menyusul
karena layarnya masih terpisah.

### Tahap 1 (dikerjakan 2 Desember 2026)

- Data: `app/src/main/assets/quran` (Tanzil Uthmani 1.1 dan terjemahan Kemenag, apa adanya, CRLF, ditandai `binary`
  di `.gitattributes`; SHA-256 dikunci `QuranIntegrityTest`). Atribusi di `assets/licenses/Tanzil-Quran.txt` dan
  `THIRD-PARTY.txt` desktop. Font `AmiriQuran.ttf` (OFL) di `assets/fonts`, keluarga "Amiri Quran".
- Core: `QuranText`/`AyahRef`/`Surahs`, `BrollPlan` (kolom `clips.broll`, waktu detik sumber), `BrollSettings`,
  `BrollSchedule` (potongan, tumpang tindih), `AyahCard` (basmalah di baris sendiri, nomor ayat dalam kurung hias
  ﴿٣٠﴾ karena di libass U+06DD tidak melingkupi angkanya, baris Arab dibungkus RLE…PDF, batas 340/520 huruf), `ClipRender.brollTrack`, `RenderGraph.filter(broll = true)`, kunci `broll` di Paket Tim.
- Database 12 → 13 (`clips.broll`), ikut sinkron otomatis.
- Render dan pratinjau B-roll di Android, iPhone, Windows, Mac. Pengaturan (sakelar, tema, cakupan) di semua platform;
  panel editor **hanya Android** (tab B-roll: tema/cakupan klip, daftar adegan, tambah/ganti ayat, mulai/selesai di
  posisi putar yang dipaskan ke kata, peringatan > 40%).
- Uji kecepatan HP: `adb shell am start -S -n id.clipmi.android/.MainActivity --es lab broll [--es theme light]
  [--es coverage full]` (butuh `lab/input.mp4`).
- Hasil Mi 8 Lite (2 Des 2026, varian `rc`, video 1920×800, klip 30 dtk dengan 2 kartu ayat 10 dtk, gelap + area):
  pratinjau libass 11,5 ms/frame rata-rata (p95 17,8; maks 23,3) — muat di 30 fps. Render 103,7 dtk tanpa B-roll
  vs 170,1 dtk dengan B-roll (+64%, 0,29× → 0,18× waktu nyata). Tema terang belum diukur.
- Optimasi (2 Des 2026): biaya libass/FFmpeg sebanding dengan luas gambar yang ditimpa tiap frame, bukan jumlah
  lapisan. Adegan kartu dibagi tiga fase: selama memudar masuk (0,5 dtk) dan keluar (0,22 dtk) semua lapisan utuh;
  di fase tengah latar, pola, cahaya, dan bayangan hanya digambar di empat pita sekeliling kartu (`\clip` persegi /
  `\iclip`), dan garis tepi kartu jadi cincin terpisah berisi transparan (dengan `\bord` pada isi, libass membuat
  gambar tepi seluas kartu lagi). Tampilan sama (PSNR ≥ 59 dB terhadap versi lama di semua frame uji).
  - PC (satu utas, 12 dtk): gelap-area 11,1 → 5,7 dtk, terang-area 7,4 → 4,0 dtk.
  - Mi 8 Lite (gelap + area): pratinjau 11,5 → 6,5 ms/frame (p95 11,0); render 105,6 dtk tanpa B-roll vs
    154,7 dtk dengan B-roll (+46%, sebelumnya +64%).
- Frame diam (3 Des 2026): biaya libass dibayar ulang setiap frame walau kartu sudah diam. Untuk adegan yang
  panggungnya buram penuh (kartu kutipan/ayat), render memakai `broll.ass` tanpa bagian diam adegan
  (`BrollAss.buildRender`: event dipotong di awal bagian diam tanpa pudar keluar, dilanjutkan dalam keadaan akhir
  saat memudar keluar) dan `broll-full.ass`. Graph (`RenderGraph.filter(stills = ...)`): video dicabang, frame
  pertama bagian diam diberi `broll-full.ass`, dipotong (kolom tengah + dua kolom samping; sudut membulat tetap
  libass) dan di-`loop`. Cabang utama (`broll.ass`) dipotong per waktu dengan `trim`: segmen di luar bagian diam
  lewat apa adanya, segmen bagian diam ditempeli potongan (`overlay=x:y:shortest=1:format=yuv420`), lalu semua
  segmen disambung `concat`. Pratinjau tetap memakai ASS lengkap.
  - Versi pertama memakai overlay sepanjang klip dengan `enable` dan `tpad` sebelum bagian diam. Di HP hematnya
    hilang pada klip dua kartu (30 dtk: 155,9 → 148,8 dtk): framesync overlay menyalin frame utama 1080×1920 di
    setiap frame selama input kedua masih jalan, walau overlay mati — enam overlay = enam salinan per frame. Dengan
    segmen, overlay hanya bekerja di dalam bagian diam.
  - Catatan FFmpeg: overlay yuv420 hanya menerima potongan YUVA; potongan diubah ke `yuva420p` sekali sebelum
    `loop` (kalau tidak, konversi otomatis berjalan tiap frame), dan `format=yuv420p` sebelum `ass` mencegah
    seluruh rantai utama ikut dinegosiasikan ke YUVA (lebih lambat). Tanpa `shortest=1` render tidak berhenti.
    Overlay logo yang sudah ada masih `format=auto` (sama dengan desktop) — kandidat perbaikan terpisah.
  - `concat` menaksir panjang segmen dari jarak frame rata-rata; segmen pertama tetap ber-pts asli, galat waktu
    frame 0,125 ms di uji PC (frame pertama sumber di 0,011 dtk). Video fps variabel: batas segmen bisa bergeser
    kurang dari satu frame.
  - Hasil sama dengan ASS lengkap: PSNR minimum 80,7 dB di semua frame keempat kombinasi tema/cakupan
    (dibandingkan per nomor frame, tanpa subtitle).
  - PC (graph render nyata, waktu dinding, klip 19 dtk dengan kartu 11 dtk): tanpa B-roll 2,5 dtk; ASS lengkap
    9,0 dtk; frame diam versi pertama 5,7 dtk (tambahan 6,5 → 3,2 dtk).
  - PC, klip Lab HP 30 dtk dua kartu (`-benchmark`, filter satu utas, tanpa encode): tanpa B-roll 9,1 dtk; ASS
    lengkap 21,9; frame diam versi pertama 16,4; segmen 13,8 (tambahan 12,8 → 7,3 → 4,7 dtk).
  - Mi 8 Lite (`rc`, gelap + area): klip 14 dtk satu kartu, versi pertama: tanpa 50,1 dtk, lengkap 76,2, frame
    diam 65,3. Klip 30 dtk dua kartu: tanpa 103,9 dtk, lengkap 150,0 (+44%), segmen **126,5 (+22%)** — versi
    pertama 148,8. Hasil HP: 720 frame dan durasi sama dengan versi lengkap, PSNR rata-rata 59 dB (selisih encoder
    MediaCodec). Pratinjau tetap 6,5 ms/frame.
  - Diam sebagian (3 Des 2026): selama teks ayat masih tersapu masuk (±1,7 dtk per kartu, sisa biaya terbesar),
    latar, bayangan, dan kartu (lapisan ≤ 3) sudah diam. `partialWindow` mencari awal paling dini (sesudah kartu
    selesai muncul) ketika semua event yang masih bergerak berada di atas lapisan kartu; lapisan diam di bawahnya
    ikut frame diam (`BrollStill.partial`), event yang bergerak pindah ke `broll-top.ass` yang digambar sesudah
    `concat`, lalu bagian diam penuh langsung menyambung. `broll.ass` kini digambar sebelum `split` dengan waktu
    asli (di bawah potongan), jadi hanya `broll-top.ass` dan subtitle yang kena galat waktu concat; versi awal yang
    menggambar `broll.ass` sesudah concat menggambar dua kali pola bintang tema gelap (bintang di bagian sisa tidak
    di-clip, PSNR mentok 61,65 dB). Potongan diinset 2 px dari tepi panggung (piksel tepi tidak buram penuh).
  - Hasil sama dengan ASS lengkap: PSNR minimum 74,8–85,6 dB keempat kombinasi (tanpa subtitle, referensi digeser
    sama dengan concat hanya selama bagian diam sebagian).
  - PC, klip 19 dtk satu kartu (`-benchmark`, filter satu utas, tanpa encode), tambahan atas tanpa B-roll —
    lengkap / segmen / diam sebagian: terang+penuh 9,8 / 3,4 / 2,3 dtk; terang+area 5,4 / 2,5 / 1,9; gelap+penuh
    11,7 / 4,6 / 3,3; gelap+area 7,3 / 3,4 / 2,7 (tambahan turun lagi 22–32% dari segmen).
  - Di HP hemat itu tidak muncul (30 dtk dua kartu: diam sebagian 132,6 dtk, segmen 126,5). Diurai di Lab
    (`--es variants tanpa,struktur,ass,dengan`): struktur graph dengan ASS kosong +10,6 dtk, `broll.ass` saja +9,4.
    Tiga penyebab, semuanya diperbaiki:
    - `ass` butuh frame yang bisa ditulis; di belakang `split` frame masih dipegang cabang lain, jadi disalin tiap
      frame. `broll.ass` kini digambar sebelum `split`.
    - Pita tepi 2 px (inset potongan) menangkap semua bintang sepanjang tepi panggung, masing-masing dengan `\clip`
      vektor panggung seluas panggung, dibayar ulang tiap frame (PC ~1 dtk per klip). Bagian potongan kini dibelah
      di batas kotak sudut membulat: bagian datar memakai `\clip` persegi bagiannya (bintang masuk ke setiap bagian
      datar yang disentuhnya, tiap piksel tetap sekali), hanya kotak kecil di sudut yang memakai `\clip` vektor.
      PC gelap+area 5,35 → 4,70 dtk; PSNR naik (min 81,5 dB). Di HP: 127,8 dtk (setara segmen).
    - `overlay` mencampur alfa per piksel walau potongan buram penuh, dan di ARM campuran itu tanpa SIMD (x86 punya).
      Bagian diam kini disusun dengan `xstack` (salin saja) dari potongan + ubin frame utama di luar potongan
      (`RenderGraph.tiles`, `crop` tanpa salin). Ubin tidak boleh bertumpuk: xstack menyalin input secara paralel,
      urutan tidak dijamin (uji bertumpuk: potongan tertimpa). Hasil identik dengan overlay (PSNR inf, pts sama).
      FFmpeg Android dibangun ulang dengan `xstack` (`native/ffmpeg-config.sh`); desktop sudah punya; FFmpeg iOS
      sejak ClipMIFFmpeg v4 (`clipmi-ios-native`, 4 Des 2026). Jalur overlay (`RenderGraph.filter(xstack = false)`,
      `ffmpegHasXstack`) tinggal cadangan untuk FFmpeg tanpa xstack.
  - Mi 8 Lite (`rc`, gelap + area, 30 dtk dua kartu, 4 Des 2026): tanpa 106,5 dtk, struktur (ASS kosong) 106,0 —
    struktur kini gratis —, diam sebagian **122,0 (+14,5%)**, lengkap 151,2 (+42%). Tambahan B-roll turun 65% dari
    ASS lengkap (sebelumnya segmen +22%). Hasil HP: 720 frame dan durasi sama dengan lengkap, PSNR rata-rata 58,4 dB
    (bagian diam 63–66 dB; minimum 46,5 di frame 1–7 sebelum B-roll = pemanasan encoder MediaCodec).
  - Catatan build: Gradle tidak mendeteksi `libffmpeg.so` baru lewat junction `native/out`; hapus
    `app/build/intermediates/{merged_jni_libs,merged_native_libs,stripped_native_libs}/<varian>` setelah membangun
    ulang FFmpeg, lalu cek ukuran `lib/arm64-v8a/libffmpeg.so` di APK.
