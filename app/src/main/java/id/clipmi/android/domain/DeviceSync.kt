package id.clipmi.android.domain

import android.content.Context
import android.os.Build
import android.util.Log
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.sync.SyncException
import id.clipmi.android.data.sync.SyncFiles
import id.clipmi.android.data.sync.SyncHub
import id.clipmi.android.data.sync.SyncPrefs
import id.clipmi.android.data.sync.SyncReport
import id.clipmi.android.data.sync.SyncRole
import id.clipmi.android.data.sync.SyncSettings
import id.clipmi.android.data.sync.SyncStore
import id.clipmi.android.ui.sync.DeviceSyncController
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Sinkron perangkat di Android: HP ini menjadi perangkat utama (server HTTP kecil di port [PORT] yang menjawab lewat
 * [SyncHub]). Server berjalan selama proses ClipMI hidup dan peran = perangkat utama. Pengikut di Android belum ada
 * (desktop dan iPhone bisa ikut HP ini).
 */
class DeviceSync(context: Context, db: AppDatabase, private val workspace: Workspace, private val onRemoteChange: () -> Unit) : DeviceSyncController {
    private val prefs = context.getSharedPreferences("device_sync", Context.MODE_PRIVATE)
    private val store = SyncStore(db)

    override val settings = SyncSettings(object : SyncPrefs {
        override fun get(name: String): String? = prefs.getString(name, null)
        override fun put(name: String, value: String) = prefs.edit().putString(name, value).apply()
        override fun remove(name: String) = prefs.edit().remove(name).apply()
    })

    private val files = object : SyncFiles {
        override fun read(path: String): ByteArray? = File(workspace.root, path).takeIf { it.isFile }?.readBytes()
        override fun write(path: String, bytes: ByteArray) {
            val file = File(workspace.root, path)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".part")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private val deviceName = listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL).distinct().joinToString(" ")
    private val hub = SyncHub(store, files, settings) { deviceName }.apply { onChanged = onRemoteChange }
    private var server: ServerSocket? = null
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "clipmi-sync").apply { isDaemon = true } }

    override val canHost = true
    override val canFollow = false

    /** Menjalankan server bila peran = perangkat utama (dipanggil saat aplikasi dibuka dan setelah peran berubah). */
    @Synchronized
    fun start() {
        if (settings.role != SyncRole.Hub || server != null) return
        val socket = (PORT until PORT + 10).firstNotNullOfOrNull { port -> runCatching { ServerSocket(port) }.getOrNull() } ?: run {
            Log.w(TAG, "Port sinkron $PORT–${PORT + 9} terpakai")
            return
        }
        server = socket
        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                // Satu permintaan sekali jalan: penerapan perubahan memakai satu transaksi database.
                worker.execute { serve(client) }
            }
        }, "clipmi-sync-accept").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun serve(client: Socket) = client.use { socket ->
        runCatching {
            socket.soTimeout = 60_000
            val input = BufferedInputStream(socket.getInputStream())
            val head = readHead(input) ?: return@runCatching
            val requestLine = head.lineSequence().first()
            val length = head.lineSequence().drop(1).firstOrNull { it.startsWith("content-length:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
            val (status, body) = when {
                !requestLine.startsWith("POST /clipmi-sync") -> 404 to """{"error":"Bukan alamat sinkron ClipMI."}"""
                length !in 1..MAX_BODY -> 413 to """{"error":"Permintaan terlalu besar."}"""
                else -> {
                    val bytes = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val n = input.read(bytes, read, length - read)
                        if (n < 0) break
                        read += n
                    }
                    200 to runBlocking { hub.handle(bytes.decodeToString()) }
                }
            }
            val payload = body.toByteArray()
            val out = socket.getOutputStream()
            out.write(
                ("HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.write(payload)
            out.flush()
        }.onFailure { Log.w(TAG, "Permintaan sinkron gagal", it) }
    }

    /** Baris permintaan dan header sampai baris kosong (maks 16 KB). */
    private fun readHead(input: BufferedInputStream): String? {
        val buffer = StringBuilder()
        while (buffer.length < 16_384) {
            val b = input.read()
            if (b < 0) return null
            buffer.append(b.toChar())
            if (buffer.endsWith("\r\n\r\n")) return buffer.toString()
        }
        return null
    }

    override fun hubAddresses(): List<String> {
        val port = server?.localPort ?: PORT
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }.map { "${it.hostAddress}:$port" }.distinct()
        }.getOrDefault(emptyList())
    }

    override fun becomeHub() {
        settings.becomeHub()
        stop()
        start()
    }

    override fun startPairing(): String {
        start()
        return hub.startPairing()
    }

    override fun stopPairing() = hub.stopPairing()

    override fun acceptQr(text: String): String? {
        start()
        return hub.acceptQr(text)
    }

    override suspend fun pair(address: String, code: String) = throw SyncException("HP Android belum bisa ikut perangkat lain.")

    override suspend fun syncNow(): SyncReport = throw SyncException("HP Android belum bisa ikut perangkat lain.")

    override fun leave() {
        settings.leave()
        stop()
    }

    companion object {
        const val PORT = 47800
        private const val MAX_BODY = 200 * 1024 * 1024
        private const val TAG = "DeviceSync"
    }
}
