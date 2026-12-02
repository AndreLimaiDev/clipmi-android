package id.clipmi.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import id.clipmi.android.data.sync.DeviceSyncService
import id.clipmi.android.data.sync.SyncException
import id.clipmi.android.data.sync.SyncFiles
import id.clipmi.android.data.sync.SyncPrefs
import id.clipmi.android.data.sync.SyncUnreachable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Sinkron perangkat di iPhone/iPad dan desktop (lihat [DeviceSyncService]). iPhone/iPad bisa menjadi perangkat utama
 * (server Network.framework + pemindai QR AVFoundation di Swift); desktop selalu pengikut. Pengaturan dan kunci grup
 * disimpan di penyimpanan rahasia sistem (tidak ikut cadangan).
 */
class DeviceSync(
    repo: Repository,
    private val engine: MediaEngine,
    private val scheduler: IosScheduler,
    scope: CoroutineScope,
) : DeviceSyncService(repo.db, prefsOf(engine), filesOf(repo), scope) {
    override val deviceName: String = syncDeviceName()
    override val canHost: Boolean = canHostSync

    override suspend fun post(address: String, body: String, timeoutSeconds: Int): String {
        val result = engine.http("POST", "http://$address/clipmi-sync", mapOf("Content-Type" to "application/json"), body, timeoutSeconds)
        if (result.error != null || result.status == 0) {
            throw SyncUnreachable("Perangkat utama tidak menjawab di $address.")
        }
        if (result.status != 200) {
            val message = runCatching { Json.parseToJsonElement(result.body).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
            throw SyncException(message ?: "Perangkat utama menolak permintaan (HTTP ${result.status}).")
        }
        return result.body
    }

    override fun localIpv4(): List<String> = localIpv4Addresses()

    private val handler = object : SyncServerHandler {
        override fun handle(body: String, reply: SyncReply) {
            scope.launch { reply.send(runCatching { this@DeviceSync.handle(body) }.getOrElse { """{"error":"${it.message?.replace("\"", "'")}"}""" }) }
        }
    }

    override fun startServer() {
        if (canHost) engine.startSyncServer(PORT, handler)
    }

    override fun stopServer() = engine.stopSyncServer()

    // Jadwal dari perangkat lain: pengingat di perangkat ini dipasang ulang.
    override suspend fun onDataReceived() = scheduler.armReminders()

    companion object {
        private fun prefsOf(engine: MediaEngine) = object : SyncPrefs {
            override fun get(name: String): String? = engine.secretGet(name)
            override fun put(name: String, value: String) = engine.secretPut(name, value)
            override fun remove(name: String) = engine.secretRemove(name)
        }

        private fun filesOf(repo: Repository) = object : SyncFiles {
            override fun read(path: String): ByteArray? = readBytes("${repo.documents}/$path")
            override fun write(path: String, bytes: ByteArray) {
                createDirectory("${repo.documents}/${path.substringBeforeLast('/', "")}".trimEnd('/'))
                writeBytes("${repo.documents}/$path", bytes)
            }
        }
    }
}

/** Pemindai QR asli (iPhone/iPad) untuk layar Sinkron perangkat: kamera tampil di atas aplikasi sampai QR terbaca. */
@Composable
fun EngineQrScanner(engine: MediaEngine, onResult: (String) -> Unit, onClose: () -> Unit) {
    LaunchedEffect(Unit) {
        engine.scanQr(object : ResultListener {
            override fun finished(resultJson: String) {
                if (resultJson.isBlank()) onClose() else onResult(resultJson)
            }
        })
    }
    Box(Modifier.fillMaxSize())
}
