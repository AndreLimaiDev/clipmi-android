package id.clipmi.android.data.sync

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import id.clipmi.android.data.AppDatabase
import id.clipmi.android.data.ClipEntity
import id.clipmi.android.data.CorrectionEntryEntity
import id.clipmi.android.data.DefaultStyles
import id.clipmi.android.data.ProjectEntity
import id.clipmi.android.data.RenderStatus
import id.clipmi.android.data.ScheduleAccountEntity
import id.clipmi.android.data.ScheduleEntity
import id.clipmi.android.data.SocialAccountEntity
import id.clipmi.android.data.TranscriptSegmentEntity
import id.clipmi.android.data.VideoStatus
import id.clipmi.android.data.nowMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dua perangkat (HP utama dan desktop pengikut) sebagai dua database di memori. */
class SyncStoreTest {
    private val opened = mutableListOf<AppDatabase>()

    private fun device(): Pair<AppDatabase, SyncStore> {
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
        return db to SyncStore(db)
    }

    @AfterTest
    fun close() = opened.forEach { it.close() }

    /** Satu putaran sinkron: pengikut kirim yang belum terkirim, utama menerapkan, pengikut ambil sejak kursornya. */
    private suspend fun sync(hub: SyncStore, follower: SyncStore, cursor: Long): Long {
        val push = follower.changes(dirtyOnly = true)
        hub.apply(push)
        follower.markSent(push)
        val pull = hub.changes(after = cursor)
        follower.apply(pull)
        return pull.seq
    }

    private fun tick() = Thread.sleep(3)

    private suspend fun AppDatabase.sampleProject(): Pair<Long, Long> {
        val style = styles().captionStyles().first()
        val project = projects().insert(ProjectEntity(title = "Kajian Sabar", sourceType = "youtube", youtubeVideoId = "abc", videoPath = "projects/1/video.mp4", videoStatus = VideoStatus.Ready.value, durationSeconds = 3600.0))
        val clip = clips().insert(ClipEntity(projectId = project, title = "Sabar itu indah", startTime = 10.0, endTime = 70.5, captionStyleId = style.id, hashtags = "[\"#sabar\"]"))
        clips().insert(ClipEntity(projectId = project, title = "Klip kedua", startTime = 100.0, endTime = 150.0))
        return project to clip
    }

    @Test
    fun followerReceivesProjectWithoutSourceVideo() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (_, clipId) = phone.sampleProject()

        sync(hub, follower, -1)

        val project = desktop.projects().all().single()
        assertEquals("Kajian Sabar", project.title)
        assertEquals(VideoStatus.Deleted.value, project.videoStatus)
        assertNull(project.videoPath)
        assertNotNull(project.sourceDeletedAt)
        assertEquals(3600.0, project.durationSeconds)
        val clips = desktop.clips().forProject(project.id)
        assertEquals(listOf("Sabar itu indah", "Klip kedua"), clips.map { it.title })
        val clip = clips.first()
        assertEquals(10.0, clip.startTime)
        assertEquals(70.5, clip.endTime)
        assertEquals("[\"#sabar\"]", clip.hashtags)
        // Gaya bawaan bernama sama digabung, tidak dobel.
        assertEquals(phone.styles().captionStyles().size, desktop.styles().captionStyles().size)
        assertEquals(phone.styles().captionStyle(phone.clips().find(clipId)!!.captionStyleId!!)!!.name, desktop.styles().captionStyle(clip.captionStyleId!!)!!.name)
    }

    @Test
    fun editsOnBothSidesAreMergedPerClip() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (_, clipId) = phone.sampleProject()
        var cursor = sync(hub, follower, -1)

        tick()
        val phoneClip = phone.clips().find(clipId)!!
        phone.clips().update(phoneClip.copy(title = "Judul dari HP"))
        val desktopSecond = desktop.clips().forProject(desktop.projects().all().single().id)[1]
        desktop.clips().update(desktopSecond.copy(caption = "Caption dari laptop"))
        cursor = sync(hub, follower, cursor)

        val onPhone = phone.clips().forProject(phoneClip.projectId)
        assertEquals("Judul dari HP", onPhone[0].title)
        assertEquals("Caption dari laptop", onPhone[1].caption)
        val onDesktop = desktop.clips().forProject(desktop.projects().all().single().id)
        assertEquals("Judul dari HP", onDesktop[0].title)
        assertEquals("Caption dari laptop", onDesktop[1].caption)

        // Klip yang sama diedit di dua tempat: yang terakhir menang.
        tick()
        phone.clips().update(phone.clips().find(clipId)!!.copy(title = "Versi HP"))
        tick()
        desktop.clips().update(onDesktop[0].copy(title = "Versi laptop (terakhir)"))
        cursor = sync(hub, follower, cursor)
        assertEquals("Versi laptop (terakhir)", phone.clips().find(clipId)!!.title)
        assertEquals("Versi laptop (terakhir)", desktop.clips().find(onDesktop[0].id)!!.title)

        // Tidak ada yang tertinggal: putaran berikutnya kosong.
        assertTrue(follower.changes(dirtyOnly = true).isEmpty)
        assertTrue(hub.changes(after = cursor).isEmpty)
    }

    @Test
    fun renderStatusStaysLocal() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (_, clipId) = phone.sampleProject()
        val cursor = sync(hub, follower, -1)

        val clip = phone.clips().find(clipId)!!
        phone.clips().update(clip.copy(renderStatus = RenderStatus.Done.value, outputPath = "content://x", renderedAt = nowMillis(), updatedAt = nowMillis()))
        assertTrue(hub.changes(after = cursor).isEmpty)
        val other = desktop.clips().forProject(desktop.projects().all().single().id).first()
        assertEquals(RenderStatus.NotRendered.value, other.renderStatus)
        assertNull(other.outputPath)
    }

    @Test
    fun transcriptTravelsAsOneUnit() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (projectId, _) = phone.sampleProject()
        phone.segments().insertAll(
            listOf(
                TranscriptSegmentEntity(projectId = projectId, sequence = 1, startTime = 0.0, endTime = 4.2, text = "Bismillah", words = null, wordsEstimated = true),
                TranscriptSegmentEntity(projectId = projectId, sequence = 2, startTime = 4.2, endTime = 9.0, text = "Sabar itu indah", words = "[{\"text\":\"Sabar\",\"start\":4.2,\"end\":4.8}]", wordsEstimated = false),
            ),
        )
        phone.projects().update(phone.projects().find(projectId)!!.copy(transcriptStatus = "ready", transcriptSource = "youtube", transcriptLanguage = "id"))

        var cursor = sync(hub, follower, -1)
        val other = desktop.projects().all().single()
        assertEquals("ready", other.transcriptStatus)
        assertEquals("youtube", other.transcriptSource)
        val segments = desktop.segments().forProject(other.id)
        assertEquals(listOf("Bismillah", "Sabar itu indah"), segments.map { it.text })
        assertEquals(false, segments[1].wordsEstimated)

        // Perapian di laptop mengganti transkrip di HP.
        tick()
        desktop.segments().update(segments[0].copy(text = "Bismillahirrahmanirrahim"))
        cursor = sync(hub, follower, cursor)
        assertEquals("Bismillahirrahmanirrahim", phone.segments().forProject(projectId)[0].text)
        assertEquals(2, phone.segments().forProject(projectId).size)
    }

    @Test
    fun deletionPropagatesAndDoesNotComeBack() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (projectId, _) = phone.sampleProject()
        var cursor = sync(hub, follower, -1)
        assertEquals(1, desktop.projects().all().size)

        tick()
        phone.projects().delete(projectId)
        cursor = sync(hub, follower, cursor)
        assertTrue(desktop.projects().all().isEmpty())
        assertTrue(desktop.clips().forProject(1).isEmpty())

        // Pengikut yang belum tahu (mis. dari cadangan lama) mengirim project itu lagi: tetap terhapus.
        cursor = sync(hub, follower, cursor)
        assertTrue(phone.projects().all().isEmpty())
    }

    @Test
    fun followerDataIsMergedIntoHub() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        phone.sampleProject()
        desktop.projects().insert(ProjectEntity(title = "Project di laptop", sourceType = "local"))
        phone.corrections().insert(CorrectionEntryEntity(wrongText = "solat", correctText = "salat"))
        tick()
        desktop.corrections().insert(CorrectionEntryEntity(wrongText = "Solat", correctText = "shalat"))

        val cursor = sync(hub, follower, -1)
        sync(hub, follower, cursor)
        assertEquals(setOf("Kajian Sabar", "Project di laptop"), phone.projects().all().map { it.title }.toSet())
        assertEquals(setOf("Kajian Sabar", "Project di laptop"), desktop.projects().all().map { it.title }.toSet())
        // Kamus: kata salah yang sama (tanpa beda huruf besar/kecil) jadi satu, isian terbaru menang.
        assertEquals(listOf("shalat"), phone.corrections().all().map { it.correctText })
        assertEquals(listOf("shalat"), desktop.corrections().all().map { it.correctText })
    }

    @Test
    fun schedulesFollowTheirClipAndAccount() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (_, clipId) = phone.sampleProject()
        val account = phone.schedules().insertAccount(SocialAccountEntity(name = "TikTok Kajian", platform = "tiktok", color = "#000000"))
        val schedule = phone.schedules().insertSchedule(ScheduleEntity(clipId = clipId, scheduledAt = 1_800_000_000_000, notifiedAt = 123))
        phone.schedules().insertTargets(listOf(ScheduleAccountEntity(scheduleId = schedule, socialAccountId = account)))

        sync(hub, follower, -1)
        val other = desktop.clips().forProject(desktop.projects().all().single().id).first()
        val rows = desktop.schedules().schedules().filter { it.clipId == other.id }
        assertEquals(1, rows.size)
        assertEquals(1_800_000_000_000, rows[0].scheduledAt)
        assertEquals(1, desktop.schedules().targets(rows[0].id).size)
        // Pengingat dipasang tiap perangkat sendiri.
        assertNull(rows[0].notifiedAt)
    }

    @Test
    fun projectFileContainsOnlyThatProject() = runBlocking {
        val (phone, hub) = device()
        val (desktop, follower) = device()
        val (projectId, _) = phone.sampleProject()
        phone.projects().insert(ProjectEntity(title = "Project lain", sourceType = "youtube"))
        val uid = hub.projectUid(projectId)!!

        val file = ChangeSet.decode(hub.changes(projects = setOf(uid)).encode())
        assertEquals(listOf("projects"), file.rows.filter { it.table == "projects" }.map { it.table })
        assertEquals(2, file.rows.count { it.table == "clips" })
        assertTrue(file.rows.filter { it.table == "caption_styles" }.size == 1)

        follower.apply(file)
        assertEquals(listOf("Kajian Sabar"), desktop.projects().all().map { it.title })
        assertEquals(2, desktop.clips().forProject(desktop.projects().all().single().id).size)
    }
}
