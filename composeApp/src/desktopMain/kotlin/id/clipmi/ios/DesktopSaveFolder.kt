package id.clipmi.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.prefs.Preferences
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

/**
 * Folder hasil render desktop: video dan sampul disalin ke `<folder>/<judul project>/<judul klip>[ - sampul].<ext>`.
 * Bawaan `~/Videos/ClipMI` (Mac `~/Movies/ClipMI`), bisa diganti di Pengaturan › Data. Bila folder itu ditolak
 * (misalnya "Akses folder terkontrol" Windows Defender), dipakai `~/ClipMI Desktop` (`~/ClipMI` milik ClipMI PC lama).
 * Salinan terakhir tiap file render dicatat (`<data>/saved-copies.json`) untuk "Tampilkan di folder" dan "Buka".
 */
object DesktopSaveFolder {
    private val prefs: Preferences = Preferences.userRoot().node("id/clipmi/desktop")
    private const val KEY = "saveFolder"
    private val home = System.getProperty("user.home")

    val defaultFolder: File = File(home, if (DesktopPaths.isMac) "Movies/ClipMI" else "Videos/ClipMI")
    val fallbackFolder: File = File(home, "ClipMI Desktop")

    /** Folder pilihan pengguna, atau bawaan. */
    var folder by mutableStateOf(prefs.get(KEY, null)?.let(::File) ?: defaultFolder)
        private set

    val isCustom: Boolean get() = folder != defaultFolder

    /** Folder yang terakhir benar-benar dipakai (bisa cadangan); null bila belum pernah menyimpan. */
    var lastUsed by mutableStateOf<File?>(null)
        private set

    fun set(dir: File?) {
        if (dir == null || dir == defaultFolder) prefs.remove(KEY) else prefs.put(KEY, dir.absolutePath)
        runCatching { prefs.flush() }
        folder = dir ?: defaultFolder
    }

    /** Pemilih folder sistem (Explorer/Finder); null bila batal. */
    fun choose(): File? {
        var chosen: File? = null
        val show = {
            if (DesktopPaths.isMac) {
                System.setProperty("apple.awt.fileDialogForDirectories", "true")
                val dialog = FileDialog(null as Frame?, "Pilih folder hasil render", FileDialog.LOAD)
                dialog.directory = folder.parent
                dialog.isVisible = true
                System.setProperty("apple.awt.fileDialogForDirectories", "false")
                chosen = dialog.file?.let { File(dialog.directory, it) }
            } else {
                val chooser = JFileChooser(folder.takeIf { it.isDirectory } ?: File(home)).apply {
                    dialogTitle = "Pilih folder hasil render"
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    isAcceptAllFileFilterUsed = false
                }
                if (chooser.showDialog(null, "Pilih folder") == JFileChooser.APPROVE_OPTION) chosen = chooser.selectedFile
            }
        }
        if (SwingUtilities.isEventDispatchThread()) show() else SwingUtilities.invokeAndWait(show)
        return chosen
    }

    // --- Nama salinan --------------------------------------------------------------------------------------------------
    private val hints = ConcurrentHashMap<String, Pair<String?, String?>>()

    fun hint(path: String, folder: String?, name: String?) {
        hints[File(path).absolutePath] = folder to name
    }

    /** Nama file/folder aman di Windows dan Mac: tanpa karakter terlarang, tanpa titik/spasi di ujung, maks. 80. */
    fun safeName(text: String): String {
        val cleaned = text.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.').trim()
        val short = if (cleaned.length > 80) cleaned.take(80).trimEnd() else cleaned
        val reserved = Regex("^(con|prn|aux|nul|com[1-9]|lpt[1-9])$", RegexOption.IGNORE_CASE)
        return if (short.isEmpty() || reserved.matches(short)) "_$short" else short
    }

    /**
     * Menyalin [path] ke folder hasil (atau cadangan). @return null bila berhasil, selain itu pesan galat.
     * Blokir Defender muncul sebagai NoSuchFileException/AccessDeniedException.
     */
    fun save(path: String): String? {
        val source = File(path)
        val (project, name) = hints[source.absolutePath] ?: (null to null)
        val extension = source.extension.ifEmpty { "mp4" }
        val fileName = (name?.let(::safeName) ?: source.nameWithoutExtension) + "." + extension
        val sub = project?.let(::safeName)
        var error: Throwable? = null
        for (base in listOf(folder, fallbackFolder).distinct()) {
            val dir = if (sub != null) File(base, sub) else base
            val target = File(dir, fileName)
            val result = runCatching {
                dir.mkdirs()
                Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            if (result.isSuccess) {
                lastUsed = base
                recordCopy(source.absolutePath, target.absolutePath)
                return null
            }
            error = error ?: result.exceptionOrNull()
        }
        return when (error) {
            is java.nio.file.AccessDeniedException, is java.nio.file.NoSuchFileException ->
                "akses ke folder ${folder.path} ditolak (Windows Defender: Akses folder terkontrol). Izinkan ClipMI di " +
                    "Keamanan Windows › Perlindungan virus & ancaman › Perlindungan ransomware › Izinkan aplikasi, atau " +
                    "ganti folder hasil di Pengaturan › Data."
            null -> null
            else -> error.message ?: error.toString()
        }
    }

    // --- Catatan salinan -----------------------------------------------------------------------------------------------
    private val recordFile get() = File(DesktopPaths.documents, "saved-copies.json")

    @Synchronized
    private fun records(): MutableMap<String, String> = runCatching {
        Json.parseToJsonElement(recordFile.readText()).jsonObject
            .mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    @Synchronized
    private fun recordCopy(source: String, copy: String) {
        val map = records()
        map[source] = copy
        val json: JsonObject = buildJsonObject { map.forEach { (k, v) -> put(k, v) } }
        runCatching { recordFile.writeText(json.toString()) }
    }

    /** Salinan terakhir [path] yang masih ada, atau null. */
    fun copyOf(path: String): File? = records()[File(path).absolutePath]?.let(::File)?.takeIf { it.isFile }

    /** Database aplikasi (diisi Main.kt) untuk menamai salinan hasil render lama. */
    var repository: Repository? = null

    /**
     * File yang ditampilkan/dibuka untuk [path]: salinannya di folder hasil. Hasil render yang belum punya salinan
     * tercatat (dibuat versi sebelum 1.0.3, atau salinannya dipindah/dihapus) disalin sekarang, dengan nama project
     * dan judul klip dari database (`renders/<id klip>.mp4`). Memblokir: panggil dari thread latar.
     */
    fun visible(path: String): File {
        copyOf(path)?.let { return it }
        val source = File(path)
        if (!source.isFile) return source
        val clipId = source.nameWithoutExtension.toLongOrNull()
        val repo = repository
        if (clipId != null && repo != null && source.parentFile?.name == "renders") {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    val clip = repo.db.clips().find(clipId) ?: return@runBlocking
                    val project = repo.db.projects().find(clip.projectId)
                    val name = clip.title.ifBlank { "Klip ${clip.id}" } + (clip.partNumber?.let { " - bagian $it" } ?: "")
                    hint(path, project?.title, name)
                }
            }
        }
        save(path)
        return copyOf(path) ?: source
    }

    /** [visible] di thread latar, lalu [action] dengan file hasilnya. */
    fun withVisible(path: String, action: (File) -> Unit) {
        Thread { action(visible(path)) }.apply { isDaemon = true }.start()
    }
}
