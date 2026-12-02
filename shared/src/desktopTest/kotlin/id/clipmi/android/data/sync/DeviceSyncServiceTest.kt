package id.clipmi.android.data.sync

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.ClipEntity
import id.clipmi.android.data.ProjectEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sinkron langsung: HP utama dan laptop pengikut sebagai dua layanan yang "berjaringan" di memori. */
class DeviceSyncServiceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val opened = mutableListOf<AppDatabase>()

    @AfterTest
    fun close() {
        scope.cancel()
        opened.forEach { it.close() }
    }

    private inner class Device(name: String, private val hub: () -> Device?) : DeviceSyncService(
        db(), MemoryPrefs(), MemoryFiles(), scope,
    ) {
        override val deviceName = name
        override val canHost = true
        var reachable = true
        override suspend fun post(address: String, body: String, timeoutSeconds: Int): String {
            val target = hub() ?: throw SyncUnreachable("tidak ada")
            if (!target.reachable) throw SyncUnreachable("Perangkat utama tidak terjangkau.")
            return target.handle(body)
        }
        override fun localIpv4() = listOf("192.168.1.${if (deviceName == "HP") 2 else 3}")
        override fun startServer() = Unit
        override fun stopServer() = Unit
    }

    private class MemoryPrefs : SyncPrefs {
        val map = mutableMapOf<String, String>()
        override fun get(name: String) = map[name]
        override fun put(name: String, value: String) { map[name] = value }
        override fun remove(name: String) { map.remove(name) }
    }

    private class MemoryFiles : SyncFiles {
        val map = mutableMapOf<String, ByteArray>()
        override fun read(path: String) = map[path]
        override fun write(path: String, bytes: ByteArray) { map[path] = bytes }
    }

    private fun db(): AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(object : RoomDatabase.Callback() {
            override fun onOpen(connection: SQLiteConnection) = SyncSchema.ensure(connection)
        })
        .build().also { opened += it }

    private suspend fun until(seconds: Long = 15, check: suspend () -> Boolean) = withTimeout(seconds * 1000) {
        while (!check()) delay(200)
    }

    @Test
    fun changesArriveWithinSecondsBothWays(): Unit = runBlocking {
        lateinit var phone: Device
        phone = Device("HP") { null }
        val phoneDb = opened.last()
        val laptop = Device("Laptop") { phone }
        val laptopDb = opened.last()

        phone.becomeHub()
        val qr = laptop.startQr()
        assertEquals(null, phone.acceptQr(qr))
        assertTrue(laptop.pairWithQr("192.168.1.2:47800"))
        until { laptop.syncStatus.value.connected }
        until { phone.isConnected(laptop.settings.device) }

        // Perubahan di HP tiba di laptop tanpa menekan apa pun (long-poll).
        val project = phoneDb.projects().insert(ProjectEntity(title = "Kajian Subuh", sourceType = "youtube"))
        val clip = phoneDb.clips().insert(ClipEntity(projectId = project, title = "Klip 1", startTime = 0.0, endTime = 30.0))
        val started = System.currentTimeMillis()
        until { laptopDb.projects().all().any { it.title == "Kajian Subuh" } }
        println("HP → laptop: ${System.currentTimeMillis() - started} ms")

        // Editan di laptop tiba di HP setelah jeda singkat; editor di HP mendapat kabar klip berubah.
        val events = mutableListOf<Set<Long>>()
        val collector = scope.launchCollect(events)
        val laptopClip = laptopDb.clips().forProject(laptopDb.projects().all().single().id).single()
        laptopDb.clips().update(laptopClip.copy(title = "Klip 1 (diedit di laptop)"))
        val edited = System.currentTimeMillis()
        until { phoneDb.clips().find(clip)!!.title == "Klip 1 (diedit di laptop)" }
        println("laptop → HP: ${System.currentTimeMillis() - edited} ms")
        until { events.any { clip in it } }
        collector.cancel()

        // HP tidak terjangkau: laptop tercatat tidak tersambung, lalu tersambung lagi sendiri.
        phone.reachable = false
        phoneDb.clips().update(phoneDb.clips().find(clip)!!.copy(caption = "memicu sinkron"))
        until(45) { !laptop.syncStatus.value.connected }
        phone.reachable = true
        until(70) { laptop.syncStatus.value.connected && laptopDb.clips().find(laptopClip.id)!!.caption == "memicu sinkron" }
        assertEquals(null, laptop.syncStatus.value.error)
    }

    private fun CoroutineScope.launchCollect(into: MutableList<Set<Long>>) =
        launch(Dispatchers.Default) { SyncEvents.remoteClipChanges.collect { into += it } }
}
