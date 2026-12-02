package id.clipmi.core.broll

import id.clipmi.core.transcript.Word

/** Item adegan beserta waktu kata pemicunya (detik, relatif terhadap awal klip). */
data class TimedItem(val item: SceneItem, val at: Double)

/**
 * Adegan yang sudah diberi waktu. [at] = waktu elemen utama (angka/pil); untuk kartu = waktu kartu pertama.
 * [end] sudah dipotong supaya tidak menimpa adegan berikutnya.
 */
data class TimedScene(val scene: Scene, val start: Double, val end: Double, val at: Double, val items: List<TimedItem> = emptyList())

/**
 * Mencocokkan kata pemicu naskah adegan dengan kata bertimestamp transkrip klip. Pencarian berjalan maju (adegan dan
 * item mengikuti urutan bicara), jadi kata yang sering muncul tetap jatuh di tempat yang benar. Elemen yang kata
 * pemicunya tidak ditemukan dibuang; waktu tidak pernah dikarang.
 */
object TriggerMatcher {
    /** Adegan bertahan sebentar setelah kata `to` selesai diucapkan. */
    const val HOLD = 0.5

    /** Tanpa kata `to`: adegan bertahan selama ini setelah elemen terakhir muncul. */
    const val TAIL = 2.6

    /** Kata `to` yang jauh setelah elemen terakhir (mungkin kata yang sama di kalimat lain) diabaikan. */
    const val MAX_HOLD = 8.0

    /** Adegan yang lebih pendek dari ini dibuang (berkedip). */
    const val MIN_SCENE = 0.8

    /** Jeda minimal antara akhir satu adegan dan awal adegan berikutnya. */
    private const val GAP = 0.05

    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    fun normalize(text: String): String = NON_WORD.replace(text.lowercase(), "")

    /** [words] urut waktu dan relatif terhadap awal klip; [duration] = panjang klip. */
    fun match(script: SceneScript, words: List<Word>, duration: Double): List<TimedScene> {
        val keys = words.map { normalize(it.text) }
        val found = mutableListOf<TimedScene>()
        var cursor = 0

        for (scene in script.scenes) {
            val fromAt = scene.from?.let { find(keys, it, cursor) }
            var next = fromAt?.first ?: cursor
            var last: Int

            val items = mutableListOf<TimedItem>()
            val at: Double
            if (scene.type in Scene.ITEM_TYPES) {
                for (item in scene.items) {
                    val hit = find(keys, item.on, next) ?: continue
                    items += TimedItem(item, words[hit.first].start)
                    next = hit.last + 1
                }
                if (items.isEmpty()) continue
                at = items.first().at
                last = next - 1
            } else {
                val trigger = scene.on ?: scene.from ?: continue
                val hit = (if (trigger == scene.from) fromAt else null) ?: find(keys, trigger, next) ?: continue
                at = words[hit.first].start
                last = hit.last
            }

            val start = minOf(fromAt?.let { words[it.first].start } ?: at, at)
            val lastAt = items.lastOrNull()?.at ?: at
            // Kata `to` boleh sama dengan kata pemicu terakhir (mis. item terakhir "berdoa", to "berdoa").
            val toAt = scene.to?.let { to -> find(keys, to, last)?.takeIf { it.first == last } ?: find(keys, to, last + 1) }
                ?.takeIf { words[it.last].end - lastAt <= MAX_HOLD }
            val end = if (toAt != null) maxOf(words[toAt.last].end + HOLD, lastAt + 1.2) else lastAt + TAIL
            if (toAt != null) last = maxOf(last, toAt.last)

            found += TimedScene(scene, start, minOf(end, duration), at, items)
            cursor = last + 1
        }

        // Adegan tidak boleh saling menimpa: yang lebih dulu dipotong sampai adegan berikutnya mulai.
        val sorted = found.sortedBy { it.start }
        return sorted.mapIndexedNotNull { i, scene ->
            val nextStart = sorted.getOrNull(i + 1)?.start ?: Double.MAX_VALUE
            val end = minOf(scene.end, nextStart - GAP)
            if (end - scene.start < MIN_SCENE) null else scene.copy(end = end)
        }
    }

    /**
     * Indeks kata pertama..terakhir frasa [trigger] di [keys] mulai dari [from]: cocok persis dulu, lalu awalan kata
     * (imbuhan -nya/-lah/-kan) untuk pemicu satu kata minimal 4 huruf.
     */
    private fun find(keys: List<String>, trigger: String, from: Int): IntRange? {
        val tokens = trigger.split(Regex("\\s+")).map(::normalize).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val start = maxOf(0, from)
        for (i in start..keys.size - tokens.size) {
            if (tokens.indices.all { keys[i + it] == tokens[it] }) return i until i + tokens.size
        }
        if (tokens.size == 1 && tokens[0].length >= 4) {
            for (i in start until keys.size) if (keys[i].startsWith(tokens[0])) return i..i
        }
        return null
    }
}
