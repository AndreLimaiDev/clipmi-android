package id.clipmi.core.broll

import id.clipmi.core.render.ClipCuts
import id.clipmi.core.render.ClipSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * B-roll satu klip (kolom `clips.broll`, JSON). Waktu adegan dalam **detik video sumber** (seperti `cuts`), sehingga
 * ikut bergeser bila klip dipotong; adegan di luar klip atau di bagian yang dibuang diabaikan saat render.
 *
 * @property theme [BrollSettings.LIGHT]/[BrollSettings.DARK]; null = ikut Pengaturan.
 * @property coverage [BrollStage.AREA]/[BrollStage.FULL]; null = ikut Pengaturan.
 */
@Serializable
data class BrollPlan(
    val theme: String? = null,
    val coverage: String? = null,
    val scenes: List<BrollScene> = emptyList(),
) {
    /** Adegan urut waktu. */
    fun sorted(): BrollPlan = copy(scenes = scenes.sortedBy { it.start })

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** JSON rusak atau kosong menjadi rencana kosong. */
        fun parse(value: String?): BrollPlan =
            value?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() } ?: BrollPlan()

        /** Rencana kosong disimpan sebagai null (kolom tetap NULL). */
        fun encode(plan: BrollPlan): String? = if (plan == BrollPlan()) null else JSON.encodeToString(serializer(), plan)
    }
}

/**
 * Satu adegan. Tahap 1 hanya kartu ayat (`type = "ayah"`, [ref] = `"21:30"`); templat lain (`cards`, `number`, …)
 * memakai field [Scene] dan datang di Tahap 2.
 */
@Serializable
data class BrollScene(
    val type: String,
    val start: Double,
    val end: Double,
    val ref: String? = null,
) {
    companion object {
        const val AYAH = "ayah"
    }
}

/** Kunci dan nilai bawaan Pengaturan B-roll (tabel `app_settings`), sama untuk Android, iPhone, dan desktop. */
object BrollSettings {
    /** "1" = menyala; bawaan mati. */
    const val KEY_ENABLED = "render.broll"
    const val KEY_THEME = "render.broll_theme"
    const val KEY_COVERAGE = "render.broll_coverage"

    const val LIGHT = "light"
    const val DARK = "dark"

    const val DEFAULT_THEME = LIGHT
    const val DEFAULT_COVERAGE = BrollStage.AREA

    val THEMES = listOf(LIGHT, DARK)
    val COVERAGES = listOf(BrollStage.AREA, BrollStage.FULL)

    /** Label pilihan di Pengaturan dan editor (nilai ke label). */
    val THEME_LABELS = listOf(LIGHT to "Terang", DARK to "Gelap")
    val COVERAGE_LABELS = listOf(BrollStage.AREA to "Area video", BrollStage.FULL to "Penuh layar")

    /** Batas total tutupan B-roll per klip (keputusan 2 Desember 2026); hanya peringatan untuk adegan manual. */
    const val MAX_COVER = 0.4

    fun theme(value: String?): String = value?.takeIf { it in THEMES } ?: DEFAULT_THEME

    fun coverage(value: String?): String = value?.takeIf { it in COVERAGES } ?: DEFAULT_COVERAGE
}

/** Masukan render/pratinjau B-roll: rencana klip, tema dan cakupan yang berlaku, dan data ayat (null = belum dimuat). */
class BrollInput(val plan: BrollPlan, val theme: String, val coverage: String, val quran: QuranText?) {
    companion object {
        /** Rencana klip dengan pengaturan sebagai bawaan; null bila B-roll mati atau rencananya kosong. */
        fun of(enabled: Boolean, broll: String?, theme: String?, coverage: String?, quran: QuranText?): BrollInput? {
            if (!enabled) return null
            val plan = BrollPlan.parse(broll)
            if (plan.scenes.isEmpty()) return null
            return BrollInput(plan, BrollSettings.theme(plan.theme ?: theme), BrollSettings.coverage(plan.coverage ?: coverage), quran)
        }
    }
}

/** Menyusun adegan rencana menjadi [TimedScene] dalam waktu video hasil (tanpa bagian yang dibuang). */
object BrollSchedule {
    /** Adegan yang lebih pendek dari ini (setelah dipotong) dibuang. */
    const val MIN_SCENE = TriggerMatcher.MIN_SCENE

    private const val GAP = 0.05

    fun timed(clip: ClipSpec, plan: BrollPlan, quran: QuranText?): List<TimedScene> {
        val cuts = clip.cutRanges()
        val length = clip.outputDuration()
        val map = { t: Double -> ClipCuts.map(cuts, clip.startTime, t.coerceIn(clip.startTime, clip.endTime)) }
        val scenes = plan.sorted().scenes.mapNotNull { scene ->
            val start = map(scene.start).coerceIn(0.0, length)
            val end = map(scene.end).coerceIn(0.0, length)
            if (end - start < MIN_SCENE) return@mapNotNull null
            when (scene.type) {
                BrollScene.AYAH -> ayah(scene, start, end, quran ?: return@mapNotNull null)
                else -> null
            }
        }
        // Adegan tidak boleh saling menimpa: yang lebih dulu berhenti sesaat sebelum adegan berikutnya.
        return scenes.mapIndexedNotNull { i, scene ->
            val next = scenes.getOrNull(i + 1)?.start ?: Double.MAX_VALUE
            val end = minOf(scene.end, next - GAP)
            if (end - scene.start < MIN_SCENE) null else scene.copy(end = end)
        }
    }

    /**
     * Kartu ayat: teks Arab dan terjemahan dari data Tanzil (tidak diubah), penanda nomor di akhir tiap ayat,
     * basmalah di baris sendiri. Terjemahan tampil utuh setelah teks Arab (item ber-`at` = awal adegan).
     */
    private fun ayah(scene: BrollScene, start: Double, end: Double, quran: QuranText): TimedScene? {
        val ref = AyahRef.parse(scene.ref) ?: return null
        if (!quran.isValid(ref)) return null
        val arabic = AyahCard.arabic(ref, quran)
        val translation = AyahCard.translation(ref, quran)
        val card = Scene(type = Scene.AYAH, text = arabic, source = ref.label(), items = listOf(SceneItem(translation, "")))
        return TimedScene(card, start, end, start, listOf(TimedItem(card.items[0], start)))
    }
}

/** Teks kartu ayat dan batas panjangnya. */
object AyahCard {
    /**
     * Batas panjang (huruf) supaya kartu tetap terbaca di layar 9:16; rentang yang lebih panjang ditolak editor.
     * Diukur dari render contoh: kartu muat ±2 ayat sedang.
     */
    const val MAX_ARABIC = 340
    const val MAX_TRANSLATION = 520

    fun arabic(ref: AyahRef, quran: QuranText): String {
        val verses = quran.arabic(ref)
        return verses.mapIndexed { i, verse ->
            val number = ref.from + i
            val text = if (number == 1 && ref.surah != 1 && ref.surah != 9 && verse.startsWith(QuranText.BASMALA + " ")) {
                QuranText.BASMALA + "\n" + verse.removePrefix(QuranText.BASMALA + " ")
            } else {
                verse
            }
            // Nomor ayat dalam kurung hias (U+FD3F, angka Arab, U+FD3E), disambung spasi tak terputus supaya tidak
            // terpisah ke baris lain. U+06DD tidak dipakai: libass membentuk angka (AN, kiri-ke-kanan) terpisah dari
            // penandanya sehingga nomornya tidak masuk ke dalam lingkaran.
            "$text ﴿${arabicDigits(number)}﴾"
        }.joinToString(" ")
    }

    fun translation(ref: AyahRef, quran: QuranText): String {
        val verses = quran.translation(ref)
        return if (verses.size == 1) verses[0] else verses.mapIndexed { i, verse -> "(${ref.from + i}) $verse" }.joinToString(" ")
    }

    /** Rentang yang terlalu panjang untuk satu kartu. */
    fun tooLong(ref: AyahRef, quran: QuranText): Boolean =
        arabic(ref, quran).length > MAX_ARABIC || translation(ref, quran).length > MAX_TRANSLATION

    private fun arabicDigits(n: Int): String = n.toString().map { '٠' + (it - '0') }.joinToString("")
}
