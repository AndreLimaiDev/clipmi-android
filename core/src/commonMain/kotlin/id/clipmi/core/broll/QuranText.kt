package id.clipmi.core.broll

/**
 * Teks Al-Qur'an (rasm Utsmani) dan terjemahan Kemenag dari Tanzil, dibaca dari berkas aslinya
 * (`assets/quran/quran-uthmani.txt`, `assets/quran/id.indonesian.txt`; format `surah|ayat|teks`, komentar `#`).
 * Teks tidak pernah diubah: kartu ayat hanya menampilkannya (syarat lisensi Tanzil). Berkas dikunci SHA-256 di tes.
 */
class QuranText private constructor(
    private val arabic: Map<Int, List<String>>,
    private val translation: Map<Int, List<String>>,
) {
    /** Jumlah ayat surah [surah] (1..114), atau 0 bila tidak ada. */
    fun ayahCount(surah: Int): Int = arabic[surah]?.size ?: 0

    /** Total ayat di data (6.236 untuk mushaf lengkap). */
    val totalAyahs: Int get() = arabic.values.sumOf { it.size }

    /** Rujukan valid bila surah ada dan rentang ayatnya di dalam surah itu. */
    fun isValid(ref: AyahRef): Boolean = ref.from in 1..ayahCount(ref.surah) && ref.to in ref.from..ayahCount(ref.surah)

    fun arabic(ref: AyahRef): List<String> = slice(arabic, ref)

    fun translation(ref: AyahRef): List<String> = slice(translation, ref)

    private fun slice(source: Map<Int, List<String>>, ref: AyahRef): List<String> {
        if (!isValid(ref)) return emptyList()
        val verses = source[ref.surah] ?: return emptyList()
        return (ref.from..ref.to).mapNotNull { verses.getOrNull(it - 1) }
    }

    companion object {
        const val ARABIC_FILE = "quran-uthmani.txt"
        const val TRANSLATION_FILE = "id.indonesian.txt"

        /** Basmalah yang di data Tanzil menyatu di awal ayat 1 setiap surah (kecuali Al-Fatihah dan At-Taubah). */
        const val BASMALA = "بِسْمِ ٱللَّهِ " +
            "ٱلرَّحْمَـٰنِ ٱلرَّحِيمِ"

        /** Isi kedua berkas Tanzil; null bila salah satunya rusak (jumlah ayat per surah tidak sama). */
        fun parse(arabicText: String, translationText: String): QuranText? {
            val arabic = lines(arabicText)
            val translation = lines(translationText)
            if (arabic.size != 114 || arabic.keys != translation.keys) return null
            if (arabic.any { (surah, verses) -> translation[surah]?.size != verses.size }) return null
            return QuranText(arabic, translation)
        }

        private fun lines(text: String): Map<Int, List<String>> {
            val result = LinkedHashMap<Int, MutableList<String>>()
            for (raw in text.lineSequence()) {
                val line = raw.trimEnd('\r')
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split('|', limit = 3)
                if (parts.size != 3) continue
                val surah = parts[0].toIntOrNull() ?: continue
                val ayah = parts[1].toIntOrNull() ?: continue
                val verses = result.getOrPut(surah) { mutableListOf() }
                if (ayah != verses.size + 1) continue
                verses += parts[2]
            }
            return result
        }
    }
}

/** Rujukan ayat: surah dan rentang ayat (inklusif). Teks: `"21:30"` atau `"2:153-154"`. */
data class AyahRef(val surah: Int, val from: Int, val to: Int = from) {
    override fun toString(): String = if (to == from) "$surah:$from" else "$surah:$from-$to"

    /** Sumber di kartu: "QS. Al-Anbiya' [21]: 30" atau "QS. Al-Baqarah [2]: 153–154". */
    fun label(): String = "QS. ${Surahs.name(surah)} [$surah]: " + if (to == from) "$from" else "$from–$to"

    companion object {
        private val PATTERN = Regex("""^\s*(?:QS\.?\s*)?(\d{1,3})\s*[:.]\s*(\d{1,3})(?:\s*[-–]\s*(\d{1,3}))?\s*$""", RegexOption.IGNORE_CASE)

        fun parse(text: String?): AyahRef? {
            val m = PATTERN.find(text ?: return null) ?: return null
            val surah = m.groupValues[1].toInt()
            val from = m.groupValues[2].toInt()
            val to = m.groupValues[3].toIntOrNull() ?: from
            return if (surah in 1..114 && from >= 1 && to >= from) AyahRef(surah, from, to) else null
        }
    }
}

/** Nama surah (transliterasi Indonesia, gaya Kemenag) untuk sumber kartu dan pencarian di editor. */
object Surahs {
    val NAMES: List<String> = listOf(
        "Al-Fatihah", "Al-Baqarah", "Ali 'Imran", "An-Nisa'", "Al-Ma'idah", "Al-An'am", "Al-A'raf", "Al-Anfal",
        "At-Taubah", "Yunus", "Hud", "Yusuf", "Ar-Ra'd", "Ibrahim", "Al-Hijr", "An-Nahl", "Al-Isra'", "Al-Kahf",
        "Maryam", "Taha", "Al-Anbiya'", "Al-Hajj", "Al-Mu'minun", "An-Nur", "Al-Furqan", "Asy-Syu'ara'", "An-Naml",
        "Al-Qasas", "Al-'Ankabut", "Ar-Rum", "Luqman", "As-Sajdah", "Al-Ahzab", "Saba'", "Fatir", "Yasin",
        "As-Saffat", "Sad", "Az-Zumar", "Gafir", "Fussilat", "Asy-Syura", "Az-Zukhruf", "Ad-Dukhan", "Al-Jasiyah",
        "Al-Ahqaf", "Muhammad", "Al-Fath", "Al-Hujurat", "Qaf", "Az-Zariyat", "At-Tur", "An-Najm", "Al-Qamar",
        "Ar-Rahman", "Al-Waqi'ah", "Al-Hadid", "Al-Mujadilah", "Al-Hasyr", "Al-Mumtahanah", "As-Saff",
        "Al-Jumu'ah", "Al-Munafiqun", "At-Tagabun", "At-Talaq", "At-Tahrim", "Al-Mulk", "Al-Qalam", "Al-Haqqah",
        "Al-Ma'arij", "Nuh", "Al-Jinn", "Al-Muzzammil", "Al-Muddassir", "Al-Qiyamah", "Al-Insan", "Al-Mursalat",
        "An-Naba'", "An-Nazi'at", "'Abasa", "At-Takwir", "Al-Infitar", "Al-Mutaffifin", "Al-Insyiqaq", "Al-Buruj",
        "At-Tariq", "Al-A'la", "Al-Gasyiyah", "Al-Fajr", "Al-Balad", "Asy-Syams", "Al-Lail", "Ad-Duha",
        "Asy-Syarh", "At-Tin", "Al-'Alaq", "Al-Qadr", "Al-Bayyinah", "Az-Zalzalah", "Al-'Adiyat", "Al-Qari'ah",
        "At-Takasur", "Al-'Asr", "Al-Humazah", "Al-Fil", "Quraisy", "Al-Ma'un", "Al-Kausar", "Al-Kafirun",
        "An-Nasr", "Al-Lahab", "Al-Ikhlas", "Al-Falaq", "An-Nas",
    )

    fun name(surah: Int): String = NAMES.getOrNull(surah - 1) ?: "Surah $surah"

    private val NON_LETTER = Regex("[^a-z0-9]")

    private fun key(text: String) = NON_LETTER.replace(text.lowercase(), "")

    /**
     * Nomor surah yang cocok dengan [query]: nomor persis, atau nama tanpa tanda baca dan awalan "al-/an-/…" (mis.
     * "anbiya", "al anbiya", "baqarah"). Kosong = semua.
     */
    fun search(query: String): List<Int> {
        val q = key(query)
        if (q.isEmpty()) return (1..114).toList()
        q.toIntOrNull()?.let { n -> return if (n in 1..114) listOf(n) else emptyList() }
        return (1..114).filter { surah ->
            val name = key(name(surah))
            val bare = key(name(surah).substringAfter('-', name(surah)))
            name.contains(q) || bare.startsWith(q)
        }
    }
}
