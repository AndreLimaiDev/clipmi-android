package id.clipmi.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import id.clipmi.android.data.ProjectEntity
import id.clipmi.android.ui.components.ConfirmDialog
import id.clipmi.android.ui.components.LocalNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Hapus project dari iPhone/desktop (padanan ProjectActions.delete Android). Proses yang berjalan untuk project itu
 * dihentikan dulu (render klipnya, analisis, transkripsi); unduhan dan penyalinan video harus selesai dulu karena tidak
 * bisa dihentikan di tengah. Berjalan di [scope] aplikasi, jadi tetap selesai walau layar project ditutup.
 */
class ProjectRemover(
    private val repo: Repository,
    private val downloads: Downloads,
    private val renders: Renders,
    private val analysis: IosAnalysis,
    private val transcriber: IosTranscriber,
    private val localVideos: LocalVideos,
    private val scheduler: IosScheduler,
    private val scope: CoroutineScope,
) {
    /** Alasan project belum bisa dihapus, atau null bila boleh. */
    fun blockedReason(projectId: Long): String? = when {
        downloads.active == projectId -> "Video project ini masih diunduh. Tunggu selesai, lalu hapus."
        localVideos.busy -> "Video sedang disalin ke ClipMI. Tunggu selesai, lalu hapus."
        else -> null
    }

    fun delete(projectId: Long, onDone: () -> Unit) {
        scope.launch {
            val clipIds = repo.db.clips().forProject(projectId).map { it.id }.toSet()
            renders.cancelClips(clipIds)
            analysis.abort(projectId)
            if (transcriber.active == projectId) transcriber.cancel(projectId)
            repo.deleteProject(projectId)
            // Jadwal klipnya ikut terhapus: pengingat yang sudah dipasang diperbarui.
            runCatching { scheduler.armReminders() }
            onDone()
        }
    }
}

/**
 * Konfirmasi hapus project: apa saja yang hilang (klip, transkrip, jadwal, video sumber, ruang yang dibebaskan) dan
 * apa yang tetap ada (salinan hasil di Photos/folder hasil). Tidak bisa diurungkan.
 */
@Composable
fun DeleteProjectDialog(repo: Repository, remover: ProjectRemover, project: ProjectEntity, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val notifier = LocalNotifier.current
    val footprint by produceState<Pair<Int, Long>?>(null, project.id) { value = repo.projectFootprint(project.id) }
    var busy by remember { mutableStateOf(false) }
    val (clips, bytes) = footprint ?: (null to null)
    val body = buildString {
        append("Transkrip")
        append(if (clips != null && clips > 0) ", $clips klip beserta jadwalnya" else ", klip, dan jadwalnya")
        append(", serta video sumber")
        if (bytes != null && bytes > 0) append(" (total ${formatBytes(bytes)})")
        append(" dihapus permanen dari $deviceName ini. Video hasil yang sudah tersimpan di $savedPlace tetap ada. ")
        append("Tidak bisa diurungkan; cadangkan dulu bila ragu.")
    }
    ConfirmDialog(
        "Hapus \"${project.title.take(60)}\"?",
        body,
        if (busy) "Menghapus…" else "Hapus",
        onConfirm = {
            if (!busy) {
                busy = true
                remover.delete(project.id) {
                    notifier.show("Project dihapus.")
                    onDeleted()
                }
            }
        },
        onDismiss = { if (!busy) onDismiss() },
        danger = true,
    )
}
