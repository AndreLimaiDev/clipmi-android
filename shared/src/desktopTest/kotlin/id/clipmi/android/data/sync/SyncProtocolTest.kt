package id.clipmi.android.data.sync

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.BumperEntity
import id.clipmi.android.data.ClipEntity
import id.clipmi.android.data.DefaultStyles
import id.clipmi.android.data.ProjectEntity
import id.clipmi.android.data.nowMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.ChaCha20ParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SyncProtocolTest {
    @Test
    fun cryptoMatchesJava() {
        val random = Random(7)
        for (size in listOf(0, 1, 55, 56, 63, 64, 65, 200, 5000)) {
            val data = random.nextBytes(size)
            assertContentEquals(MessageDigest.getInstance("SHA-256").digest(data), SyncCrypto.sha256(data), "sha256 $size")
            val key = random.nextBytes(if (size % 2 == 0) 32 else 100)
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
            assertContentEquals(mac, SyncCrypto.hmacSha256(key, data), "hmac $size")
            val chachaKey = random.nextBytes(32)
            val nonce = random.nextBytes(12)
            val cipher = Cipher.getInstance("ChaCha20").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(chachaKey, "ChaCha20"), ChaCha20ParameterSpec(nonce, 1)) }
            assertContentEquals(cipher.doFinal(data), SyncCrypto.chacha20(chachaKey, nonce, data), "chacha20 $size")
        }
        val salt = random.nextBytes(16)
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec("ABCD2345".toCharArray(), salt, 1000, 256)).encoded
        assertContentEquals(expected, SyncCrypto.pbkdf2("ABCD2345".encodeToByteArray(), salt, 1000))
        assertEquals(20, SyncCrypto.randomBytes(20).size)
        assertNotEquals(SyncCrypto.hex(SyncCrypto.randomBytes(16)), SyncCrypto.hex(SyncCrypto.randomBytes(16)))
    }

    // --- dua perangkat lewat "jaringan" di memori -----------------------------------------------------------------

    private val opened = mutableListOf<AppDatabase>()

    @AfterTest
    fun close() = opened.forEach { it.close() }

    private class Device(val db: AppDatabase, val store: SyncStore, val files: MutableMap<String, ByteArray>, val settings: SyncSettings) {
        val fileStore = object : SyncFiles {
            override fun read(path: String) = files[path]
            override fun write(path: String, bytes: ByteArray) { files[path] = bytes }
        }
    }

    private fun device(): Device {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onCreate(connection: SQLiteConnection) {
                    val now = nowMillis()
                    DefaultStyles.captionStyles(now).forEach { connection.execSQL(DefaultStyles.insertSql("caption_styles", it)) }
                    DefaultStyles.frameStyles(now).forEach { connection.execSQL(DefaultStyles.insertSql("frame_styles", it)) }
                }

                override fun onOpen(connection: SQLiteConnection) = SyncSchema.ensure(connection)
            })
            .build()
        opened += db
        val prefs = mutableMapOf<String, String>()
        val settings = SyncSettings(object : SyncPrefs {
            override fun get(name: String) = prefs[name]
            override fun put(name: String, value: String) { prefs[name] = value }
            override fun remove(name: String) { prefs.remove(name) }
        })
        return Device(db, SyncStore(db), mutableMapOf(), settings)
    }

    @Test
    fun pairThenSyncBothWaysWithFiles(): Unit = runBlocking {
        val phone = device()
        val laptop = device()
        phone.settings.becomeHub()
        val hub = SyncHub(phone.store, phone.fileStore, phone.settings) { "HP Andre" }
        val network: suspend (String, String, Int) -> String = { address, body, _ ->
            assertEquals("192.168.43.1:47800", address)
            hub.handle(body)
        }
        val follower = SyncFollower(laptop.store, laptop.fileStore, laptop.settings, network)

        // Kode salah ditolak; kode benar (huruf kecil, tanda hubung) diterima.
        val code = hub.startPairing()
        assertFailsWith<SyncException> { follower.pair("192.168.43.1:47800", "AAAA-AAAA", "Laptop") }
        follower.pair("192.168.43.1:47800", PairingCode.format(code).lowercase(), "Laptop")
        assertEquals(SyncRole.Follower, laptop.settings.role)
        assertEquals("HP Andre", laptop.settings.hubName)
        assertEquals(listOf("Laptop"), phone.settings.peers().map { it.name })
        // Kode sekali pakai.
        assertFailsWith<SyncException> { SyncFollower(device().store, laptop.fileStore, device().settings, network).pair("192.168.43.1:47800", code, "Lain") }

        // Data di HP: project dengan bumper (berkas video) dan klip.
        phone.files["bumpers/intro.mp4"] = byteArrayOf(1, 2, 3)
        val bumper = phone.db.bumpers().insert(BumperEntity(kind = "intro", name = "Intro", path = "bumpers/intro.mp4", duration = 3.0))
        val project = phone.db.projects().insert(ProjectEntity(title = "Kajian Ikhlas", sourceType = "youtube", introId = bumper))
        phone.db.clips().insert(ClipEntity(projectId = project, title = "Ikhlas", startTime = 1.0, endTime = 50.0, introId = bumper))
        // Data di laptop sebelum dipasangkan: ikut digabung; berkas sampul dengan path yang bentrok isinya.
        laptop.files["bumpers/intro.mp4"] = byteArrayOf(9, 9)
        val laptopProject = laptop.db.projects().insert(ProjectEntity(title = "Project laptop", sourceType = "local"))
        laptop.files["covers/a.jpg"] = byteArrayOf(5)
        laptop.db.clips().insert(ClipEntity(projectId = laptopProject, title = "Klip laptop", startTime = 0.0, endTime = 30.0, coverPath = "covers/a.jpg"))

        val report = follower.sync()
        assertTrue(report.problems.isEmpty(), report.problems.toString())
        assertEquals(setOf("Kajian Ikhlas", "Project laptop"), phone.db.projects().all().map { it.title }.toSet())
        assertEquals(setOf("Kajian Ikhlas", "Project laptop"), laptop.db.projects().all().map { it.title }.toSet())
        assertContentEquals(byteArrayOf(5), phone.files["covers/a.jpg"])
        // Bumper HP disimpan di path lain di laptop karena path yang sama berisi berkas lain.
        val laptopBumper = laptop.db.bumpers().all().single { it.name == "Intro" }
        assertTrue(laptopBumper.path.startsWith("sync/"), laptopBumper.path)
        assertContentEquals(byteArrayOf(1, 2, 3), laptop.files[laptopBumper.path])
        assertContentEquals(byteArrayOf(9, 9), laptop.files["bumpers/intro.mp4"])
        val laptopClip = laptop.db.clips().forProject(laptop.db.projects().all().single { it.title == "Kajian Ikhlas" }.id).single()
        assertEquals(laptopBumper.id, laptopClip.introId)

        // Putaran berikutnya tanpa perubahan: tidak ada yang dikirim.
        val again = follower.sync()
        assertEquals(0, again.sent)
        assertEquals(0, again.received)

        // Pengikut yang dicabut ditolak.
        phone.settings.removePeer(laptop.settings.device)
        assertFailsWith<SyncException> { follower.sync() }
        assertTrue(laptop.settings.lastError!!.contains("dicabut"))
    }

    @Test
    fun wrongGroupKeyIsRejected(): Unit = runBlocking {
        val phone = device()
        phone.settings.becomeHub()
        val hub = SyncHub(phone.store, phone.fileStore, phone.settings) { "HP" }
        val laptop = device()
        val follower = SyncFollower(laptop.store, laptop.fileStore, laptop.settings) { _, body, _ -> hub.handle(body) }
        follower.pair("h:1", hub.startPairing(), "Laptop")
        // HP membuat grup baru (mis. jadi perangkat utama lagi): kunci lama tidak berlaku.
        phone.settings.becomeHub()
        assertFailsWith<SyncException> { follower.sync() }
    }

    @Test
    fun pairByScanningFollowerQr(): Unit = runBlocking {
        val phone = device()
        phone.settings.becomeHub()
        val hub = SyncHub(phone.store, phone.fileStore, phone.settings) { "HP Andre" }
        val laptop = device()
        val follower = SyncFollower(laptop.store, laptop.fileStore, laptop.settings) { _, body, _ -> hub.handle(body) }

        // Penemuan: perangkat utama menjawab dengan nama dan grupnya.
        val found = follower.probe("192.168.1.5:47800")!!
        assertEquals("HP Andre", found.name)
        assertEquals(phone.settings.group, found.group)

        val qr = follower.startQr()
        // Sebelum dipindai: menunggu, belum terpasang.
        assertEquals(false, follower.pairWithQr(found.address, "Laptop"))
        assertEquals(SyncRole.Standalone, laptop.settings.role)
        // QR lain (bukan ClipMI, atau token berbeda) ditolak.
        assertTrue(hub.acceptQr("https://example.com") != null)
        // HP memindai QR laptop, lalu percobaan berikutnya berhasil.
        assertEquals(null, hub.acceptQr(qr))
        assertEquals(true, follower.pairWithQr(found.address, "Laptop"))
        assertEquals(SyncRole.Follower, laptop.settings.role)
        assertEquals(listOf("Laptop"), phone.settings.peers().map { it.name })
        assertEquals(0, follower.sync().problems.size)

        // QR sekali pakai: perangkat lain yang menyalin isi QR tidak bisa memakainya lagi.
        val other = device()
        val thief = SyncFollower(other.store, other.fileStore, other.settings) { _, body, _ -> hub.handle(body) }
        thief.startQr()
        assertEquals(false, thief.pairWithQr(found.address, "Penyusup"))
        assertEquals(listOf("Laptop"), phone.settings.peers().map { it.name })
    }

    @Test
    fun qrTextRoundTrip() {
        val token = SyncCrypto.randomBytes(16)
        val (device, parsed) = QrPairing.parse(QrPairing.text("abc123", token))!!
        assertEquals("abc123", device)
        assertContentEquals(token, parsed)
        assertEquals(null, QrPairing.parse("CLIPMI-SYNC:1:abc:zz"))
    }
}
