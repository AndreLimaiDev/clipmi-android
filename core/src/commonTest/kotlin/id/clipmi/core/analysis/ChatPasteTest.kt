package id.clipmi.core.analysis

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import id.clipmi.core.testing.assertEquals
import id.clipmi.core.testing.assertThrows
import kotlin.test.Test

/** Balasan yang disalin dengan tombol salin ChatGPT (JSON ber-escape Markdown/HTML) bisa dibaca setelah dirapikan. */
class ChatPasteTest {
    // Tombol salin ChatGPT web: `\` di akhir baris, spasi awal baris jadi &#x20;.
    private val web = """
        {\
        &#x20; "clips": [\
        &#x20;   {\
        &#x20;     "title": "Kalau Memilih Pemimpin",\
        &#x20;     "start_segment": "S0019",\
        &#x20;     "hashtags": [\
        &#x20;       "#kajianislam",\
        &#x20;       "#dakwah"\
        &#x20;     ],\
        &#x20;     "series": null,\
        &#x20;     "part": null\
        &#x20;   },\
        &#x20;   {\
        &#x20;     "title": "Siapa Pemimpin Terbaik Setelah Rasulullah ﷺ?",\
        &#x20;     "start_segment": "S0027"\
        &#x20;   }\
        &#x20; ]\
        }
    """.trimIndent()

    // Aplikasi ChatGPT di HP: satu baris, kurung siku jadi \[ dan \].
    private val mobile = """{ "clips": \[ { "title": "Jin Itu Bisa Muslim?", "hashtags": \["#jin", "#islam"\], "keywords": \["jin", "salat"\] }, { "title": "Apa Arti Kata Jin?", "keywords": \["Jin", "janin"\] } \] }"""

    @Test
    fun webCopyIsReadableAfterCleaning() {
        assertThrows(AnalysisResultException::class) { ClipImporter.decode(web) }
        val clips = ClipImporter.decode(ChatPaste.clean(web))
        assertEquals(2, clips.size)
        assertEquals("Siapa Pemimpin Terbaik Setelah Rasulullah ﷺ?", clips[1].jsonObject.getValue("title").jsonPrimitive.content)
    }

    @Test
    fun mobileCopyIsReadableAfterCleaning() {
        assertThrows(AnalysisResultException::class) { ClipImporter.decode(mobile) }
        val clips = ClipImporter.decode(ChatPaste.clean(mobile))
        assertEquals(2, clips.size)
        assertEquals("Apa Arti Kata Jin?", clips[1].jsonObject.getValue("title").jsonPrimitive.content)
    }

    @Test
    fun curlyQuotesAreReadableAsLastResort() {
        // Smart Punctuation iOS / aplikasi catatan: tanda kutip lengkung.
        val curly = "{“clips”: [{“title”: “Sabar itu indah”}]}"
        assertThrows(AnalysisResultException::class) { ClipImporter.decode(curly) }
        val clips = ChatPaste.firstReadable(curly) { ClipImporter.decode(it) }
        assertEquals("Sabar itu indah", clips[0].jsonObject.getValue("title").jsonPrimitive.content)
        // Balasan yang sudah benar dibaca apa adanya (kutip lengkung di dalam teks tidak diubah).
        val fine = "{\"clips\": [{\"title\": \"Kata “jin”\"}]}"
        assertEquals("Kata “jin”", ChatPaste.firstReadable(fine) { ClipImporter.decode(it) }[0].jsonObject.getValue("title").jsonPrimitive.content)
    }

    @Test
    fun bareListsFromPhoneCopyAreRepaired() {
        // Salinan dari aplikasi chat di iPhone (30 Nov 2026): \[ \], kutip lengkung, dan daftar hashtags/keywords tanpa
        // kurung siku; klip terakhir tanpa series/part.
        val pasted = """{ “clips”: \[ { "title": "Big Bang: Kenapa Ledakan Justru Menghasilkan Keteraturan?", "start_segment": "S0202", "end_segment": "S0217", "score": 97, "hashtags": \["#kajianislam", "#bigbang"\], “keywords”: "entropi", "kekacauannya rendah", "Big Bang", “reason”: “Analogi es batu.”, “series”: null, “part”: null }, { “title”: “Darwin Ternyata Tidak Seperti yang Kita Bayangkan?”, “start_segment”: “S0070”, “end_segment”: “S0085”, “score”: 93, “hashtags”: "#charlesdarwin", "#sains", “keywords”: "Darwin", "ateis", "Origin of Species", “reason”: “Meluruskan persepsi Al-Qur’an.” } ] }"""
        assertThrows(AnalysisResultException::class) { ClipImporter.decode(pasted) }
        val clips = ChatPaste.firstReadable(pasted) { ClipImporter.decode(it) }
        assertEquals(2, clips.size)
        fun list(clip: Int, key: String) = clips[clip].jsonObject.getValue(key).jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("#charlesdarwin", "#sains"), list(1, "hashtags"))
        assertEquals(listOf("Darwin", "ateis", "Origin of Species"), list(1, "keywords"))
        assertEquals("Meluruskan persepsi Al-Qur’an.", clips[1].jsonObject.getValue("reason").jsonPrimitive.content)
        assertEquals(listOf("entropi", "kekacauannya rendah", "Big Bang"), list(0, "keywords"))
        assertEquals(listOf("#kajianislam", "#bigbang"), list(0, "hashtags"))
    }

    @Test
    fun bareListsLeaveRealArraysAlone() {
        val json = """{"clips": [{"title": "A", "hashtags": ["#a", "#b"], "keywords": "satu"}]}"""
        assertEquals(json, ChatPaste.bareLists(json))
    }

    @Test
    fun validJsonEscapesAreKept() {
        val json = """{"clips": [{"title": "Kata \"jin\" dan C:\\folder\nbaris \u00e9 \/"}]}"""
        assertEquals(json, ChatPaste.clean(json))
    }
}
