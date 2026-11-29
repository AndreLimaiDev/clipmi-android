package id.clipmi.ios

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import id.clipmi.android.data.ClipEntity
import id.clipmi.android.data.ProjectEntity
import id.clipmi.android.data.VideoStatus
import id.clipmi.android.ui.theme.ClipMi
import id.clipmi.android.ui.theme.ClipMiIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

@Composable
actual fun ProjectThumbnail(repo: Repository, engine: MediaEngine, project: ProjectEntity, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, project.id, project.videoStatus, project.thumbnailPath) {
        value = withContext(Dispatchers.Default) {
            val stored = project.thumbnailPath?.let { repo.absolute(it) }?.takeIf { fileSize(it) > 0 }
            val path = stored ?: repo.absolute("${repo.projectDir(project.id)}/thumb.jpg")
            if (fileSize(path) <= 0) {
                val source = project.videoPath?.takeIf { project.video == VideoStatus.Ready }?.let { repo.absolute(it) }?.takeIf { fileSize(it) > 0 }
                if (source != null) {
                    createDirectory(path.substringBeforeLast('/'))
                    engine.videoFrame(source, minOf(30.0, (project.durationSeconds ?: 60.0) * 0.1), path, 360)
                }
            }
            readBytes(path)?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
        }
    }
    Box(modifier.background(ClipMi.colors.panel), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(ClipMiIcons.Play, contentDescription = null, tint = ClipMi.colors.textMuted, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
actual fun ClipThumbnail(repo: Repository, engine: MediaEngine, clip: ClipEntity, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, clip.id, clip.outputPath, clip.renderedAt) {
        value = withContext(Dispatchers.Default) {
            val output = clip.outputPath?.takeIf { !it.contains("://") }?.let { repo.absolute(it) }?.takeIf { fileSize(it) > 0 } ?: return@withContext null
            val thumb = output.substringBeforeLast('.') + "-${clip.renderedAt ?: 0}.jpg"
            if (fileSize(thumb) <= 0) engine.videoFrame(output, 0.5, thumb, 256)
            readBytes(thumb)?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(ClipMi.colors.panel), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(ClipMiIcons.Film, contentDescription = null, tint = ClipMi.colors.textMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
actual fun FileThumbnail(path: String?, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.Default) {
            path?.let(::readBytes)?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
        }
    }
    Box(modifier.background(ClipMi.colors.panel), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(ClipMiIcons.Film, contentDescription = null, tint = ClipMi.colors.textMuted, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Desktop (tahap awal): gambar dari video dan tombol untuk membukanya di pemutar sistem. Permintaan putar dari luar
 * (segmen transkrip, Putar di kartu klip) membuka pemutar sistem; pemutar di dalam aplikasi menyusul.
 */
@Composable
actual fun SourceVideo(path: String, modifier: Modifier, playback: SourcePlayback?) {
    val player = remember(path) { PreviewPlayer(path) }
    DisposableEffect(player) { onDispose { player.release() } }
    val duration by produceState(0.0, path) {
        value = withContext(Dispatchers.IO) {
            val (code, out) = DesktopTools.run(
                listOf(DesktopTools.ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path), timeoutSeconds = 30,
            )
            if (code == 0) out.trim().toDoubleOrNull() ?: 0.0 else 0.0
        }
    }
    var stopAt by remember(path) { mutableStateOf<Double?>(null) }
    var now by remember(path) { mutableStateOf(0.0) }
    var dragging by remember(path) { mutableStateOf<Float?>(null) }
    // Putar dari luar (ketuk segmen transkrip atau "Putar" di kartu klip).
    if (playback != null) {
        LaunchedEffect(playback.request) {
            val request = playback.request ?: return@LaunchedEffect
            player.seek(request.start)
            player.play()
            stopAt = request.end
            playback.consumed()
        }
    }
    // Waktu pemutar: menandai segmen yang diputar, berhenti di akhir rentang klip atau akhir video.
    LaunchedEffect(player) {
        while (true) {
            val t = player.seconds()
            now = t
            if (playback != null) playback.position = if (player.playing || playback.position != null) t else null
            val end = stopAt ?: duration.takeIf { it > 0 }
            if (player.playing && end != null && t >= end) {
                player.pause()
                stopAt = null
            }
            delay(100)
        }
    }
    val white = androidx.compose.ui.graphics.Color.White
    var shownHeight by remember(path) { mutableStateOf(0) }
    LaunchedEffect(player, shownHeight) { if (shownHeight > 0) withContext(Dispatchers.IO) { player.showAt(shownHeight) } }
    Box(modifier.background(androidx.compose.ui.graphics.Color.Black).onSizeChanged { shownHeight = it.height }) {
        Box(Modifier.fillMaxSize().androidxClickable { if (player.playing) player.pause() else { stopAt = null; player.play() } }, contentAlignment = Alignment.Center) {
            player.frame?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium, modifier = Modifier.fillMaxSize()) }
            if (!player.playing) {
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(ClipMiIcons.Play, contentDescription = "Putar", tint = white, modifier = Modifier.size(26.dp)) }
            }
        }
        // Bilah kendali: putar/jeda, waktu, dan penggeser posisi.
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                    .androidxClickable { if (player.playing) player.pause() else { stopAt = null; player.play() } },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (player.playing) ClipMiIcons.Pause else ClipMiIcons.Play, contentDescription = if (player.playing) "Jeda" else "Putar", tint = white, modifier = Modifier.size(20.dp))
            }
            Text(clockText(now) + (if (duration > 0) " / " + clockText(duration) else ""), color = white, style = MaterialTheme.typography.labelSmall)
            Slider(
                value = dragging ?: (if (duration > 0) (now / duration).toFloat().coerceIn(0f, 1f) else 0f),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { fraction -> if (duration > 0) { stopAt = null; player.seek(fraction * duration) } }
                    dragging = null
                },
                enabled = duration > 0,
                colors = SliderDefaults.colors(thumbColor = white, activeTrackColor = ClipMi.colors.accent, inactiveTrackColor = white.copy(alpha = 0.3f)),
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
        }
    }
}

private fun clockText(seconds: Double): String {
    val total = seconds.toInt().coerceAtLeast(0)
    val h = total / 3600
    val m = total / 60 % 60
    val sec = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
}

private fun Modifier.androidxClickable(onClick: () -> Unit) = this.then(Modifier.clickable(onClick = onClick))

actual fun dayMonth(millis: Long): String =
    java.text.SimpleDateFormat("d MMM", java.util.Locale.forLanguageTag("id-ID")).format(java.util.Date(millis))

/** Versi terpasang dan pembaruan dari repo rilis desktop ([DesktopUpdater]). */
@Composable
actual fun AppVersionRow(engine: MediaEngine) {
    val updater = DesktopUpdater
    val available = updater.available
    val subtitle = when {
        updater.progress != null -> "Mengunduh pembaruan… ${updater.progress}%"
        updater.checking -> "Mengecek pembaruan…"
        available != null -> "Versi ${available.version} tersedia · ketuk untuk memasang"
        updater.message != null -> updater.message!!
        updater.installedVersion == null -> "Dijalankan dari kode (pengembangan) · ketuk untuk cek rilis"
        else -> "Ketuk untuk cek pembaruan"
    }
    id.clipmi.android.ui.components.SettingsRow(
        "ClipMI " + (updater.installedVersion ?: "desktop"),
        subtitle,
        onClick = { if (available != null) updater.dialogOpen = true else updater.check(interactive = true) },
    )
}

actual val shareFileLabel: String = "Tampilkan di folder"

actual val shareOpensFolder: Boolean = true

actual val deviceName: String = "komputer"
actual val savedPlace: String = "folder hasil"
actual val secretPlace: String = "komputer ini"
actual val hasPhotoLibrary: Boolean = false
actual val notificationPermissionHint: String =
    "Pengingat muncul lewat ikon ClipMI di system tray selama ClipMI terbuka; sistem ini tidak mendukung ikon tray."

actual val shareFileIcon: androidx.compose.ui.graphics.vector.ImageVector get() = ClipMiIcons.Folder

/** Path singkat untuk ditampilkan: folder pengguna ditulis "~". */
private fun shortPath(file: java.io.File): String {
    val home = System.getProperty("user.home")
    val path = file.absolutePath
    return if (path.startsWith(home)) "~" + path.removePrefix(home) else path
}

@Composable
actual fun savedLocationLabel(): String {
    val used = DesktopSaveFolder.lastUsed
    val folder = DesktopSaveFolder.folder
    return if (used != null && used != folder) "Tersimpan di ${shortPath(used)} (folder ${shortPath(folder)} ditolak Windows)"
    else "Tersimpan di ${shortPath(folder)}, per project"
}

actual fun savedCopyHint(path: String, folder: String?, name: String?) = DesktopSaveFolder.hint(path, folder, name)

/** Di bawah pratinjau hasil render: buka folder berisi file, atau putar di pemutar bawaan sistem. */
@Composable
actual fun ResultFileActions(engine: MediaEngine, path: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        id.clipmi.android.ui.components.SecondaryButton(
            "Tampilkan di folder", icon = ClipMiIcons.Folder, modifier = Modifier.weight(1f),
            onClick = { DesktopSaveFolder.withVisible(path) { DesktopFiles.reveal(it.path) } },
        )
        id.clipmi.android.ui.components.SecondaryButton(
            "Buka", icon = ClipMiIcons.Play, modifier = Modifier.weight(1f),
            onClick = { DesktopSaveFolder.withVisible(path) { DesktopFiles.openExternally(it.path) } },
        )
    }
}

/** Pengaturan › Data: folder hasil render; ketuk untuk membuka, ⋯ untuk mengganti atau kembali ke bawaan. */
@Composable
actual fun SaveFolderRow(engine: MediaEngine) {
    val folder = DesktopSaveFolder.folder
    id.clipmi.android.ui.components.GroupDivider()
    id.clipmi.android.ui.components.SettingsRow(
        "Folder hasil render",
        shortPath(folder) + if (DesktopSaveFolder.isCustom) "" else " (bawaan)",
        onClick = { folder.mkdirs(); DesktopFiles.openExternally(folder.path) },
        trailing = {
            NativeMenuButton(
                buildList {
                    add(NativeMenuItem("Buka folder", "folder") { folder.mkdirs(); DesktopFiles.openExternally(folder.path) })
                    add(NativeMenuItem("Ganti folder…", "folder.badge.gearshape") {
                        Thread { DesktopSaveFolder.choose()?.let { chosen -> DesktopMediaEngine.onMain { DesktopSaveFolder.set(chosen) } } }
                            .apply { isDaemon = true }.start()
                    })
                    if (DesktopSaveFolder.isCustom) add(NativeMenuItem("Kembali ke bawaan", "arrow.uturn.backward") { DesktopSaveFolder.set(null) })
                },
                background = ClipMi.colors.card, tint = ClipMi.colors.textMuted,
            )
        },
    )
}
