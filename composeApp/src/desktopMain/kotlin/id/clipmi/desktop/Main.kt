package id.clipmi.desktop

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import id.clipmi.android.data.openDatabase
import id.clipmi.android.ui.components.GhostButton
import id.clipmi.android.ui.theme.ClipMi
import id.clipmi.android.ui.theme.ClipMiFonts
import id.clipmi.android.ui.theme.ClipMiIcons
import id.clipmi.android.ui.theme.ClipMiTheme
import id.clipmi.ios.App
import id.clipmi.ios.DesktopBackup
import id.clipmi.ios.DesktopMediaEngine
import id.clipmi.ios.DesktopSaveFolder
import id.clipmi.ios.DesktopUpdater
import id.clipmi.ios.DesktopPaths
import id.clipmi.ios.Repository
import id.clipmi.ios.writeText
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Windows: koneksi HTTP Java (HttpClient/NIO) membuat soket internal di folder TEMP. Bila path-nya memuat nama pengguna
 * bersepasi atau path pendek (misalnya "BWA - IT", TEMP = C:/Users/BWA-IT~1/...), soket gagal ("Unable to establish
 * loopback connection") dan semua koneksi internet aplikasi gagal. Dipakai folder tanpa nama pengguna:
 * ProgramData/ClipMI/tmp, lalu Public/ClipMI/tmp. Harus sebelum koneksi pertama; -Djdk.net.unixdomain.tmpdir menimpa.
 */
private fun fixSocketTempDir() {
    if (!System.getProperty("os.name").lowercase().contains("win") || System.getProperty("jdk.net.unixdomain.tmpdir") != null) return
    val candidates = listOfNotNull(
        System.getenv("ProgramData")?.let { File(File(it, "ClipMI"), "tmp") },
        System.getenv("PUBLIC")?.let { File(File(it, "ClipMI"), "tmp") },
    )
    val dir = candidates.firstOrNull { dir ->
        !dir.path.contains(' ') && !dir.path.contains('~') && runCatching { dir.mkdirs(); dir.isDirectory && dir.canWrite() }.getOrDefault(false)
    } ?: return
    System.setProperty("jdk.net.unixdomain.tmpdir", dir.path)
}

/** ClipMI desktop (Windows/Mac): layar yang sama dengan ClipMI iOS, navigasi utama di samping. */
fun main(args: Array<String>) {
    fixSocketTempDir()
    // Windows: Skia lewat OpenGL, bukan DirectX. Dengan DirectX, gambar video pratinjau (gambar besar yang berganti
    // 24–30 kali per detik) sesekali tampil dengan lapisan warna hijau/biru. -Dskiko.renderApi tetap bisa menimpa.
    // Mac tanpa Metal (misalnya MacBook Pro 2011 dengan Intel HD 3000, macOS baru lewat OpenCore): render software
    // (SOFTWARE_COMPAT). Skiko di macOS hanya menerima METAL dan SOFTWARE_COMPAT: OpenGL membuat jendela gagal dibuat
    // (1.0.4), SOFTWARE_FAST ditolak "MacOS does not support SOFTWARE_FAST" sehingga jendela tidak muncul (1.0.5–1.0.10).
    // Variabel lingkungan SKIKO_RENDER_API menimpa properti ini (dibaca skiko lebih dulu).
    if (System.getProperty("skiko.renderApi") == null) {
        val os = System.getProperty("os.name").lowercase()
        when {
            os.contains("win") -> System.setProperty("skiko.renderApi", "OPENGL")
            os.contains("mac") && !macHasMetal() -> System.setProperty("skiko.renderApi", "SOFTWARE_COMPAT")
        }
    }
    // Alat uji: `--faces <gambar>` mencetak hasil deteksi wajah lalu keluar.
    if (args.size == 2 && args[0] == "--faces") {
        println(id.clipmi.ios.DesktopFaces.detect(args[1]))
        return
    }
    val documents = DesktopPaths.documents
    Thread.setDefaultUncaughtExceptionHandler { _, error ->
        writeText("$documents/crash.txt", "ClipMI desktop crash ${System.currentTimeMillis()}\n${error.stackTraceToString()}")
    }
    installFonts()
    runCatching { DesktopBackup.applyPending(documents) }
    val engine = DesktopMediaEngine()
    val repository = Repository(openDatabase(documents), documents)
    DesktopSaveFolder.repository = repository
    DesktopUpdater.startAutoCheck()
    // Logo membulat (sama dengan ikon pemasang) di sudut kiri atas jendela dan taskbar.
    val appIcon = runCatching {
        val bytes = DesktopUpdater::class.java.getResourceAsStream("/clipmi-icon.png")!!.use { it.readBytes() }
        BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
    }.getOrNull()
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 840.dp))
        Window(onCloseRequest = ::exitApplication, state = state, title = "ClipMI", icon = appIcon) {
            ClipMiTheme {
                Row(Modifier.fillMaxSize().background(ClipMi.colors.bg)) {
                    if (engine.tabsVisible) SideNavigation(engine)
                    Box(Modifier.weight(1f).fillMaxHeight()) { App(repository, engine) }
                }
                ActionSheetDialog(engine)
                DateTimeDialog(engine)
                UpdateDialog()
            }
        }
    }
}

private val TABS = listOf("Project" to ClipMiIcons.Home, "Jadwal" to ClipMiIcons.Calendar, "Statistik" to ClipMiIcons.Chart, "Pengaturan" to ClipMiIcons.Sliders)

/** Navigasi utama di samping (pengganti bilah tab iOS), sama dengan tablet Android. */
@Composable
private fun SideNavigation(engine: DesktopMediaEngine) {
    val c = ClipMi.colors
    Column(
        Modifier.width(92.dp).fillMaxHeight().background(c.card).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TABS.forEachIndexed { index, (label, icon) ->
            val active = engine.selectedTab == index
            Column(
                Modifier.clip(RoundedCornerShape(16.dp)).clickable { engine.selectTab(index) }.padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier.size(width = 56.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).background(if (active) c.accentSoft else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = if (active) c.accent else c.textMuted, modifier = Modifier.size(22.dp)) }
                Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) c.accent else c.textMuted)
            }
        }
    }
}

/** Lembar aksi (tekan lama kartu klip, pilihan yt-dlp) sebagai dialog. */
@Composable
private fun ActionSheetDialog(engine: DesktopMediaEngine) {
    val request = engine.actionSheet ?: return
    val c = ClipMi.colors
    val items = runCatching { Json.parseToJsonElement(request.itemsJson).jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())
    fun close(index: Int) {
        engine.actionSheet = null
        request.listener.chosen(index)
    }
    AlertDialog(
        onDismissRequest = { close(-1) },
        containerColor = c.card,
        title = request.title?.let { { Text(it, style = MaterialTheme.typography.titleMedium, color = c.text) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items.forEachIndexed { index, item ->
                    val enabled = item["enabled"]?.jsonPrimitive?.booleanOrNull != false
                    val destructive = item["destructive"]?.jsonPrimitive?.booleanOrNull == true
                    Text(
                        item["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = when { !enabled -> c.textMuted; destructive -> c.bad; else -> c.text },
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled) { close(index) }.padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { GhostButton("Batal", { close(-1) }) },
    )
}

/** Pemilih tanggal atau jam (pengganti UIDatePicker iOS). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimeDialog(engine: DesktopMediaEngine) {
    val request = engine.datePicker ?: return
    val c = ClipMi.colors
    fun close() {
        engine.datePicker = null
    }
    if (request.mode == "time") {
        val state = rememberTimePickerState(initialHour = request.hour, initialMinute = request.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = ::close,
            containerColor = c.card,
            title = { Text("Pilih jam", color = c.text) },
            text = { TimePicker(state = state) },
            confirmButton = { GhostButton("Pakai", { close(); request.listener.picked(request.year, request.month, request.day, state.hour, state.minute) }) },
            dismissButton = { GhostButton("Batal", ::close) },
        )
    } else {
        val initial = kotlinx.datetime.LocalDate(request.year, request.month, request.day)
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.toEpochDays() * 86_400_000L)
        AlertDialog(
            onDismissRequest = ::close,
            containerColor = c.card,
            title = { Text("Pilih tanggal", color = c.text) },
            text = { DatePicker(state = state, showModeToggle = false, title = null, headline = null) },
            confirmButton = {
                GhostButton("Pakai", {
                    close()
                    state.selectedDateMillis?.let {
                        @Suppress("DEPRECATION")
                        val date = Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date
                        request.listener.picked(date.year, date.month.ordinal + 1, date.day, request.hour, request.minute)
                    }
                })
            },
            dismissButton = { GhostButton("Batal", ::close) },
        )
    }
}

/** Plus Jakarta Sans untuk tema bersama (sama dengan Android dan iOS); gagal = font sistem. */
private fun installFonts() {
    val file = DesktopPaths.uiFonts?.let { File(it, "plus_jakarta_sans.ttf") }?.takeIf { it.isFile } ?: return
    val bytes = file.readBytes()
    ClipMiFonts.install(
        FontFamily(
            listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { weight ->
                Font("PlusJakartaSans-${weight.weight}", bytes, weight)
            },
        ),
    )
}

/**
 * GPU Mac mendukung Metal? Dibaca dari `system_profiler`: Mac dengan Metal selalu punya baris "Metal Support" atau
 * "Metal Family" bernilai didukung; tanpa baris itu (GPU lama) dianggap tidak. Gagal membaca = anggap ada Metal.
 */
private fun macHasMetal(): Boolean = runCatching {
    val process = ProcessBuilder("system_profiler", "SPDisplaysDataType").redirectErrorStream(true).start()
    val text = process.inputStream.bufferedReader().readText()
    process.waitFor()
    val lines = text.lines().filter { it.contains("Metal", ignoreCase = true) }
    lines.any { line ->
        val value = line.substringAfter(':', "").trim().lowercase()
        value.isNotEmpty() && !value.contains("not supported") && !value.contains("unsupported")
    }
}.getOrDefault(true)

/** "Pembaruan tersedia": catatan rilis, lalu unduh dan pasang (DesktopUpdater). */
@Composable
private fun UpdateDialog() {
    val updater = DesktopUpdater
    val release = updater.available ?: return
    if (!updater.dialogOpen) return
    val c = ClipMi.colors
    val busy = updater.progress != null
    AlertDialog(
        onDismissRequest = { if (!busy) updater.dialogOpen = false },
        containerColor = c.card,
        title = { Text("ClipMI ${release.version} tersedia", color = c.text) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Versi terpasang: ${updater.installedVersion ?: "pengembangan"}" +
                        (release.size?.let { " · unduhan ${it / 1_048_576} MB" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = c.textMuted,
                )
                if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodyMedium, color = c.text)
                updater.progress?.let { percent ->
                    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = c.accent)
                    Text("Mengunduh… $percent%", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                }
                updater.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.accent) }
                if (DesktopPaths.isWindows && !busy) {
                    Text("ClipMI akan tertutup sebentar selama pemasangan, lalu terbuka lagi.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                }
            }
        },
        confirmButton = {
            GhostButton(if (busy) "Mengunduh…" else "Unduh & pasang", onClick = { if (!busy) updater.downloadAndInstall(release) })
        },
        dismissButton = {
            if (!busy) GhostButton("Nanti", onClick = { updater.dialogOpen = false })
        },
    )
}
