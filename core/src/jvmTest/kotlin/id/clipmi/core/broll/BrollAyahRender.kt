package id.clipmi.core.broll

import id.clipmi.core.FIXTURE_DIR
import id.clipmi.core.render.AssWriter
import id.clipmi.core.render.CaptionStyle
import id.clipmi.core.render.ClipRender
import id.clipmi.core.render.ClipSpec
import id.clipmi.core.render.FrameStyle
import id.clipmi.core.render.RenderGraph
import id.clipmi.core.render.SegmentWords
import id.clipmi.core.transcript.TranscriptParser
import id.clipmi.core.transcript.TranscriptTidier
import java.io.File
import kotlin.test.Test

/**
 * Render tinjauan kartu ayat Tahap 1 lewat jalur aplikasi ([ClipRender.brollRender] + [RenderGraph.filter] dengan frame diam)
 * dengan data Tanzil dan font Amiri Quran asli: tema terang/gelap × cakupan area/penuh.
 *
 * Dilewati kecuali `CLIPMI_BROLL_WORK` menunjuk folder berisi `source.mp4` (mulai detik 1350 video contoh) dan
 * `transcript.json3`, sama dengan contoh `variasi` di [BrollPrototypeRender]. Hasil di `<folder>/ayat-<tema>-<cakupan>`.
 */
class BrollAyahRender {
    private val repo = File(FIXTURE_DIR).parentFile.parentFile
    private val fonts = File(repo, "app/src/main/assets/fonts")

    @Test
    fun render() {
        val work = System.getenv("CLIPMI_BROLL_WORK")?.let(::File) ?: return println("CLIPMI_BROLL_WORK tidak diset: render kartu ayat dilewati")
        val ffmpeg = System.getenv("CLIPMI_FFMPEG") ?: File(repo, "native/out/desktop-windows-x64/bin/ffmpeg.exe").path
        val quranDir = File(repo, "app/src/main/assets/quran")
        val quran = checkNotNull(QuranText.parse(File(quranDir, QuranText.ARABIC_FILE).readText(), File(quranDir, QuranText.TRANSLATION_FILE).readText()))
        val ref = System.getenv("CLIPMI_BROLL_AYAH") ?: "21:30"
        val measurer = BrollPrototypeRender.AwtMeasurer(fonts)
        val segments = TranscriptTidier().tidy(TranscriptParser.parse(File(work, "transcript.json3").readBytes()))
            .map { SegmentWords(it.startTime, it.endTime, it.words) }
        val style = CaptionStyle.DEFAULT.copy(
            fontSize = 72, wordsPerLine = 3, highlightActiveWord = true, highlightStyle = "box", highlightColor = "#12A06E",
            highlightRadius = 16, keywordHighlight = false, effect = "outline",
        )
        val frames = mapOf(
            BrollStage.FULL to FrameStyle.DEFAULT,
            BrollStage.AREA to FrameStyle.DEFAULT.copy(
                name = "Bingkai", mode = "top", videoHeight = 60, videoPosition = "center", cornerRadius = 44, background = "blur", blurStrength = 10,
            ),
        )
        val segmentStart = 1350.0
        val plan = BrollPlan(scenes = listOf(BrollScene(BrollScene.AYAH, 1363.0, 1374.0, ref)))

        for (theme in BrollSettings.THEMES) for ((coverage, frame) in frames) {
            val out = File(work, "ayat-$theme-$coverage").apply { mkdirs() }
            File(out, "fonts").mkdirs()
            fonts.listFiles { f -> f.extension == "ttf" }!!.forEach { it.copyTo(File(out, "fonts/${it.name}"), overwrite = true) }
            val clip = ClipSpec(startTime = 1361.0, endTime = 1380.0, title = "Kartu ayat", style = style, frame = frame, cropPosition = 78)
            val render = ClipRender(AssWriter(measurer))
            val composition = render.composition(clip, 1920 to 800)
            val duration = clip.outputDuration()
            val broll = checkNotNull(render.brollRender(clip, composition, BrollInput(plan, theme, coverage, quran)))
            File(out, "broll.ass").writeText(broll.ass)
            File(out, "broll-full.ass").writeText(broll.full)
            File(out, "broll-still.ass").writeText(broll.still)
            File(out, "broll-top.ass").writeText(broll.top)
            println("[$theme/$coverage] bagian diam: ${broll.stills}")
            File(out, "subs.ass").writeText(render.subtitleTrack(clip, composition, render.relativeLines(clip, segments), duration, null))
            val graph = RenderGraph.lgpl(RenderGraph.filter(composition, broll = true, stills = broll.stills))
            File(out, "graph.txt").writeText(graph)
            File(out, "graph-full.txt").writeText(RenderGraph.lgpl(RenderGraph.filter(composition, broll = true)).replace("broll.ass", "broll-full.ass"))
            run(
                out, ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                "-ss", "%.3f".format(clip.startTime - segmentStart), "-t", "%.3f".format(duration), "-i", File(work, "source.mp4").absolutePath,
                "-filter_complex", graph, "-map", "[v]", "-map", "0:a",
                "-c:v", "h264_mf", "-b:v", "9M", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", "clip.mp4",
            )
            // Frame diam harus sama dengan B-roll lengkap per frame: kedua graph dijalankan bersama, dibandingkan PSNR.
            val reference = RenderGraph.lgpl(RenderGraph.filter(composition, broll = true))
                .replace("broll.ass", "broll-full.ass")
                .replace(Regex("""\[([A-Za-z_][A-Za-z_0-9]*)]""")) { "[${it.groupValues[1]}_ref]" }
                .replace("[0:v]", "[1:v]")
            val source = File(work, "source.mp4").absolutePath
            val seek = "%.3f".format(clip.startTime - segmentStart)
            // Waktu frame (detik) dari framecrc dengan timebase filter: graph frame diam memakai concat, yang menaksir
            // panjang segmen pertama dari jarak rata-rata (galat = pts frame pertama / (jumlah frame − 1)).
            fun times(filter: String, name: String): List<Double> {
                run(
                    out, ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-ss", seek, "-t", "%.3f".format(duration), "-i", source,
                    "-filter_complex", filter, "-map", "[$name]", "-c:v", "wrapped_avframe", "-enc_time_base", "-1",
                    "-f", "framecrc", "$name.crc",
                )
                val lines = File(out, "$name.crc").readLines()
                val (num, den) = Regex("""#tb 0: (\d+)/(\d+)""").find(lines.joinToString("\n"))!!.destructured
                return lines.filter { !it.startsWith("#") }.map { it.split(',')[2].trim().toLong() * num.toDouble() / den.toDouble() }
            }
            val mine = times(graph, "v")
            val base = times(reference.replace("[1:v]", "[0:v]"), "v_ref")
            val drift = mine.zip(base).maxOf { (a, b) -> kotlin.math.abs(a - b) }
            println("[$theme/$coverage] waktu frame: %d vs %d frame, selisih maks %.3f ms".format(mine.size, base.size, drift * 1000))
            check(mine.size == base.size && drift < 0.005) { "Waktu frame bergeser" }

            // Isi dibandingkan per nomor frame dan tanpa subtitle. broll-top.ass digambar sesudah concat, jadi geseran
            // waktunya (di atas, sepersekian ms) juga diterapkan ke referensi selama bagian diam sebagian, karena animasi
            // libass (sapuan) bergantung pada waktu frame.
            val first = broll.stills.filter { it.partial }.minOfOrNull { it.start } ?: 1e9
            val last = broll.stills.filter { it.partial }.maxOfOrNull { it.end } ?: 1e9
            val at = base.indexOfFirst { it >= first }
            val shift = "%.6f".format(java.util.Locale.ROOT, if (at < 0) 0.0 else mine[at] - base[at])
            val shifted = reference.replace(",ass=broll-full.ass", ",setpts='PTS+if(between(T,$first,$last),$shift,0)/TB',ass=broll-full.ass")
            val noSubs = ",ass=subs.ass:fontsdir=fonts["
            run(
                out, ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                "-ss", seek, "-t", "%.3f".format(duration), "-i", source, "-ss", seek, "-t", "%.3f".format(duration), "-i", source,
                "-filter_complex", "${graph.replace(noSubs, "[")};${shifted.replace(noSubs, "[")};" +
                    "[v]setpts=N/TB/100[va];[v_ref]setpts=N/TB/100[vb];[va][vb]psnr=stats_file=psnr.log",
                "-f", "null", "-",
            )
            val psnr = File(out, "psnr.log").readLines().mapNotNull { line ->
                Regex("""psnr_avg:(\S+)""").find(line)?.groupValues?.get(1)?.let { if (it == "inf") 99.0 else it.toDouble() }
            }
            println("[$theme/$coverage] PSNR frame diam vs lengkap: min %.1f, rata-rata %.1f (%d frame)".format(psnr.min(), psnr.average(), psnr.size))
            check(psnr.min() > 60) { "Frame diam berbeda dari B-roll lengkap" }
            listOf(2.6, 4.0, 6.5, 11.0).forEachIndexed { i, t ->
                run(out, ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-ss", "%.3f".format(t), "-i", "clip.mp4", "-frames:v", "1", "-update", "1", "shot-$i.png")
            }
            println("[$theme/$coverage] selesai: ${File(out, "clip.mp4")}")
        }
    }

    private fun run(dir: File, vararg command: String) {
        val process = ProcessBuilder(*command).directory(dir).redirectErrorStream(true).start()
        val log = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "FFmpeg gagal: $log" }
        if (log.isNotBlank()) println(log)
    }
}
