package id.clipmi.core.broll

import id.clipmi.core.FIXTURE_DIR
import id.clipmi.core.render.AssWriter
import id.clipmi.core.render.CaptionStyle
import id.clipmi.core.render.ClipRender
import id.clipmi.core.render.ClipSpec
import id.clipmi.core.render.Composition
import id.clipmi.core.render.FrameStyle
import id.clipmi.core.render.Rect
import id.clipmi.core.render.RenderGraph
import id.clipmi.core.settings.PackBroll
import id.clipmi.core.settings.TeamPack
import id.clipmi.core.testing.readFile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrollAyahTest {
    private val quran: QuranText by lazy {
        val dir = "$FIXTURE_DIR/../../app/src/main/assets/quran"
        assertNotNull(
            QuranText.parse(readFile("$dir/${QuranText.ARABIC_FILE}").decodeToString(), readFile("$dir/${QuranText.TRANSLATION_FILE}").decodeToString()),
        )
    }

    @Test
    fun tanzilDataIsComplete() {
        assertEquals(6236, quran.totalAyahs)
        assertEquals(7, quran.ayahCount(1))
        assertEquals(286, quran.ayahCount(2))
        assertEquals(112, quran.ayahCount(21))
        assertEquals(6, quran.ayahCount(114))
        assertEquals(114, Surahs.NAMES.size)
        assertTrue(quran.arabic(AyahRef(21, 30)).single().startsWith("أَوَلَمْ يَرَ"))
        assertTrue("langit dan bumi" in quran.translation(AyahRef(21, 30)).single())
    }

    @Test
    fun ayahReferences() {
        assertEquals(AyahRef(21, 30), AyahRef.parse("21:30"))
        assertEquals(AyahRef(2, 153, 154), AyahRef.parse("QS 2:153-154"))
        assertEquals(AyahRef(2, 153, 154), AyahRef.parse(" 2 : 153 – 154 "))
        assertNull(AyahRef.parse("115:1"))
        assertNull(AyahRef.parse("2:5-3"))
        assertNull(AyahRef.parse("Al-Baqarah 153"))
        assertTrue(quran.isValid(AyahRef(2, 286)))
        assertFalse(quran.isValid(AyahRef(2, 287)))
        assertFalse(quran.isValid(AyahRef(1, 7, 8)))
        assertEquals("QS. Al-Anbiya' [21]: 30", AyahRef(21, 30).label())
        assertEquals("QS. Al-Baqarah [2]: 153–154", AyahRef(2, 153, 154).label())
    }

    @Test
    fun surahSearch() {
        assertEquals(listOf(21), Surahs.search("anbiya"))
        assertEquals(listOf(21), Surahs.search("Al Anbiya"))
        assertEquals(listOf(2), Surahs.search("baqarah"))
        assertEquals(listOf(36), Surahs.search("36"))
        assertEquals(114, Surahs.search("").size)
        assertTrue(Surahs.search("an").containsAll(listOf(4, 16, 21, 114)))
    }

    @Test
    fun ayahCardText() {
        // Basmalah yang menyatu di ayat 1 (data Tanzil) dipisah ke baris sendiri; Al-Fatihah tidak.
        val ikhlas = AyahCard.arabic(AyahRef(112, 1), quran)
        assertTrue(ikhlas.startsWith(QuranText.BASMALA + "\n"))
        assertFalse(AyahCard.arabic(AyahRef(1, 1), quran).contains('\n'))
        // Nomor ayat dalam kurung hias, tidak terpisah dari teks.
        assertTrue(AyahCard.arabic(AyahRef(21, 30), quran).endsWith(" ﴿٣٠﴾"))
        assertTrue(AyahCard.translation(AyahRef(2, 153, 154), quran).startsWith("(153) "))
        assertFalse(AyahCard.tooLong(AyahRef(21, 30), quran))
        assertTrue(AyahCard.tooLong(AyahRef(2, 282), quran)) // ayat terpanjang
    }

    @Test
    fun planRoundTrip() {
        val plan = BrollPlan(theme = "dark", scenes = listOf(BrollScene(BrollScene.AYAH, 10.0, 16.0, "21:30")))
        assertEquals(plan, BrollPlan.parse(BrollPlan.encode(plan)))
        assertNull(BrollPlan.encode(BrollPlan()))
        assertEquals(BrollPlan(), BrollPlan.parse("{rusak"))
        assertEquals(BrollPlan(), BrollPlan.parse(null))
        assertNull(BrollInput.of(false, BrollPlan.encode(plan), null, null, quran))
        assertNull(BrollInput.of(true, null, null, null, quran))
        val input = assertNotNull(BrollInput.of(true, BrollPlan.encode(plan), "light", null, quran))
        assertEquals("dark", input.theme) // pilihan klip menang atas pengaturan
        assertEquals(BrollStage.AREA, input.coverage)
    }

    @Test
    fun scheduleFollowsCuts() {
        // Klip 100–130 dtk; 104–106 dibuang. Adegan 110–118 menjadi 8–16 dtk video hasil.
        val clip = ClipSpec(
            startTime = 100.0, endTime = 130.0, title = "Uji",
            cuts = JsonObject(mapOf("words" to JsonArray(listOf(JsonArray(listOf(JsonPrimitive(104.0), JsonPrimitive(106.0))))))),
        )
        val plan = BrollPlan(
            scenes = listOf(
                BrollScene(BrollScene.AYAH, 110.0, 118.0, "21:30"),
                BrollScene(BrollScene.AYAH, 104.2, 105.8, "2:153"), // seluruhnya di bagian yang dibuang
                BrollScene(BrollScene.AYAH, 120.0, 125.0, "2:999"), // rujukan tidak ada
                BrollScene(BrollScene.AYAH, 125.0, 140.0, "1:1"), // terpotong di akhir klip
            ),
        )
        val scenes = BrollSchedule.timed(clip, plan, quran)
        assertEquals(listOf(8.0 to 16.0, 23.0 to 28.0), scenes.map { it.start to it.end })
        assertEquals(Scene.AYAH, scenes[0].scene.type)
        assertEquals("QS. Al-Anbiya' [21]: 30", scenes[0].scene.source)
    }

    @Test
    fun renderTrackAndGraph() {
        val style = CaptionStyle.DEFAULT.copy(highlightColor = "#12A06E")
        val clip = ClipSpec(startTime = 0.0, endTime = 30.0, title = "Uji", style = style)
        val render = ClipRender(AssWriter())
        val composition = Composition.make(FrameStyle.DEFAULT)
        val plan = BrollPlan(scenes = listOf(BrollScene(BrollScene.AYAH, 2.0, 12.0, "21:30")))
        val ass = assertNotNull(render.brollTrack(clip, composition, BrollInput(plan, "dark", "full", quran)))
        assertTrue("\\fnAmiri Quran" in ass)
        assertTrue("QS. AL-ANBIYA' [21]: 30" in ass)
        assertTrue("\\1c&H6EA012&" in ass)

        val tracks = render.previewTracks(clip, composition, emptyList(), broll = BrollInput(plan, "light", "area", quran))
        assertNotNull(tracks.broll)
        assertNull(render.previewTracks(clip, composition, emptyList()).broll)

        // broll.ass setelah potongan, sebelum logo/watermark/subtitle; tanpa B-roll graph tidak berubah.
        val graph = RenderGraph.filter(composition, keep = "between(t,0,5)", broll = true)
        assertTrue(",setpts=N/FRAME_RATE/TB,ass=broll.ass:fontsdir=fonts" in graph)
        assertTrue(graph.endsWith(",ass=subs.ass:fontsdir=fonts[v]"))
        assertEquals(RenderGraph.filter(composition), RenderGraph.filter(composition, broll = false))
        assertFalse("broll" in RenderGraph.filter(composition))
    }

    @Test
    fun animationTags() {
        val text = "{\\an5\\move(540,1087,540,1072,0,300)\\alpha&HFF&\\t(0,240,\\alpha&H00&)\\clip(9,5,10,7)" +
            "\\t(260,960,\\clip(2,5,10,7))\\fad(140,220)}Teks"
        assertEquals(960, BrollTags.settleMs(text))
        assertEquals(220, BrollTags.fadeOutMs(text))
        assertEquals(
            "{\\an5\\pos(540,1072)\\alpha&HFF&\\alpha&H00&\\clip(9,5,10,7)\\clip(2,5,10,7)\\fad(0,220)}Teks",
            BrollTags.settled(text),
        )
        assertTrue(BrollTags.withoutFadeOut(text).endsWith("\\fad(140,0)}Teks"))
        // Animasi sepanjang event: tidak pernah diam.
        assertNull(BrollTags.settleMs("{\\t(\\fscx120)}a"))
        assertNull(BrollTags.settleMs("{\\move(1,2,3,4)}a"))
        assertNull(BrollTags.settleMs("{\\fade(255,0,255,0,100,200,300)}a"))
    }

    @Test
    fun stillWindowAndCut() {
        val events = listOf(
            BrollEvent(0, 2.0, 2.5, "{\\fad(220,0)\\p3}m"),
            BrollEvent(0, 2.5, 12.78, "{\\clip(1,2,3,4)\\p3}m"),
            BrollEvent(0, 12.78, 13.0, "{\\fad(0,220)\\p3}m"),
            BrollEvent(5, 3.87, 13.0, "{\\move(5,9,5,8,0,300)\\fad(0,220)}Terjemahan"),
        )
        assertEquals(4170 to 12780, stillWindow(events, 1000))
        assertNull(stillWindow(events, 9000))

        val cut = cutForStill(events, 4170, 12780)
        assertEquals(
            listOf(
                BrollEvent(0, 2.0, 2.5, "{\\fad(220,0)\\p3}m"),
                BrollEvent(0, 2.5, 4.17, "{\\clip(1,2,3,4)\\p3}m"),
                BrollEvent(0, 12.78, 13.0, "{\\fad(0,220)\\p3}m"),
                BrollEvent(5, 3.87, 4.17, "{\\move(5,9,5,8,0,300)\\fad(0,0)}Terjemahan"),
                BrollEvent(5, 12.78, 13.0, "{\\pos(5,8)\\fad(0,220)}Terjemahan"),
            ),
            cut,
        )
    }

    @Test
    fun partialStill() {
        val events = listOf(
            BrollEvent(0, 2.0, 2.5, "{\\fad(220,0)\\p3}latar"),
            BrollEvent(0, 2.5, 13.0, "{\\fad(0,220)\\p3}latar"),
            BrollEvent(3, 2.5, 13.0, "{\\fad(0,220)\\p3}kartu"),
            BrollEvent(5, 2.0, 13.0, "{\\clip(1,1,2,2)\\t(600,1700,\\clip(1,1,9,2))\\fad(0,220)}Arab"),
            BrollEvent(5, 3.87, 13.0, "{\\move(5,9,5,8,0,300)\\fad(0,220)}Terjemahan"),
        )
        // Lapisan 0 dan 3 diam sejak 2,5 dtk; teks lapisan 5 bergerak sampai 4,17.
        val (start, settled) = assertNotNull(partialWindow(events, 2500, 3, 4170, 1000))
        assertEquals(2500, start)
        assertEquals(listOf(1, 2), settled)
        // Teks bergerak di bawah lapisan diam: tidak boleh.
        assertNull(partialWindow(events.map { if (it.layer == 5) it.copy(layer = 2) else it }, 2500, 3, 4170, 1000))
        // Terlalu singkat.
        assertNull(partialWindow(events, 2500, 3, 3000, 1000))
        // Isi frame diam: keadaan akhir tanpa pudar.
        assertEquals(
            listOf(BrollEvent(0, 2.5, 4.17, "{\\fad(0,0)\\p3}latar")),
            settledWithin(listOf(events[1]), 2500, 4170),
        )
    }

    @Test
    fun renderWithStills() {
        val clip = ClipSpec(startTime = 0.0, endTime = 30.0, title = "Uji", style = CaptionStyle.DEFAULT)
        val render = ClipRender(AssWriter())
        val composition = Composition.make(FrameStyle.DEFAULT.copy(mode = "top", videoHeight = 60, videoPosition = "center", cornerRadius = 44))
        val plan = BrollPlan(scenes = listOf(BrollScene(BrollScene.AYAH, 2.0, 12.0, "21:30")))
        val broll = assertNotNull(render.brollRender(clip, composition, BrollInput(plan, "dark", "area", quran)))
        assertEquals(render.brollTrack(clip, composition, BrollInput(plan, "dark", "area", quran)), broll.full)
        // Diam sebagian sejak kartu selesai muncul (teks masih tersapu masuk), lalu diam penuh sampai pudar keluar.
        val (partial, still) = broll.stills
        assertEquals(2.5, partial.start)
        assertTrue(partial.end == still.start && still.start > 3.0 && still.end == 11.78)
        assertEquals(3, still.pieces.size)
        assertEquals(still.pieces, partial.pieces)
        assertTrue(still.pieces.all { it.x % 2 == 0 && it.y % 2 == 0 && it.width % 2 == 0 && it.height % 2 == 0 })
        fun seconds(time: String) = time.split(':').let { it[0].toInt() * 3600 + it[1].toInt() * 60 + it[2].toDouble() }
        fun dialogues(ass: String) = ass.lines().filter { it.startsWith("Dialogue:") }.map { it.removePrefix("Dialogue: ").split(',') }
        fun within(ass: String, s: BrollStill) = dialogues(ass).filter { seconds(it[1]) < s.end && seconds(it[2]) > s.start }
        // Di bagian diam (sebagian maupun penuh) hanya latar sudut panggung (lapisan 0–1) yang tersisa di broll.ass.
        val inside = within(broll.ass, still) + within(broll.ass, partial)
        assertTrue(inside.isNotEmpty() && inside.all { it[0].toInt() <= 1 && "\\clip(" in it.drop(9).joinToString(",") })
        // Teks yang masih bergerak di bagian diam sebagian ada di broll-top.ass, di atas lapisan diam (kartu = lapisan 3),
        // dan hanya sampai bagian diam penuh mulai.
        val moving = dialogues(broll.top)
        assertTrue(moving.isNotEmpty() && moving.all { it[0].toInt() >= 4 && seconds(it[2]) <= still.start })
        // broll-still.ass: tiap bagian diam berisi lapisannya sendiri (sebagian: hanya lapisan bawah).
        assertTrue(within(broll.still, partial).all { it[0].toInt() <= 3 })
        assertTrue(within(broll.still, still).any { it[0].toInt() >= 4 })

        val graph = RenderGraph.filter(composition, broll = true, stills = broll.stills)
        val start = still.start.toString().padEnd(4, '0')
        assertTrue(",ass=broll.ass:fontsdir=fonts,split=3[brm][brs0][brs1];[brs0]trim=start=2.50,trim=end_frame=1,format=yuv420p,ass=broll-still.ass:fontsdir=fonts" in graph)
        assertTrue("[brs1]trim=start=$start,trim=end_frame=1" in graph)
        // Empat segmen: sebelum, diam sebagian, diam penuh (bersambung, tanpa celah), dan sesudah.
        assertTrue("[brm]split=4[brg0][brg1][brg2][brg3]" in graph)
        assertTrue("[brg0]trim=end=2.50[brc0]" in graph)
        assertTrue("[brg1]trim=start=2.50:end=$start,setpts=PTS-STARTPTS,split=" in graph)
        assertTrue("[brg2]trim=start=$start:end=11.78,setpts=PTS-STARTPTS,split=" in graph)
        assertTrue("[brg3]trim=start=11.78,setpts=PTS-STARTPTS[brc3]" in graph)
        // Bagian diam disusun ulang dengan xstack dari ubin frame utama + 3 potongan, tanpa overlay (campuran alfa).
        val tiles = RenderGraph.tiles(still.pieces, composition.canvas.width, composition.canvas.height)
        val layout = (tiles + still.pieces).joinToString("|") { "${it.x}_${it.y}" }
        assertEquals(2, Regex(Regex.escape("xstack=inputs=${tiles.size + 3}:layout=$layout:shortest=1")).findAll(graph).count())
        assertTrue("[brq0_${tiles.size - 1}][brp0_0][brp0_1][brp0_2]xstack=" in graph)
        assertTrue(graph.endsWith(";[brc0][brc1][brc2][brc3]concat=n=4:v=1:a=0,ass=broll-top.ass:fontsdir=fonts,ass=subs.ass:fontsdir=fonts[v]"))
        assertFalse("overlay=" in graph.substringAfter("[brm]") || "yuva" in graph.substringAfter("split=3[brm]") || "enable=" in graph || "tpad" in graph)
        // FFmpeg tanpa xstack (iOS): potongan YUVA ditempel overlay, segmen dan ASS sama.
        val overlay = RenderGraph.filter(composition, broll = true, stills = broll.stills, xstack = false)
        assertEquals(6, Regex("overlay=\\d+:\\d+:shortest=1:format=yuv420").findAll(overlay).count())
        assertEquals(2, Regex(",format=yuva420p,setpts=PTS-STARTPTS").findAll(overlay).count())
        assertFalse("xstack" in overlay)
        assertTrue("[brg1]trim=start=2.50:end=$start,setpts=PTS-STARTPTS[brw0];[brw0][brp0_0]overlay=" in overlay)
        assertTrue(overlay.endsWith(";[brc0][brc1][brc2][brc3]concat=n=4:v=1:a=0,ass=broll-top.ass:fontsdir=fonts,ass=subs.ass:fontsdir=fonts[v]"))
        // Tanpa bagian diam: sama dengan graph lama.
        assertEquals(RenderGraph.filter(composition, broll = true), RenderGraph.filter(composition, broll = true, stills = emptyList()))
    }

    @Test
    fun tilesCoverRestOfScreen() {
        // Kolom tengah + dua kolom samping (cakupan area): ubin menutup sisanya tanpa celah dan tanpa tumpang tindih.
        val pieces = listOf(Rect(86, 386, 908, 1148), Rect(42, 430, 44, 1060), Rect(994, 430, 44, 1060))
        val tiles = RenderGraph.tiles(pieces, 1080, 1920)
        assertEquals(
            listOf(
                Rect(0, 0, 1080, 386), Rect(0, 386, 86, 44), Rect(994, 386, 86, 44), Rect(0, 430, 42, 1060),
                Rect(1038, 430, 42, 1060), Rect(0, 1490, 86, 44), Rect(994, 1490, 86, 44), Rect(0, 1534, 1080, 386),
            ),
            tiles,
        )
        val all = tiles + pieces
        assertEquals(1080 * 1920, all.sumOf { it.width * it.height })
        for (a in all.indices) for (b in a + 1 until all.size) {
            val p = all[a]
            val q = all[b]
            assertFalse(p.x < q.x + q.width && q.x < p.x + p.width && p.y < q.y + q.height && q.y < p.y + p.height, "$p bertumpuk dengan $q")
        }
        // Penuh layar (potongan diinset 2 px): empat pita tepi.
        assertEquals(
            listOf(Rect(0, 0, 1080, 2), Rect(0, 2, 2, 1916), Rect(1078, 2, 2, 1916), Rect(0, 1918, 1080, 2)),
            RenderGraph.tiles(listOf(Rect(2, 2, 1076, 1916)), 1080, 1920),
        )
    }

    @Test
    fun teamPackCarriesBroll() {
        fun pack(broll: String) = TeamPack.parse("""{"format":"clipmi-team-pack","version":1,$broll}""")
        assertEquals(PackBroll(true, "dark", "full"), pack(""""broll":{"enabled":true,"theme":"dark","coverage":"full"}""").broll)
        assertEquals(PackBroll(false, "light", "area"), pack(""""broll":{"enabled":false,"theme":"neon"}""").broll)
        assertNull(pack(""""broll":{"enabled":"ya"}""").broll)
        assertNull(pack(""""prompt_template":"x"""").broll)
        val json = TeamPack.brollJson(PackBroll(true, "dark", "area"))
        assertEquals(PackBroll(true, "dark", "area"), pack("\"broll\":$json").broll)
    }
}
