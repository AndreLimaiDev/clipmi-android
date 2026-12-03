package id.clipmi.core.broll

import id.clipmi.core.php.Php
import id.clipmi.core.render.Rect

/**
 * Bagian adegan yang diam: [start]–[end] (detik video hasil, kelipatan 0,01). Saat render, frame pertama di [start]
 * digambari `broll-still.ass` (lapisan yang diam), dipotong menjadi [pieces] (koordinat layar, genap), lalu ditempel
 * ulang dengan `overlay` sampai [end], menggantikan puluhan lapisan libass yang ditimpa ulang setiap frame. Isi
 * [pieces] selalu buram penuh (latar dan kartu adegan). Bagian [partial]: hanya lapisan bawah yang diam; event di
 * atasnya (teks yang masih tersapu masuk) ada di `broll-top.ass`, yang digambar di atas potongan.
 */
data class BrollStill(val start: Double, val end: Double, val pieces: List<Rect>, val partial: Boolean = false)

/**
 * B-roll untuk render: [ass] (`broll.ass`, di bawah potongan frame diam) tanpa lapisan yang diganti frame diam,
 * [still] (`broll-still.ass`) berisi lapisan diam yang digambar di frame pertama tiap bagian diam, [top]
 * (`broll-top.ass`) berisi event di atas bagian diam sebagian, [full] (sama dengan pratinjau), dan daftar bagian diam
 * [stills]. Tanpa bagian diam [ass] sama dengan [full].
 */
data class BrollRender(val full: String, val ass: String, val still: String, val top: String, val stills: List<BrollStill>)

/** Event ASS adegan grafis; waktu dalam detik video hasil. */
internal data class BrollEvent(val layer: Int, val start: Double, val end: Double, val text: String) {
    val startMs: Int get() = centis(maxOf(0.0, start)) * 10
    val endMs: Int get() = centis(end) * 10

    // Sama dengan pembulatan waktu [id.clipmi.core.render.AssWriter.time].
    private fun centis(seconds: Double) = Php.roundInt(seconds * 100)
}

/**
 * Tag animasi ASS yang dipakai [BrollAss]: `\t`, `\move`, `\fad`. Dipakai untuk mencari kapan adegan diam dan
 * menulis keadaan akhir event (animasi dianggap sudah selesai).
 */
internal object BrollTags {

    /** Pemanggilan `\nama(...)` dengan argumen tingkat atas (koma di dalam kurung bersarang tidak memisah). */
    private class Call(val first: Int, val last: Int, val args: List<String>)

    private fun calls(text: String, name: String): List<Call> {
        val result = mutableListOf<Call>()
        val head = "\\$name("
        var from = 0
        while (true) {
            val at = text.indexOf(head, from)
            if (at < 0) break
            var depth = 0
            var i = at + head.length - 1
            val args = mutableListOf<String>()
            var argStart = i + 1
            while (i < text.length) {
                val ch = text[i]
                if (ch == '(') depth++
                else if (ch == ')') {
                    depth--
                    if (depth == 0) break
                } else if (ch == ',' && depth == 1) {
                    args += text.substring(argStart, i)
                    argStart = i + 1
                }
                i++
            }
            if (i >= text.length) break
            args += text.substring(argStart, i)
            result += Call(at, i, args)
            from = i + 1
        }
        return result
    }

    private fun replace(text: String, name: String, transform: (List<String>) -> String): String {
        val found = calls(text, name)
        if (found.isEmpty()) return text
        val out = StringBuilder()
        var from = 0
        for (call in found) {
            out.append(text, from, call.first).append(transform(call.args))
            from = call.last + 1
        }
        return out.append(text, from, text.length).toString()
    }

    private fun number(arg: String): Int? = arg.trim().toDoubleOrNull()?.toInt()

    /**
     * Lama animasi masuk event (ms sejak awal event): pudar masuk dan akhir `\t`/`\move` terlama. Null bila ada
     * animasi sepanjang event (`\t` atau `\move` tanpa waktu, `\fade`), jadi event tidak pernah diam.
     */
    fun settleMs(text: String): Int? {
        if (text.contains("\\fade(")) return null
        var ms = calls(text, "fad").maxOfOrNull { number(it.args.getOrNull(0) ?: "") ?: 0 } ?: 0
        for (t in calls(text, "t")) {
            if (t.args.size < 3) return null
            ms = maxOf(ms, number(t.args[1]) ?: return null)
        }
        for (m in calls(text, "move")) {
            if (m.args.size < 6) return null
            ms = maxOf(ms, number(m.args[5]) ?: return null)
        }
        return ms
    }

    /** Lama pudar keluar event (ms sebelum akhir event). */
    fun fadeOutMs(text: String): Int = calls(text, "fad").maxOfOrNull { number(it.args.getOrNull(1) ?: "") ?: 0 } ?: 0

    /** Event tanpa pudar keluar (bagian sebelum diam berhenti tepat saat frame diam mulai). */
    fun withoutFadeOut(text: String): String = replace(text, "fad") { "\\fad(${it.getOrElse(0) { "0" }},0)" }

    /** Keadaan akhir event: isi `\t` diterapkan langsung, `\move` jadi `\pos` tujuan, tanpa pudar masuk. */
    fun settled(text: String): String {
        var result = replace(text, "t") { it.last() }
        result = replace(result, "move") { "\\pos(${it[2]},${it[3]})" }
        return replace(result, "fad") { "\\fad(0,${it.getOrElse(1) { "0" }})" }
    }
}

/** Jendela diam [first]–[second] (ms, kelipatan 10) untuk event satu adegan; null bila terlalu singkat. */
internal fun stillWindow(events: List<BrollEvent>, minimumMs: Int): Pair<Int, Int>? {
    if (events.isEmpty()) return null
    val settle = events.map { BrollTags.settleMs(it.text) ?: return null }
    val lastEnd = events.maxOf { it.endMs }
    // Mulai dari awal pudar keluar event yang bertahan sampai akhir adegan, lalu dipersempit sampai semua event yang
    // melintasi jendela sudah selesai beranimasi di awalnya dan belum memudar di akhirnya.
    var end = events.indices.filter { events[it].endMs == lastEnd }.minOf { lastEnd - BrollTags.fadeOutMs(events[it].text) }
    end -= end.mod(10)
    while (true) {
        val active = events.indices.filter { events[it].startMs < end }
        if (active.isEmpty()) return null
        var start = active.maxOf { events[it].startMs + settle[it] }
        start += (10 - start.mod(10)).mod(10)
        val crossing = active.filter { events[it].endMs > start }
        var next = crossing.minOfOrNull { events[it].endMs - BrollTags.fadeOutMs(events[it].text) } ?: end
        next -= next.mod(10)
        if (next >= end) return if (end - start >= minimumMs) start to end else null
        end = next
    }
}

/**
 * Jendela diam sebagian sebelum jendela diam penuh yang mulai di [endMs]: awal paling dini (≥ [coverFromMs], saat
 * panggung sudah tertutup buram penuh oleh lapisan ≤ [coverTop] yang diam) ketika semua event yang masih bergerak di
 * jendela itu berada di atas [coverTop]. Event diam (sudah selesai beranimasi, bertahan sampai [endMs] tanpa memudar)
 * di bawah lapisan bergerak terendah ikut frame diam; event diam lain tetap digambar libass bersama yang bergerak,
 * jadi urutan lapisan tidak berubah. Hasil: awal (ms, kelipatan 10) dan indeks event yang ikut frame diam; null bila
 * tidak ada atau lebih singkat dari [minimumMs].
 */
internal fun partialWindow(events: List<BrollEvent>, coverFromMs: Int, coverTop: Int, endMs: Int, minimumMs: Int): Pair<Int, List<Int>>? {
    val settle = events.map { BrollTags.settleMs(it.text) }
    val candidates = (events.indices.flatMap { i -> listOfNotNull(events[i].startMs, settle[i]?.let { events[i].startMs + it }) } + coverFromMs)
        .map { it + (10 - it.mod(10)).mod(10) }
        .filter { it >= coverFromMs && endMs - it >= minimumMs }
        .distinct().sorted()
    for (t in candidates) {
        val crossing = events.indices.filter { events[it].startMs < endMs && events[it].endMs > t }
        val still = crossing.filter { i ->
            val e = events[i]
            val s = settle[i]
            s != null && e.startMs <= t && e.startMs + s <= t && e.endMs - BrollTags.fadeOutMs(e.text) >= endMs
        }
        val lowest = (crossing - still.toSet()).minOfOrNull { events[it].layer } ?: Int.MAX_VALUE
        if (lowest <= coverTop) continue
        val frozen = still.filter { events[it].layer < lowest }
        if (frozen.isNotEmpty()) return t to frozen
    }
    return null
}

/** Bagian event di [startMs]–[endMs] dalam keadaan akhir (isi frame diam). */
internal fun settledWithin(events: List<BrollEvent>, startMs: Int, endMs: Int): List<BrollEvent> = events
    .filter { it.startMs < endMs && it.endMs > startMs }
    .map { e -> e.copy(start = maxOf(e.startMs, startMs) / 1000.0, end = minOf(e.endMs, endMs) / 1000.0, text = BrollTags.withoutFadeOut(BrollTags.settled(e.text))) }

/**
 * Event satu adegan untuk `broll.ass`: bagian sebelum [startMs] tanpa pudar keluar, bagian sesudah [endMs] dalam
 * keadaan akhir; yang seluruhnya di dalam jendela diam dibuang (frame diam yang menggantikannya).
 */
internal fun cutForStill(events: List<BrollEvent>, startMs: Int, endMs: Int): List<BrollEvent> = events.flatMap { e ->
    if (e.endMs <= startMs || e.startMs >= endMs) return@flatMap listOf(e)
    listOfNotNull(
        if (e.startMs < startMs) e.copy(end = startMs / 1000.0, text = BrollTags.withoutFadeOut(e.text)) else null,
        if (e.endMs > endMs) e.copy(start = endMs / 1000.0, text = BrollTags.settled(e.text)) else null,
    )
}
