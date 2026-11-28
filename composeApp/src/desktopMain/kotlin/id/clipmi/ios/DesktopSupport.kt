package id.clipmi.ios

import java.awt.Desktop
import java.io.File
import java.util.concurrent.TimeUnit

/** Lokasi data dan alat ClipMI desktop. Semua path memakai garis miring biasa (juga di Windows). */
object DesktopPaths {
    val isMac: Boolean = System.getProperty("os.name").startsWith("Mac")
    val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows")

    /**
     * Folder data aplikasi: Windows %APPDATA%\id.clipmi.desktop, Mac ~/Library/Application Support/id.clipmi.desktop.
     * Bukan "ClipMI": folder itu milik ClipMI PC lama (Laravel/NativePHP) dan tidak boleh tercampur.
     */
    val documents: String by lazy {
        val base = when {
            isWindows -> System.getenv("APPDATA") ?: (System.getProperty("user.home") + "/AppData/Roaming")
            isMac -> System.getProperty("user.home") + "/Library/Application Support"
            else -> System.getProperty("user.home") + "/.local/share"
        }
        File(base, "id.clipmi.desktop").apply { mkdirs() }.path.replace('\\', '/')
    }

    /** Folder sumber daya aplikasi terpasang (jpackage), atau null saat dijalankan dari Gradle. */
    private val resources: File? = System.getProperty("compose.application.resources.dir")?.let(::File)?.takeIf { it.isDirectory }

    /** Folder repo saat pengembangan (dijalankan dari Gradle di composeApp/). */
    private val repoRoot: File? = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "app/src/main/assets/fonts").isDirectory }

    /** File di repo saat pengembangan, atau null bila tidak ada. */
    fun repoFile(relative: String): File? = repoRoot?.let { File(it, relative) }

    /** Font bawaan render (sama dengan Android: app/src/main/assets/fonts). */
    val bundledFonts: String by lazy {
        (resources?.let { File(it, "fonts") }?.takeIf { it.isDirectory } ?: repoRoot?.let { File(it, "app/src/main/assets/fonts") })
            ?.path?.replace('\\', '/') ?: "$documents/fonts"
    }

    /** Font antarmuka (Plus Jakarta Sans, res/font Android). */
    val uiFonts: File? by lazy {
        resources?.let { File(it, "font") }?.takeIf { it.isDirectory } ?: repoRoot?.let { File(it, "app/src/main/res/font") }?.takeIf { it.isDirectory }
    }

    fun cache(relative: String): String = "$documents/cache/$relative".also { File(it).parentFile?.mkdirs() }

    /**
     * Alat bantu ([name] tanpa .exe): dari paket aplikasi, folder bin di data aplikasi, atau PATH sistem. yt-dlp
     * dicari di folder data dulu: salinan yang sudah diperbarui pengguna ([ytDlpUpdatable]) menang atas versi paket.
     */
    fun tool(name: String): String {
        val exe = if (isWindows) "$name.exe" else name
        val bundled = resources?.let { File(it, "bin/$exe") }
        val data = File("$documents/bin/$exe")
        val candidates = (if (name == "yt-dlp") listOfNotNull(data, bundled) else listOfNotNull(bundled, data)) +
            (System.getenv("PATH") ?: "").split(File.pathSeparatorChar).filter { it.isNotBlank() }.map { File(it, exe) }
        val found = candidates.firstOrNull { it.isFile } ?: return exe
        // Mac: izin eksekusi bisa hilang saat file disalin ke paket aplikasi.
        if (!isWindows && !found.canExecute()) found.setExecutable(true)
        return found.path
    }

    /** yt-dlp versi paket aplikasi (null saat pengembangan). */
    fun bundledYtDlp(): File? = resources?.let { File(it, "bin/" + if (isWindows) "yt-dlp.exe" else "yt-dlp") }?.takeIf { it.isFile }

    /**
     * yt-dlp yang boleh ditimpa `yt-dlp -U`: salinan di `<data>/bin`. Folder paket aplikasi tidak disentuh (bisa
     * tidak boleh ditulis, dan diganti saat ClipMI diperbarui); salinan dibuat dari versi paket bila belum ada.
     */
    fun ytDlpUpdatable(): String {
        val exe = if (isWindows) "yt-dlp.exe" else "yt-dlp"
        val data = File("$documents/bin/$exe")
        val bundled = bundledYtDlp()
        if (!data.isFile && bundled != null) {
            data.parentFile.mkdirs()
            bundled.copyTo(data, overwrite = true)
            data.setExecutable(true)
        }
        return if (data.isFile) data.path else tool("yt-dlp")
    }
}

/** Membuka file dan folder dengan aplikasi sistem. */
object DesktopFiles {
    fun openExternally(path: String) {
        runCatching { Desktop.getDesktop().open(File(path)) }
    }

    /** Tampilkan file di Explorer/Finder (dipilih). */
    fun reveal(path: String) {
        val file = File(path)
        runCatching {
            when {
                DesktopPaths.isWindows -> ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
                DesktopPaths.isMac -> ProcessBuilder("open", "-R", file.absolutePath).start()
                else -> Desktop.getDesktop().open(file.parentFile)
            }
        }
    }
}

/** FFmpeg dan ffprobe sebagai proses (desktop boleh menjalankan program lain). */
object DesktopTools {
    val ffmpeg get() = DesktopPaths.tool("ffmpeg")
    val ffprobe get() = DesktopPaths.tool("ffprobe")
    val ytDlp get() = DesktopPaths.tool("yt-dlp")

    /**
     * Runtime JavaScript untuk tantangan YouTube (sama dengan desktop lama: Deno). Tanpa ini yt-dlp hanya mendapat
     * format gambar ("Requested format is not available").
     */
    fun jsRuntime(): List<String> {
        val deno = DesktopPaths.tool("deno")
        return if (File(deno).isFile) listOf("--js-runtimes", "deno:$deno") else emptyList()
    }

    /** Jalankan proses dan kembalikan (kode keluar, keluaran gabungan). */
    fun run(command: List<String>, directory: File? = null, timeoutSeconds: Long = 600): Pair<Int, String> = runCatching {
        val process = ProcessBuilder(command).apply { directory?.let(::directory); redirectErrorStream(true) }.start()
        val output = StringBuilder()
        val reader = Thread { process.inputStream.bufferedReader().forEachLine { output.appendLine(it) } }.apply { start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) process.destroyForcibly()
        reader.join(2000)
        process.exitValue() to output.toString()
    }.getOrElse { -1 to (it.message ?: "Program tidak bisa dijalankan.") }

    /** Satu frame video sebagai JPEG, sisi terpanjang [maxSize]. */
    fun videoFrame(path: String, seconds: Double, output: String, maxSize: Int): Boolean {
        File(output).parentFile?.mkdirs()
        val scale = "scale='if(gt(iw,ih),min($maxSize,iw),-2)':'if(gt(iw,ih),-2,min($maxSize,ih))'"
        val (code, _) = run(listOf(ffmpeg, "-y", "-hide_banner", "-loglevel", "error", "-ss", "%.3f".format(java.util.Locale.ROOT, seconds), "-i", path, "-frames:v", "1", "-vf", scale, "-q:v", "4", output), timeoutSeconds = 60)
        if (code == 0 && File(output).length() > 0) return true
        // Video lebih pendek dari [seconds]: ambil frame pertama.
        val (again, _) = run(listOf(ffmpeg, "-y", "-hide_banner", "-loglevel", "error", "-i", path, "-frames:v", "1", "-vf", scale, "-q:v", "4", output), timeoutSeconds = 60)
        return again == 0 && File(output).length() > 0
    }

    /** Gambar subtitle contoh (ASS) di detik [seconds], di atas [sample] bila ada. Path PNG, atau null bila gagal. */
    fun captionStill(ass: String, width: Int, height: Int, seconds: Double, sample: String?, fontsDir: String): String? {
        val dir = File(DesktopPaths.cache("caption-preview")).apply { mkdirs() }
        File(dir, "preview.ass").writeText(ass)
        File(dir, "fonts").let { fonts -> if (!fonts.exists()) File(fontsDir).copyRecursively(fonts, overwrite = true) }
        val output = File(dir, "preview.png").apply { delete() }
        val input = listOf("-f", "lavfi", "-i", "color=c=black@0.0:s=${width}x$height,format=rgba")
        val (code, _) = run(
            listOf(ffmpeg, "-y", "-hide_banner", "-loglevel", "error") + input +
                listOf("-vf", "subtitles=preview.ass:fontsdir=fonts:alpha=1", "-ss", "%.2f".format(java.util.Locale.ROOT, seconds), "-frames:v", "1", output.name),
            directory = dir, timeoutSeconds = 60,
        )
        return output.path.takeIf { code == 0 && output.length() > 0 }
    }
}
