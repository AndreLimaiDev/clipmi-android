package id.clipmi.core.broll

import id.clipmi.core.FIXTURE_DIR
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Penjaga keaslian teks Al-Qur'an dan terjemahan: berkas Tanzil di `assets/quran` harus sama persis (byte demi byte)
 * dengan unduhan asli. Bila Tanzil memperbarui teksnya, unduh ulang berkas utuh lalu perbarui hash di sini dengan
 * sengaja; jangan pernah menyunting isinya.
 */
class QuranIntegrityTest {
    private val dir = File(FIXTURE_DIR).parentFile.parentFile.resolve("app/src/main/assets/quran")

    @Test
    fun tanzilFilesAreUnchanged() {
        assertEquals("7f30c647331a61100ebf24a80507dc0fcdd9f2df97f1312b5b2dfcb982a7f326", sha256(QuranText.ARABIC_FILE))
        assertEquals("70428e875c50c3c42d3829654d2bd386e146f0fa68cc20c34fdd4ea3b53e21a8", sha256(QuranText.TRANSLATION_FILE))
    }

    private fun sha256(name: String): String =
        MessageDigest.getInstance("SHA-256").digest(File(dir, name).readBytes()).joinToString("") { "%02x".format(it) }
}
