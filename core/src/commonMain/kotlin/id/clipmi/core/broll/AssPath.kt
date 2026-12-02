package id.clipmi.core.broll

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Penyusun bentuk vektor ASS (`\p`). Koordinat pecahan disimpan apa adanya lalu ditulis dengan presisi seperempat
 * piksel (`\p3`). Lubang (cincin, dsb.) ditulis berlawanan arah dengan kontur luarnya, jadi benar baik dengan aturan
 * isi nonzero maupun even-odd.
 */
class AssPath {
    private val parts = mutableListOf<Pair<Char, DoubleArray>>()

    fun m(x: Double, y: Double) = apply { parts += 'm' to doubleArrayOf(x, y) }

    fun l(x: Double, y: Double) = apply { parts += 'l' to doubleArrayOf(x, y) }

    fun b(x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double) =
        apply { parts += 'b' to doubleArrayOf(x1, y1, x2, y2, x3, y3) }

    fun add(other: AssPath) = apply { parts += other.parts }

    /** Poligon tertutup dari pasangan x,y. */
    fun polygon(vararg xy: Double, reverse: Boolean = false) = apply {
        val points = xy.toList().chunked(2).let { if (reverse) it.reversed() else it }
        m(points[0][0], points[0][1])
        points.drop(1).forEach { l(it[0], it[1]) }
    }

    fun rect(x: Double, y: Double, w: Double, h: Double, reverse: Boolean = false) =
        polygon(x, y, x + w, y, x + w, y + h, x, y + h, reverse = reverse)

    /** Persegi bersudut membulat, searah jarum jam di layar (y ke bawah); [reverse] = berlawanan (lubang). */
    fun roundRect(x: Double, y: Double, w: Double, h: Double, radius: Double, reverse: Boolean = false) = apply {
        val r = radius.coerceIn(0.0, minOf(w, h) / 2)
        val c = r * (1 - KAPPA)
        val x2 = x + w
        val y2 = y + h
        if (!reverse) {
            m(x + r, y); l(x2 - r, y); b(x2 - c, y, x2, y + c, x2, y + r)
            l(x2, y2 - r); b(x2, y2 - c, x2 - c, y2, x2 - r, y2)
            l(x + r, y2); b(x + c, y2, x, y2 - c, x, y2 - r)
            l(x, y + r); b(x, y + c, x + c, y, x + r, y)
        } else {
            m(x + r, y); b(x + c, y, x, y + c, x, y + r)
            l(x, y2 - r); b(x, y2 - c, x + c, y2, x + r, y2)
            l(x2 - r, y2); b(x2 - c, y2, x2, y2 - c, x2, y2 - r)
            l(x2, y + r); b(x2, y + c, x2 - c, y, x2 - r, y)
        }
    }

    fun circle(cx: Double, cy: Double, r: Double, reverse: Boolean = false) = ellipse(cx, cy, r, r, reverse)

    fun ellipse(cx: Double, cy: Double, rx: Double, ry: Double, reverse: Boolean = false) = apply {
        val kx = rx * KAPPA
        val ky = ry * KAPPA
        if (!reverse) {
            m(cx, cy - ry)
            b(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy)
            b(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry)
            b(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy)
            b(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry)
        } else {
            m(cx, cy - ry)
            b(cx - kx, cy - ry, cx - rx, cy - ky, cx - rx, cy)
            b(cx - rx, cy + ky, cx - kx, cy + ry, cx, cy + ry)
            b(cx + kx, cy + ry, cx + rx, cy + ky, cx + rx, cy)
            b(cx + rx, cy - ky, cx + kx, cy - ry, cx, cy - ry)
        }
    }

    /** Cincin: lingkaran luar dikurangi lingkaran dalam. */
    fun ring(cx: Double, cy: Double, r: Double, thickness: Double) = circle(cx, cy, r).circle(cx, cy, r - thickness, reverse = true)

    /** Bintang bersudut [points], titik pertama tepat di atas. */
    fun star(cx: Double, cy: Double, outer: Double, inner: Double, points: Int = 5) = apply {
        val xy = DoubleArray(points * 4)
        for (i in 0 until points * 2) {
            val r = if (i % 2 == 0) outer else inner
            val angle = -PI / 2 + i * PI / points
            xy[2 * i] = cx + r * cos(angle)
            xy[2 * i + 1] = cy + r * sin(angle)
        }
        polygon(*xy)
    }

    /** Bintang delapan (dua persegi bertumpuk, searah): ornamen geometri Islami. */
    fun rub(cx: Double, cy: Double, r: Double) = apply {
        val s = r / sqrt(2.0)
        polygon(cx - s, cy - s, cx + s, cy - s, cx + s, cy + s, cx - s, cy + s)
        polygon(cx, cy - r, cx + r, cy, cx, cy + r, cx - r, cy)
    }

    /**
     * Digeser supaya titik terkecil di (0, 0). libass menengahkan gambar (`\an5`) dengan lebar bentuknya tetapi tetap
     * memakai titik asal gambar, jadi bentuk yang tidak mulai di (0, 0) akan meleset.
     */
    fun normalized(): AssPath {
        val xs = parts.flatMap { (_, v) -> v.filterIndexed { i, _ -> i % 2 == 0 } }
        val ys = parts.flatMap { (_, v) -> v.filterIndexed { i, _ -> i % 2 == 1 } }
        val minX = xs.minOrNull() ?: 0.0
        val minY = ys.minOrNull() ?: 0.0
        return AssPath().also { copy ->
            parts.forEach { (cmd, v) -> copy.parts += cmd to DoubleArray(v.size) { i -> v[i] - if (i % 2 == 0) minX else minY } }
        }
    }

    /** Teks perintah gambar untuk `\p3` (koordinat ×4), dengan skala dan geser. */
    fun ass(scale: Double = 1.0, dx: Double = 0.0, dy: Double = 0.0): String = buildString {
        var last = ' '
        for ((cmd, values) in parts) {
            if (isNotEmpty()) append(' ')
            if (cmd != last || cmd == 'm') { append(cmd); append(' ') }
            last = cmd
            values.forEachIndexed { i, v ->
                if (i > 0) append(' ')
                append(((v * scale + if (i % 2 == 0) dx else dy) * PRECISION).roundToInt())
            }
        }
    }

    companion object {
        /** Konstanta kurva Bezier untuk seperempat lingkaran. */
        const val KAPPA = 0.5523

        /** `\p3`: 1 satuan gambar = 1/4 piksel. */
        const val PRECISION = 4
        const val LEVEL = 3
    }
}

/**
 * Ikon sederhana sebagai bentuk vektor ASS pada kotak 100×100 (y ke bawah). Nama dari AI dicocokkan longgar
 * ([resolve]); yang tidak dikenal memakai titik.
 */
object BrollIcons {
    private val SHAPES: Map<String, () -> AssPath> = mapOf(
        "heart" to {
            AssPath().m(50.0, 90.0).b(22.0, 68.0, 4.0, 52.0, 4.0, 33.0).b(4.0, 17.0, 16.0, 7.0, 30.0, 7.0)
                .b(40.0, 7.0, 47.0, 13.0, 50.0, 21.0).b(53.0, 13.0, 60.0, 7.0, 70.0, 7.0)
                .b(84.0, 7.0, 96.0, 17.0, 96.0, 33.0).b(96.0, 52.0, 78.0, 68.0, 50.0, 90.0)
        },
        "clock" to {
            AssPath().ring(50.0, 50.0, 46.0, 10.0).roundRect(45.0, 20.0, 10.0, 35.0, 5.0).roundRect(50.0, 45.0, 26.0, 10.0, 5.0)
        },
        "hand" to {
            AssPath().roundRect(20.0, 46.0, 62.0, 48.0, 18.0)
                .roundRect(22.0, 22.0, 13.0, 40.0, 6.5).roundRect(37.0, 8.0, 13.0, 52.0, 6.5)
                .roundRect(52.0, 12.0, 13.0, 48.0, 6.5).roundRect(67.0, 24.0, 13.0, 36.0, 6.5)
                .polygon(78.0, 58.0, 92.0, 40.0, 100.0, 46.0, 84.0, 76.0)
        },
        "mic" to {
            AssPath().roundRect(33.0, 2.0, 34.0, 58.0, 17.0)
                .m(18.0, 40.0).l(27.0, 40.0).b(27.0, 58.0, 37.0, 68.0, 50.0, 68.0).b(63.0, 68.0, 73.0, 58.0, 73.0, 40.0)
                .l(82.0, 40.0).b(82.0, 62.0, 68.0, 76.0, 55.0, 77.0).l(55.0, 88.0).l(70.0, 88.0).l(70.0, 97.0)
                .l(30.0, 97.0).l(30.0, 88.0).l(45.0, 88.0).l(45.0, 77.0).b(32.0, 76.0, 18.0, 62.0, 18.0, 40.0)
        },
        "check" to { AssPath().polygon(10.0, 52.0, 24.0, 38.0, 41.0, 55.0, 77.0, 19.0, 91.0, 33.0, 41.0, 83.0) },
        "bolt" to { AssPath().polygon(60.0, 2.0, 16.0, 58.0, 45.0, 58.0, 36.0, 98.0, 84.0, 38.0, 55.0, 38.0) },
        "spark" to {
            AssPath().m(50.0, 0.0).b(54.0, 34.0, 66.0, 46.0, 100.0, 50.0).b(66.0, 54.0, 54.0, 66.0, 50.0, 100.0)
                .b(46.0, 66.0, 34.0, 54.0, 0.0, 50.0).b(34.0, 46.0, 46.0, 34.0, 50.0, 0.0)
        },
        "star" to { AssPath().star(50.0, 54.0, 50.0, 21.0) },
        "book" to {
            AssPath().m(6.0, 16.0).b(24.0, 10.0, 38.0, 12.0, 47.0, 21.0).l(47.0, 92.0).b(38.0, 83.0, 24.0, 81.0, 6.0, 87.0)
                .m(53.0, 21.0).b(62.0, 12.0, 76.0, 10.0, 94.0, 16.0).l(94.0, 87.0).b(76.0, 81.0, 62.0, 83.0, 53.0, 92.0)
        },
        "globe" to {
            AssPath().ring(50.0, 50.0, 46.0, 8.0).ellipse(50.0, 50.0, 18.0, 42.0).ellipse(50.0, 50.0, 11.0, 35.0, reverse = true)
                .rect(8.0, 46.0, 84.0, 8.0)
        },
        "orbit" to {
            AssPath().circle(50.0, 50.0, 13.0).ellipse(50.0, 50.0, 48.0, 20.0).ellipse(50.0, 50.0, 41.0, 13.0, reverse = true)
                .circle(84.0, 34.0, 7.0)
        },
        "infinity" to {
            AssPath().ellipse(28.0, 50.0, 26.0, 22.0).ellipse(28.0, 50.0, 16.0, 12.0, reverse = true)
                .ellipse(72.0, 50.0, 26.0, 22.0).ellipse(72.0, 50.0, 16.0, 12.0, reverse = true)
        },
        "cross" to {
            AssPath().polygon(18.0, 6.0, 50.0, 38.0, 82.0, 6.0, 94.0, 18.0, 62.0, 50.0, 94.0, 82.0, 82.0, 94.0, 50.0, 62.0, 18.0, 94.0, 6.0, 82.0, 38.0, 50.0, 6.0, 18.0)
        },
        "question" to {
            AssPath().m(28.0, 32.0).b(28.0, 14.0, 40.0, 4.0, 52.0, 4.0).b(66.0, 4.0, 76.0, 14.0, 76.0, 28.0)
                .b(76.0, 42.0, 66.0, 48.0, 58.0, 54.0).l(58.0, 68.0).l(44.0, 68.0).l(44.0, 48.0)
                .b(52.0, 42.0, 62.0, 38.0, 62.0, 28.0).b(62.0, 22.0, 58.0, 17.0, 52.0, 17.0).b(46.0, 17.0, 42.0, 22.0, 42.0, 32.0)
                .circle(51.0, 86.0, 9.0)
        },
        "rub" to { AssPath().rub(50.0, 50.0, 50.0) },
        "dot" to { AssPath().circle(50.0, 50.0, 26.0) },
    )

    private val ALIASES = mapOf(
        "love" to "heart", "hati" to "heart", "time" to "clock", "waktu" to "clock", "jam" to "clock",
        "doa" to "hand", "pray" to "hand", "stop" to "hand", "speak" to "mic", "quote" to "mic", "voice" to "mic",
        "done" to "check", "ok" to "check", "yes" to "check", "energy" to "bolt", "zap" to "bolt", "power" to "bolt",
        "sparkle" to "spark", "idea" to "spark", "bigbang" to "spark", "quran" to "book", "read" to "book",
        "world" to "globe", "earth" to "globe", "universe" to "orbit", "atom" to "orbit", "science" to "orbit",
        "forever" to "infinity", "no" to "cross", "x" to "cross", "help" to "question", "why" to "question",
    )

    fun names(): Set<String> = SHAPES.keys

    fun resolve(name: String?): String {
        val key = name.orEmpty().lowercase().filter { it.isLetter() }
        return when {
            key in SHAPES -> key
            key in ALIASES -> ALIASES.getValue(key)
            else -> "dot"
        }
    }

    /** Ikon dalam kotak [size] piksel, digeser ke (0, 0) supaya `\an5` tepat di tengah. */
    fun path(name: String?, size: Double): String = SHAPES.getValue(resolve(name))().normalized().ass(size / 100.0)
}
