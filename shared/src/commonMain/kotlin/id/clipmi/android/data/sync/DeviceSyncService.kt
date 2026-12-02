package id.clipmi.android.data.sync

import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.nowMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** Keadaan sinkron pengikut untuk layar: langkah yang sedang berjalan, tersambung atau tidak, hasil terakhir. */
data class SyncStatus(
    val phase: String? = null,
    val connected: Boolean = false,
    val lastSync: Long? = null,
    val error: String? = null,
)

/** Perangkat utama tidak menjawab di alamatnya (HP tidur, ClipMI tertutup, pindah jaringan). */
class SyncUnreachable(message: String) : Exception(message)

/** Kabar dari sinkron untuk layar lain. */
object SyncEvents {
    /** Id lokal klip yang baru diubah/dihapus dari perangkat lain (editor yang membukanya memberi tahu pengguna). */
    val remoteClipChanges: SharedFlow<Set<Long>> get() = clipChanges
    internal val clipChanges = MutableSharedFlow<Set<Long>>(extraBufferCapacity = 16)
}

/**
 * Sinkron perangkat yang sama di Android, iPhone/iPad, dan desktop; platform hanya menyediakan jaringan
 * ([post], [localIpv4]) dan server perangkat utama ([startServer]). Lihat docs/rancangan-sinkron.md.
 *
 * - Perangkat utama (HP/iPad): server menjawab lewat [handle]; pengikut yang tersambung terlihat dari [isConnected].
 * - Pengikut: berjalan di [scope] (lingkup aplikasi, bukan layar). Setelah sinkron, menunggu perubahan di perangkat
 *   utama dengan long-poll (±25 detik per permintaan) sehingga perubahan dari perangkat lain tiba dalam beberapa
 *   detik; perubahan di sini dikirim 2 detik setelah pengguna berhenti mengedit. Bila perangkat utama tidak
 *   terjangkau, dicoba lagi dengan jeda 10–60 detik, dan alamatnya dicari ulang (grup yang sama).
 */
abstract class DeviceSyncService(db: AppDatabase, prefs: SyncPrefs, private val files: SyncFiles, protected val scope: CoroutineScope) {
    val settings = SyncSettings(prefs)
    val store = SyncStore(db)

    /** Nama perangkat ini yang tampil di perangkat lain. */
    abstract val deviceName: String

    /** Perangkat ini bisa menjadi perangkat utama (HP/iPad: punya kamera untuk memindai QR). */
    abstract val canHost: Boolean

    open val canFollow: Boolean = true

    /** Kirim [body] ke `http://address/clipmi-sync`; [SyncUnreachable] bila tidak tersambung. */
    protected abstract suspend fun post(address: String, body: String, timeoutSeconds: Int): String

    /** Alamat IPv4 perangkat ini di jaringan lokal. */
    protected abstract fun localIpv4(): List<String>

    /** Menjalankan server perangkat utama (memanggil [handle] per permintaan). */
    protected abstract fun startServer()
    protected abstract fun stopServer()

    /** Ada data baru dari perangkat lain (mis. jadwal: pengingat dipasang ulang). */
    protected open suspend fun onDataReceived() = Unit

    private val hub = SyncHub(store, files, settings) { deviceName }.apply {
        onChanged = { result -> scope.launch { received(result.changedClips) } }
    }
    private val follower = SyncFollower(store, files, settings) { address, body, timeout -> post(address, body, timeout) }
    private val status = MutableStateFlow(SyncStatus(lastSync = settings.lastSync, error = settings.lastError))
    private val syncLock = Mutex()
    private var following: Job? = null

    val syncStatus: StateFlow<SyncStatus> = status.asStateFlow()

    /** Dipanggil saat aplikasi dibuka: server perangkat utama atau pengikut sesuai peran. */
    fun start() {
        when (settings.role) {
            SyncRole.Hub -> startServer()
            SyncRole.Follower -> startFollowing()
            SyncRole.Standalone -> Unit
        }
    }

    fun leave() {
        stopFollowing()
        stopServer()
        settings.leave()
        status.value = SyncStatus()
    }

    // --- perangkat utama -------------------------------------------------------------------------------------------

    /** Satu permintaan dari pengikut (dipanggil server platform). */
    suspend fun handle(request: String): String = hub.handle(request)

    fun hubAddresses(): List<String> = localIpv4().map { "$it:$PORT" }

    fun becomeHub() {
        stopFollowing()
        settings.becomeHub()
        stopServer()
        startServer()
    }

    fun startPairing(): String {
        startServer()
        return hub.startPairing()
    }

    fun stopPairing() = hub.stopPairing()

    /** QR dari layar perangkat lain dipindai di sini; pesan galat atau null bila diterima. */
    fun acceptQr(text: String): String? {
        startServer()
        return hub.acceptQr(text)
    }

    /** Pengikut [device] sedang tersambung ke perangkat ini. */
    fun isConnected(device: String): Boolean = hub.isConnected(device)

    // --- pengikut ------------------------------------------------------------------------------------------------------

    fun startQr(): String = follower.startQr()

    /**
     * Perangkat utama ClipMI di jaringan perangkat ini: semua alamat /24 dicoba bersamaan di port sinkron (±1–6 detik).
     * Tanpa mDNS/siaran UDP, jadi jalan juga di hotspot HP dan di iPhone tanpa izin multicast.
     */
    suspend fun findHubs(): List<FoundHub> = coroutineScope {
        val own = localIpv4()
        own.flatMap { ip -> (1..254).map { "${ip.substringBeforeLast('.')}.$it" }.filter { it != ip } }.distinct()
            .map { host -> async { follower.probe("$host:$PORT") } }.awaitAll().filterNotNull()
    }

    /** Tersambung bila QR sudah dipindai di perangkat utama [address] (false = belum). */
    suspend fun pairWithQr(address: String): Boolean = follower.pairWithQr(address, deviceName).also { if (it) afterPaired() }

    suspend fun pair(address: String, code: String) {
        follower.pair(normalizeAddress(address), code, deviceName)
        afterPaired()
    }

    /** Sinkron sekarang di lingkup aplikasi (tidak batal bila layar ditutup); hasilnya ditunggu. */
    suspend fun syncNow(): SyncReport = scope.async { syncOnce() }.await()

    private fun afterPaired() {
        stopServer()
        status.value = SyncStatus(phase = "Sinkron pertama…")
        startFollowing()
    }

    private suspend fun syncOnce(): SyncReport = syncLock.withLock {
        try {
            val report = try {
                follower.sync(::phase)
            } catch (e: SyncUnreachable) {
                // Alamat HP berganti (Wi-Fi lain, hotspot): cari perangkat utama grup ini lalu coba lagi.
                phase("Mencari perangkat utama di jaringan…")
                val moved = findHubs().firstOrNull { it.group != null && it.group == settings.group } ?: throw e
                settings.setHubAddress(moved.address)
                follower.sync(::phase)
            }
            status.value = SyncStatus(connected = true, lastSync = nowMillis())
            if (report.received > 0) received(report.changedClips)
            report
        } catch (e: CancellationException) {
            status.update { it.copy(phase = null) }
            throw e
        } catch (e: Exception) {
            status.value = SyncStatus(connected = false, lastSync = settings.lastSync, error = e.message ?: e.toString())
            throw e
        }
    }

    private fun phase(text: String) = status.update { it.copy(phase = text) }

    private suspend fun received(changedClips: Set<Long>) {
        if (changedClips.isNotEmpty()) SyncEvents.clipChanges.tryEmit(changedClips)
        runCatching { onDataReceived() }
    }

    private fun startFollowing() {
        if (following?.isActive == true) return
        following = scope.launch { follow() }
    }

    private fun stopFollowing() {
        following?.cancel()
        following = null
    }

    private suspend fun follow() = coroutineScope {
        launch { pushWhenIdle() }
        var failures = 0
        while (isActive && settings.role == SyncRole.Follower) {
            if (!trySync()) {
                failures++
                delay(minOf(60_000L, 10_000L * failures))
                continue
            }
            failures = 0
            // Tersambung: tunggu perubahan di perangkat utama, ambil begitu ada.
            while (isActive && settings.role == SyncRole.Follower) {
                val changed = try {
                    follower.waitForChange()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SyncException) {
                    // Perangkat utama versi lama (belum mengenal "tunggu perubahan"): sinkron tiap menit sampai diperbarui.
                    if (e.message?.contains("tidak dikenal") != true) {
                        status.update { it.copy(connected = false) }
                        break
                    }
                    delay(60_000)
                    true
                } catch (e: Exception) {
                    status.update { it.copy(connected = false) }
                    break
                }
                status.update { it.copy(connected = true) }
                if (changed && !trySync()) break
            }
        }
    }

    /** Perubahan di sini dikirim setelah 2 detik tanpa perubahan baru (bukan per ketukan), selama tersambung. */
    private suspend fun pushWhenIdle() {
        var last: String? = null
        while (true) {
            delay(2_000)
            if (settings.role != SyncRole.Follower) continue
            val stamp = runCatching { store.pendingStamp() }.getOrNull()
            if (stamp != null && stamp == last && status.value.connected && !syncLock.isLocked) trySync()
            last = stamp
        }
    }

    private suspend fun trySync(): Boolean = try {
        syncOnce()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** "192.168.43.1" → "192.168.43.1:47800"; spasi dan "http://" dibuang. */
    private fun normalizeAddress(input: String): String {
        val trimmed = input.trim().removePrefix("http://").trimEnd('/')
        return if (':' in trimmed) trimmed else "$trimmed:$PORT"
    }

    companion object {
        const val PORT = 47800
    }
}
