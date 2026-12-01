package id.clipmi.ios

import id.clipmi.android.data.sync.FoundHub
import id.clipmi.android.data.sync.SyncException
import id.clipmi.android.data.sync.SyncFiles
import id.clipmi.android.data.sync.SyncFollower
import id.clipmi.android.data.sync.SyncPrefs
import id.clipmi.android.data.sync.SyncReport
import id.clipmi.android.data.sync.SyncRole
import id.clipmi.android.data.sync.SyncSettings
import id.clipmi.android.data.sync.SyncStore
import id.clipmi.android.ui.sync.DeviceSyncController
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Sinkron perangkat di iPhone dan desktop: perangkat ini ikut perangkat utama (HP Android) lewat HTTP di jaringan lokal.
 * Pengaturan dan kunci grup disimpan di penyimpanan rahasia sistem (tidak ikut cadangan). Lihat docs/rancangan-sinkron.md.
 */
class DeviceSync(private val repo: Repository, private val engine: MediaEngine, private val scheduler: IosScheduler) : DeviceSyncController {
    override val settings = SyncSettings(object : SyncPrefs {
        override fun get(name: String): String? = engine.secretGet(name)
        override fun put(name: String, value: String) = engine.secretPut(name, value)
        override fun remove(name: String) = engine.secretRemove(name)
    })

    private val files = object : SyncFiles {
        override fun read(path: String): ByteArray? = readBytes("${repo.documents}/$path")
        override fun write(path: String, bytes: ByteArray) {
            createDirectory("${repo.documents}/${path.substringBeforeLast('/', "")}".trimEnd('/'))
            writeBytes("${repo.documents}/$path", bytes)
        }
    }

    private val follower = SyncFollower(SyncStore(repo.db), files, settings) { address, body -> post(address, body) }
    private val lock = Mutex()

    override val canHost = false
    override val canFollow = true

    override fun hubAddresses(): List<String> = emptyList()
    override fun becomeHub() = throw SyncException("Perangkat utama sinkron saat ini HP Android.")
    override fun startPairing(): String = throw SyncException("Perangkat utama sinkron saat ini HP Android.")
    override fun stopPairing() = Unit

    override suspend fun pair(address: String, code: String) = lock.withLock {
        follower.pair(normalizeAddress(address), code, deviceName)
    }

    override fun startQr(): String = follower.startQr()

    override suspend fun pairWithQr(address: String): Boolean = lock.withLock { follower.pairWithQr(address, deviceName) }

    /**
     * Mencari perangkat utama: semua alamat di jaringan /24 perangkat ini dicoba bersamaan di port sinkron (±1–3 detik).
     * Tanpa mDNS/siaran UDP, jadi jalan juga di hotspot HP dan di iPhone tanpa izin multicast.
     */
    override suspend fun findHubs(): List<FoundHub> = coroutineScope {
        val own = localIpv4Addresses()
        own.flatMap { ip -> (1..254).map { "${ip.substringBeforeLast('.')}.$it" }.filter { it != ip } }.distinct()
            .map { host -> async { probe("$host:$DEFAULT_PORT") } }.awaitAll().filterNotNull()
    }

    private suspend fun probe(address: String): FoundHub? {
        val result = engine.http("POST", "http://$address/clipmi-sync", mapOf("Content-Type" to "application/json"), """{"discover":1}""", PROBE_SECONDS)
        if (result.error != null || result.status != 200) return null
        val reply = runCatching { Json.parseToJsonElement(result.body).jsonObject }.getOrNull() ?: return null
        if (reply["clipmi"]?.jsonPrimitive?.contentOrNull != "hub") return null
        return FoundHub(address, reply["name"]?.jsonPrimitive?.contentOrNull ?: address, reply["group"]?.jsonPrimitive?.contentOrNull)
    }

    override suspend fun syncNow(): SyncReport = lock.withLock {
        val report = try {
            follower.sync()
        } catch (e: HubUnreachable) {
            // Alamat HP berganti (Wi-Fi lain, hotspot): cari perangkat utama grup ini lalu coba lagi.
            val moved = findHubs().firstOrNull { it.group != null && it.group == settings.group } ?: throw e
            settings.setHubAddress(moved.address)
            follower.sync()
        }
        // Jadwal dari perangkat lain: pengingat di perangkat ini dipasang ulang.
        if (report.received > 0) runCatching { scheduler.armReminders() }
        report
    }

    override fun leave() = settings.leave()

    /**
     * Sinkron otomatis selama aplikasi terbuka: saat dibuka lalu tiap [INTERVAL_MS]. Gagal (perangkat utama tidak
     * terlihat) dicatat di status saja, tanpa pesan.
     */
    suspend fun runAutomatically() {
        while (true) {
            if (settings.role == SyncRole.Follower && !lock.isLocked) runCatching { syncNow() }
            delay(INTERVAL_MS)
        }
    }

    private suspend fun post(address: String, body: String): String {
        val result = engine.http("POST", "http://$address/clipmi-sync", mapOf("Content-Type" to "application/json"), body, 180)
        if (result.error != null || result.status == 0) {
            throw HubUnreachable("Perangkat utama tidak terjangkau di $address. Pastikan satu Wi-Fi/hotspot dan ClipMI terbuka di sana.")
        }
        if (result.status != 200) {
            val message = runCatching { Json.parseToJsonElement(result.body).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
            throw SyncException(message ?: "Perangkat utama menolak permintaan (HTTP ${result.status}).")
        }
        return result.body
    }

    /** "192.168.43.1" → "192.168.43.1:47800"; spasi dan "http://" dibuang. */
    private fun normalizeAddress(input: String): String {
        val trimmed = input.trim().removePrefix("http://").trimEnd('/')
        return if (':' in trimmed) trimmed else "$trimmed:$DEFAULT_PORT"
    }

    private class HubUnreachable(message: String) : Exception(message)

    companion object {
        const val DEFAULT_PORT = 47800
        private const val PROBE_SECONDS = 3
        const val INTERVAL_MS = 3 * 60_000L
    }
}
