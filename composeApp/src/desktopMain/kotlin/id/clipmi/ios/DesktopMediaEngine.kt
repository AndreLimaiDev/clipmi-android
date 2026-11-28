package id.clipmi.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import id.clipmi.core.youtube.YtDlpArgs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.awt.FileDialog
import java.awt.Font
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.font.FontRenderContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.UUID
import java.util.prefs.Preferences
import javax.swing.SwingUtilities
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * MediaEngine untuk desktop (Windows/Mac): padanan bagian Swift iOS, ditulis di Kotlin JVM. FFmpeg, ffprobe, dan yt-dlp
 * dijalankan sebagai proses; dialog berkas lewat AWT; komponen "asli" iOS (lembar aksi, pemilih tanggal) ditampilkan
 * lewat keadaan Compose di jendela utama ([actionSheet], [datePicker]).
 */
class DesktopMediaEngine : MediaEngine {
    private val json = Json { ignoreUnknownKeys = true }

    // --- Navigasi (bilah samping di jendela utama) ------------------------------------------------------------------
    var selectedTab by mutableStateOf(0)
        private set
    var tabsVisible by mutableStateOf(true)
        private set
    private var tabListener: TabListener? = null

    override fun setTabBar(selected: Int, visible: Boolean) {
        selectedTab = selected
        tabsVisible = visible
    }

    override fun onTabSelected(listener: TabListener) {
        tabListener = listener
    }

    fun selectTab(index: Int) {
        selectedTab = index
        tabListener?.selected(index)
    }

    // --- Lembar aksi dan pemilih tanggal (digambar Compose di Main) ---------------------------------------------------
    class ActionSheetRequest(val title: String?, val itemsJson: String, val listener: ChoiceListener)
    class DateRequest(val mode: String, val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int, val listener: DateListener)

    var actionSheet by mutableStateOf<ActionSheetRequest?>(null)
    var datePicker by mutableStateOf<DateRequest?>(null)

    override fun showActionSheet(title: String?, itemsJson: String, listener: ChoiceListener) {
        actionSheet = ActionSheetRequest(title, itemsJson, listener)
    }

    override fun showDatePicker(mode: String, year: Int, month: Int, day: Int, hour: Int, minute: Int, listener: DateListener) {
        datePicker = DateRequest(mode, year, month, day, hour, minute, listener)
    }

    // Komponen khusus iOS yang di desktop memakai versi Compose (NativeMenuButton, ClipMiSheet, ConfirmDialog).
    override fun makeMenuButton(symbol: String, tint: String, background: String, fill: String, itemsJson: String, listener: ChoiceListener): Any = Unit
    override fun updateMenuButton(button: Any, symbol: String, tint: String, background: String, fill: String, itemsJson: String, listener: ChoiceListener) = Unit
    override fun showAlert(title: String, message: String, confirmLabel: String, destructive: Boolean, listener: ChoiceListener): Long = 0
    override fun presentSheet(controller: Any, listener: ChoiceListener): Long = 0
    override fun dismissPresented(token: Long) = Unit
    override fun haptic(kind: String) = Unit
    override fun setBusy(busy: Boolean) = Unit

    // --- Font ---------------------------------------------------------------------------------------------------------
    private var fontsDir: String? = null

    override fun fontsDirectory(): String = DesktopPaths.bundledFonts

    override fun useFontsDirectory(path: String) {
        fontsDir = path
    }

    private val fontCache = HashMap<String, Font>()

    /** Folder font untuk libass pratinjau (font bawaan + font pengguna, diatur IosUserFonts). */
    fun assFontsDir(): String = fontsDir ?: fontsDirectory()

    /** Lebar teks (pt) dengan font [fontPath]: FreeType yang sama dengan render bila library native ada, selain itu AWT. */
    override fun textWidth(fontPath: String, points: Double, text: String): Double =
        if (DesktopNative.available) DesktopNative.textWidth(fontPath, points, text.encodeToByteArray()) else awtWidth(fontPath, points, text)

    private fun awtWidth(fontPath: String, points: Double, text: String): Double = runCatching {
        val base = synchronized(fontCache) { fontCache.getOrPut(fontPath) { Font.createFont(Font.TRUETYPE_FONT, File(fontPath)) } }
        val font = base.deriveFont(points.toFloat())
        font.getStringBounds(text, FontRenderContext(null, true, true)).width
    }.getOrDefault(-1.0)

    override fun pickFont(output: String, listener: PickListener) =
        pick("Pilih font (TTF/OTF)", listOf("ttf", "otf")) { file -> copyTo(file, output + "." + file.extension.lowercase()) }.let { listener.deliver(it) }

    // --- Video --------------------------------------------------------------------------------------------------------
    override fun probeVideo(path: String): String? {
        val (code, out) = DesktopTools.run(
            listOf(DesktopTools.ffprobe, "-v", "error", "-print_format", "json", "-show_streams", "-show_format", path), timeoutSeconds = 60,
        )
        if (code != 0) return null
        val root = runCatching { json.parseToJsonElement(out.substring(out.indexOf('{'))).jsonObject }.getOrNull() ?: return null
        val streams = root["streams"]?.jsonArray.orEmpty().map { it.jsonObject }
        val video = streams.firstOrNull { it.str("codec_type") == "video" } ?: return null
        var width = video["width"]?.jsonPrimitive?.intOrNull ?: return null
        var height = video["height"]?.jsonPrimitive?.intOrNull ?: return null
        val rotation = (video["side_data_list"] as? JsonArray)?.firstNotNullOfOrNull { it.jsonObject["rotation"]?.jsonPrimitive?.intOrNull }
            ?: video["tags"]?.jsonObject?.get("rotate")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        if (rotation % 180 != 0) width = height.also { height = width }
        val fps = video.str("avg_frame_rate")?.split('/')?.let { (it[0].toDoubleOrNull() ?: 0.0) / (it.getOrNull(1)?.toDoubleOrNull()?.takeIf { d -> d > 0 } ?: 1.0) } ?: 30.0
        val duration = root["format"]?.jsonObject?.str("duration")?.toDoubleOrNull() ?: video.str("duration")?.toDoubleOrNull() ?: 0.0
        return buildJsonObject {
            put("width", width)
            put("height", height)
            put("fps", fps)
            put("has_audio", streams.any { it.str("codec_type") == "audio" })
            put("duration", duration)
        }.toString()
    }

    @Volatile private var ffmpegProcess: Process? = null

    /** FFmpeg sebagai proses di [directory]; progres dari `-progress progress.txt` (sama dengan iOS). */
    override fun runFfmpeg(args: List<String>, directory: String, durationSeconds: Double, listener: RenderListener) {
        Thread {
            val dir = File(directory).apply { mkdirs() }
            val progress = File(dir, "progress.txt").apply { delete() }
            val log = File(dir, "ffmpeg.log")
            val command = listOf(DesktopTools.ffmpeg, "-hide_banner", "-nostdin", "-nostats", "-progress", "progress.txt") + args
            val code = runCatching {
                val process = ProcessBuilder(command).directory(dir).redirectErrorStream(true).redirectOutput(log).start()
                ffmpegProcess = process
                while (process.isAlive) {
                    Thread.sleep(500)
                    if (durationSeconds > 0) {
                        val micros = runCatching { progress.readLines().lastOrNull { it.startsWith("out_time_us=") }?.substringAfter('=')?.toDoubleOrNull() }.getOrNull()
                        if (micros != null) onMain { listener.progress((micros / 1_000_000 / durationSeconds).coerceIn(0.0, 1.0)) }
                    }
                }
                process.exitValue()
            }.getOrElse { -1 }
            val cancelled = ffmpegProcess == null
            ffmpegProcess = null
            val tail = runCatching { log.readLines().takeLast(12).joinToString("\n") }.getOrDefault("")
            onMain { listener.finished(if (cancelled) 255 else code, tail) }
        }.apply { isDaemon = true }.start()
    }

    override fun cancelFfmpeg() {
        val process = ffmpegProcess ?: return
        ffmpegProcess = null
        process.destroy()
    }

    override fun videoFrame(path: String, seconds: Double, output: String, maxSize: Int): Boolean = DesktopTools.videoFrame(path, seconds, output, maxSize)

    /** Desktop: hasil disalin ke folder Video pengguna (ClipMI). */
    override fun saveVideoToPhotos(path: String, listener: SaveListener) = saveCopy(path, if (DesktopPaths.isMac) "Movies" else "Videos", listener)

    override fun saveImageToPhotos(path: String, listener: SaveListener) = saveCopy(path, "Pictures", listener)

    /**
     * Salinan hasil ke `~/Videos/ClipMI` (Mac: Movies) atau `~/Pictures/ClipMI`. Bila ditolak, misalnya oleh "Akses
     * folder terkontrol" Windows Defender yang memblokir aplikasi baru menulis ke Videos/Pictures/Documents, salinan
     * disimpan ke `~/ClipMI Desktop/<folder>` (tidak dilindungi; `~/ClipMI` milik ClipMI PC lama), sehingga render
     * tidak gagal. Blokir Defender muncul sebagai NoSuchFileException/AccessDeniedException.
     */
    private fun saveCopy(path: String, folder: String, listener: SaveListener) {
        val source = File(path)
        val home = System.getProperty("user.home")
        var error: Throwable? = null
        for (dir in listOf(File(home, "$folder/ClipMI"), File(home, "ClipMI Desktop/$folder"))) {
            val result = runCatching {
                dir.mkdirs()
                Files.copy(source.toPath(), File(dir, source.name).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            if (result.isSuccess) {
                listener.finished(null)
                return
            }
            error = error ?: result.exceptionOrNull()
        }
        listener.finished(
            when (error) {
                is java.nio.file.AccessDeniedException, is java.nio.file.NoSuchFileException ->
                    "akses ke folder $folder ditolak (Windows Defender: Akses folder terkontrol). Izinkan ClipMI di " +
                        "Keamanan Windows › Perlindungan virus & ancaman › Perlindungan ransomware › Izinkan aplikasi."
                null -> null
                else -> error.message ?: error.toString()
            },
        )
    }

    // --- Gambar -------------------------------------------------------------------------------------------------------
    private fun decode(path: String): Image? = runCatching { Image.makeFromEncoded(File(path).readBytes()) }.getOrNull()

    /** Piksel satu kanal (8 bit) gambar ke [output]; "LxT" atau null. */
    private fun channelPixels(imagePath: String, output: String, pick: (Int) -> Int): String? {
        val image = decode(imagePath) ?: return null
        val w = image.width
        val h = image.height
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)) }
        if (!image.readPixels(bitmap)) return null
        val rgba = bitmap.readPixels() ?: return null
        val out = ByteArray(w * h) { i -> pick(rgba.sliceRgba(i)).toByte() }
        File(output).apply { parentFile?.mkdirs() }.writeBytes(out)
        return "${w}x$h"
    }

    private fun ByteArray.sliceRgba(i: Int): Int {
        val o = i * 4
        return (this[o].toInt() and 0xFF shl 24) or (this[o + 1].toInt() and 0xFF shl 16) or (this[o + 2].toInt() and 0xFF shl 8) or (this[o + 3].toInt() and 0xFF)
    }

    override fun alphaPixels(imagePath: String, output: String): String? = channelPixels(imagePath, output) { it and 0xFF }

    override fun grayPixels(imagePath: String, output: String): String? = channelPixels(imagePath, output) { p ->
        val r = p ushr 24 and 0xFF
        val g = p ushr 16 and 0xFF
        val b = p ushr 8 and 0xFF
        ((r * 299 + g * 587 + b * 114) / 1000)
    }

    /** Desktop (tahap awal): tanpa deteksi wajah, jadi "ikuti pembicara" memakai posisi crop biasa. */
    override fun detectFaces(imagePath: String): String = DesktopFaces.detect(imagePath)

    override fun convertImage(input: String, output: String, png: Boolean, maxSide: Int): Boolean = runCatching {
        val image = decode(input) ?: return false
        val scale = minOf(1.0, maxSide.toDouble() / max(image.width, image.height))
        val w = max(1, (image.width * scale).roundToInt())
        val h = max(1, (image.height * scale).roundToInt())
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(image, org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
        val data = surface.makeImageSnapshot().encodeToData(if (png) EncodedImageFormat.PNG else EncodedImageFormat.JPEG, 90) ?: return false
        File(output).apply { parentFile?.mkdirs() }.writeBytes(data.bytes)
        true
    }.getOrDefault(false)

    // --- Dialog berkas ------------------------------------------------------------------------------------------------
    /** Dialog pilih berkas sistem (AWT, di thread UI Swing); berkas terpilih atau null. */
    private fun chooseFile(title: String, extensions: List<String>): File? {
        var chosen: File? = null
        val show = {
            val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
            if (extensions.isNotEmpty()) dialog.setFilenameFilter { _, name -> extensions.any { name.lowercase().endsWith(".$it") } }
            if (DesktopPaths.isWindows && extensions.isNotEmpty()) dialog.file = extensions.joinToString(";") { "*.$it" }
            dialog.isVisible = true
            chosen = dialog.files.firstOrNull()
        }
        if (SwingUtilities.isEventDispatchThread()) show() else SwingUtilities.invokeAndWait(show)
        return chosen
    }

    private fun copyTo(file: File, output: String): String {
        File(output).parentFile?.mkdirs()
        Files.copy(file.toPath(), File(output).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        return output
    }

    /** Pilih lalu olah di thread latar; null bila batal atau gagal. */
    private fun pick(title: String, extensions: List<String>, handle: (File) -> String?): () -> String? = {
        chooseFile(title, extensions)?.let { runCatching { handle(it) }.getOrNull() }
    }

    private fun PickListener.deliver(job: () -> String?) {
        Thread { val result = job(); onMain { finished(result) } }.apply { isDaemon = true }.start()
    }

    private val imageExtensions = listOf("png", "jpg", "jpeg", "webp", "heic")
    private val videoExtensions = listOf("mp4", "mov", "m4v", "mkv", "webm", "avi")

    override fun pickImage(output: String, listener: PickListener) =
        listener.deliver(pick("Pilih gambar", imageExtensions) { file -> output.takeIf { convertImage(file.path, it, png = false, maxSide = 2048) } })

    override fun pickStyleImage(output: String, png: Boolean, maxSide: Int, listener: PickListener) =
        listener.deliver(pick("Pilih gambar", imageExtensions) { file -> output.takeIf { convertImage(file.path, it, png, maxSide) } })

    override fun pickVideo(output: String, listener: PickListener) =
        listener.deliver(pick("Pilih video", videoExtensions) { file -> copyTo(file, output + "." + file.extension.lowercase()) })

    /** Video sumber project: disalin ke `output.<ekstensi>`; hasil `{"path", "name"}`, `{}` bila batal (sama dengan iOS). */
    override fun pickSourceVideo(output: String, fromFiles: Boolean, listener: ResultListener) {
        Thread {
            val file = chooseFile("Pilih video kajian", videoExtensions)
            val result = when {
                file == null -> "{}"
                else -> runCatching {
                    val path = copyTo(file, output + "." + file.extension.lowercase())
                    buildJsonObject { put("path", path); put("name", file.nameWithoutExtension) }.toString()
                }.getOrElse { buildJsonObject { put("error", "Video tidak bisa disalin: ${it.message}") }.toString() }
            }
            onMain { listener.finished(result) }
        }.apply { isDaemon = true }.start()
    }

    override fun pickFile(output: String, listener: PickListener) =
        listener.deliver(pick("Pilih file cadangan", listOf("zip")) { file -> copyTo(file, output) })

    override fun pickTeamPack(output: String, listener: PickListener) =
        listener.deliver(pick("Pilih Paket Standar Tim", listOf("json")) { file -> copyTo(file, output) })

    override fun pickSubtitle(output: String, listener: PickListener) =
        listener.deliver(pick("Pilih subtitle", listOf("srt", "vtt")) { file -> copyTo(file, output) })

    // --- Bagikan ------------------------------------------------------------------------------------------------------
    /** Desktop: teks disalin ke clipboard (tempel di aplikasi chat AI). */
    override fun shareText(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    /** Desktop: file ditampilkan di Explorer/Finder untuk dibagikan atau diunggah. */
    override fun shareFile(path: String) = DesktopFiles.reveal(path)

    // --- Pengingat jadwal (tahap awal: belum ada notifikasi desktop) ---------------------------------------------------
    override fun scheduleReminders(json: String) = DesktopReminders.schedule(json)
    override fun onReminderTapped(listener: ResultListener) = DesktopReminders.onTapped(listener)
    override fun remindersAllowed(listener: AllowedListener) = listener.finished(if (DesktopReminders.supported) "allowed" else "denied")

    // --- YouTube (yt-dlp) ---------------------------------------------------------------------------------------------
    /**
     * Metadata + subtitle (json3) + thumbnail, lalu video H.264 dan audio m4a terpisah, digabung FFmpeg tanpa encode
     * ulang menjadi source.mp4. Hasil sama dengan iOS: `{"ok", "file", "title", "duration"}` atau `{"ok": false, "error"}`.
     */
    override fun downloadYouTube(url: String, directory: String, listener: DownloadListener) {
        Thread {
            val dir = File(directory).apply { mkdirs() }
            val cache = DesktopPaths.cache("yt-dlp")
            val log = File(dir, "youtube.log")
            fun ytDlp(args: List<String>, onLine: (String) -> Unit = {}): Int = runCatching {
                val process = ProcessBuilder(listOf(DesktopTools.ytDlp) + DesktopTools.jsRuntime() + args).directory(dir).redirectErrorStream(true).start()
                log.appendText("\n$ yt-dlp ${args.joinToString(" ")}\n")
                process.inputStream.bufferedReader().forEachLine { line ->
                    log.appendText(line + "\n")
                    onLine(line)
                }
                process.waitFor()
            }.getOrElse { log.appendText("Gagal menjalankan yt-dlp: ${it.message}\n"); -1 }

            onMain { listener.progress(0.02, "Membaca info video…") }
            // Info dan thumbnail lewat yt-dlp; subtitle diunduh sendiri (di bawah), karena jalur unduh subtitle yt-dlp
            // (curl_cffi) bisa macet time out di Windows walau URL-nya sehat.
            val target = YtDlpArgs.outputTemplate(dir.path.replace('\\', '/'), "youtube.%(ext)s")
            ytDlp(YtDlpArgs.base(cache) + listOf("--skip-download", "--write-info-json", "--write-thumbnail", "--ignore-errors", "-o", target) + url)
            downloadSubtitles(dir, log)
            val code = ytDlp(YtDlpArgs.media(cache, dir.path.replace('\\', '/')) + url) { line ->
                YtDlpArgs.parseProgress(line)?.let { percent -> onMain { listener.progress(0.05 + percent / 100.0 * 0.9, "Mengunduh video…") } }
            }
            val video = dir.listFiles().orEmpty().firstOrNull { it.name.startsWith("source.stream.") && it.extension == "mp4" }
            val audio = dir.listFiles().orEmpty().firstOrNull { it.name.startsWith("source.stream.") && it.extension == "m4a" }
            val result = if (code != 0 || video == null || audio == null) {
                val error = runCatching { log.readLines().lastOrNull { it.startsWith("ERROR") }?.removePrefix("ERROR: ") }.getOrNull()
                buildJsonObject { put("ok", false); put("error", error ?: "Unduhan gagal. Cek koneksi internet atau perbarui yt-dlp.") }
            } else {
                onMain { listener.progress(0.97, "Menggabungkan video dan audio…") }
                val output = File(dir, "source.mp4")
                val (merged, out) = DesktopTools.run(
                    listOf(DesktopTools.ffmpeg, "-y", "-hide_banner", "-loglevel", "error", "-i", video.path, "-i", audio.path, "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", "-movflags", "+faststart", output.path),
                    timeoutSeconds = 1800,
                )
                if (merged == 0 && output.length() > 0) {
                    video.delete()
                    audio.delete()
                    val info = runCatching { json.parseToJsonElement(File(dir, "youtube.info.json").readText()).jsonObject }.getOrNull()
                    buildJsonObject {
                        put("ok", true)
                        put("file", "source.mp4")
                        info?.str("title")?.let { put("title", it) }
                        info?.get("duration")?.jsonPrimitive?.doubleOrNull?.let { put("duration", it) }
                    }
                } else {
                    buildJsonObject { put("ok", false); put("error", "Gagal menggabungkan video dan audio: ${out.lines().lastOrNull { it.isNotBlank() }.orEmpty()}") }
                }
            }
            onMain { listener.finished(result.toString()) }
        }.apply { isDaemon = true }.start()
    }

    /**
     * Subtitle json3 bahasa Indonesia ([YtDlpArgs.SUB_LANGS]) dari youtube.info.json ke `youtube.<bahasa>.json3`, sama
     * dengan nama file yang ditulis yt-dlp (subtitle buatan pemilik video didahulukan dari subtitle otomatis).
     */
    private fun downloadSubtitles(dir: File, log: File) {
        val info = runCatching { json.parseToJsonElement(File(dir, "youtube.info.json").readText()).jsonObject }.getOrNull() ?: return
        for (language in YtDlpArgs.SUB_LANGS.split(',')) {
            val url = listOf("subtitles", "automatic_captions").firstNotNullOfOrNull { key ->
                (info[key] as? JsonObject)?.get(language)?.let { it as? JsonArray }
                    ?.map { it.jsonObject }?.firstOrNull { it.str("ext") == "json3" }?.str("url")
            } ?: continue
            val ok = runCatching {
                val response = http.send(
                    HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(60)).header("User-Agent", "Mozilla/5.0").build(),
                    HttpResponse.BodyHandlers.ofByteArray(),
                )
                check(response.statusCode() == 200 && response.body().isNotEmpty()) { "HTTP ${response.statusCode()}" }
                File(dir, "youtube.$language.json3").writeBytes(response.body())
            }
            log.appendText("Subtitle $language: " + (ok.exceptionOrNull()?.message?.let { "gagal ($it)" } ?: "tersimpan") + "\n")
        }
    }

    /** Statistik publik postingan lewat yt-dlp tanpa mengunduh video (sama dengan iOS). */
    override fun fetchStats(url: String, directory: String, listener: ResultListener) {
        Thread {
            val (code, out) = DesktopTools.run(listOf(DesktopTools.ytDlp) + DesktopTools.jsRuntime() + listOf("--no-config", "--skip-download", "--dump-single-json", "--no-playlist", url), timeoutSeconds = 120)
            val result = runCatching {
                check(code == 0)
                val info = json.parseToJsonElement(out.substring(out.indexOf('{'))).jsonObject
                fun number(key: String) = info[key]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 }
                buildJsonObject {
                    put("ok", true)
                    put("views", number("view_count")); put("likes", number("like_count"))
                    put("comments", number("comment_count")); put("shares", number("repost_count"))
                }
            }.getOrElse {
                buildJsonObject { put("ok", false); put("error", out.lines().lastOrNull { it.startsWith("ERROR") }?.removePrefix("ERROR: ") ?: "Statistik tidak bisa diambil.") }
            }
            onMain { listener.finished(result.toString()) }
        }.apply { isDaemon = true }.start()
    }

    /**
     * Pembaruan yt-dlp (fungsi `clipmi_youtube.version/update/reset` di iOS): desktop memakai `yt-dlp --version` dan
     * `yt-dlp -U` (berlaku untuk yt-dlp yang dipasang sebagai satu program).
     */
    override fun pythonCall(module: String, function: String, args: List<String>, listener: ResultListener) {
        Thread {
            val version = { DesktopTools.run(listOf(DesktopTools.ytDlp, "--version"), timeoutSeconds = 30).second.trim().lines().lastOrNull().orEmpty() }
            val result = when (function) {
                "version" -> buildJsonObject { put("ok", true); put("version", version()); put("updated", false) }
                "update" -> {
                    val before = version()
                    val (code, out) = DesktopTools.run(listOf(DesktopPaths.ytDlpUpdatable(), "-U"), timeoutSeconds = 300)
                    val after = version()
                    when {
                        code != 0 -> buildJsonObject { put("ok", false); put("error", out.lines().lastOrNull { it.isNotBlank() } ?: "yt-dlp tidak bisa diperbarui.") }
                        after == before -> buildJsonObject { put("ok", true); put("status", "up_to_date"); put("version", after) }
                        else -> buildJsonObject { put("ok", true); put("status", "updated"); put("version", after) }
                    }
                }
                "reset" -> {
                    // Kembali ke yt-dlp bawaan paket: salinan yang diperbarui di folder data dihapus.
                    if (DesktopPaths.bundledYtDlp() != null) File(DesktopPaths.documents, "bin/" + File(DesktopTools.ytDlp).name).delete()
                    buildJsonObject { put("ok", true); put("version", version()) }
                }
                else -> buildJsonObject { put("ok", false); put("error", "Fungsi $module.$function belum ada di desktop.") }
            }
            onMain { listener.finished(result.toString()) }
        }.apply { isDaemon = true }.start()
    }

    // --- HTTP (Mode API) ----------------------------------------------------------------------------------------------
    private val http: HttpClient by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build() }

    private fun headers(headersJson: String): Map<String, String> =
        runCatching { json.parseToJsonElement(headersJson).jsonObject.mapValues { it.value.jsonPrimitive.content } }.getOrDefault(emptyMap())

    private fun send(request: HttpRequest, listener: HttpListener) {
        Thread {
            runCatching { http.send(request, HttpResponse.BodyHandlers.ofString()) }
                .onSuccess { response ->
                    val retry = response.headers().firstValue("retry-after").orElse(null)
                    onMain { listener.finished(response.statusCode(), response.body() ?: "", retry, null) }
                }
                .onFailure { e -> onMain { listener.finished(0, "", null, e.message ?: "Koneksi gagal.") } }
        }.apply { isDaemon = true }.start()
    }

    override fun httpRequest(method: String, url: String, headersJson: String, body: String?, timeoutSeconds: Int, listener: HttpListener) {
        val builder = runCatching { HttpRequest.newBuilder(URI(url)) }.getOrElse {
            listener.finished(0, "", null, "Alamat API tidak valid.")
            return
        }.timeout(Duration.ofSeconds(timeoutSeconds.toLong()))
        headers(headersJson).forEach { (name, value) -> runCatching { builder.header(name, value) } }
        if (body != null) builder.header("Content-Type", "application/json")
        builder.method(method, if (body != null) HttpRequest.BodyPublishers.ofString(body) else HttpRequest.BodyPublishers.noBody())
        send(builder.build(), listener)
    }

    /** Unggah multipart (transkripsi API): [fieldsJson] = isian teks, [filePath] dikirim sebagai [fileField]. */
    override fun uploadFile(url: String, headersJson: String, fieldsJson: String, filePath: String, fileField: String, mimeType: String, timeoutSeconds: Int, listener: HttpListener) {
        val boundary = "clipmi-" + UUID.randomUUID()
        val fields = runCatching { json.parseToJsonElement(fieldsJson).jsonObject.mapValues { it.value.jsonPrimitive.content } }.getOrDefault(emptyMap())
        val bytes = java.io.ByteArrayOutputStream()
        fun text(value: String) = bytes.write(value.toByteArray())
        fields.forEach { (name, value) -> text("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n") }
        val file = File(filePath)
        text("--$boundary\r\nContent-Disposition: form-data; name=\"$fileField\"; filename=\"${file.name}\"\r\nContent-Type: $mimeType\r\n\r\n")
        bytes.write(file.readBytes())
        text("\r\n--$boundary--\r\n")
        val builder = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(timeoutSeconds.toLong()))
        headers(headersJson).forEach { (name, value) -> runCatching { builder.header(name, value) } }
        builder.header("Content-Type", "multipart/form-data; boundary=$boundary")
        builder.POST(HttpRequest.BodyPublishers.ofByteArray(bytes.toByteArray()))
        send(builder.build(), listener)
    }

    // --- Rahasia (API key) --------------------------------------------------------------------------------------------
    /** API key disimpan di preferensi pengguna sistem (bukan di folder data, jadi tidak ikut cadangan). */
    private val secrets: Preferences by lazy { Preferences.userRoot().node("id/clipmi/desktop/secrets") }

    override fun secretGet(name: String): String? = secrets.get(name, null)
    override fun secretPut(name: String, value: String) {
        secrets.put(name, value)
        secrets.flush()
    }
    override fun secretRemove(name: String) {
        secrets.remove(name)
        secrets.flush()
    }

    // --- libass: desktop memanggil DesktopNative langsung dengan ByteArray (lihat AssOverlay desktop) ---------------------
    override fun assCreate(width: Int, height: Int): Long =
        if (DesktopNative.available) DesktopNative.assCreate(width, height, assFontsDir()) else 0
    override fun assLoad(handle: Long, ass: String): Boolean =
        handle != 0L && DesktopNative.assLoad(handle, ass.encodeToByteArray())
    /** Penunjuk memori mentah tidak dipakai di desktop. */
    override fun assRender(handle: Long, timeMs: Long, pixels: Long, width: Int, height: Int, clear: Boolean): Int = -1
    override fun assDestroy(handle: Long) {
        if (handle != 0L) DesktopNative.assDestroy(handle)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Jalankan di thread UI (pendengar mengubah keadaan Compose). */
        fun onMain(block: () -> Unit) {
            if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
        }
    }
}

private fun onMain(block: () -> Unit) = DesktopMediaEngine.onMain(block)
