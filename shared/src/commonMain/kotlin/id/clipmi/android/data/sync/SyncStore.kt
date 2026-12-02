package id.clipmi.android.data.sync

import androidx.room.PooledConnection
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLiteStatement
import id.clipmi.android.data.AppDatabase
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Hasil penerapan [ChangeSet]: [applied] baris/transkrip/hapusan yang mengubah data di sini; [changedClips] = id lokal
 * klip yang diubah atau dihapus (editor yang sedang membuka klip itu memberi tahu pengguna).
 */
class ApplyResult(val applied: Int, val skipped: Int, val problems: List<String>, val changedClips: Set<Long> = emptySet())

/**
 * Membaca dan menerapkan perubahan sinkron (lihat [SyncSchema]). Aturan gabung: per baris, perubahan terbaru
 * (`changed_at`) menang; transkrip satu project diganti utuh; hapusan menang bila lebih baru dari perubahan baris itu.
 * Baris baru yang kunci alaminya sudah ada di sini (gaya/kamus bernama sama) digabung ke baris itu.
 */
class SyncStore(private val db: AppDatabase) {

    /** Nomor urut perubahan terakhir di perangkat ini. */
    suspend fun seq(): Long = write { scalarLong("SELECT seq FROM sync_state WHERE id = 1") ?: 0 }

    suspend fun meta(key: String): String? = write { query("SELECT value FROM sync_meta WHERE key = ?", listOf(key)) { it.textOrNull(0) }.firstOrNull() }

    suspend fun setMeta(key: String, value: String?) = write {
        if (value == null) exec("DELETE FROM sync_meta WHERE key = ?", listOf(key))
        else exec("INSERT OR REPLACE INTO sync_meta (key, value) VALUES (?, ?)", listOf(key, value))
    }

    /**
     * Perubahan dengan nomor urut setelah [after] (-1 = semua). [dirtyOnly] = hanya yang belum terkirim (perangkat
     * pengikut mengirim ke perangkat utama). [projects] (uid) membatasi ke project itu beserta isinya dan gaya/bumper/akun
     * yang dirujuknya (berkas project).
     */
    suspend fun changes(after: Long = -1, dirtyOnly: Boolean = false, projects: Set<String>? = null): ChangeSet = write {
        val seq = scalarLong("SELECT seq FROM sync_state WHERE id = 1") ?: 0
        val uids = UidCache(this)
        val rows = mutableListOf<SyncRow>()
        val dirty = if (dirtyOnly) " AND r.dirty = 1" else ""
        // Untuk berkas project: uid baris yang termasuk, per tabel (diisi berurutan induk → anak).
        val included = mutableMapOf<String, MutableSet<String>>()
        for (table in SyncSchema.TABLES) {
            val t = table.name
            query(
                "SELECT t.*, r.uid AS sync_uid, r.changed_at AS sync_at FROM $t t JOIN sync_rows r ON r.tbl = ? AND r.local_id = t.id " +
                    "WHERE r.seq > ?$dirty ORDER BY t.id",
                listOf(t, after),
            ) { st -> readRow(st) }.forEach { raw ->
                val uid = (raw["sync_uid"] as JsonPrimitive).content
                val values = LinkedHashMap<String, JsonElement>()
                var orphan = false
                for ((column, value) in raw) {
                    if (column == "id" || column == "sync_uid" || column == "sync_at" || column in table.local) continue
                    val ref = table.refs.firstOrNull { it.column == column }
                    if (ref == null) {
                        values[column] = value
                        continue
                    }
                    val parent = (value as? JsonPrimitive)?.longOrNull?.let { uids.uid(ref.table, it) }
                    if (parent == null && ref.required) orphan = true
                    values[column] = parent?.let(::JsonPrimitive) ?: JsonNull
                }
                if (orphan) return@forEach
                if (projects != null && !belongs(table, uid, values, projects, included)) return@forEach
                included.getOrPut(t) { mutableSetOf() } += uid
                rows += SyncRow(t, uid, (raw["sync_at"] as JsonPrimitive).long(), values)
            }
        }
        if (projects != null) rows.addAll(0, referenced(rows))

        class Header(val id: Long, val uid: String, val at: Long, val status: String, val source: String?, val language: String?)
        val transcripts = query(
            "SELECT p.id, pr.uid, r.changed_at, p.transcript_status, p.transcript_source, p.transcript_language FROM sync_rows r " +
                "JOIN projects p ON p.id = r.local_id JOIN sync_rows pr ON pr.tbl = 'projects' AND pr.local_id = p.id " +
                "WHERE r.tbl = '${SyncSchema.TRANSCRIPT}' AND r.seq > ?$dirty AND p.transcript_status = 'ready'",
            listOf(after),
        ) { st -> Header(st.getLong(0), st.getText(1), st.getLong(2), st.getText(3), st.textOrNull(4), st.textOrNull(5)) }
            .filter { projects == null || it.uid in projects }
            .map { h ->
                val segments = query("SELECT * FROM transcript_segments WHERE project_id = ? ORDER BY sequence", listOf(h.id)) { readRow(it) }
                    .map { it - "id" - "project_id" }
                SyncTranscript(h.uid, h.at, h.status, h.source, h.language, segments)
            }

        val deletions = if (projects != null) emptyList() else query(
            "SELECT tbl, uid, deleted_at FROM sync_deleted WHERE seq > ?" + (if (dirtyOnly) " AND dirty = 1" else ""),
            listOf(after),
        ) { SyncDeletion(it.getText(0), it.getText(1), it.getLong(2)) }

        ChangeSet(rows, transcripts, deletions, seq)
    }

    /** Menerapkan [set] dari perangkat lain dalam satu transaksi; perubahan itu dicatat bernomor urut baru, tidak "belum terkirim". */
    suspend fun apply(set: ChangeSet): ApplyResult = write {
        var applied = 0
        var skipped = 0
        val problems = mutableListOf<String>()
        val changedClips = mutableSetOf<Long>()
        exec("UPDATE sync_state SET applying = 1 WHERE id = 1")
        try {
            for (d in set.deletions) {
                if (SyncSchema.table(d.table) == null) continue
                val local = query("SELECT local_id, changed_at FROM sync_rows WHERE tbl = ? AND uid = ?", listOf(d.table, d.uid)) { it.getLong(0) to it.getLong(1) }.firstOrNull()
                if (local != null && local.second > d.deletedAt) {
                    skipped++
                    continue
                }
                if (local != null) {
                    exec("DELETE FROM ${d.table} WHERE id = ?", listOf(local.first))
                    if (d.table == "clips") changedClips += local.first
                    applied++
                }
                val known = scalarLong("SELECT deleted_at FROM sync_deleted WHERE tbl = ? AND uid = ?", listOf(d.table, d.uid))
                if (known == null || known < d.deletedAt) {
                    exec("INSERT OR REPLACE INTO sync_deleted (tbl, uid, deleted_at, seq, dirty) VALUES (?, ?, ?, ?, 0)", listOf(d.table, d.uid, d.deletedAt, nextSeq()))
                }
            }

            val byTable = set.rows.groupBy { it.table }
            for (table in SyncSchema.TABLES) {
                val columns = columns(table.name).toSet()
                for (row in byTable[table.name].orEmpty()) {
                    when (val outcome = runCatching { applyRow(table, columns, row) }.getOrElse { Outcome.Failed(it.message ?: it.toString()) }) {
                        Outcome.Applied -> {
                            applied++
                            if (table.name == "clips") localId("clips", row.uid)?.let { changedClips += it }
                        }
                        Outcome.Skipped -> skipped++
                        is Outcome.Failed -> {
                            skipped++
                            problems += "${table.name} ${row.uid}: ${outcome.reason}"
                        }
                    }
                }
            }

            val segmentColumns = columns("transcript_segments").toSet()
            for (tr in set.transcripts) {
                val project = localId("projects", tr.project)
                if (project == null) {
                    skipped++
                    continue
                }
                val current = scalarLong("SELECT changed_at FROM sync_rows WHERE tbl = '${SyncSchema.TRANSCRIPT}' AND local_id = ?", listOf(project))
                if (current != null && current >= tr.changedAt) {
                    skipped++
                    continue
                }
                exec("DELETE FROM transcript_segments WHERE project_id = ?", listOf(project))
                for (segment in tr.segments) {
                    val values = segment.filterKeys { it in segmentColumns && it != "id" && it != "project_id" }.mapValues { plain(it.value) } + ("project_id" to project)
                    exec("INSERT INTO transcript_segments (${values.keys.joinToString { "`$it`" }}) VALUES (${values.keys.joinToString { "?" }})", values.values.toList())
                }
                exec(
                    "UPDATE projects SET transcript_status = ?, transcript_source = ?, transcript_language = ? WHERE id = ?",
                    listOf(tr.status, tr.source, tr.language, project),
                )
                exec(
                    "INSERT OR REPLACE INTO sync_rows (tbl, local_id, uid, changed_at, seq, dirty) VALUES ('${SyncSchema.TRANSCRIPT}', ?, ?, ?, ?, 0)",
                    listOf(project, tr.project, tr.changedAt, nextSeq()),
                )
                applied++
            }
        } finally {
            exec("UPDATE sync_state SET applying = 0 WHERE id = 1")
        }
        ApplyResult(applied, skipped, problems, changedClips)
    }

    /**
     * Tanda perubahan yang belum terkirim (jumlah dan waktu terakhir), dipakai pengikut untuk mengirim sesudah
     * pengguna berhenti mengedit sebentar; null bila tidak ada.
     */
    suspend fun pendingStamp(): String? = write {
        val rows = query("SELECT COUNT(*), COALESCE(MAX(changed_at), 0) FROM sync_rows WHERE dirty = 1", emptyList()) { it.getLong(0) to it.getLong(1) }.first()
        val gone = query("SELECT COUNT(*), COALESCE(MAX(deleted_at), 0) FROM sync_deleted WHERE dirty = 1", emptyList()) { it.getLong(0) to it.getLong(1) }.first()
        if (rows.first + gone.first == 0L) null else "${rows.first}:${rows.second}:${gone.first}:${gone.second}"
    }

    /** Setelah [set] diterima perangkat utama: tanda "belum terkirim" dibersihkan bila baris itu tidak berubah lagi sejak itu. */
    suspend fun markSent(set: ChangeSet) = write {
        for (r in set.rows) exec("UPDATE sync_rows SET dirty = 0 WHERE tbl = ? AND uid = ? AND changed_at = ?", listOf(r.table, r.uid, r.changedAt))
        for (tr in set.transcripts) {
            exec(
                "UPDATE sync_rows SET dirty = 0 WHERE tbl = '${SyncSchema.TRANSCRIPT}' AND changed_at = ? AND " +
                    "local_id = (SELECT local_id FROM sync_rows WHERE tbl = 'projects' AND uid = ?)",
                listOf(tr.changedAt, tr.project),
            )
        }
        for (d in set.deletions) exec("UPDATE sync_deleted SET dirty = 0 WHERE tbl = ? AND uid = ? AND deleted_at = ?", listOf(d.table, d.uid, d.deletedAt))
    }

    /** uid project dengan id lokal [projectId] (untuk berkas project). */
    suspend fun projectUid(projectId: Long): String? = write { uidOf("projects", projectId) }

    /** id lokal baris dengan [uid] di tabel [table]. */
    suspend fun localIdOf(table: String, uid: String): Long? = write { localId(table, uid) }

    // --- penerapan satu baris --------------------------------------------------------------------------------------

    private sealed interface Outcome {
        data object Applied : Outcome
        data object Skipped : Outcome
        class Failed(val reason: String) : Outcome
    }

    private suspend fun PooledConnection.applyRow(table: SyncTable, columns: Set<String>, row: SyncRow): Outcome {
        val t = table.name
        val values = LinkedHashMap<String, Any?>()
        for ((column, value) in row.values) {
            if (column !in columns || column == "id" || column in table.local) continue
            val ref = table.refs.firstOrNull { it.column == column }
            if (ref == null) {
                values[column] = plain(value)
                continue
            }
            val parentUid = (value as? JsonPrimitive)?.contentOrNull
            val parent = parentUid?.let { localId(ref.table, it) }
            if (parent == null && ref.required) return Outcome.Failed("induk ${ref.table} tidak ada")
            values[column] = parent
        }
        if (values.isEmpty()) return Outcome.Skipped

        val local = query("SELECT local_id, changed_at FROM sync_rows WHERE tbl = ? AND uid = ?", listOf(t, row.uid)) { it.getLong(0) to it.getLong(1) }.firstOrNull()
        if (local != null) {
            if (row.changedAt <= local.second) return Outcome.Skipped
            update(t, local.first, values)
            mark(t, local.first, row.uid, row.changedAt)
            return Outcome.Applied
        }
        val deletedAt = scalarLong("SELECT deleted_at FROM sync_deleted WHERE tbl = ? AND uid = ?", listOf(t, row.uid))
        if (deletedAt != null && deletedAt >= row.changedAt) return Outcome.Skipped

        if (table.naturalKey.isNotEmpty() && table.naturalKey.all { it in values }) {
            val match = query(
                "SELECT id FROM $t WHERE " + table.naturalKey.joinToString(" AND ") { "`$it` = ?" },
                table.naturalKey.map { values[it] },
            ) { it.getLong(0) }.firstOrNull()
            if (match != null) {
                val mine = query("SELECT changed_at FROM sync_rows WHERE tbl = ? AND local_id = ?", listOf(t, match)) { it.getLong(0) }.firstOrNull()
                if (mine != null && mine > row.changedAt) {
                    // Versi di sini lebih baru: cukup memakai uid yang sama, versi ini terkirim pada sinkron berikutnya.
                    exec("UPDATE sync_rows SET uid = ?, dirty = 1 WHERE tbl = ? AND local_id = ?", listOf(row.uid, t, match))
                    return Outcome.Applied
                }
                update(t, match, values)
                mark(t, match, row.uid, row.changedAt)
                return Outcome.Applied
            }
        }

        val insert = LinkedHashMap(values)
        for ((column, default) in table.insertDefaults) {
            if (column in columns && column !in insert) insert[column] = if (default === SyncSchema.NOW) row.changedAt else default
        }
        exec("INSERT INTO $t (${insert.keys.joinToString { "`$it`" }}) VALUES (${insert.keys.joinToString { "?" }})", insert.values.toList())
        val id = scalarLong("SELECT last_insert_rowid()")!!
        mark(t, id, row.uid, row.changedAt)
        return Outcome.Applied
    }

    private suspend fun PooledConnection.update(t: String, id: Long, values: Map<String, Any?>) {
        exec("UPDATE $t SET ${values.keys.joinToString { "`$it` = ?" }} WHERE id = ?", values.values.toList() + id)
    }

    private suspend fun PooledConnection.mark(t: String, id: Long, uid: String, changedAt: Long) {
        exec("INSERT OR REPLACE INTO sync_rows (tbl, local_id, uid, changed_at, seq, dirty) VALUES (?, ?, ?, ?, ?, 0)", listOf(t, id, uid, changedAt, nextSeq()))
    }

    private suspend fun PooledConnection.nextSeq(): Long {
        exec("UPDATE sync_state SET seq = seq + 1 WHERE id = 1")
        return scalarLong("SELECT seq FROM sync_state WHERE id = 1")!!
    }

    // --- berkas project ---------------------------------------------------------------------------------------------

    /** Baris termasuk berkas project bila project-nya dipilih, atau induknya sudah termasuk. */
    private fun belongs(table: SyncTable, uid: String, values: Map<String, JsonElement>, projects: Set<String>, included: Map<String, Set<String>>): Boolean {
        fun ref(column: String) = (values[column] as? JsonPrimitive)?.contentOrNull
        return when (table.name) {
            "projects" -> uid in projects
            "clip_series", "clips" -> ref("project_id") in projects
            "schedules" -> ref("clip_id") in included["clips"].orEmpty()
            "schedule_accounts" -> ref("schedule_id") in included["schedules"].orEmpty()
            "post_stats" -> ref("schedule_account_id") in included["schedule_accounts"].orEmpty()
            // Gaya, bumper, dan akun ditambahkan lewat [referenced] (hanya yang dipakai).
            else -> false
        }
    }

    /** Gaya, bumper, dan akun sosmed yang dirujuk baris berkas project (versi terbarunya). */
    private suspend fun PooledConnection.referenced(rows: List<SyncRow>): List<SyncRow> {
        val wanted = mutableMapOf<String, MutableSet<String>>()
        for (row in rows) {
            val table = SyncSchema.table(row.table) ?: continue
            for (ref in table.refs) {
                if (ref.table !in SHARED_TABLES) continue
                (row.values[ref.column] as? JsonPrimitive)?.contentOrNull?.let { wanted.getOrPut(ref.table) { mutableSetOf() } += it }
            }
        }
        val uids = UidCache(this)
        val result = mutableListOf<SyncRow>()
        for (table in SyncSchema.TABLES.filter { it.name in wanted }) {
            query(
                "SELECT t.*, r.uid AS sync_uid, r.changed_at AS sync_at FROM ${table.name} t JOIN sync_rows r ON r.tbl = ? AND r.local_id = t.id",
                listOf(table.name),
            ) { readRow(it) }.forEach { raw ->
                val uid = (raw["sync_uid"] as JsonPrimitive).content
                if (uid !in wanted.getValue(table.name)) return@forEach
                val values = LinkedHashMap<String, JsonElement>()
                for ((column, value) in raw) {
                    if (column == "id" || column == "sync_uid" || column == "sync_at" || column in table.local) continue
                    val ref = table.refs.firstOrNull { it.column == column }
                    values[column] = if (ref == null) value else (value as? JsonPrimitive)?.longOrNull?.let { uids.uid(ref.table, it) }?.let(::JsonPrimitive) ?: JsonNull
                }
                result += SyncRow(table.name, uid, (raw["sync_at"] as JsonPrimitive).long(), values)
            }
        }
        return result
    }

    // --- SQL ----------------------------------------------------------------------------------------------------------

    private suspend fun <R> write(block: suspend PooledConnection.() -> R): R =
        db.useWriterConnection { transactor -> transactor.immediateTransaction { block() } }

    private val columnCache = mutableMapOf<String, List<String>>()

    private suspend fun PooledConnection.columns(table: String): List<String> =
        columnCache[table] ?: query("PRAGMA table_info(`$table`)", emptyList()) { it.getText(1) }.also { columnCache[table] = it }

    private suspend fun PooledConnection.localId(table: String, uid: String): Long? =
        scalarLong("SELECT local_id FROM sync_rows WHERE tbl = ? AND uid = ?", listOf(table, uid))

    private suspend fun PooledConnection.uidOf(table: String, id: Long): String? =
        query("SELECT uid FROM sync_rows WHERE tbl = ? AND local_id = ?", listOf(table, id)) { it.getText(0) }.firstOrNull()

    private class UidCache(private val connection: PooledConnection) {
        private val maps = mutableMapOf<String, Map<Long, String>>()

        suspend fun uid(table: String, id: Long): String? = load(table)[id]

        private suspend fun load(table: String): Map<Long, String> = maps[table] ?: connection.query(
            "SELECT local_id, uid FROM sync_rows WHERE tbl = ?", listOf(table),
        ) { it.getLong(0) to it.getText(1) }.toMap().also { maps[table] = it }
    }

    companion object {
        /** Tabel yang dipakai bersama banyak project (dirujuk, bukan dimiliki, oleh project). */
        private val SHARED_TABLES = setOf("bumpers", "caption_styles", "frame_styles", "social_accounts")
    }
}

// --- bantuan SQLite --------------------------------------------------------------------------------------------------

internal suspend fun <T> PooledConnection.query(sql: String, args: List<Any?>, row: (SQLiteStatement) -> T): List<T> =
    usePrepared(sql) { st ->
        bindAll(st, args)
        buildList { while (st.step()) add(row(st)) }
    }

internal suspend fun PooledConnection.exec(sql: String, args: List<Any?> = emptyList()) {
    usePrepared(sql) { st ->
        bindAll(st, args)
        st.step()
    }
}

internal suspend fun PooledConnection.scalarLong(sql: String, args: List<Any?> = emptyList()): Long? =
    query(sql, args) { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

private fun bindAll(st: SQLiteStatement, args: List<Any?>) {
    args.forEachIndexed { i, value ->
        val index = i + 1
        when (value) {
            null -> st.bindNull(index)
            is Long -> st.bindLong(index, value)
            is Int -> st.bindLong(index, value.toLong())
            is Boolean -> st.bindLong(index, if (value) 1 else 0)
            is Double -> st.bindDouble(index, value)
            is Float -> st.bindDouble(index, value.toDouble())
            else -> st.bindText(index, value.toString())
        }
    }
}

private fun SQLiteStatement.textOrNull(index: Int): String? = if (isNull(index)) null else getText(index)

/** Satu baris hasil SELECT sebagai kolom → nilai JSON (angka bulat, pecahan, teks, atau null). */
private fun readRow(st: SQLiteStatement): Map<String, JsonElement> {
    val row = LinkedHashMap<String, JsonElement>()
    for (i in 0 until st.getColumnCount()) {
        row[st.getColumnName(i)] = when (st.getColumnType(i)) {
            SQLITE_DATA_NULL -> JsonNull
            SQLITE_DATA_INTEGER -> JsonPrimitive(st.getLong(i))
            SQLITE_DATA_FLOAT -> JsonPrimitive(st.getDouble(i))
            else -> JsonPrimitive(st.getText(i))
        }
    }
    return row
}

private fun JsonPrimitive.long(): Long = longOrNull ?: content.toDouble().toLong()

/** Nilai JSON → nilai untuk bind: teks tetap teks; angka bulat → Long; pecahan → Double. */
private fun plain(value: JsonElement): Any? {
    val p = value as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (p.isString) return p.content
    return p.longOrNull ?: p.doubleOrNull ?: p.content
}
