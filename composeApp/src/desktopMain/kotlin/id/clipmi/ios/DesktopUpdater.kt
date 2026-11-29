package id.clipmi.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import kotlin.system.exitProcess

/**
 * Pembaruan ClipMI desktop dari rilis terbaru repo publik [REPO] (pola yang sama dengan Android): pemasang `.msi`
 * (Windows) atau `.dmg` (Mac) diunduh, dicocokkan dengan SHA-256 di catatan rilis, lalu dipasang. Windows: pemasang
 * berjalan setelah ClipMI ditutup dan membuka ClipMI lagi; Mac: `.dmg` dibuka, pengguna menyeret ClipMI ke Applications.
 */
object DesktopUpdater {
    const val REPO = "AndreLimaiDev/clipmi-desktop-releases"

    data class Release(val version: String, val notes: String, val url: String, val name: String, val size: Long?, val sha256: String?)

    /** Versi terpasang (diisi jpackage di aplikasi terpasang); null saat dijalankan dari Gradle. */
    val installedVersion: String? = System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() }

    /** Rilis yang lebih baru dari versi terpasang, bila ada. */
    var available by mutableStateOf<Release?>(null)
        private set

    /** Lembar "Pembaruan tersedia" sedang terbuka. */
    var dialogOpen by mutableStateOf(false)

    var checking by mutableStateOf(false)
        private set

    /** Persen unduhan (0–100), atau null bila tidak sedang mengunduh. */
    var progress by mutableStateOf<Int?>(null)
        private set

    /** Pesan terakhir (galat, "sudah terbaru", atau petunjuk pasang Mac). */
    var message by mutableStateOf<String?>(null)

    private val http: HttpClient by lazy {
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build()
    }

    private val windows = DesktopPaths.isWindows
    private val extension = if (windows) ".msi" else ".dmg"

    /**
     * Mac Apple Silicon? Juga benar saat ClipMI versi Intel berjalan lewat Rosetta (os.arch = x86_64, tetapi
     * sysctl.proc_translated = 1), supaya pembaruan berpindah ke paket ARM yang lebih cepat.
     */
    private val appleSilicon: Boolean by lazy {
        if (windows) return@lazy false
        val arch = System.getProperty("os.arch").lowercase()
        if (arch == "aarch64" || arch.startsWith("arm")) return@lazy true
        runCatching {
            val process = ProcessBuilder("sysctl", "-n", "sysctl.proc_translated").redirectErrorStream(true).start()
            process.inputStream.bufferedReader().readText().trim() == "1"
        }.getOrDefault(false)
    }

    /** Aset pemasang untuk komputer ini: .msi (Windows), atau .dmg sesuai chip Mac (`-mac-arm64` / `-mac-intel`). */
    private fun pickAsset(assets: List<JsonObject>): JsonObject? {
        val installers = assets.filter { it.str("name").endsWith(extension, ignoreCase = true) }
        if (windows) return installers.firstOrNull()
        val arm = installers.firstOrNull { it.str("name").contains("arm64", ignoreCase = true) }
        val intel = installers.firstOrNull { !it.str("name").contains("arm64", ignoreCase = true) }
        return if (appleSilicon) arm ?: intel else intel
    }

    /** Dicek saat aplikasi dibuka lalu sekali sehari; [interactive] dari tombol (selalu memberi kabar). */
    fun check(interactive: Boolean) {
        if (checking || progress != null) return
        checking = true
        if (interactive) message = null
        Thread {
            val result = runCatching { fetchLatest() }
            DesktopMediaEngine.onMain {
                checking = false
                result.onSuccess { release ->
                    val newer = release != null && compare(release.version, installedVersion ?: "0.0.0") > 0
                    available = release.takeIf { newer }
                    when {
                        newer && (interactive || installedVersion != null) -> dialogOpen = true
                        interactive -> message = if (release == null) "Belum ada rilis desktop." else "ClipMI sudah versi terbaru (${release.version})."
                    }
                }.onFailure { if (interactive) message = "Tidak bisa mengecek pembaruan: ${it.message ?: "koneksi gagal"}" }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Cek otomatis: saat dibuka (aplikasi terpasang saja) lalu setiap 24 jam. */
    fun startAutoCheck() {
        if (installedVersion == null) return
        Thread {
            Thread.sleep(8_000)
            while (true) {
                check(interactive = false)
                Thread.sleep(24 * 60 * 60 * 1000L)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun fetchLatest(): Release? {
        val request = HttpRequest.newBuilder(URI("https://api.github.com/repos/$REPO/releases/latest"))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ClipMI-desktop")
            .timeout(Duration.ofSeconds(30))
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() == 404) return null
        check(response.statusCode() == 200) { "GitHub menjawab ${response.statusCode()}" }
        val release = Json.parseToJsonElement(response.body()).jsonObject
        val version = release.str("tag_name").removePrefix("v").removePrefix("V")
        val asset = pickAsset(release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }) ?: return null
        val name = asset.str("name")
        val body = release.str("body")
        // Baris "<sha256>  <nama file>" di catatan rilis; satu rilis berisi .msi dan .dmg.
        val sha = Regex("([0-9a-fA-F]{64})\\s+\\*?" + Regex.escape(name)).find(body)?.groupValues?.get(1)?.lowercase()
        val notes = body.lines().filterNot { Regex("[0-9a-fA-F]{64}").containsMatchIn(it) || it.contains("SHA-256", ignoreCase = true) }
            .joinToString("\n").trim()
        return Release(version, notes, asset.str("browser_download_url"), name, (asset["size"] as? JsonPrimitive)?.longOrNull, sha)
    }

    /** Mengunduh lalu memasang [release]. Berjalan di thread latar; status lewat [progress] dan [message]. */
    fun downloadAndInstall(release: Release) {
        if (progress != null) return
        progress = 0
        message = null
        Thread {
            val result = runCatching { install(download(release)) }
            DesktopMediaEngine.onMain {
                progress = null
                result.onFailure { message = it.message ?: "Pembaruan gagal." }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun download(release: Release): File {
        val target = File(DesktopPaths.cache("update/${release.name}"))
        if (target.isFile && release.sha256 != null && sha256(target) == release.sha256) return target
        val part = File(target.path + ".part")
        val request = HttpRequest.newBuilder(URI(release.url)).header("User-Agent", "ClipMI-desktop").build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
        check(response.statusCode() == 200) { "Unduhan gagal (${response.statusCode()})." }
        val total = response.headers().firstValueAsLong("content-length").takeIf { it.isPresent }?.asLong ?: release.size ?: -1L
        val digest = MessageDigest.getInstance("SHA-256")
        response.body().use { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                var done = 0L
                var shown = -1
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    done += n
                    val percent = if (total > 0) (done * 100 / total).toInt() else 0
                    if (percent != shown) {
                        shown = percent
                        DesktopMediaEngine.onMain { progress = percent }
                    }
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && release.sha256 != sha) {
            part.delete()
            error("File pemasang tidak cocok dengan SHA-256 di catatan rilis. Jangan dipasang; hubungi koordinator tim.")
        }
        target.delete()
        check(part.renameTo(target)) { "File pemasang tidak bisa disimpan." }
        return target
    }

    private fun install(file: File) {
        if (windows) {
            // Pemasang dijalankan skrip PowerShell tersembunyi setelah ClipMI ditutup (file aplikasi tidak sedang dipakai),
            // lalu ClipMI dibuka lagi. Per pengguna: tanpa izin administrator. Skrip ditulis ke file (.ps1): tanda kutip
            // di dalam argumen -Command hilang saat diteruskan Java ke Windows, sehingga path berspasi (nama pengguna
            // "BWA - IT") terpecah dan msiexec hanya menampilkan bantuan (1.0.0).
            val exe = ProcessHandle.current().info().command().orElse(null)?.takeIf { it.endsWith("ClipMI.exe", ignoreCase = true) }
            fun quoted(text: String) = "'" + text.replace("'", "''") + "'"
            val msi = file.absoluteFile.path
            val log = File(file.parentFile, "install.log").absoluteFile.path
            val script = buildString {
                appendLine("Start-Sleep -Seconds 2")
                appendLine("Start-Process -FilePath 'msiexec.exe' -ArgumentList ${quoted("/i \"$msi\" /passive /norestart /l*v \"$log\"")} -Wait")
                if (exe != null) appendLine("Start-Process -FilePath ${quoted(exe)}")
            }
            val ps1 = File(file.parentFile, "install.ps1")
            // UTF-8 dengan BOM: PowerShell 5.1 membaca path non-ASCII dengan benar.
            ps1.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + script.toByteArray(Charsets.UTF_8))
            ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", ps1.absolutePath).start()
            exitProcess(0)
        } else {
            ProcessBuilder("open", file.path).start()
            DesktopMediaEngine.onMain {
                message = "Pemasang terbuka. Tutup ClipMI, seret ClipMI ke Applications (pilih Ganti), lalu buka ClipMI lagi."
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull ?: ""

    /** Bandingkan versi "1.2.3" per angka. */
    fun compare(a: String, b: String): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
