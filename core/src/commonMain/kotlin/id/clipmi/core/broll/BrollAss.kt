package id.clipmi.core.broll

import id.clipmi.core.render.AssWriter
import id.clipmi.core.render.CaptionStyle
import id.clipmi.core.render.Composition
import id.clipmi.core.render.Fonts
import id.clipmi.core.render.Rect
import id.clipmi.core.render.TextMeasurer
import kotlin.math.pow
import kotlin.math.roundToInt

/** Warna dan font adegan grafis. Aksen = warna sorotan subtitle, supaya adegan dan subtitle serasi. */
data class BrollTheme(
    val background: String = "#F4F2ED",
    val grid: String = "#E2E1DD",
    val card: String = "#FFFFFF",
    val ink: String = "#17171B",
    val muted: String = "#8A877F",
    val accent: String = "#E5322D",
    val accentSoft: String = "#FBE7E5",
    val ring: String = "#DCD8CF",
    val font: String = Fonts.DEFAULT,
    val bold: Boolean = true,
    /** Garis tepi kartu (tema gelap: bayangan tidak terlihat di latar gelap); null = tanpa garis. */
    val stroke: String? = null,
    /** Pola latar: [GRID] kisi atau [STARS] bintang delapan (geometri Islami). */
    val pattern: String = GRID,
    /** Lapisan gelap transparan untuk adegan kata kinetik (video tetap terlihat di belakangnya). */
    val scrim: String = "#0C0E12",
    val arabicFont: String = "Amiri",
    val serifFont: String = "Instrument Serif",
    val displayFont: String = "Anton",
) {
    companion object {
        const val GRID = "grid"
        const val STARS = "stars"

        fun from(style: CaptionStyle): BrollTheme {
            val accent = style.highlightColor ?: "#E5322D"
            val font = style.fontFamily ?: Fonts.DEFAULT
            return BrollTheme(accent = accent, accentSoft = mix(accent, "#FFFFFF", 0.88), font = font, bold = Fonts.isBold(font))
        }

        /** Tema gelap: latar hitam kebiruan berpola bintang delapan, kartu abu tua bergaris tepi. */
        fun dark(style: CaptionStyle, arabicFont: String = "Amiri"): BrollTheme {
            val accent = style.highlightColor ?: "#E5322D"
            val font = style.fontFamily ?: Fonts.DEFAULT
            val card = "#1A1E26"
            return BrollTheme(
                background = "#0F1217", grid = "#232833", card = card, ink = "#F3F1EC", muted = "#8D929D",
                accent = accent, accentSoft = mix(accent, card, 0.74), ring = "#323844", font = font, bold = Fonts.isBold(font),
                stroke = "#2B303B", pattern = STARS, arabicFont = arabicFont,
            )
        }

        /** Campuran dua warna "#RRGGBB": [amount] 0 = [a], 1 = [b]. */
        fun mix(a: String, b: String, amount: Double): String {
            fun channels(hex: String) = hex.trimStart('#').chunked(2).map { it.toInt(16) }
            val x = channels(a)
            val y = channels(b)
            return "#" + x.indices.joinToString("") { i ->
                (x[i] + (y[i] - x[i]) * amount).roundToInt().coerceIn(0, 255).toString(16).padStart(2, '0').uppercase()
            }
        }
    }
}

/**
 * Panggung adegan: area yang ditutupi latar grafis ([area], penuh layar atau hanya area video) dan kotak isi
 * ([content]) tempat kartu/angka diletakkan, di luar area subtitle. [faceY] = tinggi label pil (di atas wajah).
 */
data class BrollStage(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val area: Rect,
    val radius: Int,
    val content: Rect,
    val faceY: Int,
    val full: Boolean,
) {
    /** Satuan ukuran: 1.0 = kotak isi selebar 900 px (layar 1080). */
    val unit: Double get() = minOf(content.width / 900.0, content.height / 960.0)

    companion object {
        const val FULL = "full"
        const val AREA = "area"

        /**
         * @param coverage [FULL] = adegan menutupi seluruh layar; [AREA] = hanya area video di dalam bingkai.
         * @param faceY tinggi pil sebagai pecahan tinggi area video (di atas wajah pembicara).
         */
        fun of(composition: Composition, style: CaptionStyle, coverage: String, faceY: Double = 0.17): BrollStage {
            val width = composition.canvas.width
            val height = composition.canvas.height
            val video = composition.video.rect ?: Rect(0, 0, width, height)
            val scale = composition.canvas.scale

            if (coverage == AREA) {
                val padX = (video.width * 0.07).roundToInt()
                val padY = (video.height * 0.08).roundToInt()
                return BrollStage(
                    width, height, video, composition.video.radius,
                    Rect(video.x + padX, video.y + padY, video.width - 2 * padX, video.height - 2 * padY),
                    (video.y + video.height * faceY).roundToInt(), full = false,
                )
            }

            // Penuh layar: kotak isi berhenti di atas subtitle (dua baris) supaya subtitle tetap terbaca.
            val font = ((style.fontSize ?: 76) * scale).roundToInt()
            val subtitleTop = when {
                composition.subtitleY != null -> composition.subtitleY - (font * 1.3).roundToInt()
                style.position == "middle" -> height / 2 - font
                else -> height - (460.0 * height / 1920).roundToInt() - 2 * font
            }
            val top = (height * 0.13).roundToInt()
            val bottom = subtitleTop - (60 * scale).roundToInt()
            val margin = (90 * scale).roundToInt()
            return BrollStage(
                width, height, Rect(0, 0, width, height), 0,
                Rect(margin, top, width - 2 * margin, bottom - top),
                (video.y + video.height * faceY).roundToInt(), full = true,
            )
        }
    }
}

/**
 * Menulis adegan grafis sebagai berkas ASS tersendiri (lapisan di bawah subtitle; dirender libass sebelum subtitle).
 * Semua bentuk adalah gambar vektor ASS; animasi memakai `\t`, `\fad`, `\move`, dan `\clip` beranimasi.
 */
class BrollAss(
    private val stage: BrollStage,
    private val theme: BrollTheme = BrollTheme(),
    private val measurer: TextMeasurer = TextMeasurer { _, _, _ -> 0.0 },
) {
    private val events = mutableListOf<String>()
    private val u = stage.unit

    fun build(scenes: List<TimedScene>): String {
        events.clear()
        for (scene in scenes) {
            when (scene.scene.type) {
                Scene.CARDS -> cards(scene)
                Scene.NUMBER -> number(scene)
                Scene.PILL -> pill(scene)
                Scene.QUOTE -> quote(scene)
                Scene.COMPARE -> compare(scene)
                Scene.KINETIC -> kinetic(scene)
            }
        }
        val bold = if (theme.bold) -1 else 0
        val header = listOf(
            "[Script Info]",
            "ScriptType: v4.00+",
            "PlayResX: ${stage.canvasWidth}",
            "PlayResY: ${stage.canvasHeight}",
            "WrapStyle: 2",
            "ScaledBorderAndShadow: yes",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            "Style: B,${theme.font},48,${AssWriter.color(theme.ink)},${AssWriter.color(theme.ink)},&H00000000,&H00000000,$bold,0,0,0,100,100,0,0,1,0,0,7,0,0,0,1",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
        )
        return (header + events).joinToString("\n") + "\n"
    }

    // ---------------------------------------------------------------- latar

    /** Latar terang berkisi selama adegan, menutupi panggung (penuh layar atau area video bersudut membulat). */
    private fun backdrop(start: Double, end: Double) {
        val a = stage.area
        val shape = AssPath().roundRect(0.0, 0.0, a.width.toDouble(), a.height.toDouble(), stage.radius.toDouble())
        add(0, start, end, "{\\an7\\pos(${a.x},${a.y})\\bord0\\shad0\\1c${c(theme.background)}\\fad(220,220)\\p${AssPath.LEVEL}}${shape.ass()}")

        val clip = if (stage.radius > 0) "\\clip(${shape.ass(1.0, a.x.toDouble(), a.y.toDouble()).let { "${AssPath.LEVEL},$it" }})" else ""
        if (theme.pattern == BrollTheme.STARS) {
            // Bintang delapan bergaris tipis (isi transparan, hanya garis tepi), selang-seling dengan bintang kecil.
            val step = 168 * u
            val stars = AssPath()
            var row = 0
            var y = (a.height / 2.0) % step - step
            while (y < a.height + step) {
                var x = (a.width / 2.0) % step - step + if (row % 2 == 1) step / 2 else 0.0
                while (x < a.width + step) {
                    stars.rub(x, y, 50 * u)
                    stars.rub(x + step / 2, y, 12 * u)
                    x += step
                }
                y += step / 2
                row++
            }
            // Pola boleh mulai di koordinat negatif: dengan \an7 libass memakai titik asal gambar apa adanya.
            add(1, start, end, "{\\an7\\pos(${a.x},${a.y})\\bord${fmt(maxOf(1.2, 1.8 * u))}\\shad0\\1a&HFF&\\3c${c(theme.grid)}$clip\\fad(320,220)\\p${AssPath.LEVEL}}${stars.ass()}")
            // Cahaya lembut beraksen di belakang isi.
            val glow = 520 * u
            add(1, start, end, "{\\an5\\pos(${stage.content.x + stage.content.width / 2},${stage.content.y + stage.content.height / 2})\\bord0\\shad0" +
                "\\1c${c(theme.accent)}\\1a&HEC&\\blur${(90 * u).roundToInt()}$clip\\fad(500,220)\\p${AssPath.LEVEL}}${AssPath().circle(glow, glow, glow).ass()}")
            return
        }

        // Garis kisi tipis, rata tengah terhadap panggung; dipotong ke bentuk panggung dengan \clip vektor.
        val step = 72 * u
        val line = maxOf(1.5, 2 * u)
        val grid = AssPath()
        val offsetX = (a.width / 2.0) % step
        val offsetY = (a.height / 2.0) % step
        var x = offsetX
        while (x < a.width) { grid.rect(x - line / 2, 0.0, line, a.height.toDouble()); x += step }
        var y = offsetY
        while (y < a.height) { grid.rect(0.0, y - line / 2, a.width.toDouble(), line); y += step }
        add(1, start, end, "{\\an7\\pos(${a.x},${a.y})\\bord0\\shad0\\1c${c(theme.grid)}$clip\\fad(320,220)\\p${AssPath.LEVEL}}${grid.ass()}")
    }

    /** Isi kartu: warna kartu, ditambah garis tepi tipis bila tema memintanya. */
    private fun surface(): String =
        (theme.stroke?.let { "\\bord${fmt(maxOf(1.5, 2.5 * u))}\\3c${c(it)}" } ?: "\\bord0") + "\\shad0\\1c${c(theme.card)}"

    /** Bayangan lembut di bawah kartu; di tema gelap lebih pekat supaya tetap terasa. */
    private fun shadowAlpha(): String = if (theme.stroke != null) "&H70&" else "&HD8&"

    /** Label kecil huruf kapital beraksen di kiri atas kotak, muncul seperti diketik (\clip melebar). */
    private fun eyebrow(text: String, x: Int, y: Int, start: Double, end: Double, center: Boolean = false) {
        val size = (40 * u).roundToInt()
        val label = AssWriter.escape(text).uppercase()
        val spacing = (5 * u).roundToInt()
        val width = measure(size, label, spacing)
        val dot = (14 * u)
        val gap = 18 * u
        val total = dot + gap + width
        val left = if (center) (x - total / 2).roundToInt() else x
        val textX = (left + dot + gap).roundToInt()
        add(6, start, end, "{\\an5\\pos(${(left + dot / 2).roundToInt()},$y)\\bord0\\shad0\\1c${c(theme.accent)}\\fscx0\\fscy0\\t(0,180,\\fscx100\\fscy100)\\fad(0,180)\\p${AssPath.LEVEL}}" +
            AssPath().roundRect(0.0, 0.0, dot, dot, dot / 2).ass())
        val reveal = 90 + (label.length * 22).coerceAtMost(520)
        add(6, start, end, "{\\an4\\pos($textX,$y)\\fs$size\\fsp$spacing\\1c${c(theme.accent)}" +
            "\\clip($textX,${y - size},${textX + 1},${y + size})\\t(80,$reveal,\\clip($textX,${y - size},${textX + width.roundToInt() + 2 * size},${y + size}))\\fad(0,180)}$label")
    }

    // ---------------------------------------------------------------- (a) kartu poin

    private fun cards(scene: TimedScene) {
        val box = stage.content
        val n = scene.items.size
        backdrop(scene.start, scene.end)

        val labelSpace = if (scene.scene.label != null) (110 * u) else 0.0
        val gap = 28 * u
        val cardHeight = minOf(168 * u, (box.height - labelSpace - gap * (n - 1)) / n)
        val total = labelSpace + n * cardHeight + (n - 1) * gap
        var top = box.y + (box.height - total) / 2
        val left = box.x.toDouble()
        val width = box.width.toDouble()

        scene.scene.label?.let { eyebrow(it, box.x + (8 * u).roundToInt(), (top + 26 * u).roundToInt(), scene.start, scene.end) }
        top += labelSpace

        val radius = 34 * u
        val iconBox = cardHeight * 0.62
        val textSize = (cardHeight * 0.33).coerceAtMost(56 * u).roundToInt()
        val check = cardHeight * 0.36

        scene.items.forEachIndexed { i, timed ->
            val y = top + i * (cardHeight + gap)
            val cx = (left + width / 2).roundToInt()
            val cy = (y + cardHeight / 2).roundToInt()
            val start = timed.at
            val end = scene.end
            val pop = "\\fscx82\\fscy82\\t(0,150,\\fscx103\\fscy103)\\t(150,260,\\fscx100\\fscy100)"
            val fade = "\\fad(120,200)"

            // Bayangan lembut: bentuk yang sama, gelap transparan, dikaburkan dan digeser ke bawah.
            val card = AssPath().roundRect(0.0, 0.0, width, cardHeight, radius).ass()
            add(2, start, end, "{\\an5\\pos($cx,${(cy + 14 * u).roundToInt()})\\bord0\\shad0\\1c&H000000&\\1a${shadowAlpha()}\\blur${(18 * u).roundToInt()}$pop$fade\\p${AssPath.LEVEL}}$card")
            add(3, start, end, "{\\an5\\pos($cx,$cy)${surface()}$pop$fade\\p${AssPath.LEVEL}}$card")

            // Ikon dalam lingkaran beraksen lembut, membesar sedikit setelah kartu.
            val iconX = (left + cardHeight * 0.18 + iconBox / 2).roundToInt()
            val iconPop = "\\fscx0\\fscy0\\t(90,240,\\fscx112\\fscy112)\\t(240,340,\\fscx100\\fscy100)"
            add(4, start, end, "{\\an5\\pos($iconX,$cy)\\bord0\\shad0\\1c${c(theme.accentSoft)}$iconPop$fade\\p${AssPath.LEVEL}}" +
                AssPath().circle(iconBox / 2, iconBox / 2, iconBox / 2).ass())
            add(5, start, end, "{\\an5\\pos($iconX,$cy)\\bord0\\shad0\\1c${c(theme.accent)}$iconPop$fade\\p${AssPath.LEVEL}}" +
                BrollIcons.path(timed.item.icon, iconBox * 0.5))

            // Teks masuk dari kiri setelah kartu mekar.
            val textX = (left + cardHeight * 0.18 + iconBox + cardHeight * 0.2).roundToInt()
            val checkX = (left + width - cardHeight * 0.22 - check / 2).roundToInt()
            val maxText = checkX - check / 2 - 20 * u - textX
            val text = AssWriter.escape(timed.item.text)
            val squeeze = squeeze(textSize, text, maxText)
            add(5, start, end, "{\\an4\\move(${textX - (26 * u).roundToInt()},$cy,$textX,$cy,60,300)\\fs$textSize$squeeze\\1c${c(theme.ink)}\\alpha&HFF&\\t(60,240,\\alpha&H00&)\\fad(0,200)}$text")

            // Centang: cincin abu-abu, lalu terisi aksen dan tanda centang tersapu dari kiri.
            add(4, start, end, "{\\an5\\pos($checkX,$cy)\\bord0\\shad0\\1c${c(theme.ring)}$fade\\p${AssPath.LEVEL}}" +
                AssPath().ring(check / 2, check / 2, check / 2, maxOf(3.0, 4 * u)).ass())
            add(5, start, end, "{\\an5\\pos($checkX,$cy)\\bord0\\shad0\\1c${c(theme.accent)}\\fscx0\\fscy0\\t(330,460,\\fscx110\\fscy110)\\t(460,540,\\fscx100\\fscy100)\\fad(0,200)\\p${AssPath.LEVEL}}" +
                AssPath().circle(check / 2, check / 2, check / 2).ass())
            val mark = check * 0.56
            val markLeft = (checkX - mark / 2).roundToInt()
            add(6, start, end, "{\\an5\\pos($checkX,$cy)\\bord0\\shad0\\1c&HFFFFFF&" +
                "\\clip($markLeft,${cy - check.roundToInt()},${markLeft + 1},${cy + check.roundToInt()})" +
                "\\t(470,680,\\clip($markLeft,${cy - check.roundToInt()},${markLeft + mark.roundToInt() + 2},${cy + check.roundToInt()}))" +
                "\\fad(0,200)\\p${AssPath.LEVEL}}" + BrollIcons.path("check", mark))
        }
    }

    // ---------------------------------------------------------------- (b) angka besar

    private fun number(scene: TimedScene) {
        val box = stage.content
        backdrop(scene.start, scene.end)
        val value = scene.scene.value ?: return
        val start = scene.start
        val end = scene.end

        val cardWidth = box.width.toDouble()
        val cardHeight = minOf(box.height.toDouble(), 640 * u)
        val cx = box.x + box.width / 2
        val cy = box.y + box.height / 2
        val pop = "\\fscx88\\fscy88\\t(0,170,\\fscx102\\fscy102)\\t(170,280,\\fscx100\\fscy100)"
        val card = AssPath().roundRect(0.0, 0.0, cardWidth, cardHeight, 44 * u).ass()
        add(2, start, end, "{\\an5\\pos($cx,${(cy + 18 * u).roundToInt()})\\bord0\\shad0\\1c&H000000&\\1a${shadowAlpha()}\\blur${(22 * u).roundToInt()}$pop\\fad(140,220)\\p${AssPath.LEVEL}}$card")
        add(3, start, end, "{\\an5\\pos($cx,$cy)${surface()}$pop\\fad(140,220)\\p${AssPath.LEVEL}}$card")

        val cardTop = cy - cardHeight / 2
        scene.scene.label?.let { eyebrow(it, cx, (cardTop + 92 * u).roundToInt(), start, end, center = true) }

        // Angka besar menghitung naik saat kata pemicunya diucapkan, lalu satuan beraksen muncul di bawahnya.
        val size = (250 * u).roundToInt()
        val numberY = (cy + 10 * u).roundToInt()
        val at = scene.at
        val frames = countUp(value)
        val step = 0.045
        frames.forEachIndexed { i, text ->
            val s = at + i * step
            val e = if (i == frames.lastIndex) end else at + (i + 1) * step
            val intro = if (i == 0) "\\fad(60,0)" else ""
            val outro = if (i == frames.lastIndex) "\\fscx106\\fscy106\\t(0,160,\\fscx100\\fscy100)\\fad(0,220)" else ""
            add(5, s, e, "{\\an5\\pos($cx,$numberY)\\fs$size\\1c${c(theme.ink)}$intro$outro}${AssWriter.escape(text)}")
        }

        val done = at + frames.size * step
        val barWidth = 150 * u
        val barY = (numberY + size * 0.52).roundToInt()
        val barLeft = (cx - barWidth / 2).roundToInt()
        add(5, done - 0.1, end, "{\\an5\\pos($cx,$barY)\\bord0\\shad0\\1c${c(theme.accent)}" +
            "\\clip($barLeft,${barY - 20},${barLeft + 1},${barY + 20})\\t(0,260,\\clip($barLeft,${barY - 20},${barLeft + barWidth.roundToInt()},${barY + 20}))\\fad(0,220)\\p${AssPath.LEVEL}}" +
            AssPath().roundRect(0.0, 0.0, barWidth, 10 * u, 5 * u).ass())
        scene.scene.unit?.let { unit ->
            val unitSize = (74 * u).roundToInt()
            val unitY = (barY + 30 * u + unitSize * 0.6).roundToInt()
            add(5, done, end, "{\\an5\\move($cx,${unitY + (24 * u).roundToInt()},$cx,$unitY,0,240)\\fs$unitSize\\1c${c(theme.accent)}\\fad(200,220)}${AssWriter.escape(unit)}")
        }
    }

    // ---------------------------------------------------------------- (c) label pil

    private fun pill(scene: TimedScene) {
        val text = AssWriter.escape(scene.scene.text ?: return)
        val start = scene.at
        val end = scene.end
        val size = (48 * u).roundToInt()
        val height = 108 * u
        val icon = height * 0.66
        val pad = height * 0.17
        val gap = 20 * u
        val textWidth = measure(size, text, 0)
        val maxWidth = stage.area.width - 80 * u
        val width = minOf(maxWidth, pad + icon + gap + textWidth + height * 0.42)
        val cx = stage.area.x + stage.area.width / 2
        val cy = stage.faceY
        val left = cx - width / 2
        val pop = "\\fscx40\\fscy40\\t(0,170,\\fscx106\\fscy106)\\t(170,280,\\fscx100\\fscy100)"
        val fade = "\\fad(100,220)"
        val shape = AssPath().roundRect(0.0, 0.0, width, height, height / 2).ass()
        add(7, start, end, "{\\an5\\pos($cx,${(cy + 10 * u).roundToInt()})\\bord0\\shad0\\1c&H000000&\\1a&HC0&\\blur${(16 * u).roundToInt()}$pop$fade\\p${AssPath.LEVEL}}$shape")
        add(8, start, end, "{\\an5\\pos($cx,$cy)${surface()}$pop$fade\\p${AssPath.LEVEL}}$shape")

        val iconX = (left + pad + icon / 2).roundToInt()
        val iconPop = "\\fscx0\\fscy0\\t(120,260,\\fscx112\\fscy112)\\t(260,340,\\fscx100\\fscy100)"
        add(9, start, end, "{\\an5\\pos($iconX,$cy)\\bord0\\shad0\\1c${c(theme.accent)}$iconPop$fade\\p${AssPath.LEVEL}}" +
            AssPath().circle(icon / 2, icon / 2, icon / 2).ass())
        add(10, start, end, "{\\an5\\pos($iconX,$cy)\\bord0\\shad0\\1c&HFFFFFF&$iconPop$fade\\p${AssPath.LEVEL}}" +
            BrollIcons.path(scene.scene.icon, icon * 0.52))

        val textX = (left + pad + icon + gap).roundToInt()
        val squeeze = squeeze(size, text, width - (textX - left) - height * 0.3)
        add(10, start, end, "{\\an4\\move(${textX - (18 * u).roundToInt()},$cy,$textX,$cy,100,320)\\fs$size$squeeze\\1c${c(theme.ink)}\\alpha&HFF&\\t(100,260,\\alpha&H00&)\\fad(0,220)}$text")
    }

    // ---------------------------------------------------------------- (d) kutipan ayat/hadis

    /**
     * Kartu kutipan: ornamen bintang, teks Arab yang tersapu dari kanan (arah baca), garis pemisah, terjemahan yang
     * muncul per potong saat diucapkan, dan sumbernya.
     */
    private fun quote(scene: TimedScene) {
        val arabic = scene.scene.text ?: return
        val box = stage.content
        val start = scene.start
        val end = scene.end
        backdrop(start, end)

        val cx = box.x + box.width / 2
        val width = box.width.toDouble()
        val pad = 64 * u
        val inner = width - 2 * pad

        // Ukuran diperkecil bertahap sampai seluruh kartu muat di kotak isi.
        var scale = 1.0
        var arabicSize: Int
        var transSize: Int
        var arabicLines: List<String>
        var transLines: List<Pair<Int, String>>
        var height: Double
        while (true) {
            arabicSize = (88 * u * scale).roundToInt()
            transSize = (56 * u * scale).roundToInt()
            arabicLines = balancedWrap(theme.arabicFont, arabicSize, arabic, inner)
            val size = transSize
            transLines = scene.items.flatMapIndexed { i, t -> wrap(theme.serifFont, size, t.item.text, inner).map { i to it } }
            height = pad + 46 * u + 30 * u + arabicLines.size * arabicSize * 1.5 + 28 * u + 4 * u + 34 * u +
                transLines.size * transSize * 1.25 + 30 * u + 34 * u + pad
            if (height <= box.height || scale < 0.6) break
            scale -= 0.06
        }
        val cy = box.y + box.height / 2
        val top = cy - height / 2

        val pop = "\\fscx90\\fscy90\\t(0,180,\\fscx101\\fscy101)\\t(180,280,\\fscx100\\fscy100)"
        val card = AssPath().roundRect(0.0, 0.0, width, height, 44 * u).ass()
        add(2, start, end, "{\\an5\\pos($cx,${(cy + 18 * u).roundToInt()})\\bord0\\shad0\\1c&H000000&\\1a${shadowAlpha()}\\blur${(22 * u).roundToInt()}$pop\\fad(140,220)\\p${AssPath.LEVEL}}$card")
        add(3, start, end, "{\\an5\\pos($cx,$cy)${surface()}$pop\\fad(140,220)\\p${AssPath.LEVEL}}$card")

        // Ornamen bintang delapan berputar masuk.
        var y = top + pad + 23 * u
        add(5, start, end, "{\\an5\\pos($cx,${y.roundToInt()})\\bord0\\shad0\\1c${c(theme.accent)}\\fscx0\\fscy0\\frz45" +
            "\\t(80,420,\\fscx100\\fscy100\\frz0)\\fad(0,220)\\p${AssPath.LEVEL}}" + AssPath().rub(23 * u, 23 * u, 23 * u).normalized().ass())
        y += 23 * u + 30 * u

        // Teks Arab: tiap baris tersapu dari kanan ke kiri, berurutan.
        val arabicHeight = arabicSize * 1.5
        arabicLines.forEachIndexed { i, line ->
            val ly = (y + arabicHeight * (i + 0.5)).roundToInt()
            val w = measureIn(theme.arabicFont, arabicSize, line)
            val right = (cx + w / 2 + 30 * u).roundToInt()
            val left = (cx - w / 2 - 30 * u).roundToInt()
            val t0 = 260 + i * 420
            val clipTop = (ly - arabicHeight * 0.6).roundToInt()
            val clipBottom = (ly + arabicHeight * 0.6).roundToInt()
            add(5, start, end, "{\\an5\\pos($cx,$ly)\\fn${theme.arabicFont}\\b0\\fs$arabicSize\\1c${c(theme.ink)}" +
                "\\clip(${right - 1},$clipTop,$right,$clipBottom)\\t($t0,${t0 + 700},\\clip($left,$clipTop,$right,$clipBottom))\\fad(0,220)}" +
                AssWriter.escape(line))
        }
        y += arabicLines.size * arabicHeight + 28 * u

        // Garis pemisah melebar dari tengah, dengan bintang kecil di tengahnya.
        val dividerAt = 260 + arabicLines.size * 420 + 200
        val half = (inner * 0.32).roundToInt()
        val dy = y.roundToInt()
        add(4, start, end, "{\\an5\\pos($cx,$dy)\\bord0\\shad0\\1c${c(theme.ring)}\\clip($cx,${dy - 10},${cx + 1},${dy + 10})" +
            "\\t($dividerAt,${dividerAt + 420},\\clip(${cx - half},${dy - 10},${cx + half},${dy + 10}))\\fad(0,220)\\p${AssPath.LEVEL}}" +
            AssPath().rect(0.0, 0.0, 2.0 * half, maxOf(2.0, 3 * u)).ass())
        add(5, start, end, "{\\an5\\pos($cx,$dy)\\bord${fmt(8 * u)}\\3c${c(theme.card)}\\shad0\\1c${c(theme.accent)}\\fscx0\\fscy0" +
            "\\t($dividerAt,${dividerAt + 260},\\fscx100\\fscy100)\\fad(0,220)\\p${AssPath.LEVEL}}" + AssPath().rub(11 * u, 11 * u, 11 * u).normalized().ass())
        y += 4 * u + 34 * u

        // Terjemahan: tiap potong muncul (naik + memudar masuk) saat kata pemicunya diucapkan.
        val transHeight = transSize * 1.25
        transLines.forEachIndexed { i, (item, line) ->
            val ly = (y + transHeight * (i + 0.5)).roundToInt()
            val at = scene.items[item].at
            add(5, at, end, "{\\an5\\move($cx,${ly + (16 * u).roundToInt()},$cx,$ly,0,300)\\fn${theme.serifFont}\\b0\\i1\\fs$transSize" +
                "\\1c${c(theme.ink)}\\alpha&HFF&\\t(0,240,\\alpha&H00&)\\fad(0,220)}" + AssWriter.escape(line))
        }
        y += transLines.size * transHeight + 30 * u

        scene.scene.source?.let { source ->
            val size = (30 * u).roundToInt()
            val sy = (y + 17 * u).roundToInt()
            add(5, start + (dividerAt + 200) / 1000.0, end, "{\\an5\\pos($cx,$sy)\\fs$size\\fsp${(3 * u).roundToInt()}\\1c${c(theme.accent)}\\fad(300,220)}" +
                AssWriter.escape(source).uppercase())
        }
    }

    // ---------------------------------------------------------------- (e) perbandingan dua kolom

    /** Dua kartu berdampingan (kiri lalu kanan, sesuai ucapan) dengan lencana "VS" di tengahnya. */
    private fun compare(scene: TimedScene) {
        val box = stage.content
        val end = scene.end
        backdrop(scene.start, end)
        val items = scene.items.take(2)

        val labelSpace = if (scene.scene.label != null) 130 * u else 0.0
        val gap = 48 * u
        val cardW = (box.width - gap) / 2
        val cardH = minOf(box.height - labelSpace, 620 * u)
        val groupTop = box.y + (box.height - labelSpace - cardH) / 2
        val cx = box.x + box.width / 2
        scene.scene.label?.let { eyebrow(it, cx, (groupTop + 40 * u).roundToInt(), scene.start, end, center = true) }
        val cardTop = groupTop + labelSpace
        val cy = (cardTop + cardH / 2).roundToInt()

        items.forEachIndexed { i, timed ->
            val start = timed.at
            val x = (box.x + i * (cardW + gap) + cardW / 2).roundToInt()
            val pop = "\\fscx84\\fscy84\\t(0,160,\\fscx103\\fscy103)\\t(160,270,\\fscx100\\fscy100)"
            val fade = "\\fad(120,220)"
            val card = AssPath().roundRect(0.0, 0.0, cardW, cardH, 40 * u).ass()
            add(2, start, end, "{\\an5\\pos($x,${(cy + 16 * u).roundToInt()})\\bord0\\shad0\\1c&H000000&\\1a${shadowAlpha()}\\blur${(20 * u).roundToInt()}$pop$fade\\p${AssPath.LEVEL}}$card")
            add(3, start, end, "{\\an5\\pos($x,$cy)${surface()}$pop$fade\\p${AssPath.LEVEL}}$card")

            val icon = cardW * 0.36
            val iconY = (cardTop + cardH * 0.3).roundToInt()
            val iconPop = "\\fscx0\\fscy0\\t(90,250,\\fscx112\\fscy112)\\t(250,340,\\fscx100\\fscy100)"
            add(4, start, end, "{\\an5\\pos($x,$iconY)\\bord0\\shad0\\1c${c(theme.accentSoft)}$iconPop$fade\\p${AssPath.LEVEL}}" +
                AssPath().circle(icon / 2, icon / 2, icon / 2).ass())
            add(5, start, end, "{\\an5\\pos($x,$iconY)\\bord0\\shad0\\1c${c(theme.accent)}$iconPop$fade\\p${AssPath.LEVEL}}" +
                BrollIcons.path(timed.item.icon, icon * 0.5))

            val titleSize = (66 * u).roundToInt()
            val titleLines = wrap(theme.font, titleSize, timed.item.text, cardW - 56 * u).take(2)
            val titleY = cardTop + cardH * 0.62
            titleLines.forEachIndexed { l, line ->
                val ly = (titleY + (l - (titleLines.size - 1) / 2.0) * titleSize * 1.15).roundToInt()
                val text = AssWriter.escape(line)
                add(5, start, end, "{\\an5\\move($x,${ly + (18 * u).roundToInt()},$x,$ly,120,360)\\fs$titleSize\\1c${c(theme.ink)}" +
                    "${squeeze(titleSize, text, cardW - 56 * u)}\\alpha&HFF&\\t(120,300,\\alpha&H00&)\\fad(0,220)}$text")
            }
            timed.item.note?.let { note ->
                val size = (40 * u).roundToInt()
                val ny = (titleY + titleLines.size * titleSize * 0.58 + 46 * u).roundToInt()
                add(5, start, end, "{\\an5\\pos($x,$ny)\\fs$size\\b0\\1c${c(theme.muted)}\\alpha&HFF&\\t(260,440,\\alpha&H00&)\\fad(0,220)}" +
                    AssWriter.escape(note))
            }
        }

        // Lencana VS berputar masuk bersama kartu kedua; cincin warna latar memisahkannya dari kedua kartu.
        val second = items.getOrNull(1) ?: return
        val badge = 66 * u
        val spin = "\\fscx0\\fscy0\\frz-120\\t(80,330,\\fscx110\\fscy110\\frz0)\\t(330,420,\\fscx100\\fscy100)\\fad(0,220)"
        add(6, second.at, end, "{\\an5\\pos($cx,$cy)\\bord0\\shad0\\1c${c(theme.background)}$spin\\p${AssPath.LEVEL}}" +
            AssPath().circle(badge + 12 * u, badge + 12 * u, badge + 12 * u).ass())
        add(7, second.at, end, "{\\an5\\pos($cx,$cy)\\bord0\\shad0\\1c${c(theme.accent)}$spin\\p${AssPath.LEVEL}}" +
            AssPath().circle(badge, badge, badge).ass())
        add(8, second.at, end, "{\\an5\\pos($cx,${(cy + 3 * u).roundToInt()})\\fn${theme.displayFont}\\b0\\fs${(62 * u).roundToInt()}\\1c&HFFFFFF&$spin}VS")
    }

    // ---------------------------------------------------------------- (f) kata kunci kinetik

    /**
     * Kata kunci besar yang menghentak masuk lalu digantikan kata berikutnya, di atas lapisan gelap transparan (video
     * tetap terlihat). Kata terakhir beraksen.
     */
    private fun kinetic(scene: TimedScene) {
        val a = stage.area
        val box = stage.content
        val start = scene.start
        val end = scene.end
        val shape = AssPath().roundRect(0.0, 0.0, a.width.toDouble(), a.height.toDouble(), stage.radius.toDouble()).ass()
        add(0, start, end, "{\\an7\\pos(${a.x},${a.y})\\bord0\\shad0\\1c${c(theme.scrim)}\\1a&H40&\\fad(200,260)\\p${AssPath.LEVEL}}$shape")

        val cx = box.x + box.width / 2
        val cy = box.y + box.height / 2
        val maxWidth = box.width * 0.94
        val blocks = scene.items.map { timed ->
            val text = AssWriter.escape(timed.item.text).uppercase()
            val single = fit(text, maxWidth)
            if (single >= 150 * u || ' ' !in text) listOf(text) to single
            else balance(text).let { lines -> lines to lines.minOf { fit(it, maxWidth) } }
        }
        val tallest = blocks.maxOfOrNull { (lines, size) -> lines.size * size * 1.08 } ?: 0.0
        scene.scene.label?.let { eyebrow(it, cx, (cy - tallest / 2 - 70 * u).roundToInt(), start, end, center = true) }

        scene.items.forEachIndexed { i, timed ->
            val (lines, sizeDouble) = blocks[i]
            val size = sizeDouble.roundToInt()
            val s = timed.at
            val e = scene.items.getOrNull(i + 1)?.at ?: end
            val duration = ((e - s) * 1000).roundToInt()
            val last = i == scene.items.lastIndex
            val color = if (last) theme.accent else theme.ink
            val enter = "\\fscx140\\fscy140\\frz-5\\alpha&HFF&\\t(0,90,\\alpha&H00&)\\t(0,220,0.5,\\fscx100\\fscy100\\frz0)"
            val exit = if (last) "\\fad(0,260)" else "\\t(${duration - 110},$duration,\\fscx88\\fscy88\\alpha&HFF&)"
            add(9, s, e, "{\\an5\\pos($cx,$cy)\\fn${theme.displayFont}\\b0\\fs$size\\1c${c(color)}$enter$exit}" + lines.joinToString("\\N"))

            // Garis aksen di bawah kata, tersapu dari kiri setelah kata mendarat.
            val wordWidth = lines.maxOf { measureIn(theme.displayFont, size, it) }
            val barWidth = (wordWidth * 0.42).coerceAtMost(360 * u)
            val barY = (cy + lines.size * size * 0.56 + 34 * u).roundToInt()
            val barLeft = (cx - barWidth / 2).roundToInt()
            val barColor = if (last) theme.ink else theme.accent
            val barExit = if (last) "\\fad(0,260)" else "\\t(${duration - 110},$duration,\\alpha&HFF&)"
            add(9, s, e, "{\\an5\\pos($cx,$barY)\\bord0\\shad0\\1c${c(barColor)}\\clip($barLeft,${barY - 20},${barLeft + 1},${barY + 20})" +
                "\\t(160,380,\\clip($barLeft,${barY - 20},${barLeft + barWidth.roundToInt()},${barY + 20}))$barExit\\p${AssPath.LEVEL}}" +
                AssPath().roundRect(0.0, 0.0, barWidth, 14 * u, 7 * u).ass())
        }
    }

    /** Ukuran huruf (maks 250 u) supaya [text] selebar paling banyak [maxWidth] dengan font tampilan. */
    private fun fit(text: String, maxWidth: Double): Double {
        val at100 = measureIn(theme.displayFont, 100, text)
        return minOf(250 * u, 100 * maxWidth / at100)
    }

    /** Dua baris dengan lebar paling seimbang. */
    private fun balance(text: String): List<String> {
        val words = text.split(' ')
        return (1 until words.size).map { k -> listOf(words.take(k).joinToString(" "), words.drop(k).joinToString(" ")) }
            .minBy { lines -> lines.maxOf { measureIn(theme.displayFont, 100, it) } }
    }

    /** Seperti [wrap], tetapi baris dibuat sama panjang (tanpa satu kata tersisa sendirian di baris terakhir). */
    private fun balancedWrap(font: String, size: Int, text: String, maxWidth: Double): List<String> {
        val lines = wrap(font, size, text, maxWidth)
        if (lines.size < 2) return lines
        var low = maxWidth / lines.size
        var high = maxWidth
        repeat(18) {
            val mid = (low + high) / 2
            if (wrap(font, size, text, mid).size <= lines.size) high = mid else low = mid
        }
        return wrap(font, size, text, high)
    }

    /** Pecah [text] per kata menjadi baris selebar paling banyak [maxWidth]. */
    private fun wrap(font: String, size: Int, text: String, maxWidth: Double): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && measureIn(font, size, next) > maxWidth) {
                lines += line
                line = word
            } else {
                line = next
            }
        }
        if (line.isNotEmpty()) lines += line
        return lines
    }

    private fun measureIn(font: String, size: Int, text: String): Double {
        val measured = measurer.width(font, size, text)
        return if (measured > 0) measured else text.length * size * 0.55
    }

    private fun fmt(value: Double): String = ((value * 10).roundToInt() / 10.0).toString()

    // ---------------------------------------------------------------- bantuan

    private fun add(layer: Int, start: Double, end: Double, text: String) {
        if (end - start < 0.01) return
        events += "Dialogue: $layer,${AssWriter.time(maxOf(0.0, start))},${AssWriter.time(end)},B,,0,0,0,,$text"
    }

    /** Lebar teks; tanpa pengukur (0) ditaksir dari jumlah huruf. */
    private fun measure(size: Int, text: String, spacing: Int): Double {
        val measured = measurer.width(theme.font, size, text)
        val base = if (measured > 0) measured else text.length * size * 0.6
        return base + spacing * text.length
    }

    /** Teks yang terlalu lebar dipersempit (\fscx) supaya tetap satu baris di dalam kartu. */
    private fun squeeze(size: Int, text: String, maxWidth: Double): String {
        val width = measure(size, text, 0)
        if (width <= maxWidth || width <= 0) return ""
        return "\\fscx${maxOf(60, (100 * maxWidth / width).toInt())}"
    }

    private fun c(hex: String) = AssWriter.color(hex).replaceFirst("&H00", "&H") + "&"

    companion object {
        /**
         * Bingkai hitung naik untuk angka sederhana ("13,8", "250", "1.000"): dari nol ke nilainya dengan gerak melambat
         * di akhir. Nilai lain (pecahan, pangkat, teks) langsung tampil.
         */
        fun countUp(value: String, steps: Int = 14): List<String> {
            val decimal = Regex("^(\\d+)([.,])(\\d+)$").find(value)
            val thousands = Regex("^\\d{1,3}(\\.\\d{3})+$").matches(value)
            val plain = Regex("^\\d+$").matches(value)
            val (target, decimals, separator) = when {
                thousands -> Triple(value.replace(".", "").toDouble(), 0, '.')
                decimal != null && !(decimal.groupValues[2] == "." && decimal.groupValues[3].length == 3) ->
                    Triple(value.replace(',', '.').toDouble(), decimal.groupValues[3].length, decimal.groupValues[2][0])
                plain -> Triple(value.toDouble(), 0, ',')
                else -> return listOf(value)
            }
            if (target > 1e12) return listOf(value)
            val factor = 10.0.pow(decimals)
            return (1..steps).map { i ->
                val t = i / steps.toDouble()
                val eased = 1 - (1 - t).pow(3)
                format((target * eased * factor).roundToInt() / factor, decimals, separator, thousands)
            }.distinct().let { if (it.last() != value) it.dropLast(1) + value else it }
        }

        private fun format(number: Double, decimals: Int, separator: Char, group: Boolean): String {
            val factor = 10.0.pow(decimals)
            val scaled = (number * factor).roundToInt().toLong()
            val whole = scaled / factor.toLong()
            val fraction = scaled % factor.toLong()
            val wholeText = if (group) whole.toString().reversed().chunked(3).joinToString(".").reversed() else whole.toString()
            return if (decimals == 0) wholeText else wholeText + separator + fraction.toString().padStart(decimals, '0')
        }
    }
}
