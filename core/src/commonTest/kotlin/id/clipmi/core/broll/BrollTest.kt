package id.clipmi.core.broll

import id.clipmi.core.render.CaptionStyle
import id.clipmi.core.render.Composition
import id.clipmi.core.render.FrameStyle
import id.clipmi.core.transcript.Word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrollTest {
    private fun words(text: String, step: Double = 0.5): List<Word> =
        text.split(' ').mapIndexed { i, w -> Word(w, i * step, i * step + step * 0.8) }

    private val example = """{"scenes":[{"type":"cards","label":"TIGA TANDA ORANG SABAR","items":[
        {"icon":"heart","text":"Menahan diri","on":"menahan"},{"icon":"clock","text":"Tidak tergesa","on":"tergesa"},
        {"icon":"hand","text":"Tetap berdoa","on":"berdoa"}],"from":"tiga","to":"berdoa"},
        {"type":"number","label":"WAKTU RESPON","value":"0,2","unit":"detik","on":"nol"},
        {"type":"pill","icon":"mic","text":"Kata ustadz","on":"beliau"}]}"""

    @Test
    fun triggerWordsBecomeWordTimes() {
        val transcript = words(
            "ada tiga tanda orang sabar yaitu menahan diri lalu tidak tergesa-gesa dan tetap berdoa kepada Allah " +
                "jeda jeda jeda jeda hanya nol koma dua detik saja jeda jeda jeda jeda jeda jeda kata beliau begitu jeda jeda jeda",
        )
        val scenes = TriggerMatcher.match(SceneScript.parse(example), transcript, 40.0)
        assertEquals(listOf("cards", "number", "pill"), scenes.map { it.scene.type })

        val cards = scenes[0]
        assertEquals(0.5, cards.start) // "tiga"
        assertEquals(listOf(3.0, 5.0, 6.5), cards.items.map { it.at }) // menahan, tergesa-gesa (awalan), berdoa
        assertEquals(6.5 + 1.2, cards.end, 1e-9) // kata "to" = item terakhir: kartu terakhir tetap tampil minimal 1,2 detik

        assertEquals(10.5, scenes[1].at) // "nol"
        assertEquals(16.5, scenes[2].at) // "beliau"
    }

    @Test
    fun missingTriggersAreDropped() {
        val transcript = words("hanya menahan diri saja lalu selesai")
        val scenes = TriggerMatcher.match(SceneScript.parse(example), transcript, 10.0)
        // Kartu: hanya "menahan" yang ada. Angka dan pil tidak punya kata pemicu: dibuang, bukan dikarang.
        assertEquals(1, scenes.size)
        assertEquals(listOf("Menahan diri"), scenes[0].items.map { it.item.text })
        assertEquals(0.5, scenes[0].start)
    }

    @Test
    fun scenesNeverOverlap() {
        val script = SceneScript.parse(
            """{"scenes":[{"type":"pill","text":"A","on":"satu"},{"type":"pill","text":"B","on":"dua"}]}""",
        )
        val scenes = TriggerMatcher.match(script, words("satu lalu dua lalu tiga empat lima enam"), 10.0)
        assertEquals(2, scenes.size)
        assertTrue(scenes[0].end < scenes[1].start)
    }

    @Test
    fun countUpEndsOnTheSpokenValue() {
        assertEquals("13,8", BrollAss.countUp("13,8").last())
        assertTrue(BrollAss.countUp("13,8").first() != "13,8")
        assertEquals("1.000", BrollAss.countUp("1.000").last())
        assertEquals(listOf("1/10^123"), BrollAss.countUp("1/10^123"))
    }

    @Test
    fun buildsSeparateAssLayer() {
        val style = CaptionStyle.DEFAULT.copy(highlightColor = "#E5322D")
        val composition = Composition.make(FrameStyle.DEFAULT)
        val transcript = words("ada tiga tanda orang sabar yaitu menahan diri lalu tidak tergesa-gesa dan tetap berdoa jeda nol koma dua beliau")
        val scenes = TriggerMatcher.match(SceneScript.parse(example), transcript, 20.0)
        for (coverage in listOf(BrollStage.FULL, BrollStage.AREA)) {
            val ass = BrollAss(BrollStage.of(composition, style, coverage), BrollTheme.from(style)).build(scenes)
            assertTrue(ass.startsWith("[Script Info]"))
            assertTrue("\\p3}" in ass)
            assertTrue("\\1c&H2D32E5&" in ass) // aksen = warna sorotan subtitle
            assertTrue("Tidak tergesa" in ass)
        }
    }

    @Test
    fun variationTemplatesUseItemTriggers() {
        val script = SceneScript.parse(
            """{"scenes":[
              {"type":"compare","label":"Diselaraskan?","items":[{"text":"Teori Big Bang","on":"teori","icon":"orbit"},
                {"text":"Al-Qur'an","on":"alquran","icon":"book","note":"Wahyu"}]},
              {"type":"quote","from":"bilang","text":"كَانَتَا رَتْقًا","source":"QS. Al-Anbiya: 30","items":[
                {"text":"dahulu menyatu","on":"satu"},{"text":"lalu Kami pisahkan","on":"pisahkan"}]},
              {"type":"kinetic","items":[{"text":"Cocoklogi","on":"cocok"},{"text":"Agak berbahaya","on":"berbahaya"}]}]}""",
        )
        val transcript = words(
            "antara teori big bang dengan alquran jeda jeda jeda allah bilang dulu bumi itu satu lalu kami pisahkan " +
                "jeda jeda jeda jeda ini cocok logi agak berbahaya kalau salah jeda jeda",
        )
        val scenes = TriggerMatcher.match(script, transcript, 20.0)
        assertEquals(listOf("compare", "quote", "kinetic"), scenes.map { it.scene.type })
        assertEquals(listOf(0.5, 2.5), scenes[0].items.map { it.at })
        assertEquals(5.0, scenes[1].start) // "bilang": teks Arab muncul di awal adegan
        assertEquals(listOf(7.0, 8.5), scenes[1].items.map { it.at })
        assertEquals(listOf(11.5, 13.0), scenes[2].items.map { it.at })

        val style = CaptionStyle.DEFAULT.copy(highlightColor = "#12A06E")
        val stage = BrollStage.of(Composition.make(FrameStyle.DEFAULT), style, BrollStage.FULL)
        val ass = BrollAss(stage, BrollTheme.dark(style)).build(scenes)
        assertTrue("}VS" in ass)
        assertTrue("\\fnAmiri" in ass, ass)
        assertTrue("كَانَتَا" in ass && "رَتْقًا" in ass) // baris Arab boleh terpecah
        assertTrue("QS. AL-ANBIYA: 30" in ass)
        assertTrue("}AGAK BERBAHAYA" in ass || "AGAK\\NBERBAHAYA" in ass)
        assertTrue("\\1c&H6EA012&" in ass) // aksen tema gelap = warna sorotan subtitle
    }

    @Test
    fun iconsStartAtOrigin() {
        for (name in BrollIcons.names()) {
            val numbers = BrollIcons.path(name, 100.0).split(' ').mapNotNull { it.toIntOrNull() }
            assertEquals(0, numbers.filterIndexed { i, _ -> i % 2 == 0 }.min(), name)
            assertEquals(0, numbers.filterIndexed { i, _ -> i % 2 == 1 }.min(), name)
        }
    }
}
