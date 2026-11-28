package id.clipmi.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.VideoStatus
import id.clipmi.android.ui.components.SubScreenHeader
import id.clipmi.android.ui.theme.ClipMi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

class BackupException(message: String) : Exception(message)

/**
 * Cadangkan & Pulihkan di desktop, format yang sama dengan Android dan iOS (`clipmi-android-backup`): ZIP berisi
 * `database/clipmi.db`, `workspace/…` (folder data desktop = folder workspace Android = Documents iOS), opsional
 * `renders/<id>.mp4`, dan `clipmi-backup.json`. Jadi cadangan dari HP bisa dipulihkan di PC dan sebaliknya. API key
 * dan video sumber tidak ikut.
 *
 * Database tidak bisa diganti selagi terbuka: pemulihan disiapkan di folder sementara lalu diterapkan saat aplikasi
 * dibuka lagi ([applyPending], sebelum database dibuka).
 */
class DesktopBackup(private val repo: Repository) {
    data class Summary(
        val createdAt: String,
        val appVersion: String,
        val dbVersion: Int,
        val counts: Map<String, Int>,
        val files: Int,
        val renders: Int,
    )

    private val documents = repo.documents
    private val db get() = repo.db

    fun fileName(): String = "ClipMI-cadangan-${SimpleDateFormat("yyyy-MM-dd").format(Date())}.zip"

    fun tableLabel(table: String) = TABLES[table] ?: table

    private suspend fun dbVersion(): Int = db.useReaderConnection { connection ->
        connection.usePrepared("PRAGMA user_version") { statement -> if (statement.step()) statement.getLong(0).toInt() else 0 }
    }

    private suspend fun counts(): Map<String, Int> = TABLES.keys.associateWith { table ->
        runCatching {
            db.useReaderConnection { connection ->
                connection.usePrepared("SELECT COUNT(*) FROM `$table`") { statement -> if (statement.step()) statement.getLong(0).toInt() else 0 }
            }
        }.getOrDefault(0)
    }

    /** Membuat cadangan di [target]; [progress] menerima teks langkah. */
    suspend fun export(target: String, includeRenders: Boolean, progress: (String) -> Unit): Summary {
        val tmp = "$documents/$TMP"
        removeItem(tmp)
        createDirectory(tmp)
        try {
            progress("Menyalin database…")
            // Salinan utuh dan konsisten (termasuk isi WAL) tanpa menutup database.
            val copy = "$tmp/${AppDatabase.NAME}"
            db.useWriterConnection { connection ->
                connection.usePrepared("VACUUM INTO '${copy.replace("'", "''")}'") { it.step() }
            }
            val counts = counts()
            val version = dbVersion()
            val files = backupFiles()
            val renders = if (includeRenders) renderFiles() else emptyList()
            val summary = Summary(
                OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), "desktop-" + appVersion(), version, counts, files.size, renders.size,
            )
            removeItem(target)
            withContext(Dispatchers.IO) {
                ZipOutputStream(File(target).outputStream().buffered(1 shl 16)).use { zip ->
                    fun add(name: String, path: String, compress: Boolean) {
                        zip.setLevel(if (compress) Deflater.DEFAULT_COMPRESSION else Deflater.NO_COMPRESSION)
                        zip.putNextEntry(ZipEntry(name))
                        File(path).inputStream().use { it.copyTo(zip, 1 shl 16) }
                        zip.closeEntry()
                    }
                    add("database/${AppDatabase.NAME}", copy, compress = true)
                    files.forEachIndexed { i, rel ->
                        if (i % 20 == 0) withContext(Dispatchers.Main) { progress("Menyalin berkas ${i + 1} dari ${files.size}…") }
                        add("workspace/$rel", "$documents/$rel", compress = compressible(rel))
                    }
                    renders.forEachIndexed { i, (id, rel) ->
                        withContext(Dispatchers.Main) { progress("Menyalin video hasil ${i + 1} dari ${renders.size}…") }
                        add("renders/$id.mp4", "$documents/$rel", compress = false)
                    }
                    writeText("$tmp/$MANIFEST", manifest(summary).toString())
                    add(MANIFEST, "$tmp/$MANIFEST", compress = true)
                }
            }
            return summary
        } catch (e: Exception) {
            removeItem(target)
            throw e
        } finally {
            removeItem(tmp)
        }
    }

    /** Berkas folder data yang dicadangkan: semua kecuali database, video sumber, hasil render, alat, dan berkas sementara. */
    private suspend fun backupFiles(): List<String> {
        val sources = db.projects().all().flatMap { listOfNotNull(it.videoPath, it.previewPath) }.toSet()
        val youtube = Regex("^projects/\\d+/youtube/")
        return allFiles(documents).filter { rel ->
            rel !in sources &&
                !rel.startsWith(AppDatabase.NAME) && rel != "crash.txt" && rel != RESTORED_FLAG &&
                !(rel.endsWith(".zip") && !rel.contains('/')) &&
                SKIPPED.none { rel.startsWith(it) } &&
                !youtube.containsMatchIn(rel) && !rel.endsWith(".part") && !rel.endsWith(".ytdl") && !rel.contains("/work/")
        }
    }

    /** Video hasil render yang masih ada: (id klip, path relatif). */
    private suspend fun renderFiles(): List<Pair<Long, String>> =
        db.projects().all().flatMap { db.clips().forProject(it.id) }.mapNotNull { clip ->
            val rel = clip.outputPath?.takeIf { !it.contains("://") && !File(it).isAbsolute } ?: return@mapNotNull null
            if (fileSize("$documents/$rel") > 0) clip.id to rel else null
        }

    private fun compressible(rel: String): Boolean = rel.substringAfterLast('.', "").lowercase() !in STORED

    /** Membaca ringkasan cadangan di [path] tanpa mengubah apa pun. */
    suspend fun inspect(path: String): Summary = withContext(Dispatchers.IO) {
        val text = runCatching {
            ZipFile(path).use { zip -> zip.getEntry(MANIFEST)?.let { entry -> zip.getInputStream(entry).use { it.readBytes().decodeToString() } } }
        }.getOrNull() ?: throw BackupException("File ini bukan cadangan ClipMI.")
        parseManifest(text)
    }

    /** Menyiapkan pemulihan dari [path]: isi cadangan diekstrak ke folder sementara, dipakai saat aplikasi dibuka lagi. */
    suspend fun stage(path: String, progress: (String) -> Unit): Summary {
        val summary = inspect(path)
        if (summary.dbVersion > dbVersion()) throw BackupException("Cadangan ini dibuat oleh ClipMI versi yang lebih baru. Perbarui aplikasi dulu.")
        val staging = "$documents/$STAGING"
        removeItem(staging)
        createDirectory(staging)
        try {
            withContext(Dispatchers.IO) {
                ZipFile(path).use { zip ->
                    val files = zip.entries().toList().filter { !it.isDirectory }
                    files.forEachIndexed { i, entry ->
                        if (i % 20 == 0) withContext(Dispatchers.Main) { progress("Membaca berkas ${i + 1} dari ${files.size}…") }
                        val name = entry.name.trimStart('/')
                        // Nama berkas di ZIP tidak boleh keluar dari folder sementara.
                        if (name.isEmpty() || name.split('/').any { it == ".." } || name.contains('\\') || name.contains(':')) {
                            throw BackupException("File cadangan rusak.")
                        }
                        val target = File("$staging/$name")
                        target.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it, 1 shl 16) } }
                    }
                }
            }
            if (fileSize("$staging/database/${AppDatabase.NAME}") <= 0) throw BackupException("Database di cadangan tidak ditemukan.")
            writeText("$staging/$READY", summary.createdAt.ifEmpty { "?" })
            return summary
        } catch (e: Exception) {
            removeItem(staging)
            throw e
        }
    }

    private fun appVersion(): String = DesktopBackup::class.java.`package`?.implementationVersion ?: "dev"

    private fun manifest(s: Summary): JsonObject = buildJsonObject {
        put("format", FORMAT)
        put("version", 1)
        put("created_at", s.createdAt)
        put("app_version", s.appVersion)
        put("db_version", s.dbVersion)
        put("counts", buildJsonObject { s.counts.forEach { (k, v) -> put(k, v) } })
        put("files", s.files)
        put("renders", s.renders)
    }

    private fun parseManifest(text: String): Summary {
        val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (o == null || o["format"]?.jsonPrimitive?.content != FORMAT) throw BackupException("File ini bukan cadangan ClipMI.")
        return Summary(
            createdAt = o["created_at"]?.jsonPrimitive?.content.orEmpty(),
            appVersion = o["app_version"]?.jsonPrimitive?.content.orEmpty(),
            dbVersion = runCatching { o["db_version"]?.jsonPrimitive?.int }.getOrNull() ?: 0,
            counts = runCatching { o["counts"]?.jsonObject?.mapValues { it.value.jsonPrimitive.int } }.getOrNull().orEmpty(),
            files = runCatching { o["files"]?.jsonPrimitive?.int }.getOrNull() ?: 0,
            renders = runCatching { o["renders"]?.jsonPrimitive?.int }.getOrNull() ?: 0,
        )
    }

    /**
     * Setelah pulih (database sudah terbuka): video sumber yang tidak ikut ditandai dihapus (bisa diunduh ulang), dan
     * hasil render dari cadangan dipasang ke klipnya; hasil render yang filenya tidak ada dikosongkan. Sama dengan iOS.
     */
    suspend fun finishRestore(): String? {
        val flag = "$documents/$RESTORED_FLAG"
        if (fileSize(flag) <= 0) return null
        removeItem(flag)
        val now = nowMillis()
        var sources = 0
        var renders = 0
        for (project in db.projects().all()) {
            val missing = project.videoPath != null && fileSize("$documents/${project.videoPath}") <= 0
            if (missing || project.video == VideoStatus.Ready && project.videoPath == null) {
                db.projects().update(project.copy(videoStatus = VideoStatus.Deleted.value, videoPath = null, previewPath = null, sourceDeletedAt = now, updatedAt = now))
                sources++
            }
            for (clip in db.clips().forProject(project.id)) {
                val output = clip.outputPath ?: continue
                val restored = "renders/${clip.id}.mp4"
                val next = when {
                    fileSize("$documents/$restored") > 0 -> restored.also { if (output != restored) renders++ }
                    !output.contains("://") && fileSize("$documents/$output") > 0 -> output
                    else -> null
                }
                if (next != output) db.clips().update(clip.copy(outputPath = next, updatedAt = now))
            }
        }
        return "Cadangan dipulihkan." +
            (if (renders > 0) " $renders video hasil dikembalikan." else "") +
            (if (sources > 0) " $sources project perlu video sumbernya diunduh ulang." else "")
    }

    companion object {
        const val FORMAT = "clipmi-android-backup"
        const val MANIFEST = "clipmi-backup.json"
        private const val TMP = "backup-tmp"
        private const val STAGING = "restore-staging"
        private const val READY = "ready"
        private const val RESTORED_FLAG = "restored.flag"

        /** Folder kerja sementara dan alat desktop yang tidak dicadangkan. */
        private val SKIPPED = listOf(
            "$TMP/", "$STAGING/", "render-", "cover-", "speaker/", "silence/", "renders/", "tmp/", "yt-dlp-cache/", "stats.log",
            "bin/", "cache/",
        )

        /** Ekstensi yang sudah terkompresi: disimpan tanpa kompresi di ZIP. */
        private val STORED = setOf("mp4", "mov", "m4a", "mp3", "jpg", "jpeg", "png", "webp", "heic", "zip", "gif")

        /** Tabel yang dihitung di ringkasan cadangan, dengan labelnya (sama dengan Android). */
        private val TABLES = linkedMapOf(
            "projects" to "Project", "clips" to "Klip", "schedules" to "Jadwal", "social_accounts" to "Akun sosmed",
            "post_stats" to "Catatan statistik", "caption_styles" to "Gaya subtitle", "frame_styles" to "Gaya bingkai",
            "correction_entries" to "Kamus koreksi", "performance_reports" to "Laporan analisis",
        )

        /** Semua berkas di bawah [root], path relatif dengan garis miring biasa. */
        private fun allFiles(root: String): List<String> {
            val base = File(root)
            return base.walkTopDown().filter { it.isFile }.map { it.relativeTo(base).invariantSeparatorsPath }.toList()
        }

        /**
         * Dipanggil sebelum database dibuka: bila ada pemulihan yang sudah disiapkan, isi folder data diganti isi
         * cadangan (database dan berkas); alat (`bin`), file ZIP di folder utama, dan crash.txt tidak disentuh.
         */
        fun applyPending(documents: String) {
            val staging = "$documents/$STAGING"
            if (listDirectory(documents).none { it == STAGING }) return
            val ready = readText("$staging/$READY")
            if (ready == null) {
                // Persiapan pemulihan terputus: dibuang, data lama tetap.
                removeItem(staging)
                return
            }
            for (name in listDirectory(documents)) {
                if (name == STAGING || name == "crash.txt" || name == "bin" || name.endsWith(".zip")) continue
                removeItem("$documents/$name")
            }
            for (name in listDirectory("$staging/workspace")) moveItem("$staging/workspace/$name", "$documents/$name")
            moveItem("$staging/database/${AppDatabase.NAME}", "$documents/${AppDatabase.NAME}")
            if (listDirectory(staging).any { it == "renders" }) moveItem("$staging/renders", "$documents/renders")
            writeText("$documents/$RESTORED_FLAG", ready)
            removeItem(staging)
        }
    }
}

actual suspend fun finishRestore(repo: Repository): String? = runCatching { DesktopBackup(repo).finishRestore() }.getOrNull()

/** Dialog simpan file sistem (Explorer/Finder); null bila batal. */
private fun chooseSaveFile(title: String, name: String): String? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE).apply {
        directory = File(System.getProperty("user.home"), "Documents").takeIf { it.isDirectory }?.path ?: System.getProperty("user.home")
        file = name
        isVisible = true
    }
    val file = dialog.file ?: return null
    val path = File(dialog.directory, file).let { if (it.name.endsWith(".zip", ignoreCase = true)) it else File(it.path + ".zip") }
    return path.path
}

@Composable
actual fun BackupScreen(repo: Repository, engine: MediaEngine, onBack: () -> Unit) {
    val c = ClipMi.colors
    val scope = rememberCoroutineScope()
    val backup = remember { DesktopBackup(repo) }
    var includeRenders by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<Pair<String, DesktopBackup.Summary>?>(null) }
    var picked by remember { mutableStateOf<Pair<String, DesktopBackup.Summary>?>(null) }
    var staged by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubScreenHeader("Cadangkan & pulihkan", { if (busy == null) onBack() })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Satu file ZIP berisi project, transkrip, klip, gaya, kamus, jadwal, dan pengaturan. Formatnya sama dengan " +
                        "ClipMI Android dan iPhone, jadi bisa dipindah antara HP dan komputer. API key dan video sumber tidak ikut.",
                    style = MaterialTheme.typography.bodySmall, color = c.textMuted, modifier = Modifier.widthIn(max = 720.dp),
                )
            }
            busy?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = c.accent) } }
            error?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = c.bad) } }
            item {
                BackupCard("Cadangkan") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Sertakan video hasil render", color = c.text)
                            Text("File jadi jauh lebih besar.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                        }
                        Switch(includeRenders, { includeRenders = it }, enabled = busy == null)
                    }
                    Button(
                        onClick = {
                            val target = chooseSaveFile("Simpan cadangan ClipMI", backup.fileName()) ?: return@Button
                            error = null
                            made = null
                            busy = "Menyiapkan cadangan…"
                            scope.launch {
                                runCatching { backup.export(target, includeRenders) { busy = it } }
                                    .onSuccess { made = target to it }
                                    .onFailure { error = "Cadangan gagal: ${it.message}" }
                                busy = null
                            }
                        },
                        enabled = busy == null, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent),
                    ) { Text("Buat cadangan…") }
                    made?.let { (path, summary) ->
                        Text("Cadangan tersimpan: ${File(path).name}", fontWeight = FontWeight.SemiBold, color = c.text)
                        SummaryText(backup, summary)
                        OutlinedButton(onClick = { engine.shareFile(path) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                            Text("Tampilkan di folder")
                        }
                    }
                }
            }
            item {
                BackupCard("Pulihkan") {
                    if (staged) {
                        Text("Pemulihan siap. Tutup ClipMI lalu buka lagi untuk memakai data dari cadangan.", fontWeight = FontWeight.SemiBold, color = c.accent)
                        Button(
                            onClick = { exitProcess(0) },
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent),
                        ) { Text("Tutup aplikasi sekarang") }
                        return@BackupCard
                    }
                    Text("Data ClipMI di komputer ini akan diganti seluruhnya dengan isi cadangan.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                    OutlinedButton(
                        onClick = {
                            error = null
                            picked = null
                            val target = repo.absolute("restore-source.zip")
                            engine.pickFile(
                                target,
                                object : PickListener {
                                    override fun finished(path: String?) {
                                        if (path == null) return
                                        busy = "Membaca cadangan…"
                                        scope.launch {
                                            runCatching { backup.inspect(path) }
                                                .onSuccess { picked = path to it }
                                                .onFailure { error = it.message ?: "File cadangan tidak bisa dibaca."; removeItem(path) }
                                            busy = null
                                        }
                                    }
                                },
                            )
                        },
                        enabled = busy == null, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    ) { Text("Pilih file cadangan…") }
                    picked?.let { (path, summary) ->
                        SummaryText(backup, summary)
                        Button(
                            onClick = {
                                error = null
                                busy = "Menyiapkan pemulihan…"
                                scope.launch {
                                    runCatching { backup.stage(path) { busy = it } }
                                        .onSuccess { staged = true; removeItem(path) }
                                        .onFailure { error = "Pemulihan gagal: ${it.message}" }
                                    busy = null
                                }
                            },
                            enabled = busy == null, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.bad),
                        ) { Text("Ganti data dengan cadangan ini") }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.widthIn(max = 720.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(ClipMi.colors.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, fontWeight = FontWeight.Bold, color = ClipMi.colors.text)
        content()
    }
}

@Composable
private fun SummaryText(backup: DesktopBackup, summary: DesktopBackup.Summary) {
    val counts = summary.counts.filterValues { it > 0 }.entries.joinToString(" · ") { (table, count) -> "$count ${backup.tableLabel(table).lowercase()}" }
    Text(
        listOfNotNull(
            "Dibuat ${summary.createdAt.take(16).replace('T', ' ')} (ClipMI ${summary.appVersion})",
            counts.ifEmpty { null },
            "${summary.files} berkas" + if (summary.renders > 0) " · ${summary.renders} video hasil" else "",
        ).joinToString("\n"),
        style = MaterialTheme.typography.bodySmall, color = ClipMi.colors.textMuted,
    )
}
