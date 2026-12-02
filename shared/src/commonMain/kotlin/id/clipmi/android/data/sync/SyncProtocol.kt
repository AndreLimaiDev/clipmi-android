package id.clipmi.android.data.sync

import id.clipmi.android.data.nowMillis
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.abs

/** Berkas di folder kerja aplikasi (path relatif, sama dengan kolom path di database). */
interface SyncFiles {
    fun read(path: String): ByteArray?
    fun write(path: String, bytes: ByteArray)
}

/** Penyimpanan pengaturan sinkron di perangkat ini (bukan database, jadi tidak ikut cadangan): kunci grup, peran, alamat. */
interface SyncPrefs {
    fun get(name: String): String?
    fun put(name: String, value: String)
    fun remove(name: String)
}

enum class SyncRole(val value: String) {
    Standalone("standalone"), Hub("hub"), Follower("follower");

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: Standalone
    }
}

class SyncException(message: String) : Exception(message)

/** Pengikut yang terpasang ke perangkat utama. */
class SyncPeer(val device: String, val name: String, val lastSeen: Long?)

/** Keadaan sinkron perangkat ini, dibaca dari [SyncPrefs]. */
class SyncSettings(private val prefs: SyncPrefs) {
    val role: SyncRole get() = SyncRole.from(prefs.get(ROLE))
    val group: String? get() = prefs.get(GROUP)
    val hubAddress: String? get() = prefs.get(HUB_ADDRESS)
    val hubName: String? get() = prefs.get(HUB_NAME)
    val lastSync: Long? get() = prefs.get(LAST_SYNC)?.toLongOrNull()
    val lastError: String? get() = prefs.get(LAST_ERROR)

    /** Id acak perangkat ini (dibuat sekali). */
    val device: String
        get() = prefs.get(DEVICE) ?: SyncCrypto.hex(SyncCrypto.randomBytes(12)).also { prefs.put(DEVICE, it) }

    internal val secret: ByteArray? get() = prefs.get(SECRET)?.let { decode64(it) }

    fun peers(): List<SyncPeer> = runCatching {
        Json.parseToJsonElement(prefs.get(PEERS) ?: "[]").jsonArray.map {
            val o = it.jsonObject
            SyncPeer(o.getValue("d").jsonPrimitive.content, o.getValue("name").jsonPrimitive.content, o["seen"]?.jsonPrimitive?.longOrNull)
        }
    }.getOrDefault(emptyList())

    internal fun savePeers(peers: List<SyncPeer>) {
        prefs.put(PEERS, buildJsonArray {
            peers.forEach { p -> add(buildJsonObject { put("d", p.device); put("name", p.name); p.lastSeen?.let { put("seen", it) } }) }
        }.toString())
    }

    fun removePeer(device: String) = savePeers(peers().filterNot { it.device == device })

    /** Menjadi perangkat utama: grup dan kunci baru (pengikut lama harus dipasangkan ulang). */
    fun becomeHub() {
        prefs.put(ROLE, SyncRole.Hub.value)
        prefs.put(GROUP, SyncCrypto.hex(SyncCrypto.randomBytes(12)))
        prefs.put(SECRET, encode64(SyncCrypto.randomBytes(32)))
        prefs.remove(PEERS)
        prefs.remove(HUB_ADDRESS)
        prefs.remove(HUB_NAME)
    }

    internal fun becomeFollower(group: String, secret: ByteArray, address: String, hubName: String) {
        prefs.put(ROLE, SyncRole.Follower.value)
        prefs.put(GROUP, group)
        prefs.put(SECRET, encode64(secret))
        prefs.put(HUB_ADDRESS, address)
        prefs.put(HUB_NAME, hubName)
        prefs.remove(PEERS)
        prefs.remove(LAST_ERROR)
    }

    /** Kembali Mandiri; data tetap ada di perangkat ini. */
    fun leave() {
        listOf(ROLE, GROUP, SECRET, HUB_ADDRESS, HUB_NAME, PEERS, LAST_SYNC, LAST_ERROR).forEach(prefs::remove)
    }

    fun setHubAddress(address: String) = prefs.put(HUB_ADDRESS, address)

    internal fun recordSync(at: Long?, error: String?) {
        at?.let { prefs.put(LAST_SYNC, it.toString()) }
        if (error == null) prefs.remove(LAST_ERROR) else prefs.put(LAST_ERROR, error)
    }

    companion object {
        const val DEVICE = "sync.device"
        const val ROLE = "sync.role"
        const val GROUP = "sync.group"
        const val SECRET = "sync.secret"
        const val HUB_ADDRESS = "sync.hub_address"
        const val HUB_NAME = "sync.hub_name"
        const val PEERS = "sync.peers"
        const val LAST_SYNC = "sync.last_sync"
        const val LAST_ERROR = "sync.last_error"
    }
}

/**
 * Amplop pesan: isi JSON dienkripsi ChaCha20 dan diautentikasi HMAC-SHA256 dengan kunci turunan rahasia grup.
 * Isi membawa waktu kirim; pesan lebih tua dari [MAX_AGE] ditolak.
 */
internal object Envelope {
    const val MAX_AGE = 10 * 60_000L

    fun seal(secret: ByteArray, group: String, sender: String, body: JsonObject): String {
        val nonce = SyncCrypto.randomBytes(12)
        val plain = JsonObject(body + ("ts" to JsonPrimitive(nowMillis()))).toString().encodeToByteArray()
        val cipher = SyncCrypto.chacha20(key(secret, "enc"), nonce, plain)
        val mac = SyncCrypto.hmacSha256(key(secret, "mac"), header(group, sender, nonce) + cipher)
        return buildJsonObject {
            put("v", 1); put("g", group); put("d", sender); put("n", encode64(nonce)); put("c", encode64(cipher)); put("m", encode64(mac))
        }.toString()
    }

    /** Membuka amplop [raw]; galat bila kunci/grup tidak cocok atau pesan terlalu tua. */
    fun open(secret: ByteArray, group: String, raw: JsonObject): JsonObject {
        if (raw.text("g") != group) throw SyncException("Perangkat ini bukan anggota grup sinkron yang sama.")
        val sender = raw.text("d") ?: throw SyncException("Pesan sinkron tidak lengkap.")
        val nonce = decode64(raw.text("n") ?: "")
        val cipher = decode64(raw.text("c") ?: "")
        val mac = decode64(raw.text("m") ?: "")
        if (!SyncCrypto.same(mac, SyncCrypto.hmacSha256(key(secret, "mac"), header(group, sender, nonce) + cipher))) {
            throw SyncException("Kunci sinkron tidak cocok. Pasangkan ulang perangkat ini.")
        }
        val body = Json.parseToJsonElement(SyncCrypto.chacha20(key(secret, "enc"), nonce, cipher).decodeToString()).jsonObject
        val ts = body["ts"]?.jsonPrimitive?.longOrNull ?: 0
        if (abs(nowMillis() - ts) > MAX_AGE) {
            throw SyncException("Jam perangkat berselisih lebih dari 10 menit. Nyalakan \"Atur waktu otomatis\" di kedua perangkat.")
        }
        return body
    }

    fun sender(raw: JsonObject): String? = raw.text("d")

    private fun key(secret: ByteArray, purpose: String) = SyncCrypto.hmacSha256(secret, "clipmi-sync-$purpose".encodeToByteArray())
    private fun header(group: String, sender: String, nonce: ByteArray) = "$group|$sender|".encodeToByteArray() + nonce
}

/** Kode pemasangan: 8 huruf/angka tanpa yang mirip (0/O, 1/I), ditampilkan "ABCD-EFGH". */
object PairingCode {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    internal const val ITERATIONS = 20_000

    fun generate(): String = SyncCrypto.randomBytes(8).joinToString("") { ALPHABET[(it.toInt() and 0xff) % ALPHABET.length].toString() }

    fun format(code: String) = code.chunked(4).joinToString("-")

    /** Huruf kecil, spasi, dan tanda hubung diabaikan. */
    fun normalize(input: String): String = input.uppercase().filter { it in ALPHABET }

    internal fun key(code: String, salt: ByteArray) = SyncCrypto.pbkdf2(normalize(code).encodeToByteArray(), salt, ITERATIONS)
}

/**
 * QR pemasangan yang ditampilkan perangkat pengikut dan dipindai perangkat utama (seperti WhatsApp Web):
 * `CLIPMI-SYNC:1:<id perangkat>:<token 16 byte hex>`. Token hanya lewat kamera, jadi kunci pemasangan tidak pernah
 * lewat jaringan.
 */
object QrPairing {
    private const val PREFIX = "CLIPMI-SYNC:1:"

    fun text(device: String, token: ByteArray) = PREFIX + device + ":" + SyncCrypto.hex(token)

    /** (id perangkat, token) dari isi QR, atau null bila bukan QR sinkron ClipMI. */
    fun parse(text: String): Pair<String, ByteArray>? {
        val rest = text.trim().takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX) ?: return null
        val device = rest.substringBefore(':')
        val hex = rest.substringAfter(':', "")
        if (device.isEmpty() || hex.length != 32 || hex.any { it !in "0123456789abcdef" }) return null
        return device to ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    internal fun key(token: ByteArray, salt: ByteArray) = SyncCrypto.hmacSha256(token, salt + "clipmi-qr".encodeToByteArray())
}

/** Perangkat utama yang ditemukan di jaringan. */
class FoundHub(val address: String, val name: String, val group: String?)

/**
 * Sisi perangkat utama: menjawab permintaan pengikut ([handle], satu POST per permintaan). Pemasangan hanya bisa selama
 * kode dari [startPairing] berlaku.
 */
class SyncHub(
    private val store: SyncStore,
    private val files: SyncFiles,
    private val settings: SyncSettings,
    private val deviceName: () -> String,
) {
    private var pairing: String? = null
    private var pairingUntil = 0L
    private var pairingFailures = 0

    /** QR yang sudah dipindai: id perangkat -> (token, berlaku sampai). */
    private val scanned = mutableMapOf<String, Pair<ByteArray, Long>>()

    /** Kontak terakhir tiap pengikut di memori (pengikut yang tersambung menghubungi paling lambat tiap [WAIT_MS]). */
    private val contacts = mutableMapOf<String, Long>()

    /** Dipanggil setiap ada data diterima dari pengikut. */
    var onChanged: ((ApplyResult) -> Unit)? = null

    /** Pengikut [device] sedang tersambung (menunggu perubahan atau baru saja sinkron). */
    fun isConnected(device: String): Boolean = (contacts[device] ?: 0) > nowMillis() - WAIT_MS - 20_000

    /** Kode pemasangan baru, berlaku 10 menit. */
    fun startPairing(): String {
        pairing = PairingCode.generate()
        pairingUntil = nowMillis() + 10 * 60_000L
        pairingFailures = 0
        return pairing!!
    }

    fun stopPairing() {
        pairing = null
    }

    /**
     * QR dari layar perangkat pengikut dipindai di sini: perangkat itu boleh tersambung selama 10 menit berikutnya.
     * Mengembalikan pesan galat, atau null bila QR diterima.
     */
    fun acceptQr(text: String): String? {
        val (device, token) = QrPairing.parse(text) ?: return "Ini bukan QR sinkron ClipMI. Pindai QR di Pengaturan › Sinkron perangkat pada laptop/HP lain."
        if (settings.role != SyncRole.Hub) return "Perangkat ini bukan perangkat utama."
        scanned[device] = token to nowMillis() + 10 * 60_000L
        return null
    }

    suspend fun handle(request: String): String {
        val raw = runCatching { Json.parseToJsonElement(request).jsonObject }.getOrNull() ?: return error("Permintaan tidak dikenal.")
        raw["pair"]?.let { return pair(it.jsonObject) }
        if (raw.containsKey("discover")) {
            if (settings.role != SyncRole.Hub) return error("Perangkat ini bukan perangkat utama sinkron.")
            return buildJsonObject { put("clipmi", "hub"); put("name", deviceName()); put("group", settings.group) }.toString()
        }
        val secret = settings.secret
        val group = settings.group
        if (settings.role != SyncRole.Hub || secret == null || group == null) return error("Perangkat ini bukan perangkat utama sinkron.")
        val sender = Envelope.sender(raw) ?: return error("Permintaan tidak lengkap.")
        val peers = settings.peers()
        if (peers.none { it.device == sender }) return error("Perangkat ini sudah dicabut dari grup sinkron. Pasangkan ulang.", code = "revoked")
        val body = try {
            Envelope.open(secret, group, raw)
        } catch (e: SyncException) {
            return error(e.message ?: "Pesan tidak valid.")
        }
        val op = body.text("op")
        contacts[sender] = nowMillis()
        // "Terakhir sinkron" disimpan saat benar-benar bertukar data, bukan tiap menunggu (hemat tulis).
        if (op != "wait" || (peers.first { it.device == sender }.lastSeen ?: 0) < nowMillis() - 5 * 60_000L) {
            settings.savePeers(peers.map { if (it.device == sender) SyncPeer(it.device, it.name, nowMillis()) else it })
        }
        val reply = try {
            when (op) {
                "hello" -> buildJsonObject { put("name", deviceName()); put("seq", store.seq()); put("time", nowMillis()) }
                // Long-poll: dijawab begitu ada perubahan setelah [after], atau setelah WAIT_MS tanpa perubahan.
                "wait" -> {
                    val after = body["after"]?.jsonPrimitive?.longOrNull ?: -1
                    val until = nowMillis() + WAIT_MS
                    var seq = store.seq()
                    while (seq <= after && nowMillis() < until) {
                        delay(1_000)
                        seq = store.seq()
                        contacts[sender] = nowMillis()
                    }
                    buildJsonObject { put("seq", seq) }
                }
                "push" -> {
                    val result = store.apply(ChangeSet.fromJson(body.getValue("changes").jsonObject))
                    if (result.applied > 0) onChanged?.invoke(result)
                    buildJsonObject { put("applied", result.applied); put("problems", JsonArray(result.problems.map(::JsonPrimitive))) }
                }
                "need" -> need(body.getValue("files").jsonObject)
                "put" -> {
                    files.write(safePath(body.text("path")), decode64(body.text("data") ?: ""))
                    buildJsonObject { put("ok", true) }
                }
                "pull" -> {
                    val set = store.changes(after = body["after"]?.jsonPrimitive?.long ?: -1)
                    buildJsonObject {
                        put("changes", set.toJson())
                        put("hashes", buildJsonObject { set.files().forEach { path -> files.read(path)?.let { put(path, sha(it)) } } })
                    }
                }
                "get" -> buildJsonObject { files.read(safePath(body.text("path")))?.let { put("data", encode64(it)) } }
                else -> return error("Perintah sinkron tidak dikenal.")
            }
        } catch (e: Exception) {
            return error(e.message ?: e.toString())
        }
        return Envelope.seal(secret, group, "hub", reply)
    }

    /** Berkas yang akan dikirim pengikut: yang belum ada dikirim ke path yang sama; yang berbeda isi ke path lain. */
    private fun need(wanted: JsonObject): JsonObject {
        val send = mutableListOf<String>()
        val rename = mutableMapOf<String, String>()
        for ((path, value) in wanted) {
            val sha = value.jsonPrimitive.content
            val local = files.read(safePath(path))
            when {
                local == null -> send += path
                sha(local) == sha -> Unit
                else -> {
                    val alt = altPath(path, sha)
                    rename[path] = alt
                    if (files.read(alt)?.let(::sha) != sha) send += alt
                }
            }
        }
        return buildJsonObject {
            put("send", JsonArray(send.map(::JsonPrimitive)))
            put("rename", JsonObject(rename.mapValues { JsonPrimitive(it.value) }))
        }
    }

    private fun pair(request: JsonObject): String {
        if (settings.role != SyncRole.Hub) return error("Perangkat ini bukan perangkat utama sinkron.")
        val device = request.text("d") ?: return error("Permintaan tidak lengkap.")
        val name = request.text("name")?.take(60) ?: "Perangkat"
        val salt = decode64(request.text("salt") ?: "")
        val nonce = decode64(request.text("n") ?: "")
        val byQr = request.text("mode") == "qr"
        val key = if (byQr) {
            val token = scanned[device]?.takeIf { it.second > nowMillis() }?.first
                ?: return error("Pindai QR di layar perangkat ini dari perangkat utama.", code = "waiting")
            QrPairing.key(token, salt)
        } else {
            val code = pairing
            if (code == null || nowMillis() > pairingUntil) return error("Pemasangan belum dibuka di perangkat utama. Buka Pengaturan › Sinkron perangkat di sana.")
            PairingCode.key(code, salt)
        }
        val proof = SyncCrypto.hmacSha256(key, "pair|$device|".encodeToByteArray() + nonce)
        if (!SyncCrypto.same(proof, decode64(request.text("proof") ?: ""))) {
            if (byQr) {
                scanned.remove(device)
                return error("QR tidak cocok. Tampilkan QR baru lalu pindai lagi.")
            }
            if (++pairingFailures >= 5) pairing = null
            return error("Kode pemasangan salah.")
        }
        scanned.remove(device)
        val group = settings.group ?: return error("Perangkat ini bukan perangkat utama sinkron.")
        val secret = settings.secret ?: return error("Perangkat ini bukan perangkat utama sinkron.")
        settings.savePeers(settings.peers().filterNot { it.device == device } + SyncPeer(device, name, nowMillis()))
        contacts[device] = nowMillis()
        pairing = null
        return Envelope.seal(key, "pair", "hub", buildJsonObject { put("group", group); put("secret", encode64(secret)); put("name", deviceName()) })
    }

    private fun error(message: String, code: String = "error") = buildJsonObject { put("error", message); put("code", code) }.toString()

    companion object {
        /** Lama perangkat utama menahan permintaan "tunggu perubahan". */
        const val WAIT_MS = 25_000L
    }
}

/** Hasil satu putaran sinkron pengikut. */
class SyncReport(
    val sent: Int,
    val received: Int,
    val files: Int,
    val clockSkewMs: Long,
    val problems: List<String>,
    val changedClips: Set<Long> = emptySet(),
)

/**
 * Sisi pengikut: memasangkan diri ke perangkat utama dan menjalankan satu putaran sinkron (kirim yang belum terkirim,
 * lalu ambil perubahan sejak kursor). [post] mengirim satu permintaan ke `http://alamat/clipmi-sync` dan mengembalikan
 * isi balasan.
 */
class SyncFollower(
    private val store: SyncStore,
    private val files: SyncFiles,
    private val settings: SyncSettings,
    /** Kirim [body] ke `http://address/clipmi-sync`, batas waktu [timeoutSeconds], dan kembalikan isi balasan. */
    private val post: suspend (address: String, body: String, timeoutSeconds: Int) -> String,
) {
    private var qrToken: ByteArray? = null

    /** Memasangkan ke perangkat utama di [address] (host:port) dengan [code]; berhasil = perangkat ini jadi pengikut. */
    suspend fun pair(address: String, code: String, deviceName: String) {
        val salt = SyncCrypto.randomBytes(16)
        if (!requestPair(address, deviceName, salt, PairingCode.key(code, salt), mode = null)) {
            throw SyncException("Pemasangan belum dibuka di perangkat utama.")
        }
    }

    /** Isi QR baru untuk dipindai perangkat utama (token sekali pakai). */
    fun startQr(): String {
        val token = SyncCrypto.randomBytes(16)
        qrToken = token
        return QrPairing.text(settings.device, token)
    }

    /**
     * Mencoba tersambung ke perangkat utama di [address] dengan QR dari [startQr]. false = QR belum dipindai di sana
     * (coba lagi sebentar lagi); true = terpasang.
     */
    suspend fun pairWithQr(address: String, deviceName: String): Boolean {
        val token = qrToken ?: throw SyncException("Tampilkan QR dulu.")
        val salt = SyncCrypto.randomBytes(16)
        return requestPair(address, deviceName, salt, QrPairing.key(token, salt), mode = "qr").also { if (it) qrToken = null }
    }

    /** Perangkat utama ClipMI di [address], atau null bila tidak ada yang menjawab sebagai perangkat utama. */
    suspend fun probe(address: String): FoundHub? = runCatching {
        val reply = Json.parseToJsonElement(post(address, DISCOVER, PROBE_SECONDS)).jsonObject
        if (reply.text("clipmi") != "hub") null else FoundHub(address, reply.text("name") ?: address, reply.text("group"))
    }.getOrNull()

    private suspend fun requestPair(address: String, deviceName: String, salt: ByteArray, key: ByteArray, mode: String?): Boolean {
        val nonce = SyncCrypto.randomBytes(12)
        val device = settings.device
        val request = buildJsonObject {
            put("pair", buildJsonObject {
                put("d", device); put("name", deviceName); put("salt", encode64(salt)); put("n", encode64(nonce))
                mode?.let { put("mode", it) }
                put("proof", encode64(SyncCrypto.hmacSha256(key, "pair|$device|".encodeToByteArray() + nonce)))
            })
        }
        val reply = Json.parseToJsonElement(post(address, request.toString(), HELLO_SECONDS * 2)).jsonObject
        if (reply.text("code") == "waiting") return false
        reply.text("error")?.let { throw SyncException(it) }
        val body = Envelope.open(key, "pair", reply)
        settings.becomeFollower(body.text("group")!!, decode64(body.text("secret")!!), address, body.text("name") ?: "Perangkat utama")
        // Semua data di sini dikirim pada sinkron pertama (digabung dengan data perangkat utama).
        store.setMeta(CURSOR, null)
        return true
    }

    /** Satu putaran sinkron; [progress] menerima langkah yang sedang berjalan. */
    suspend fun sync(progress: (String) -> Unit = {}): SyncReport {
        val address = settings.hubAddress ?: throw SyncException("Alamat perangkat utama belum diisi.")
        try {
            val report = run(address, progress)
            settings.recordSync(nowMillis(), null)
            return report
        } catch (e: CancellationException) {
            // Dibatalkan (aplikasi ditutup/peran berubah): bukan galat sinkron.
            throw e
        } catch (e: Exception) {
            settings.recordSync(null, e.message ?: e.toString())
            throw e
        }
    }

    /**
     * Menunggu perubahan di perangkat utama setelah kursor (long-poll, paling lama ±25 detik). Mengembalikan true bila
     * ada perubahan yang perlu diambil.
     */
    suspend fun waitForChange(): Boolean {
        val address = settings.hubAddress ?: throw SyncException("Alamat perangkat utama belum diisi.")
        val cursor = store.meta(CURSOR)?.toLongOrNull() ?: -1
        val reply = call(address, buildJsonObject { put("op", "wait"); put("after", cursor) }, (SyncHub.WAIT_MS / 1000).toInt() + 15)
        return (reply["seq"]?.jsonPrimitive?.longOrNull ?: cursor) > cursor
    }

    private suspend fun run(address: String, progress: (String) -> Unit): SyncReport {
        progress("Menghubungi perangkat utama…")
        val hello = call(address, buildJsonObject { put("op", "hello") }, HELLO_SECONDS)
        val skew = (hello["time"]?.jsonPrimitive?.longOrNull ?: nowMillis()) - nowMillis()
        val hubSeq = hello["seq"]?.jsonPrimitive?.longOrNull ?: 0
        var cursor = store.meta(CURSOR)?.toLongOrNull() ?: -1
        // Perangkat utama dipulihkan dari cadangan/diganti: ambil semuanya lagi.
        if (cursor > hubSeq) cursor = -1
        var fileCount = 0
        val problems = mutableListOf<String>()

        // 1. Kirim perubahan di sini yang belum terkirim (berkasnya dulu).
        val outgoing = store.changes(dirtyOnly = true)
        if (!outgoing.isEmpty) {
            progress("Mengirim ${outgoing.size} perubahan…")
            val hashes = outgoing.files().mapNotNull { path -> files.read(path)?.let { path to sha(it) } }.toMap()
            var renames = emptyMap<String, String>()
            if (hashes.isNotEmpty()) {
                val plan = call(address, buildJsonObject { put("op", "need"); put("files", JsonObject(hashes.mapValues { JsonPrimitive(it.value) })) }, DATA_SECONDS)
                renames = plan["rename"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.content }
                val byTarget = hashes.keys.associateBy { renames[it] ?: it }
                val toSend = plan["send"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
                for ((i, target) in toSend.withIndex()) {
                    val data = byTarget[target]?.let(files::read) ?: continue
                    progress("Mengirim berkas ${i + 1} dari ${toSend.size}…")
                    call(address, buildJsonObject { put("op", "put"); put("path", target); put("data", encode64(data)) }, DATA_SECONDS)
                    fileCount++
                }
            }
            progress("Mengirim ${outgoing.size} perubahan…")
            val reply = call(address, buildJsonObject { put("op", "push"); put("changes", outgoing.withFiles(renames).toJson()) }, DATA_SECONDS)
            problems += reply["problems"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
            store.markSent(outgoing)
        }

        // 2. Ambil perubahan perangkat utama sejak kursor.
        progress("Mengambil perubahan…")
        val pulled = call(address, buildJsonObject { put("op", "pull"); put("after", cursor) }, DATA_SECONDS)
        val incoming = ChangeSet.fromJson(pulled.getValue("changes").jsonObject)
        val renames = mutableMapOf<String, String>()
        val hashList = pulled["hashes"]?.jsonObject.orEmpty().entries.toList()
        for ((index, entry) in hashList.withIndex()) {
            val (rawPath, value) = entry
            val path = safePath(rawPath)
            val sha = value.jsonPrimitive.content
            val local = files.read(path)
            if (local != null && sha(local) == sha) continue
            val target = if (local == null) path else altPath(path, sha)
            if (target != path) renames[path] = target
            if (files.read(target)?.let(::sha) == sha) continue
            progress("Mengunduh berkas ${index + 1} dari ${hashList.size}…")
            val data = call(address, buildJsonObject { put("op", "get"); put("path", path) }, DATA_SECONDS)["data"]?.jsonPrimitive?.contentOrNull ?: continue
            files.write(target, decode64(data))
            fileCount++
        }
        if (!incoming.isEmpty) progress("Menyimpan ${incoming.size} perubahan…")
        val result = store.apply(incoming.withFiles(renames))
        problems += result.problems
        store.setMeta(CURSOR, incoming.seq.toString())
        return SyncReport(outgoing.size, result.applied, fileCount, skew, problems, result.changedClips)
    }

    private suspend fun call(address: String, body: JsonObject, timeoutSeconds: Int): JsonObject {
        val secret = settings.secret ?: throw SyncException("Perangkat ini belum dipasangkan.")
        val group = settings.group ?: throw SyncException("Perangkat ini belum dipasangkan.")
        val raw = Json.parseToJsonElement(post(address, Envelope.seal(secret, group, settings.device, body), timeoutSeconds)).jsonObject
        raw.text("error")?.let { throw SyncException(it) }
        return Envelope.open(secret, group, raw)
    }

    companion object {
        const val CURSOR = "follower_cursor"
        private const val DISCOVER = "{\"discover\":1}"
        const val PROBE_SECONDS = 3

        /** "Halo" cepat: perangkat utama yang tidak menjawab (layar mati, ClipMI tertutup) diketahui dalam beberapa detik. */
        const val HELLO_SECONDS = 8

        /** Kirim/ambil data dan berkas. */
        const val DATA_SECONDS = 180
    }
}

/** Kolom berkas di [ChangeSet] diganti sesuai [renames] (berkas berbeda isi disimpan di path lain). */
internal fun ChangeSet.withFiles(renames: Map<String, String>): ChangeSet {
    if (renames.isEmpty()) return this
    return ChangeSet(
        rows.map { row ->
            val files = SyncSchema.table(row.table)?.files.orEmpty()
            if (files.isEmpty()) row else SyncRow(row.table, row.uid, row.changedAt, row.values.mapValues { (column, value) ->
                val path = (value as? JsonPrimitive)?.contentOrNull
                if (column in files && path != null && path in renames) JsonPrimitive(renames.getValue(path)) else value
            })
        },
        transcripts, deletions, seq,
    )
}

/** Path berkas berbeda isi: `sync/<12 hex sha>/<nama>`. */
internal fun altPath(path: String, sha: String) = "sync/${sha.take(12)}/${path.substringAfterLast('/')}"

/** Path dari pesan: relatif, tanpa `..` (berkas hanya di folder kerja aplikasi). */
internal fun safePath(path: String?): String {
    val p = path?.replace('\\', '/')?.trimStart('/') ?: throw SyncException("Path berkas kosong.")
    if (p.split('/').any { it == ".." || it.isEmpty() }) throw SyncException("Path berkas tidak valid.")
    return p
}

internal fun sha(bytes: ByteArray) = SyncCrypto.hex(SyncCrypto.sha256(bytes))

@OptIn(ExperimentalEncodingApi::class)
internal fun encode64(bytes: ByteArray) = Base64.encode(bytes)

@OptIn(ExperimentalEncodingApi::class)
internal fun decode64(text: String): ByteArray = runCatching { Base64.decode(text) }.getOrElse { throw SyncException("Data sinkron rusak.") }

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
