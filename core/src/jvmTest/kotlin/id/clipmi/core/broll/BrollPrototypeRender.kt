package id.clipmi.core.broll

import id.clipmi.core.FIXTURE_DIR
import id.clipmi.core.render.AssWriter
import id.clipmi.core.render.CaptionStyle
import id.clipmi.core.render.ClipRender
import id.clipmi.core.render.ClipSpec
import id.clipmi.core.render.FrameStyle
import id.clipmi.core.render.Fonts
import id.clipmi.core.render.RenderGraph
import id.clipmi.core.render.SegmentWords
import id.clipmi.core.render.TextMeasurer
import id.clipmi.core.transcript.TranscriptParser
import id.clipmi.core.transcript.TranscriptTidier
import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.font.TextLayout
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test

/**
 * PROTOTIPE B-roll: render klip contoh 9:16 dengan adegan grafis per kata (FFmpeg + libass di PC).
 *
 * Dilewati kecuali `CLIPMI_BROLL_WORK` menunjuk folder kerja berisi `source.mp4` (potongan video sumber yang dimulai
 * di detik `segmentStart` contoh yang dipilih) dan `transcript.json3` (subtitle YouTube berwaktu per kata). Hasil di
 * `<folder>/out-full` dan `<folder>/out-area`: `broll.ass`, `subs.ass`, `clip.mp4`, dan tangkapan frame.
 *
 * Contoh dipilih dengan `CLIPMI_BROLL_DEMO` (`dasar` bawaan, atau `variasi`: tema gelap + kutipan ayat; teks Arab perlu
 * `CLIPMI_BROLL_ARABIC_FONT` = berkas font Arab dan `CLIPMI_BROLL_ARABIC_FAMILY` = nama keluarganya).
 *
 * ```
 * CLIPMI_BROLL_WORK=D:/tmp/broll scripts/gradle.sh :core:jvmTest --tests id.clipmi.core.broll.BrollPrototypeRender --rerun
 * ```
 * Opsional: `CLIPMI_FFMPEG` (bawaan native/out/desktop-windows-x64/bin/ffmpeg.exe).
 */
class BrollPrototypeRender {
    private val repo = File(FIXTURE_DIR).parentFile.parentFile
    private val fonts = File(repo, "app/src/main/assets/fonts")

    @Test
    fun render() {
        val work = System.getenv("CLIPMI_BROLL_WORK")?.let(::File) ?: return println("CLIPMI_BROLL_WORK tidak diset: prototipe B-roll dilewati")
        val ffmpeg = System.getenv("CLIPMI_FFMPEG") ?: File(repo, "native/out/desktop-windows-x64/bin/ffmpeg.exe").path
        val demo = DEMOS.getValue(System.getenv("CLIPMI_BROLL_DEMO") ?: "dasar")
        // Font Arab hanya untuk render lokal (tidak dibundel): CLIPMI_BROLL_ARABIC_FONT = berkas font, keluarga = namanya.
        val arabicFile = System.getenv("CLIPMI_BROLL_ARABIC_FONT")?.let(::File)
        val arabicFamily = System.getenv("CLIPMI_BROLL_ARABIC_FAMILY") ?: "Amiri"
        val measurer = AwtMeasurer(fonts, listOfNotNull(arabicFile?.let { arabicFamily to it }).toMap())

        val segments = TranscriptTidier().tidy(TranscriptParser.parse(File(work, "transcript.json3").readBytes()))
            .map { SegmentWords(it.startTime, it.endTime, it.words) }
        val style = CaptionStyle.DEFAULT.copy(
            fontSize = 72,
            wordsPerLine = 3,
            highlightActiveWord = true,
            highlightStyle = "box",
            highlightColor = demo.accent,
            highlightRadius = 16,
            keywordHighlight = false,
            effect = "outline",
        )
        val frames = mapOf(
            BrollStage.FULL to FrameStyle.DEFAULT,
            BrollStage.AREA to FrameStyle.DEFAULT.copy(
                name = "Bingkai", mode = "top", videoHeight = 60, videoPosition = "center", cornerRadius = 44,
                background = "blur", blurStrength = 10,
            ),
        )

        for ((coverage, frame) in frames) {
            val out = File(work, "out-$coverage").apply { mkdirs() }
            File(out, "fonts").mkdirs()
            fonts.listFiles { f -> f.extension == "ttf" }!!.forEach { it.copyTo(File(out, "fonts/${it.name}"), overwrite = true) }
            arabicFile?.copyTo(File(out, "fonts/${arabicFile.name}"), overwrite = true)

            val clip = ClipSpec(startTime = demo.clipStart, endTime = demo.clipEnd, title = "Prototipe B-roll", style = style, frame = frame, cropPosition = 78)
            val render = ClipRender(AssWriter(measurer))
            val composition = render.composition(clip, 1920 to 800)
            val lines = render.relativeLines(clip, segments)
            val duration = clip.outputDuration()

            // Kata pemicu dicocokkan dengan kata transkrip (relatif terhadap awal klip), sama seperti subtitle.
            val words = lines.flatMap { it.words.orEmpty() }
            println("[$coverage] kata: " + words.take(12).joinToString(" ") { "${it.text}@${"%.2f".format(it.start)}" })
            val scenes = TriggerMatcher.match(SceneScript.parse(demo.script), words, duration)
            scenes.forEach { s ->
                println("[$coverage] ${s.scene.type} ${"%.2f".format(s.start)}–${"%.2f".format(s.end)} at=${"%.2f".format(s.at)} " + s.items.joinToString { "${it.item.on}@${"%.2f".format(it.at)}" })
            }

            val stage = BrollStage.of(composition, style, coverage)
            File(out, "broll.ass").writeText(BrollAss(stage, if (demo.dark) BrollTheme.dark(style, arabicFamily) else BrollTheme.from(style), measurer).build(scenes))
            File(out, "subs.ass").writeText(render.subtitleTrack(clip, composition, lines, duration, null))

            // Filtergraph render aplikasi; adegan disisipkan tepat sebelum subtitle supaya subtitle tetap paling atas.
            val graph = RenderGraph.lgpl(RenderGraph.filter(composition))
                .replace("ass=subs.ass:fontsdir=fonts[v]", "ass=broll.ass:fontsdir=fonts,ass=subs.ass:fontsdir=fonts[v]")
            run(
                out, ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                "-ss", "%.3f".format(demo.clipStart - demo.segmentStart), "-t", "%.3f".format(duration), "-i", File(work, "source.mp4").absolutePath,
                "-filter_complex", graph, "-map", "[v]", "-map", "0:a",
                "-c:v", "h264_mf", "-b:v", "9M", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", "clip.mp4",
            )
            // Tangkapan frame untuk ditinjau: di tengah tiap adegan, dan sesaat setelah item kartu muncul.
            val shots = scenes.flatMap { s -> listOf((s.start + s.end) / 2) + s.items.map { it.at + 0.12 } + listOf(s.at + 0.2) }.sorted()
            shots.forEachIndexed { i, t ->
                run(out, ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-ss", "%.3f".format(t), "-i", "clip.mp4", "-frames:v", "1", "-update", "1", "shot-%02d-%05.2f.png".format(i, t))
            }
            println("[$coverage] selesai: ${File(out, "clip.mp4")}")
        }
    }

    private fun run(dir: File, vararg command: String) {
        val process = ProcessBuilder(*command).directory(dir).redirectErrorStream(true).start()
        val log = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "FFmpeg gagal: $log" }
        if (log.isNotBlank()) println(log)
    }

    /**
     * Lebar teks dengan AWT, ukuran huruf ASS dikali unitsPerEm/(winAscent+winDescent) seperti libass (sama dengan
     * pengukur aplikasi Android).
     */
    internal class AwtMeasurer(private val dir: File, private val extra: Map<String, File> = emptyMap()) : TextMeasurer {
        private val fonts = HashMap<String, Pair<Font, Double>>()
        private val context = FontRenderContext(null, true, true)

        override fun width(family: String, size: Int, text: String): Double {
            if (text.isEmpty()) return 0.0
            val (font, scale) = fonts.getOrPut(family) {
                val file = extra[family] ?: File(dir, Fonts.file(family))
                // Font yang tidak terbaca AWT (mis. OTF berbasis CFF): lebar ditaksir oleh pemanggil.
                runCatching { Font.createFont(Font.TRUETYPE_FONT, file) to emScale(file) }
                    .onFailure { println("Font $family tidak terbaca AWT: ${it.message}") }
                    .getOrElse { return 0.0 }
            }
            return TextLayout(text, font.deriveFont((size * scale).toFloat()), context).advance.toDouble()
        }

        private fun emScale(file: File): Double = RandomAccessFile(file, "r").use { f ->
            fun u16(at: Long): Int { f.seek(at); return f.readUnsignedShort() }
            val tables = HashMap<String, Long>()
            for (i in 0 until u16(4)) {
                f.seek(12L + 16 * i)
                val tag = ByteArray(4).also(f::readFully).toString(Charsets.ISO_8859_1)
                f.seek(12L + 16 * i + 8)
                tables[tag] = f.readInt().toLong() and 0xFFFFFFFFL
            }
            u16(tables.getValue("head") + 18).toDouble() / (u16(tables.getValue("OS/2") + 74) + u16(tables.getValue("OS/2") + 76))
        }
    }

    /**
     * Satu klip contoh. [segmentStart] = detik video asli tempat `source.mp4` dimulai; [clipStart]/[clipEnd] = batas klip
     * pada video asli; [script] = naskah adegan yang ditulis manual (tanpa AI) dengan kata pemicu dari ucapan.
     */
    private class Demo(
        val segmentStart: Double,
        val clipStart: Double,
        val clipEnd: Double,
        val script: String,
        val accent: String,
        val dark: Boolean,
    )

    companion object {
        private val DEMOS = mapOf(
            // Tiga templat dasar, tema terang.
            "dasar" to Demo(740.0, 752.4, 785.4, SCRIPT_DASAR(), "#E5322D", dark = false),
            // Tema gelap berpola bintang: perbandingan, kutipan ayat, pil, kata kinetik.
            "variasi" to Demo(1350.0, 1361.0, 1393.6, SCRIPT_VARIASI(), "#12A06E", dark = true),
        )

        @Suppress("FunctionName")
        private fun SCRIPT_VARIASI() = """
            {"scenes":[
              {"type":"compare","label":"Diselaraskan?","from":"menselaraskan","items":[
                {"icon":"orbit","text":"Teori Big Bang","note":"Sains modern","on":"teori"},
                {"icon":"book","text":"Al-Qur'an","note":"Wahyu Allah","on":"alquran"}]},
              {"type":"quote","from":"bilang","to":"mereka","source":"QS. Al-Anbiya [21]: 30",
               "text":"أَوَلَمْ يَرَ الَّذِينَ كَفَرُوا أَنَّ السَّمَاوَاتِ وَالْأَرْضَ كَانَتَا رَتْقًا فَفَتَقْنَاهُمَا",
               "items":[
                {"text":"Apakah orang-orang kafir tidak mengetahui","on":"kafir"},
                {"text":"bahwa langit dan bumi dahulu menyatu,","on":"satu"},
                {"text":"lalu Kami pisahkan keduanya?","on":"pisahkan"}]},
              {"type":"pill","icon":"spark","text":"Diindikasi sebagai Big Bang?","on":"diindikasi"},
              {"type":"kinetic","label":"Hati-hati","from":"cocok","to":"nanti","items":[
                {"text":"Cocoklogi","on":"cocok"},
                {"text":"Agak berbahaya","on":"berbahaya"},
                {"text":"Al-Qur'an jadi salah?","on":"alquran"}]}
            ]}
        """.trimIndent()

        @Suppress("FunctionName")
        private fun SCRIPT_DASAR() = """
            {"scenes":[
              {"type":"pill","icon":"spark","text":"Teori Big Bang","on":"teori","to":"bang"},
              {"type":"number","label":"Usia alam semesta","value":"13,8","unit":"miliar tahun","on":"13,8","to":"lalu"},
              {"type":"cards","label":"Awal alam semesta","from":"diawali","to":"terbatas","items":[
                {"icon":"dot","text":"Berawal dari satu titik","on":"titik"},
                {"icon":"infinity","text":"Energinya tak terbatas","on":"energinya"}]},
              {"type":"cards","label":"Hukum kekekalan energi","from":"hukum","to":"dimusnahkan","items":[
                {"icon":"bolt","text":"Tidak dapat diciptakan","on":"diciptakan"},
                {"icon":"cross","text":"Tidak dapat dimusnahkan","on":"dimusnahkan"}]},
              {"type":"pill","icon":"question","text":"Lalu, mulanya dari mana?","on":"masalahnya","to":"mana"}
            ]}
        """.trimIndent()
    }
}
