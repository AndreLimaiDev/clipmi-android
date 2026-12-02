package id.clipmi.android.domain

import android.content.Context
import android.os.Build
import android.util.Log
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.sync.DeviceSyncService
import id.clipmi.android.data.sync.SyncException
import id.clipmi.android.data.sync.SyncFiles
import id.clipmi.android.data.sync.SyncPrefs
import id.clipmi.android.data.sync.SyncUnreachable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Sinkron perangkat di Android ([DeviceSyncService]): perangkat utama (server HTTP kecil di port 47800, satu utas per
 * permintaan karena pengikut menahan permintaan "tunggu perubahan") atau pengikut (klien HTTP lewat soket biasa, jadi
 * tidak terkena larangan cleartext Android). Berjalan di lingkup aplikasi selama proses ClipMI hidup.
 */
class DeviceSync(context: Context, db: AppDatabase, workspace: Workspace, private val onRemoteChange: suspend () -> Unit) :
    DeviceSyncService(db, prefsOf(context), filesOf(workspace), CoroutineScope(SupervisorJob() + Dispatchers.Default)) {

    override val deviceName = listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL).distinct().joinToString(" ")
    override val canHost = true

    private var server: ServerSocket? = null

    // Maksimal 16 permintaan bersamaan (pengikut yang menunggu + yang sedang sinkron); sisanya antre.
    private val workers = Executors.newFixedThreadPool(16) { Thread(it, "clipmi-sync").apply { isDaemon = true } }

    @Synchronized
    override fun startServer() {
        if (server != null) return
        val socket = runCatching { ServerSocket(PORT) }.getOrElse {
            Log.w(TAG, "Port sinkron $PORT terpakai", it)
            return
        }
        server = socket
        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                workers.execute { serve(client) }
            }
        }, "clipmi-sync-accept").apply { isDaemon = true }.start()
    }

    @Synchronized
    override fun stopServer() {
        runCatching { server?.close() }
        server = null
    }

    override suspend fun onDataReceived() = onRemoteChange()

    private fun serve(client: Socket) = client.use { socket ->
        runCatching {
            socket.soTimeout = 60_000
            val input = BufferedInputStream(socket.getInputStream())
            val head = readHead(input) ?: return@runCatching
            val requestLine = head.lineSequence().first()
            val length = contentLength(head)
            val (status, body) = when {
                !requestLine.startsWith("POST /clipmi-sync") -> 404 to """{"error":"Bukan alamat sinkron ClipMI."}"""
                length !in 1..MAX_BODY -> 413 to """{"error":"Permintaan terlalu besar."}"""
                else -> 200 to runBlocking { handle(readBody(input, length).decodeToString()) }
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

    /** Klien HTTP minimal (POST, satu koneksi per permintaan). */
    override suspend fun post(address: String, body: String, timeoutSeconds: Int): String = withContext(Dispatchers.IO) {
        val host = address.substringBeforeLast(':')
        val port = address.substringAfterLast(':').toIntOrNull() ?: PORT
        val socket = Socket()
        try {
            try {
                socket.connect(InetSocketAddress(host, port), minOf(timeoutSeconds, 8) * 1000)
            } catch (e: Exception) {
                throw SyncUnreachable("Perangkat utama tidak menjawab di $address.")
            }
            socket.soTimeout = timeoutSeconds * 1000
            val payload = body.toByteArray()
            val out = socket.getOutputStream()
            out.write(
                ("POST /clipmi-sync HTTP/1.1\r\nHost: $address\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\n" +
                    "Connection: close\r\n\r\n").toByteArray(),
            )
            out.write(payload)
            out.flush()
            val input = BufferedInputStream(socket.getInputStream())
            val head = try {
                readHead(input)
            } catch (e: Exception) {
                throw SyncUnreachable("Perangkat utama tidak menjawab di $address.")
            } ?: throw SyncUnreachable("Perangkat utama menutup sambungan.")
            val status = head.lineSequence().first().split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            val text = readBody(input, contentLength(head)).decodeToString()
            if (status != 200) {
                val message = runCatching { JSONObject(text).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
                throw SyncException(message ?: "Perangkat utama menolak permintaan (HTTP $status).")
            }
            text
        } finally {
            runCatching { socket.close() }
        }
    }

    override fun localIpv4(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }.mapNotNull { it.hostAddress }.distinct()
    }.getOrDefault(emptyList())

    /** Baris permintaan/status dan header sampai baris kosong (maks 16 KB). */
    private fun readHead(input: InputStream): String? {
        val buffer = StringBuilder()
        while (buffer.length < 16_384) {
            val b = input.read()
            if (b < 0) return null
            buffer.append(b.toChar())
            if (buffer.endsWith("\r\n\r\n")) return buffer.toString()
        }
        return null
    }

    private fun contentLength(head: String) = head.lineSequence().drop(1).firstOrNull { it.startsWith("content-length:", ignoreCase = true) }
        ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0

    private fun readBody(input: InputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) break
            read += n
        }
        return bytes
    }

    companion object {
        private const val MAX_BODY = 200 * 1024 * 1024
        private const val TAG = "DeviceSync"

        private fun prefsOf(context: Context): SyncPrefs {
            val prefs = context.getSharedPreferences("device_sync", Context.MODE_PRIVATE)
            return object : SyncPrefs {
                override fun get(name: String): String? = prefs.getString(name, null)
                override fun put(name: String, value: String) = prefs.edit().putString(name, value).apply()
                override fun remove(name: String) = prefs.edit().remove(name).apply()
            }
        }

        private fun filesOf(workspace: Workspace) = object : SyncFiles {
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
    }
}
