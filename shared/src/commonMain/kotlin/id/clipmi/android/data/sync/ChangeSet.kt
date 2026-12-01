package id.clipmi.android.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Satu baris tabel: kolom FK berisi uid induk (bukan id angka perangkat pengirim); kolom lokal dan `id` tidak ikut. */
class SyncRow(val table: String, val uid: String, val changedAt: Long, val values: Map<String, JsonElement>)

/** Transkrip satu project (diganti utuh): status/sumber/bahasa dan segmen (kolom tabel transcript_segments tanpa id). */
class SyncTranscript(
    val project: String,
    val changedAt: Long,
    val status: String,
    val source: String?,
    val language: String?,
    val segments: List<Map<String, JsonElement>>,
)

class SyncDeletion(val table: String, val uid: String, val deletedAt: Long)

/**
 * Kumpulan perubahan yang dikirim antarperangkat (atau disimpan sebagai berkas project). [seq] = nomor urut perubahan
 * terakhir pengirim yang tercakup (kursor berikutnya).
 */
class ChangeSet(
    val rows: List<SyncRow>,
    val transcripts: List<SyncTranscript>,
    val deletions: List<SyncDeletion>,
    val seq: Long,
) {
    val isEmpty: Boolean get() = rows.isEmpty() && transcripts.isEmpty() && deletions.isEmpty()
    val size: Int get() = rows.size + transcripts.size + deletions.size

    /** Berkas (path relatif folder kerja) yang dirujuk baris di sini: logo, template, bumper, sampul. */
    fun files(): Set<String> = rows.flatMap { row ->
        SyncSchema.table(row.table)?.files.orEmpty().mapNotNull { (row.values[it] as? JsonPrimitive)?.contentOrNull }
    }.filter { it.isNotBlank() }.toSet()

    fun toJson(): JsonObject = buildJsonObject {
        put("format", FORMAT)
        put("seq", seq)
        put("rows", buildJsonArray {
            rows.forEach { r -> add(buildJsonObject { put("t", r.table); put("u", r.uid); put("at", r.changedAt); put("v", JsonObject(r.values)) }) }
        })
        put("transcripts", buildJsonArray {
            transcripts.forEach { tr ->
                add(buildJsonObject {
                    put("p", tr.project); put("at", tr.changedAt); put("status", tr.status); put("source", tr.source); put("language", tr.language)
                    put("segments", JsonArray(tr.segments.map { JsonObject(it) }))
                })
            }
        })
        put("deleted", buildJsonArray {
            deletions.forEach { d -> add(buildJsonObject { put("t", d.table); put("u", d.uid); put("at", d.deletedAt) }) }
        })
    }

    fun encode(): String = toJson().toString()

    companion object {
        const val FORMAT = 1

        fun decode(text: String): ChangeSet = fromJson(Json.parseToJsonElement(text).jsonObject)

        fun fromJson(json: JsonObject): ChangeSet {
            val format = json["format"]?.jsonPrimitive?.long ?: 0
            require(format in 1..FORMAT) { "Format sinkron $format belum dikenal; perbarui ClipMI di perangkat ini." }
            fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
            return ChangeSet(
                rows = json["rows"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
                    SyncRow(it.text("t")!!, it.text("u")!!, it["at"]!!.jsonPrimitive.long, it["v"]!!.jsonObject)
                },
                transcripts = json["transcripts"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
                    SyncTranscript(
                        it.text("p")!!, it["at"]!!.jsonPrimitive.long, it.text("status") ?: "ready", it.text("source"), it.text("language"),
                        it["segments"]?.jsonArray.orEmpty().map { s -> s.jsonObject },
                    )
                },
                deletions = json["deleted"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
                    SyncDeletion(it.text("t")!!, it.text("u")!!, it["at"]!!.jsonPrimitive.long)
                },
                seq = json["seq"]?.jsonPrimitive?.long ?: 0,
            )
        }

        internal val NULL: JsonElement = JsonNull
    }
}
