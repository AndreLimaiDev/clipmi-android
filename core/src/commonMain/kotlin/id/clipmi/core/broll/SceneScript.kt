package id.clipmi.core.broll

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * PROTOTIPE B-roll "adegan grafis per kata" (belum tersambung ke editor/render aplikasi).
 *
 * Naskah adegan yang ditulis AI: AI tidak menulis detik, tetapi menunjuk *kata pemicu* di transkrip klip. Waktunya
 * diambil dari timestamp kata transkrip ([TriggerMatcher]).
 *
 * Contoh:
 * `{"scenes":[{"type":"cards","label":"TIGA TANDA","items":[{"icon":"heart","text":"Menahan diri","on":"menahan"}],
 * "from":"tiga","to":"berdoa"},{"type":"number","label":"WAKTU","value":"0,2","unit":"detik","on":"nol"},
 * {"type":"pill","icon":"mic","text":"Kata ustadz","on":"beliau"}]}`
 */
@Serializable
data class SceneScript(val scenes: List<Scene> = emptyList()) {
    companion object {
        private val JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        fun parse(json: String): SceneScript = JSON.decodeFromString(serializer(), json)
    }
}

/**
 * Satu adegan. Field yang dipakai bergantung pada [type]:
 * - "cards": [label], [items] (tiap item muncul di kata `on`-nya), [from]..[to];
 * - "number": [label], [value], [unit], muncul di kata [on] (atau [from]);
 * - "pill": [icon], [text], muncul di kata [on] (atau [from]).
 * - "quote": [text] = teks Arab (muncul di [from]), [items] = terjemahan per potong, [source];
 * - "compare": [label], dua [items] (kiri, kanan; `note` = keterangan kecil);
 * - "kinetic": [label], [items] = kata kunci besar yang saling menggantikan.
 *
 * @property from kata awal adegan; null = kata pemicu pertama di adegan.
 * @property to kata akhir adegan; null = beberapa detik setelah elemen terakhir.
 */
@Serializable
data class Scene(
    val type: String,
    val label: String? = null,
    val items: List<SceneItem> = emptyList(),
    val value: String? = null,
    val unit: String? = null,
    val icon: String? = null,
    val text: String? = null,
    val on: String? = null,
    val from: String? = null,
    val to: String? = null,
    /** Kutipan: sumber (mis. "QS. Al-Anbiya: 30"). */
    val source: String? = null,
) {
    companion object {
        const val CARDS = "cards"
        const val NUMBER = "number"
        const val PILL = "pill"
        const val QUOTE = "quote"
        const val COMPARE = "compare"
        const val KINETIC = "kinetic"

        /** Kartu ayat dari data Tanzil terverifikasi ([BrollSchedule]); tampilannya sama dengan [QUOTE]. */
        const val AYAH = "ayah"

        /** Adegan yang elemennya muncul per item (tiap item punya kata pemicu). */
        val ITEM_TYPES = setOf(CARDS, QUOTE, COMPARE, KINETIC)
    }
}

@Serializable
data class SceneItem(val text: String, val on: String, val icon: String? = null, val note: String? = null)
