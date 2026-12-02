package id.clipmi.android.data.sync

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.ClipEntity
import id.clipmi.android.data.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Uji manual terhadap perangkat utama sungguhan (HP Android), dilewati kecuali diminta:
 * `CLIPMI_SYNC_LIVE=127.0.0.1:47800 CLIPMI_SYNC_CODE=ABCD-EFGH` (mis. lewat `adb forward tcp:47800 tcp:47800`).
 * Pengikutnya database sementara di memori, jadi data ClipMI di PC ini tidak tersentuh.
 */
class SyncLiveTest {
    @Test
    fun pairAndSyncWithRealHub(): Unit = runBlocking {
        val address = System.getenv("CLIPMI_SYNC_LIVE") ?: return@runBlocking
        val code = System.getenv("CLIPMI_SYNC_CODE") ?: return@runBlocking
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(connection: SQLiteConnection) = SyncSchema.ensure(connection)
            })
            .build()
        val prefs = mutableMapOf<String, String>()
        val settings = SyncSettings(object : SyncPrefs {
            override fun get(name: String) = prefs[name]
            override fun put(name: String, value: String) { prefs[name] = value }
            override fun remove(name: String) { prefs.remove(name) }
        })
        val files = mutableMapOf<String, ByteArray>()
        val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
        val follower = SyncFollower(SyncStore(db), object : SyncFiles {
            override fun read(path: String) = files[path]
            override fun write(path: String, bytes: ByteArray) { files[path] = bytes }
        }, settings) { host, body, _ ->
            val request = HttpRequest.newBuilder(URI("http://$host/clipmi-sync")).timeout(Duration.ofMinutes(3))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build()
            http.send(request, HttpResponse.BodyHandlers.ofString()).body()
        }

        val project = db.projects().insert(ProjectEntity(title = "Uji sinkron dari laptop", sourceType = "local"))
        val clip = db.clips().insert(ClipEntity(projectId = project, title = "Klip uji laptop", startTime = 0.0, endTime = 20.0))

        var started = System.currentTimeMillis()
        follower.pair(address, code, "Laptop uji (PC)")
        println("Pasang: ${System.currentTimeMillis() - started} ms, perangkat utama = ${settings.hubName}")

        started = System.currentTimeMillis()
        val first = follower.sync()
        println("Sinkron 1: ${System.currentTimeMillis() - started} ms, terkirim ${first.sent}, diterima ${first.received}, berkas ${first.files}, selisih jam ${first.clockSkewMs} ms, masalah ${first.problems}")
        val projects = db.projects().all()
        for (p in projects) println("Project di pengikut: ${p.title} (${db.clips().forProject(p.id).size} klip, ${db.segments().forProject(p.id).size} segmen, video ${p.videoStatus})")
        println("Berkas diterima: ${files.keys}")
        assertTrue(projects.size > 1)

        db.clips().update(db.clips().find(clip)!!.copy(title = "Klip uji laptop (diedit)"))
        val second = follower.sync()
        println("Sinkron 2: terkirim ${second.sent}, diterima ${second.received}")
        val third = follower.sync()
        println("Sinkron 3: terkirim ${third.sent}, diterima ${third.received}")
        db.close()
    }
}
