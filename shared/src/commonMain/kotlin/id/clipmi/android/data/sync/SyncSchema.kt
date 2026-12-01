package id.clipmi.android.data.sync

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Kolom FK yang menunjuk baris tabel lain; [required] = baris tidak berarti tanpa induknya (NOT NULL). */
internal class SyncRef(val column: String, val table: String, val required: Boolean = false)

/**
 * Satu tabel yang disinkronkan (lihat docs/rancangan-sinkron.md).
 * - [local]: kolom milik perangkat ini saja (status unduh/render, path video sumber); tidak dikirim dan tidak ditimpa.
 * - [naturalKey]: kolom unik selain id; baris dengan kunci yang sama di perangkat lain dianggap baris yang sama.
 * - [files]: kolom berisi path berkas relatif folder kerja yang ikut dikirim (logo, template, bumper, sampul).
 * - [insertDefaults]: nilai kolom lokal NOT NULL saat baris dari perangkat lain dibuat di sini.
 */
internal class SyncTable(
    val name: String,
    val local: Set<String> = emptySet(),
    val refs: List<SyncRef> = emptyList(),
    val naturalKey: List<String> = emptyList(),
    val files: Set<String> = emptySet(),
    val insertDefaults: Map<String, Any?> = emptyMap(),
)

/**
 * Pencatat perubahan untuk sinkron perangkat: tabel `sync_*` dan trigger SQLite di luar entity Room, jadi kode aplikasi
 * (Android, iPhone, desktop) tidak perlu tahu. Setiap baris tabel yang disinkronkan punya `uid` global di `sync_rows`,
 * waktu ubah terakhir (`changed_at`), nomor urut perubahan (`seq`), dan tanda belum terkirim (`dirty`). Baris yang
 * dihapus dicatat di `sync_deleted` agar tidak hidup lagi setelah sinkron. Transkrip dicatat per project (tabel semu
 * `transcript`, local_id = id project) karena selalu diganti utuh.
 *
 * [ensure] dipanggil setiap database dibuka (setelah migrasi Room): tabel dibuat bila belum ada, trigger dibuat ulang
 * dari kolom tabel saat ini, dan baris yang belum punya uid diberi uid. Hanya SQL yang didukung SQLite Android 10
 * (3.22: tanpa UPSERT/RETURNING).
 */
object SyncSchema {
    internal const val TRANSCRIPT = "transcript"

    /** Urutan induk → anak: baris diterapkan berurutan supaya FK induknya sudah ada. */
    internal val TABLES: List<SyncTable> = listOf(
        SyncTable("bumpers", files = setOf("path", "thumbnail_path")),
        SyncTable("caption_styles", naturalKey = listOf("name")),
        SyncTable("frame_styles", naturalKey = listOf("name"), files = setOf("background_path", "template_path", "logo_path")),
        SyncTable("correction_entries", naturalKey = listOf("wrong_text")),
        SyncTable("social_accounts"),
        SyncTable(
            "projects",
            local = setOf(
                "video_path", "preview_path", "thumbnail_path", "video_status", "video_progress", "transcript_status",
                "transcript_source", "transcript_language", "transcription_message", "transcription_resume_at", "error_message",
                "analysis_status", "analysis_message", "analysis_parts", "analysis_heartbeat_at", "source_deleted_at",
            ),
            refs = listOf(SyncRef("intro_id", "bumpers"), SyncRef("outro_id", "bumpers")),
            // Video sumber tidak ikut sinkron: project baru tampil sebagai "Video dihapus" (unduh ulang/pilih file).
            insertDefaults = mapOf("video_status" to "deleted", "transcript_status" to "pending", "source_deleted_at" to NOW),
        ),
        SyncTable("clip_series", refs = listOf(SyncRef("project_id", "projects", required = true)), naturalKey = listOf("project_id", "title")),
        SyncTable(
            "clips",
            local = setOf("render_status", "render_progress", "render_error", "output_path", "rendered_at"),
            refs = listOf(
                SyncRef("project_id", "projects", required = true), SyncRef("clip_series_id", "clip_series"),
                SyncRef("caption_style_id", "caption_styles"), SyncRef("frame_style_id", "frame_styles"),
                SyncRef("intro_id", "bumpers"), SyncRef("outro_id", "bumpers"),
            ),
            files = setOf("cover_path"),
            insertDefaults = mapOf("render_status" to "not_rendered"),
        ),
        // Pengingat dipasang tiap perangkat sendiri; notified_at milik perangkat ini.
        SyncTable("schedules", local = setOf("notified_at"), refs = listOf(SyncRef("clip_id", "clips", required = true))),
        SyncTable(
            "schedule_accounts",
            refs = listOf(SyncRef("schedule_id", "schedules", required = true), SyncRef("social_account_id", "social_accounts", required = true)),
            naturalKey = listOf("schedule_id", "social_account_id"),
        ),
        SyncTable("post_stats", refs = listOf(SyncRef("schedule_account_id", "schedule_accounts", required = true))),
        SyncTable("performance_reports"),
    )

    internal fun table(name: String): SyncTable? = TABLES.firstOrNull { it.name == name }

    /** Penanda nilai "waktu sekarang" di [SyncTable.insertDefaults]. */
    internal object NOW

    /** Waktu sekarang (epoch milidetik) dalam SQL. */
    internal const val NOW_SQL = "CAST(ROUND((julianday('now') - 2440587.5) * 86400000) AS INTEGER)"
    private const val NEW_UID = "lower(hex(randomblob(16)))"
    private const val LOGGING = "(SELECT applying FROM sync_state WHERE id = 1) = 0"
    private const val CURRENT_SEQ = "(SELECT seq FROM sync_state WHERE id = 1)"
    private const val BUMP_SEQ = "UPDATE sync_state SET seq = seq + 1 WHERE id = 1"

    /**
     * Membuat/memperbarui pencatat perubahan. [exec] menjalankan satu pernyataan SQL; [columns] mengembalikan nama kolom
     * tabel (PRAGMA table_info).
     */
    fun ensure(exec: (String) -> Unit, columns: (String) -> List<String>) {
        statements(columns).forEach(exec)
    }

    /** [ensure] untuk koneksi Room KMP (iPhone, desktop, tes). */
    fun ensure(connection: SQLiteConnection) = ensure(
        exec = { connection.execSQL(it) },
        columns = { table -> connection.prepare("PRAGMA table_info(`$table`)").use { st -> buildList { while (st.step()) add(st.getText(1)) } } },
    )

    internal fun statements(columns: (String) -> List<String>): List<String> = buildList {
        add("CREATE TABLE IF NOT EXISTS sync_state (id INTEGER PRIMARY KEY, applying INTEGER NOT NULL DEFAULT 0, seq INTEGER NOT NULL DEFAULT 0)")
        add("INSERT OR IGNORE INTO sync_state (id, applying, seq) VALUES (1, 0, 0)")
        // Bila aplikasi berhenti di tengah penerapan, pencatatan dinyalakan lagi.
        add("UPDATE sync_state SET applying = 0 WHERE id = 1")
        add(
            "CREATE TABLE IF NOT EXISTS sync_rows (tbl TEXT NOT NULL, local_id INTEGER NOT NULL, uid TEXT NOT NULL, " +
                "changed_at INTEGER NOT NULL, seq INTEGER NOT NULL, dirty INTEGER NOT NULL, PRIMARY KEY (tbl, local_id))",
        )
        add("CREATE UNIQUE INDEX IF NOT EXISTS sync_rows_uid ON sync_rows (tbl, uid)")
        add("CREATE INDEX IF NOT EXISTS sync_rows_seq ON sync_rows (seq)")
        add(
            "CREATE TABLE IF NOT EXISTS sync_deleted (tbl TEXT NOT NULL, uid TEXT NOT NULL, deleted_at INTEGER NOT NULL, " +
                "seq INTEGER NOT NULL, dirty INTEGER NOT NULL, PRIMARY KEY (tbl, uid))",
        )
        add("CREATE INDEX IF NOT EXISTS sync_deleted_seq ON sync_deleted (seq)")
        add("CREATE TABLE IF NOT EXISTS sync_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT)")

        for (table in TABLES) {
            val t = table.name
            val watched = columns(t).filter { it != "id" && it !in table.local && it != "created_at" && it != "updated_at" }
            add("DROP TRIGGER IF EXISTS sync_${t}_ai")
            add("DROP TRIGGER IF EXISTS sync_${t}_au")
            add("DROP TRIGGER IF EXISTS sync_${t}_ad")
            val touch = touch(t, "NEW.id")
            add("CREATE TRIGGER sync_${t}_ai AFTER INSERT ON $t WHEN $LOGGING BEGIN $touch END")
            if (watched.isNotEmpty()) {
                val changed = watched.joinToString(" OR ") { "OLD.`$it` IS NOT NEW.`$it`" }
                add("CREATE TRIGGER sync_${t}_au AFTER UPDATE ON $t WHEN $LOGGING AND ($changed) BEGIN $touch END")
            }
            val extra = if (t == "projects") " DELETE FROM sync_rows WHERE tbl = '$TRANSCRIPT' AND local_id = OLD.id;" else ""
            // Klausa OR IGNORE/OR REPLACE di dalam trigger diganti aturan pernyataan luar (Room: OR ABORT), jadi
            // bentrok dihindari dengan DELETE/NOT EXISTS.
            add(
                "CREATE TRIGGER sync_${t}_ad AFTER DELETE ON $t BEGIN " +
                    "UPDATE sync_state SET seq = seq + 1 WHERE id = 1 AND applying = 0; " +
                    "DELETE FROM sync_deleted WHERE tbl = '$t' AND $LOGGING AND uid IN (SELECT uid FROM sync_rows WHERE tbl = '$t' AND local_id = OLD.id); " +
                    "INSERT INTO sync_deleted (tbl, uid, deleted_at, seq, dirty) " +
                    "SELECT '$t', uid, $NOW_SQL, $CURRENT_SEQ, 1 FROM sync_rows WHERE tbl = '$t' AND local_id = OLD.id AND $LOGGING; " +
                    "DELETE FROM sync_rows WHERE tbl = '$t' AND local_id = OLD.id;$extra END",
            )
            // Baris lama (sebelum fitur ini, atau dari cadangan) diberi uid; dianggap belum terkirim.
            add("DELETE FROM sync_rows WHERE tbl = '$t' AND local_id NOT IN (SELECT id FROM $t)")
            add(
                "INSERT OR IGNORE INTO sync_rows (tbl, local_id, uid, changed_at, seq, dirty) " +
                    "SELECT '$t', id, $NEW_UID, updated_at, 0, 1 FROM $t",
            )
        }

        // Transkrip: perubahan segmen menandai transkrip project-nya (kecuali project sedang dihapus).
        for ((suffix, event, ref) in listOf(Triple("ai", "INSERT", "NEW"), Triple("au", "UPDATE", "NEW"), Triple("ad", "DELETE", "OLD"))) {
            add("DROP TRIGGER IF EXISTS sync_segments_$suffix")
            add(
                "CREATE TRIGGER sync_segments_$suffix AFTER $event ON transcript_segments " +
                    "WHEN $LOGGING AND EXISTS (SELECT 1 FROM projects WHERE id = $ref.project_id) BEGIN " +
                    touch(TRANSCRIPT, "$ref.project_id") + " END",
            )
        }
        add("DELETE FROM sync_rows WHERE tbl = '$TRANSCRIPT' AND local_id NOT IN (SELECT DISTINCT project_id FROM transcript_segments)")
        add(
            "INSERT OR IGNORE INTO sync_rows (tbl, local_id, uid, changed_at, seq, dirty) " +
                "SELECT '$TRANSCRIPT', p.id, $NEW_UID, p.updated_at, 0, 1 FROM projects p " +
                "WHERE EXISTS (SELECT 1 FROM transcript_segments s WHERE s.project_id = p.id)",
        )
    }

    /** Menandai baris [id] tabel [t] berubah: uid dibuat bila belum ada, waktu dan nomor urut diperbarui. */
    private fun touch(t: String, id: String) =
        "$BUMP_SEQ; " +
            "INSERT INTO sync_rows (tbl, local_id, uid, changed_at, seq, dirty) SELECT '$t', $id, $NEW_UID, $NOW_SQL, $CURRENT_SEQ, 1 " +
            "WHERE NOT EXISTS (SELECT 1 FROM sync_rows WHERE tbl = '$t' AND local_id = $id); " +
            "UPDATE sync_rows SET changed_at = $NOW_SQL, seq = $CURRENT_SEQ, dirty = 1 WHERE tbl = '$t' AND local_id = $id;"
}
