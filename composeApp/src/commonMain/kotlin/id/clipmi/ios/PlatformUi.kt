package id.clipmi.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import id.clipmi.android.data.ClipEntity
import id.clipmi.android.data.ProjectEntity

/** Gambar kecil project: frame video (dibuat sekali, projects/<id>/thumb.jpg) atau thumbnail dari cadangan. */
@Composable
expect fun ProjectThumbnail(repo: Repository, engine: MediaEngine, project: ProjectEntity, modifier: Modifier)

/** Gambar kecil video hasil render (frame dibuat sekali, renders/<id>.jpg); kosong bila belum dirender. */
@Composable
expect fun ClipThumbnail(repo: Repository, engine: MediaEngine, clip: ClipEntity, modifier: Modifier)

/**
 * Kendali pemutar video sumber dari luar: [play] memutar dari [start] dan berhenti di [end] (null = sampai habis);
 * [position] = waktu pemutar saat ini (detik), null bila belum diputar. Sama dengan pemutar halaman project Android.
 */
class SourcePlayback {
    /** Permintaan putar; [id] baru setiap kali, supaya ketukan berulang di segmen yang sama tetap memutar ulang. */
    data class Request(val start: Double, val end: Double?, val id: Int)

    var request by mutableStateOf<Request?>(null)
        private set
    var position by mutableStateOf<Double?>(null)
    private var counter = 0

    fun play(start: Double, end: Double? = null) {
        counter++
        request = Request(start, end, counter)
    }

    fun consumed() {
        request = null
    }
}

/** Pemutar video sumber dengan kontrol bawaan iOS; [playback] (opsional) memutar dari luar, misalnya dari transkrip. */
@Composable
expect fun SourceVideo(path: String, modifier: Modifier, playback: SourcePlayback? = null)

/** Label aksi file hasil render: iOS "Bagikan" (lembar bagikan), desktop "Tampilkan di folder" (Explorer/Finder). */
expect val shareFileLabel: String

/** Nama perangkat di teks: iOS "iPhone", desktop "komputer". */
expect val deviceName: String

/** Tempat hasil render dan sampul disimpan: iOS "Photos", desktop "folder hasil". */
expect val savedPlace: String

/** Tempat API key disimpan: iOS "Keychain iPhone", desktop "komputer ini". */
expect val secretPlace: String

/** Ada galeri foto (iOS: Photos); desktop memilih video/gambar langsung dari dialog file. */
expect val hasPhotoLibrary: Boolean

/** Petunjuk menyalakan notifikasi pengingat jadwal bila ditolak. */
expect val notificationPermissionHint: String

/** Desktop: "bagikan" file = menampilkan file di folder (diunggah lewat browser), bukan lembar bagikan. */
expect val shareOpensFolder: Boolean

/** Ikon untuk [shareFileLabel]. */
expect val shareFileIcon: androidx.compose.ui.graphics.vector.ImageVector

/** Catatan lokasi simpan di halaman Hasil render. */
@Composable
expect fun savedLocationLabel(): String

/**
 * Nama salinan hasil render sebelum disimpan ([path] = file di folder aplikasi): desktop menyimpan ke
 * `<folder hasil>/<folder>/<name>.<ext>`; iOS (Photos) tidak memakainya.
 */
expect fun savedCopyHint(path: String, folder: String?, name: String?)

/** Aksi tambahan file hasil render di bawah pratinjau (desktop: Tampilkan di folder, Buka); iOS tidak ada. */
@Composable
expect fun ResultFileActions(engine: MediaEngine, path: String)

/** Baris "Folder hasil render" di Pengaturan › Data (desktop saja; sudah termasuk garis pemisah di atasnya). */
@Composable
expect fun SaveFolderRow(engine: MediaEngine)

/** Baris versi aplikasi di Pengaturan › Aplikasi (desktop: cek dan pasang pembaruan). */
@Composable
expect fun AppVersionRow(engine: MediaEngine)

/** Tanggal pendek bahasa Indonesia, misalnya "22 Nov". */
expect fun dayMonth(millis: Long): String

/** Gambar dari file JPEG/PNG [path] (absolut), diisi penuh; ikon film bila tidak ada. */
@Composable
expect fun FileThumbnail(path: String?, modifier: Modifier)

/** Font bawaan render (Fonts.file di [fontsDir]) sebagai FontFamily Compose untuk contoh huruf; bawaan sistem bila gagal. */
expect fun captionFontFamily(fontsDir: String, family: String): FontFamily

/** Contoh frame video (JPEG/PNG) untuk pratinjau gaya: gambar kecil project terbaru, atau gradasi buatan. */
@Composable
expect fun rememberSampleFrame(repo: Repository): String?

/** Pratinjau gaya subtitle: kalimat contoh dari AssWriter yang sama dengan render, digambar libass berulang. */
@Composable
expect fun CaptionStylePreview(renderer: IosRenderer, style: id.clipmi.core.render.CaptionStyle, sample: String?, modifier: Modifier)

/** Pratinjau gaya bingkai: satu frame dirender FFmpeg dengan filtergraph render, dihitung ulang setelah isian berhenti berubah. */
@Composable
expect fun FrameStylePreview(media: StyleMedia, frame: id.clipmi.core.render.FrameStyle, caption: id.clipmi.core.render.CaptionStyle, sample: String?, modifier: Modifier)
