package id.clipmi.ios

/**
 * Bagian yang ditulis di Swift (iosApp): yt-dlp lewat Python tertanam, AVFoundation, FFmpeg di dalam proses
 * (ClipMIFFmpeg.xcframework), FreeType untuk lebar teks, dan Photos. Antarmuka biasa (bukan suspend/lambda) supaya
 * mudah diimplementasikan dari Swift.
 */
interface MediaEngine {
    /**
     * Mengunduh video YouTube ke [directory] lalu menggabungkan video dan audionya menjadi `source.mp4`.
     * Dipanggil dari main thread; Swift menjalankannya di thread latar dan memanggil [listener] di main thread.
     */
    fun downloadYouTube(url: String, directory: String, listener: DownloadListener)

    /** Folder font bawaan di dalam bundle aplikasi (Poppins-Bold.ttf, dll.; sama dengan assets/fonts Android). */
    fun fontsDirectory(): String

    /**
     * Bilah tab asli iOS (UITabBar, Liquid Glass di iOS 26): tab aktif [selected] (0 Project, 1 Jadwal, 2 Statistik,
     * 3 Pengaturan) dan apakah tampil (disembunyikan di layar di atas tab).
     */
    fun setTabBar(selected: Int, visible: Boolean)

    /** [listener] dipanggil di main thread setiap kali tab diketuk. */
    fun onTabSelected(listener: TabListener)

    /** Folder font yang dipakai libass pratinjau (font bawaan + font tambahan pengguna). */
    fun useFontsDirectory(path: String)

    /** Memilih file font TTF/OTF dari aplikasi Files (disalin) ke [output]. */
    fun pickFont(output: String, listener: PickListener)

    /**
     * Ada proses panjang (unduh, render, transkripsi, analisis): layar tidak terkunci otomatis, dan iOS memberi waktu
     * tambahan singkat bila aplikasi ditinggal. false = kembali normal.
     */
    fun setBusy(busy: Boolean)

    /** Lebar piksel [text] dengan font [fontPath] pada [points] poin (FreeType, sama dengan Android); -1 bila gagal. */
    fun textWidth(fontPath: String, points: Double, text: String): Double

    /** Info video: JSON `{"width", "height", "fps", "has_audio", "duration"}` (ukuran sudah diputar), atau null. */
    fun probeVideo(path: String): String?

    /**
     * Menjalankan ffmpeg dengan [args] (tanpa nama program) di folder [directory]; progres dihitung dari
     * [durationSeconds]. Satu render pada satu waktu. [listener] dipanggil di main thread.
     */
    fun runFfmpeg(args: List<String>, directory: String, durationSeconds: Double, listener: RenderListener)

    fun cancelFfmpeg()

    /** Menyimpan video ke Photos (meminta izin tambah bila perlu). [listener] dipanggil di main thread. */
    fun saveVideoToPhotos(path: String, listener: SaveListener)

    /** Menyimpan gambar (JPEG) ke Photos, misalnya sampul klip. [listener] dipanggil di main thread. */
    fun saveImageToPhotos(path: String, listener: SaveListener)

    /**
     * Satu frame video pada [seconds] (AVAssetImageGenerator, rotasi diterapkan) sebagai JPEG di [output], sisi terpanjang
     * paling besar [maxSize] piksel. Sinkron; false bila gagal.
     */
    fun videoFrame(path: String, seconds: Double, output: String, maxSize: Int): Boolean

    /**
     * Memilih satu gambar dari Photos (PHPicker, tanpa izin galeri) lalu menyimpannya sebagai JPEG tegak di [output].
     * [listener] dipanggil di main thread: path = [output], atau null bila batal/gagal.
     */
    fun pickImage(output: String, listener: PickListener)

    /**
     * Memilih satu video dari Photos (PHPicker, tanpa izin galeri; bentuk kompatibel H.264) lalu menyalinnya ke [output].
     * [listener] dipanggil di main thread: path = [output], atau null bila batal/gagal.
     */
    fun pickVideo(output: String, listener: PickListener)

    /**
     * Gambar gaya bingkai dari Photos: PNG (kanal transparan tetap, untuk logo dan template) atau JPEG, sisi terpanjang
     * paling besar [maxSide] piksel, disimpan di [output]. [listener]: path atau null bila batal/gagal.
     */
    fun pickStyleImage(output: String, png: Boolean, maxSide: Int, listener: PickListener)

    /** Kanal transparan gambar (1 byte per piksel, 0 = transparan) di [output]; hasil `"lebar×tinggi"` atau null. */
    fun alphaPixels(imagePath: String, output: String): String?

    /**
     * Video sumber project dari Photos (bentuk asli, tanpa konversi) atau dari aplikasi Files bila [fromFiles], dipindah
     * ke `[output].<ekstensi>`. [listener] dipanggil di main thread dengan `{"path", "name"}`, `{"error"}`, atau `{}` bila batal.
     */
    fun pickSourceVideo(output: String, fromFiles: Boolean, listener: ResultListener)

    /**
     * Wajah di gambar [imagePath] (Apple Vision, padanan FaceModels Android): JSON array `[{"cx", "w", "open"}]`,
     * `cx`/`w` = tengah dan lebar kotak wajah sebagai pecahan lebar gambar, `open` = jarak bibir dalam atas–bawah dibagi
     * lebar mulut (bisa tidak ada). Sinkron.
     */
    fun detectFaces(imagePath: String): String

    /**
     * Gambar [imagePath] sebagai byte abu-abu (1 byte per piksel, baris atas dulu) di [output]; hasil `"lebar×tinggi"`
     * seperti `"1600x432"`, atau null bila gagal. Sinkron.
     */
    fun grayPixels(imagePath: String, output: String): String?

    /** Lembar bagikan iOS untuk teks (misalnya prompt ke aplikasi ChatGPT, Gemini, atau Claude). */
    fun shareText(text: String)

    /** Lembar bagikan iOS untuk file [path] (simpan ke Files, Google Drive, AirDrop, dan seterusnya). */
    fun shareFile(path: String)

    /**
     * Memilih satu file ZIP dari aplikasi Files (disalin) ke [output]. [listener] dipanggil di main thread: path =
     * [output], atau null bila batal/gagal.
     */
    fun pickFile(output: String, listener: PickListener)

    /**
     * Mengganti semua pengingat jadwal dengan [json]: array `[{"id", "at" (epoch ms), "title", "body"}]` sebagai notifikasi
     * lokal (UNUserNotificationCenter). Izin notifikasi diminta saat pertama dipanggil.
     */
    fun scheduleReminders(json: String)

    /**
     * Statistik publik satu postingan lewat yt-dlp (Python tertanam, tanpa mengunduh video). [listener] dipanggil di main
     * thread dengan JSON `{"ok": true, "views", "likes", "comments", "shares"}` atau `{"ok": false, "error"}`.
     */
    fun fetchStats(url: String, directory: String, listener: ResultListener)

    /**
     * Fungsi Python tertanam [module].[function] dengan argumen teks, di thread latar; [listener] dipanggil di main
     * thread dengan teks JSON hasilnya (atau `{"ok": false, "error"}` bila Python gagal).
     */
    fun pythonCall(module: String, function: String, args: List<String>, listener: ResultListener)

    // --- Komponen asli iOS (UIKit di Swift; Kotlin hanya mengirim data) ---------------------------------------------

    /**
     * Tombol dengan menu asli (UIButton + UIMenu, Liquid Glass di iOS 26). [itemsJson] = daftar
     * `{"title", "symbol" (SF Symbol), "destructive", "enabled", "checked"}`; [symbol] ikon tombolnya; [tint] warna ikon; [background] warna di sekitar tombol (view UIKit persegi tampil di lubang lapisan Compose, jadi sudutnya
     * harus diwarnai seperti latarnya); [fill] isi tombol bersudut membulat. Semua warna hex.
     * Mengembalikan UIView untuk UIKitView. [listener] dipanggil dengan indeks butir yang dipilih.
     */
    fun makeMenuButton(symbol: String, tint: String, background: String, fill: String, itemsJson: String, listener: ChoiceListener): Any

    /** Perbarui isi menu (dan ikon/warna) tombol dari [makeMenuButton]. */
    fun updateMenuButton(button: Any, symbol: String, tint: String, background: String, fill: String, itemsJson: String, listener: ChoiceListener)

    /** Lembar aksi asli (UIAlertController .actionSheet) dengan butir [itemsJson] dan tombol Batal; -1 = batal. */
    fun showActionSheet(title: String?, itemsJson: String, listener: ChoiceListener)

    /** Dialog konfirmasi asli (UIAlertController .alert). [listener]: 1 = konfirmasi, 0 = batal. Mengembalikan token. */
    fun showAlert(title: String, message: String, confirmLabel: String, destructive: Boolean, listener: ChoiceListener): Long

    /**
     * Lembar asli (UISheetPresentationController: pegangan, setengah/penuh layar, usap tutup) untuk [controller]
     * (UIViewController berisi Compose). [listener] dipanggil bila pengguna menutupnya sendiri. Mengembalikan token.
     */
    fun presentSheet(controller: Any, listener: ChoiceListener): Long

    /** Tutup dialog/lembar dengan token dari [showAlert] atau [presentSheet] (bila masih tampil). */
    fun dismissPresented(token: Long)

    /** Pemilih tanggal ([mode] "date") atau jam 24 jam ("time") asli UIDatePicker dalam lembar, dengan Batal/Pakai. */
    fun showDatePicker(mode: String, year: Int, month: Int, day: Int, hour: Int, minute: Int, listener: DateListener)

    /** Getaran haptik: "light", "medium", "selection", "success", "warning", "error". */
    fun haptic(kind: String)

    /**
     * Permintaan HTTP (URLSession) untuk Mode API AI dan YouTube Data API. [headersJson] objek JSON nama → nilai; [body]
     * null untuk GET. [listener] dipanggil di main thread: kode HTTP (0 = tidak tersambung), isi jawaban, header
     * `retry-after` bila ada, dan pesan kesalahan jaringan ("timeout" bila melewati [timeoutSeconds]).
     */
    fun httpRequest(method: String, url: String, headersJson: String, body: String?, timeoutSeconds: Int, listener: HttpListener)

    /**
     * Unggah multipart/form-data (Transkripsi API): [fieldsJson] array `[["nama", "nilai"], ...]` (urutan tetap), lalu
     * file [filePath] sebagai bidang [fileField]. Jawaban seperti [httpRequest].
     */
    fun uploadFile(url: String, headersJson: String, fieldsJson: String, filePath: String, fileField: String, mimeType: String, timeoutSeconds: Int, listener: HttpListener)

    /** Memilih file Paket Standar Tim (JSON) dari aplikasi Files (disalin) ke [output]. */
    fun pickTeamPack(output: String, listener: PickListener)

    /**
     * Gambar [input] (format apa pun yang dibaca iOS, misalnya WebP dari paket PC) disimpan ulang sebagai PNG atau JPEG
     * di [output], sisi terpanjang paling besar [maxSide]. Sinkron; false bila gagal.
     */
    fun convertImage(input: String, output: String, png: Boolean, maxSide: Int): Boolean

    /** Memilih file subtitle SRT/VTT dari aplikasi Files (disalin) ke [output]. */
    fun pickSubtitle(output: String, listener: PickListener)

    // Rahasia (API key) di Keychain iOS, padanan Keystore Android; tidak ikut cadangan.

    fun secretGet(name: String): String?

    fun secretPut(name: String, value: String)

    fun secretRemove(name: String)

    /**
     * [listener] dipanggil di main thread dengan id jadwal (teks angka) setiap kali notifikasi pengingat diketuk,
     * termasuk ketukan yang membuka aplikasi sebelum pendengar didaftarkan.
     */
    fun onReminderTapped(listener: ResultListener)

    /** Pengingat diizinkan pengguna (null = belum pernah ditanya). [listener] dipanggil di main thread. */
    fun remindersAllowed(listener: AllowedListener)

    // libass untuk pratinjau (ass_core.c, sama dengan Android). Handle 0 = gagal.

    /** Renderer libass seukuran [width]×[height] dengan font bawaan. */
    fun assCreate(width: Int, height: Int): Long

    /** Memuat (mengganti) trek ASS. */
    fun assLoad(handle: Long, ass: String): Boolean

    /**
     * Menggambar frame pada [timeMs] ke buffer RGBA premultiplied di alamat [pixels] ([width]×[height]×4 byte, milik
     * pemanggil dan di-pin selama panggilan). [clear] = kosongkan dulu. Hasil: -1 gagal, 0 tidak berubah, 1/2 berubah.
     */
    fun assRender(handle: Long, timeMs: Long, pixels: Long, width: Int, height: Int, clear: Boolean): Int

    fun assDestroy(handle: Long)

    /**
     * Server sinkron perangkat utama (iPhone/iPad): HTTP di [port], tiap POST /clipmi-sync diteruskan ke [handler].
     * false bila perangkat ini tidak bisa menjadi perangkat utama (desktop).
     */
    fun startSyncServer(port: Int, handler: SyncServerHandler): Boolean

    fun stopSyncServer()

    /** Pemindai QR kamera layar penuh; [listener] menerima isi QR, atau "" bila ditutup. */
    fun scanQr(listener: ResultListener)
}

/** Satu permintaan sinkron dari pengikut; jawab sekali lewat [reply]. */
interface SyncServerHandler {
    fun handle(body: String, reply: SyncReply)
}

interface SyncReply {
    fun send(body: String)
}

interface DownloadListener {
    /** Progres 0..1. */
    fun progress(fraction: Double, status: String)

    /**
     * Selesai: teks JSON `{"ok": true, "title", "duration", "video_id", "file", "mb"}` atau
     * `{"ok": false, "error"}`.
     */
    fun finished(resultJson: String)
}

interface RenderListener {
    /** Progres 0..1. */
    fun progress(fraction: Double)

    /** [code] 0 = berhasil, 255 = dibatalkan; [logTail] baris terakhir log FFmpeg untuk pesan gagal. */
    fun finished(code: Int, logTail: String)
}

interface SaveListener {
    /** null = tersimpan; selain itu pesan gagal. */
    fun finished(error: String?)
}

interface HttpListener {
    fun finished(status: Int, body: String, retryAfter: String?, error: String?)
}

interface ResultListener {
    fun finished(resultJson: String)
}

interface AllowedListener {
    /** "allowed", "denied", atau "unknown" (belum pernah ditanya). */
    fun finished(state: String)
}

interface TabListener {
    fun selected(index: Int)
}

interface ChoiceListener {
    fun chosen(index: Int)
}

interface DateListener {
    /** Bulan 1–12; jam 0–23. */
    fun picked(year: Int, month: Int, day: Int, hour: Int, minute: Int)
}

interface PickListener {
    /** Path gambar tersimpan, atau null bila batal/gagal. */
    fun finished(path: String?)
}
